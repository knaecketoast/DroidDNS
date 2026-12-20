package io.droiddns.app

import android.net.wifi.WifiInfo
import org.junit.Assert.*
import org.junit.Test

class AutostartCardTest {
    private val ep = Endpoint("10.23.42.7", "10.23.42.0/24", "radio2", 53L)
    private val server = Snapshot(phase = Phase.HEALTHY, endpoint = ep, port = 53,
        udp = true, tcp = true, started = 100L)

    private fun pin(ap: String = "02:1a:2b:3c:4d:5e") = requireNotNull(WifiTrust.pin(
        ep, 1, "\"Test AP\"", ap, WifiInfo.SECURITY_TYPE_PSK, 0x072a170a
    ))

    @Test fun onlyAnActiveVerifiedDnsServerCanBeApproved() {
        for (phase in Phase.entries) {
            assertEquals(phase == Phase.HEALTHY || phase == Phase.DEGRADED,
                server.copy(phase = phase).canApproveBoot)
        }
        assertTrue(server.copy(autoResume = true).canApproveBoot)
        assertTrue(server.copy(phase = Phase.DEGRADED, upstream = false).canApproveBoot)
        for (invalid in listOf(
            server.copy(endpoint = Endpoint.local), server.copy(port = 8053), server.copy(started = 0),
            server.copy(udp = null), server.copy(tcp = null), server.copy(udp = false), server.copy(tcp = false)
        )) assertFalse(invalid.canApproveBoot)
    }

    @Test fun confirmationRequiresTheSameServerConnectionAndAccessPoint() {
        val review = AutostartReview(server, pin())
        assertTrue(review.matches(server.copy(queries = 17), pin(), false))
        assertFalse(review.matches(server, null, false))
        assertFalse(review.matches(server, pin("02:1a:2b:3c:4d:5f"), false))
        for (changed in listOf(
            server.copy(endpoint = ep.copy(handle = 88)), server.copy(endpoint = ep.copy(iface = "radio3")),
            server.copy(phase = Phase.PAUSED), server.copy(phase = Phase.STOPPING), server.copy(started = 101L),
            server.copy(udp = false), server.copy(tcp = false), Snapshot()
        )) assertFalse(review.matches(changed, pin(), false))
    }

    @Test fun httpsRequiresTheSameVerifiedPeerAtReviewAndAtSave() {
        val verified = server.copy(lanAdmin = true, lanFingerprint = "certificate-a")
        val review = AutostartReview(verified, pin())
        assertTrue(review.offersHttps)
        assertTrue(review.matches(verified, pin(), true))
        assertFalse(review.matches(verified.copy(lanFingerprint = "certificate-b"), pin(), true))
        for (missing in listOf(server, verified.copy(lanAdmin = false), verified.copy(lanFingerprint = null),
            verified.copy(lanFingerprint = ""))) {
            val dns = AutostartReview(missing, pin())
            assertFalse(dns.offersHttps)
            assertFalse(dns.matches(verified, pin(), true))
            assertFalse(review.matches(missing, pin(), true))
            assertTrue(review.matches(missing, pin(), false))
        }
    }

    @Test fun bootWaitNeverLooksLikeAWorkingServer() {
        val pending = Snapshot(phase = Phase.STARTING, port = 53, reason = "BOOT_WAIT")
        assertTrue(pending.waitingForBoot)
        assertFalse(pending.canApproveBoot)
        assertFalse(pending.copy(reason = "BIND_WAIT").waitingForBoot)
        assertFalse(pending.copy(phase = Phase.FAILED).waitingForBoot)
        assertEquals(R.string.boot_wait, sessionMessage("BOOT_WAIT"))
        for (reason in listOf("BOOT_TIMEOUT", "BOOT_CHECK", "BOOT_OTHER"))
            assertEquals(R.string.boot_failed, sessionMessage(reason))
    }
}
