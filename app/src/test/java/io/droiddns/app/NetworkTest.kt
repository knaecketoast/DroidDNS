package io.droiddns.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.Inet6Address
import java.net.InetAddress

class NetworkTest {
    private val localOnly = listOf(Endpoint.local)

    private fun record(address: String, prefix: Int) =
        NetworkAddress(InetAddress.getByName(address), prefix, "br-home.17", 41L, lan = true)

    private fun selected(row: NetworkAddress): Endpoint {
        val endpoints = Networks.endpoints(listOf(row))
        assertEquals(Endpoint.local, endpoints.first())
        return endpoints.drop(1).single()
    }

    @Test fun requiresWifiOrEthernetWithoutCellularOrVpn() {
        val flags = listOf(false, true)
        for (wifi in flags) for (ethernet in flags) {
            assertEquals(wifi xor ethernet, Networks.lanTransport(wifi, ethernet, false, false, true))
            for (cellular in flags) for (vpn in flags) {
                assertFalse(Networks.lanTransport(wifi, ethernet, cellular, vpn, notVpn = false))
                if (cellular || vpn) {
                    assertFalse(Networks.lanTransport(wifi, ethernet, cellular, vpn, notVpn = true))
                }
            }
        }
    }

    @Test fun acceptsAllThreePrivateIpv4Ranges() {
        val privateIps = listOf("10.0.0.1", "10.255.255.254", "192.168.0.1", "192.168.255.254") +
            (16..31).map { "172.$it.23.9" }
        for (ip in privateIps) {
            assertEquals(ip, selected(record(ip, 24)).address)
        }
    }

    @Test fun rejectsPublicSharedLoopbackLinkLocalAndOtherNonPrivateIpv4() {
        for (ip in listOf(
            "0.0.0.0", "9.255.255.254", "11.0.0.1", "100.64.0.1", "127.0.0.1", "127.2.3.4",
            "169.254.1.1", "172.15.255.254", "172.32.0.1", "192.0.2.1", "192.167.255.254",
            "192.169.0.1", "224.0.0.1", "255.255.255.255"
        )) {
            assertEquals(ip, localOnly, Networks.endpoints(listOf(record(ip, 24))))
        }
    }

    @Test fun onlyFcAndFdArePrivateIpv6() {
        for (ip in listOf("fc00::1", "fcff::2", "fd00::3", "fdff:ffff::4")) {
            val row = record(ip, 64)
            assertEquals(row.ip, InetAddress.getByName(selected(row).address))
        }
        for (ip in listOf("::", "::1", "2001:db8::1", "fbff::1", "fe00::1", "fe80::1", "fec0::1", "ff02::1")) {
            assertEquals(ip, localOnly, Networks.endpoints(listOf(record(ip, 64))))
        }
        val mapped = Inet6Address.getByAddress(null, ByteArray(10) + byteArrayOf(-1, -1, 10, 0, 0, 1), -1)
        assertEquals(localOnly, Networks.endpoints(listOf(record("fd00::1", 120).copy(ip = mapped))))
    }

    // Independent bit arithmetic checks every non-octet prefix without relying on IPv6 formatting.
    private fun checkPrefixes(ip: String, accepted: IntRange) {
        val row = record(ip, accepted.first)
        val original = BigInteger(1, row.ip.address)
        val width = row.ip.address.size * 8
        for (prefix in (-1..width + 1) + listOf(Int.MIN_VALUE, Int.MAX_VALUE)) {
            val candidate = row.copy(prefix = prefix)
            val label = "$ip/$prefix"
            if (prefix !in accepted) {
                assertEquals(label, localOnly, Networks.endpoints(listOf(candidate)))
                continue
            }
            val endpoint = selected(candidate)
            assertEquals(label, row.ip, InetAddress.getByName(endpoint.address))
            assertEquals(label, prefix.toString(), endpoint.subnet.substringAfter('/'))
            val base = InetAddress.getByName(endpoint.subnet.substringBefore('/'))
            val bits = width - prefix
            assertEquals(label, original.shiftRight(bits).shiftLeft(bits), BigInteger(1, base.address))
            assertEquals(label, original, BigInteger(1, row.ip.address))
        }
    }

    @Test fun preservesEveryIpv4PrefixIncludingHostRoutes() {
        checkPrefixes("10.177.213.235", 16..32)
    }

    @Test fun preservesEveryUlaPrefixIncludingHostRoutes() {
        checkPrefixes("fd42:18ce:f17:93ae:af51:dbb7:e9a5:63df", 64..128)
    }

    @Test fun preservesVendorInterfaceNamesAndRemovesExactDuplicates() {
        assertEquals(localOnly, Networks.endpoints(emptyList()))
        val wifi = record("192.168.18.11", 23)
        val cable = record("10.21.39.15", 27).copy(iface = "usb_eth-5", handle = 777L)
        assertEquals(
            listOf(
                Endpoint.local,
                Endpoint("192.168.18.11", "192.168.18.0/23", "br-home.17", 41L),
                Endpoint("10.21.39.15", "10.21.39.0/27", "usb_eth-5", 777L)
            ),
            Networks.endpoints(listOf(wifi, cable, wifi.copy(), cable.copy()))
        )
    }

    @Test fun rejectsMissingNetworkIdentityAndIneligibleLinks() {
        val row = record("192.168.50.4", 24)
        for (invalid in listOf(
            row.copy(iface = null), row.copy(iface = ""), row.copy(iface = " "),
            row.copy(handle = 0L), row.copy(lan = false)
        )) {
            assertEquals(localOnly, Networks.endpoints(listOf(invalid)))
        }
    }

    @Test fun discardsOnlyAmbiguousIpRegardlessOfObservationOrder() {
        val row = record("172.21.37.5", 24)
        val other = record("172.21.37.6", 24)
        val expected = listOf(Endpoint.local, selected(other))
        for (conflict in listOf(
            row.copy(iface = "other0"), row.copy(handle = 99L), row.copy(prefix = 25),
            row.copy(prefix = 15), row.copy(handle = 72L, iface = "virtual7", lan = false)
        )) {
            assertEquals(expected, Networks.endpoints(listOf(row, other, conflict)))
            assertEquals(expected, Networks.endpoints(listOf(conflict, other, row)))
        }
    }

    @Test fun scopedIpv6CannotHideTheSameAddressOnAnotherLink() {
        val row = record("fda4:31::12", 67)
        fun scoped(id: Int) = Inet6Address.getByAddress(null, row.ip.address, id)
        val one = row.copy(ip = scoped(2))
        val two = row.copy(ip = scoped(3), iface = "net9", handle = 92L)
        val endpoint = selected(one)
        assertFalse('%' in endpoint.address)
        assertFalse('%' in endpoint.subnet)
        assertTrue(endpoint.subnet.endsWith("/67"))
        assertEquals(localOnly, Networks.endpoints(listOf(one, two)))
    }
}
