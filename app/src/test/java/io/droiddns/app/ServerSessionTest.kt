package io.droiddns.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSessionTest {
    private val endpoint = Endpoint("192.168.10.8", "192.168.10.0/24", "wlan0", 11L)
    private val session = ServerSession(3, endpoint, ServerTransport.WIFI)
    private val starting = Snapshot(Phase.STARTING, endpoint, 8053)

    @Test fun startAndRestartRequireTheEntireSelection() {
        assertTrue(session.matches(listOf(Endpoint.local, endpoint), ServerTransport.WIFI))
        for (replacement in listOf(
            endpoint.copy(address = "192.168.10.9"),
            endpoint.copy(subnet = "192.168.10.0/25"),
            endpoint.copy(iface = "wlan1"),
            endpoint.copy(handle = 12L)
        )) {
            assertFalse(session.matches(listOf(replacement), ServerTransport.WIFI))
        }
        assertFalse(session.matches(listOf(endpoint), ServerTransport.ETHERNET))
        assertFalse(session.matches(listOf(endpoint), null))
        assertFalse(session.matches(listOf(Endpoint.local), ServerTransport.WIFI))
    }

    @Test fun callbacksBelongToOneActiveSession() {
        assertTrue(session.accepts(3, starting, 11L))
        assertTrue(session.accepts(3, starting.copy(phase = Phase.RESTARTING), 11L))
        assertFalse(session.accepts(3, starting, 12L))
        assertFalse(session.accepts(4, starting, 11L))
        assertFalse(session.accepts(3, starting.copy(endpoint = endpoint.copy(iface = "eth0")), 11L))
        for (phase in listOf(Phase.OFF, Phase.FAILED, Phase.STOPPING)) {
            assertFalse(session.accepts(3, starting.copy(phase = phase), 11L))
        }
    }

    @Test fun loopbackDoesNotDependOnLanEvents() {
        val local = ServerSession(3, Endpoint.local, ServerTransport.LOCAL)
        assertTrue(local.matches(listOf(Endpoint.local), ServerTransport.LOCAL))
        assertFalse(local.accepts(3, starting.copy(endpoint = Endpoint.local), 0L))
    }
}
