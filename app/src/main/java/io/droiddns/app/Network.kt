package io.droiddns.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

data class Endpoint(val address: String, val subnet: String, val iface: String, val handle: Long) {
    companion object { val local = Endpoint("127.0.0.1","127.0.0.1/32","lo",0) }
}

internal data class NetworkAddress(
    val ip: InetAddress,
    val prefix: Int,
    val iface: String?,
    val handle: Long,
    val lan: Boolean
)

object Networks {
    fun lanAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 37 ||
        context.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    internal fun lanTransport(
        wifi: Boolean, ethernet: Boolean, cellular: Boolean, vpn: Boolean, notVpn: Boolean
    ): Boolean = (wifi xor ethernet) && !cellular && !vpn && notVpn

    internal fun lanTransport(capabilities: NetworkCapabilities): Boolean = lanTransport(
        wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        ethernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        cellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        notVpn = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    )

    /** DNS binds by IP. Even an ineligible link can make that address ambiguous. */
    internal fun endpoints(addresses: Iterable<NetworkAddress>): List<Endpoint> = buildList {
        add(Endpoint.local)
        for (records in addresses.distinct().groupBy { it.ip }.values) {
            val (ip, prefix, iface, handle, lan) = records.singleOrNull() ?: continue
            if (!lan || iface.isNullOrBlank() || handle == 0L) continue
            val bytes = ip.address
            val allowed = when (ip) {
                is Inet4Address -> ip.isSiteLocalAddress && prefix in 16..32
                is Inet6Address -> (bytes[0].toInt() and 0xfe) == 0xfc && prefix in 64..128
                else -> false
            }
            if (!allowed) continue
            // Preserve the advertised prefix exactly, including partial octets.
            for (i in bytes.indices) {
                val keep = (prefix - i * 8).coerceIn(0, 8)
                bytes[i] = (bytes[i].toInt() and (0xff shl (8 - keep))).toByte()
            }
            val network = InetAddress.getByAddress(bytes).hostAddress ?: continue
            val address = ip.hostAddress?.substringBefore('%') ?: continue
            add(Endpoint(address, "$network/$prefix", iface, handle))
        }
    }

    private fun addresses(network: Network, link: LinkProperties, lan: Boolean) =
        link.linkAddresses.sortedBy { it.address.address.size }.map {
            NetworkAddress(it.address, it.prefixLength, link.interfaceName, network.networkHandle, lan)
        }

    /** Validate a link callback without calling ConnectivityManager from the callback. */
    internal fun matches(endpoint: Endpoint, network: Network, link: LinkProperties): Boolean =
        endpoint != Endpoint.local && endpoint in endpoints(addresses(network, link, lan = true))

    @Suppress("DEPRECATION")
    fun list(context: Context): List<Endpoint> {
        val local = listOf(Endpoint.local)
        if (!lanAllowed(context)) return local
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return local
        return try {
            endpoints(cm.allNetworks.flatMap { network ->
                val link = cm.getLinkProperties(network) ?: return@flatMap emptyList()
                val caps = cm.getNetworkCapabilities(network)
                addresses(network, link, caps != null && lanTransport(caps))
            })
        } catch (_: SecurityException) {
            // Do not publish a partial snapshot when permission was revoked.
            local
        }
    }

    /** Real binds in the current app UID, with no listener, packets or subprocess. */
    internal fun check(ep: Endpoint, port: Int): Binding {
        require(port == 53 || port == 8053)
        val family = if (':' in ep.address) OsConstants.AF_INET6 else OsConstants.AF_INET
        val addr = Os.inet_pton(family, ep.address)
            ?: return Binding(BindResult.EADDRNOTAVAIL, BindResult.EADDRNOTAVAIL)
        fun test(type: Int): BindResult = try {
            val fd = Os.socket(family, type, 0)
            try {
                Os.bind(fd, addr, port)
                BindResult.OK
            } finally {
                Os.close(fd)
            }
        } catch (e: Exception) {
            val errno = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<ErrnoException>().firstOrNull()?.errno
            when (errno) {
                OsConstants.EACCES -> BindResult.EACCES
                OsConstants.EPERM -> BindResult.EPERM
                OsConstants.EADDRINUSE -> BindResult.EADDRINUSE
                OsConstants.EADDRNOTAVAIL -> BindResult.EADDRNOTAVAIL
                else -> BindResult.fromMessage(e.message)
            }
        }
        return Binding(test(OsConstants.SOCK_STREAM), test(OsConstants.SOCK_DGRAM))
    }
}
