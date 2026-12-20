package io.droiddns.app

import android.net.wifi.WifiInfo
import org.junit.Assert.*
import org.junit.Test

class BootNetworkCheckTest {
    private val ep = Endpoint("10.23.42.7", "10.23.42.0/24", "radio2", 53L)
    private fun sample(id: Int) = requireNotNull(WifiTrust.pin(ep, id, "\"Test AP\"",
        "02:1a:2b:3c:4d:5e", WifiInfo.SECURITY_TYPE_PSK, 0x072a170a))

    @Test fun requiresTwoConsecutiveApprovals() {
        val check = BootNetworkCheck()
        val pin = sample(1)
        assertFalse(check.observe(null, null, false))
        assertFalse(check.observe(ep, pin, true))
        assertFalse(check.observe(ep, pin, false))
        assertFalse(check.observe(ep, pin, true))
        assertFalse(check.observe(ep, null, true))
        assertFalse(check.observe(ep, pin, true))
        assertTrue(check.observe(ep, pin, true))
        assertFalse(check.observe(Endpoint.local, pin, true))
        assertFalse(check.observe(Endpoint.local, pin, true))
    }

    @Test fun addressHandleAndWifiIdentityMustBeStableDuringSampling() {
        val check = BootNetworkCheck()
        val replacement = ep.copy(handle = 88)
        assertFalse(check.observe(ep, sample(1), true))
        assertFalse(check.observe(replacement, sample(1), true))
        assertFalse(check.observe(replacement, sample(2), true))
        assertTrue(check.observe(replacement, sample(2), true))
        assertFalse(check.observe(ep, sample(2), true))
    }

    @Test fun delayedDiscoveryCanIlluminateAtMostOnceWhileDisconnected() {
        val radio = WifiDiscovery()
        assertFalse(radio.takeAttempt(11_999, true, false, false))
        assertFalse(radio.takeAttempt(12_000, false, false, false))
        assertFalse(radio.takeAttempt(14_000, true, true, false))
        assertFalse(radio.takeAttempt(16_000, true, false, true))
        assertTrue(radio.takeAttempt(18_000, true, false, false))
        assertFalse(radio.takeAttempt(30_000, true, false, false))
        radio.close()
        assertFalse(radio.takeAttempt(180_000, true, false, false))
    }

    @Test fun bootNeedsBothTransportsEvenAfterTheSocketsAreBound() {
        val starting = Snapshot(phase = Phase.CHECKING, endpoint = ep, port = 53)
        assertFalse(starting.bootDnsReady)
        val serving = starting.copy(phase = Phase.HEALTHY, udp = true, tcp = true)
        assertTrue(serving.bootDnsReady)
        assertTrue(serving.copy(phase = Phase.DEGRADED, upstream = false).bootDnsReady)
        assertFalse(serving.copy(phase = Phase.PAUSED).bootDnsReady)
        assertFalse(serving.copy(udp = false).bootDnsReady)
        assertFalse(serving.copy(tcp = null).bootDnsReady)
        assertFalse(serving.copy(port = 8053).bootDnsReady)
    }
}
