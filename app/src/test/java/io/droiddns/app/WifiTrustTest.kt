package io.droiddns.app

import android.net.wifi.WifiInfo
import org.junit.Assert.*
import org.junit.Test

class WifiTrustTest {
    // Synthetic RFC 1918 test subnet and locally administered test BSSIDs.
    private val ep = Endpoint("10.23.42.7", "10.23.42.0/24", "radio2", 53L)
    private val ap = "02:1a:2b:3c:4d:5e"
    private val name = "\"Test AP\""

    private fun pin(
        endpoint: Endpoint = ep, id: Int = 0, ssid: String? = name, bssid: String? = ap,
        security: Int? = WifiInfo.SECURITY_TYPE_PSK, ip: Int = 0x072a170a
    ) = WifiTrust.pin(endpoint, id, ssid, bssid, security, ip)

    @Test fun changingOnlyTheConnectionHandleMayResume() {
        val first = requireNotNull(pin())
        val later = requireNotNull(pin(ep.copy(handle = 88L), bssid = ap.uppercase()))
        assertEquals(first, later)
        assertEquals(first.hashCode(), later.hashCode())
        assertEquals("WifiTrust(redacted)", first.toString())
        assertFalse(java.io.Serializable::class.java.isInstance(first))
        assertFalse(android.os.Parcelable::class.java.isInstance(first))
    }

    @Test fun sameNetworkNameAloneNeverSuffices() {
        val first = requireNotNull(pin())
        for (replacement in listOf(
            pin(id = 1), pin(ssid = name.lowercase()), pin(bssid = "02:1a:2b:3c:4d:5f"),
            pin(security = WifiInfo.SECURITY_TYPE_SAE), pin(ep.copy(iface = "radio3")),
            pin(ep.copy(subnet = "10.23.42.0/25")),
            pin(ep.copy(address = "10.23.42.8"), ip = 0x082a170a)
        )) {
            assertNotNull(replacement)
            assertNotEquals(first, replacement)
            assertEquals(WifiReview.CHANGED, WifiReview.assess(true, first, replacement))
        }
    }

    @Test fun rejectsRedactionsMissingIdentifiersAndInvalidMacAddresses() {
        assertNull(pin(id = -1))
        for (ssid in listOf(null, "", "\"\"", "\"  \"", "<unknown ssid>", "\"<unknown ssid>\"",
            "0x54657374", "\"a\nb\"", "\"a\uFFFDb\"", "\"" + "ü".repeat(17) + "\"")) {
            assertNull(pin(ssid = ssid))
        }
        for (bssid in listOf(null, "", "00:00:00:00:00:00", "02:00:00:00:00:00", "ff:ff:ff:ff:ff:ff",
            "01:00:00:00:01:02", "ab.cd.ef.00.01.02", "00:11:22:33:44:xx", "12:34:56:78:90")) {
            assertNull(pin(bssid = bssid))
        }
    }

    @Test fun rejectsUnknownOpenOpportunisticAndUnverifiedConnections() {
        for (type in listOf(null, WifiInfo.SECURITY_TYPE_UNKNOWN, WifiInfo.SECURITY_TYPE_OPEN,
            WifiInfo.SECURITY_TYPE_WEP, WifiInfo.SECURITY_TYPE_OWE, WifiInfo.SECURITY_TYPE_PASSPOINT_R3, 12345)) {
            assertNull(pin(security = type))
        }
        assertNull(pin(endpoint = Endpoint.local))
        assertNull(pin(endpoint = ep.copy(handle = 0L)))
        assertNull(pin(ip = 0))
        assertNull(pin(ip = 0x082a170a))
    }

    @Test fun olderAndroidRequiresClearSecurityInformationForTheAssociatedAccessPoint() {
        assertEquals(WifiInfo.SECURITY_TYPE_PSK, WifiTrust.scanSecurity("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]"))
        assertEquals(WifiInfo.SECURITY_TYPE_SAE, WifiTrust.scanSecurity("[RSN-SAE-GCMP-256][ESS]"))
        assertEquals(WifiInfo.SECURITY_TYPE_PSK, WifiTrust.scanSecurity("[RSN-PSK+SAE-CCMP][ESS]"))
        for (flags in listOf(null, "", "[ESS]", "[WEP][ESS]", "[RSN-OWE-CCMP][ESS]",
            "[WPA-PSK-TKIP][ESS]", "[WPA2-PSK-CCMP]", "[RSN-PSK-CCMP][IBSS][ESS]",
            "[RSN-PSK-CCMP][RSN-EAP-CCMP][ESS]")) {
            assertNull(WifiTrust.scanSecurity(flags))
        }
    }

    @Test fun locationAndFreshIdentityAreRequiredForTheOptIn() {
        val first = requireNotNull(pin())
        assertEquals(WifiReview.PERMISSION, WifiReview.assess(false, first, first))
        assertEquals(WifiReview.UNVERIFIED, WifiReview.assess(true, first, null))
        assertEquals(WifiReview.READY, WifiReview.assess(true, null, first))
        assertEquals(WifiReview.READY, WifiReview.assess(true, first, first))
    }

    @Test fun pauseKeepsStopAvailableWithoutPresentingStaleResultsOrAdministration() {
        val paused = Snapshot(phase = Phase.PAUSED, endpoint = ep, port = 53, autoResume = true,
            api = true, udp = true, tcp = true, lanAdmin = true, reason = "WIFI_WAIT")
        assertTrue(paused.active)
        assertFalse(paused.liveSession)
        assertNull(paused.helperStatus)
        assertTrue(paused.copy(phase = Phase.HEALTHY).liveSession)
        assertFalse(paused.copy(phase = Phase.STOPPING).liveSession)
        assertFalse(paused.copy(phase = Phase.OFF).active)
    }
}
