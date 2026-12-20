package io.droiddns.app

import org.junit.Assert.*
import org.junit.Test

class ResumePolicyTest {
    private val ep = Endpoint("192.168.3.8", "192.168.3.0/24", "wlan0", 87)
    private val link = ServerSession(5, ep, ServerTransport.WIFI)
    private val active = Snapshot(Phase.HEALTHY, ep, 53, udp=true, tcp=true, filter=true, api=true,
        lanFingerprint="old", lanAdmin=true, started=99, autoResume=true)

    @Test fun onlyHandleMayChangeOnReturn() {
        assertTrue(ep.copy(handle=99).sameRoute(ep))
        assertFalse(ep.copy(handle=0).sameRoute(ep))
        assertFalse(ep.copy(subnet="192.168.3.0/25").sameRoute(ep))
        assertFalse(ep.copy(address="192.168.3.7").sameRoute(ep))
        assertFalse(ep.copy(iface="wlan1").sameRoute(ep))
    }

    @Test fun onlyConfirmedOptInSessionsCanPause() {
        assertTrue(active.canPause(link))
        assertFalse(active.copy(autoResume=false).canPause(link))
        assertFalse(active.copy(port=8053).canPause(link))
        assertFalse(active.canPause(link.copy(transport=ServerTransport.ETHERNET)))
        assertFalse(active.canPause(link.copy(endpoint=ep.copy(handle=88))))
        for (phase in listOf(Phase.STOPPING,Phase.OFF,Phase.FAILED,Phase.STARTING,Phase.PAUSED))
            assertFalse(active.copy(phase=phase).canPause(link))
    }

    @Test fun pauseKeepsStopAvailableWithoutStaleHealthOrHttps() {
        val paused = active.paused()
        assertTrue(paused.active && paused.autoResume && paused.lanAdmin)
        assertEquals(Phase.PAUSED,paused.phase)
        assertNull(paused.udp)
        assertNull(paused.tcp)
        assertNull(paused.api)
        assertNull(paused.lanFingerprint)
        assertEquals(99L,paused.started)
        assertEquals("WIFI_WAIT",paused.reason)
    }
}
