package io.droiddns.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import javax.crypto.Mac
import javax.crypto.SecretKey

/** Volatile session identity. Never put this in an Intent, saved state or logs.
 * The Android connection handle may change on reconnect. The AP and route may not.
 */
internal class WifiTrust private constructor(
    private val networkId: Int,
    private val ssid: String,
    private val bssid: String,
    private val security: Int,
    private val route: Endpoint
) {
    override fun toString() = "WifiTrust(redacted)"
    override fun equals(other: Any?) = other is WifiTrust && networkId == other.networkId &&
        ssid == other.ssid && bssid == other.bssid && security == other.security && route == other.route
    override fun hashCode() = java.util.Objects.hash(networkId, ssid, bssid, security, route)

    /** Network handles and Android's saved network numbers are local to the
     * current association/configuration. Keep the network number in equals()
     * within a session. Across boots verify the same AP, security and route.
     * Each string is length-prefixed. The raw identity never leaves this call.
     */
    internal fun bootTag(key: SecretKey): ByteArray {
        val fields = ByteArrayOutputStream()
        DataOutputStream(fields).use {
            it.writeUTF("io.droiddns.app.wifi.v1")
            it.writeUTF(ssid)
            it.writeUTF(bssid)
            it.writeInt(security)
            it.writeUTF(route.iface)
            it.writeUTF(route.address)
            it.writeUTF(route.subnet)
        }
        return Mac.getInstance("HmacSHA256").run {
            init(key)
            doFinal(fields.toByteArray())
        }
    }

    companion object {
        private val mac = Regex("(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")
        private val secureScan = Regex("""\[(?:WPA2|RSN)-(PSK\+SAE|SAE\+PSK|PSK|SAE|EAP)-(?:CCMP|GCMP)(?:-256)?]""")

        @Suppress("DEPRECATION")
        fun permitted(ctx: Context): Boolean = runCatching {
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                ctx.checkSelfPermission(Manifest.permission.ACCESS_WIFI_STATE) == PackageManager.PERMISSION_GRANTED &&
                if (Build.VERSION.SDK_INT >= 28) {
                    ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
                } else {
                    Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.LOCATION_MODE, 0) !=
                        Settings.Secure.LOCATION_MODE_OFF
                }
        }.getOrDefault(false)

        /** Transport only. Do not fetch any Wi-Fi identity before explicit opt-in. */
        @Suppress("DEPRECATION")
        fun isWifi(ctx: Context, ep: Endpoint): Boolean = runCatching {
            if (!Port53.eligible(ep)) return false
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
            val network = cm.allNetworks.singleOrNull { it.networkHandle == ep.handle } ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            Networks.lanTransport(caps) && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(false)

        @Suppress("DEPRECATION")
        private fun uniqueWifi(cm: ConnectivityManager, ep: Endpoint): Boolean {
            // WifiManager may return a different primary connection in multi-STA mode.
            var matches = 0
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: return false
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
                if (network.networkHandle != ep.handle || !Networks.lanTransport(caps) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) ||
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_WIFI_P2P) ||
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) return false
                if (!Networks.matches(ep, network, cm.getLinkProperties(network) ?: return false)) return false
                matches++
            }
            return matches == 1
        }

        /** Android 8–11 do not expose WifiInfo.currentSecurityType. Only use
         * an existing, unambiguous result for the associated AP, never start a scan.
         */
        // The API 31 compile-time integers below are used only as local labels
        // on API 26–30. They are never passed to an older framework API.
        @SuppressLint("InlinedApi")
        internal fun scanSecurity(flags: String?): Int? {
            if (flags == null || "[ESS]" !in flags || listOf("WEP", "OWE", "IBSS", "OPEN", "UNKNOWN")
                    .any { it in flags }) return null
            return secureScan.findAll(flags).map {
                when (it.groupValues[1]) {
                    "EAP" -> WifiInfo.SECURITY_TYPE_EAP
                    "SAE" -> WifiInfo.SECURITY_TYPE_SAE
                    else -> WifiInfo.SECURITY_TYPE_PSK
                }
            }.distinct().singleOrNull()
        }

        internal fun pin(
            ep: Endpoint, networkId: Int, ssid: String?, bssid: String?, security: Int?, ip: Int
        ): WifiTrust? {
            if (!Port53.eligible(ep) || networkId < 0 || ssid == null || bssid == null || security == null) return null
            if (security != WifiInfo.SECURITY_TYPE_PSK && security != WifiInfo.SECURITY_TYPE_SAE &&
                security != WifiInfo.SECURITY_TYPE_EAP && security != WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE &&
                security != WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT) return null
            // Reject unknown, redacted, unquoted hex, empty and lossy SSIDs.
            if (ssid.length !in 3..34 || ssid.first() != '"' || ssid.last() != '"') return null
            val name = ssid.substring(1, ssid.lastIndex)
            if (name.isBlank() || name.equals(WifiManager.UNKNOWN_SSID, ignoreCase = true) ||
                name.toByteArray().size > 32 || name.any { it.isISOControl() || it == '\uFFFD' }) return null
            val ap = bssid.lowercase()
            if (!mac.matches(ap) || ap == "02:00:00:00:00:00" || ap == "00:00:00:00:00:00" ||
                (ap.take(2).toInt(16) and 1) != 0) return null
            val address = (0..3).joinToString(".") { ((ip ushr (8 * it)) and 255).toString() }
            if (address != ep.address) return null
            return WifiTrust(networkId, name, ap, security, ep.copy(handle = 0L))
        }

        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        fun read(ctx: Context, ep: Endpoint): WifiTrust? = runCatching {
            if (!permitted(ctx) || !Port53.eligible(ep) || ep !in Networks.list(ctx)) return null
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
            if (!uniqueWifi(cm, ep)) return null
            val manager = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return null
            // Synchronous NetworkCapabilities.transportInfo can redact location-sensitive
            // fields. Use the permission-checked primary WifiInfo, verified against the link.
            val info = manager.connectionInfo ?: return null
            if (info.supplicantState != SupplicantState.COMPLETED) return null
            if (Build.VERSION.SDK_INT >= 29 && info.passpointFqdn != null) return null
            if (Build.VERSION.SDK_INT < 29 && manager.configuredNetworks.orEmpty().singleOrNull {
                    it.networkId == info.networkId && it.SSID == info.ssid
                } == null) return null
            val security = if (Build.VERSION.SDK_INT >= 31) {
                info.currentSecurityType
            } else {
                val scan = manager.scanResults.orEmpty().singleOrNull { it.BSSID.equals(info.bssid, ignoreCase = true) }
                    ?: return null
                if (scan.isPasspointNetwork || "\"${scan.SSID}\"" != info.ssid) return null
                scanSecurity(scan.capabilities)
            }
            val pin = pin(ep, info.networkId, info.ssid, info.bssid, security, info.ipAddress) ?: return null
            val after = manager.connectionInfo ?: return null
            if (after.supplicantState != SupplicantState.COMPLETED ||
                after.networkId != info.networkId || after.ssid != info.ssid || after.bssid != info.bssid ||
                (Build.VERSION.SDK_INT >= 31 && after.currentSecurityType != security) ||
                after.ipAddress != info.ipAddress || !permitted(ctx) || !uniqueWifi(cm, ep)) return null
            pin
        }.getOrNull()
    }
}
