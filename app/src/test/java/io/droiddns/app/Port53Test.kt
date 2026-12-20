package io.droiddns.app

import org.junit.Assert.*
import org.junit.Test

class Port53Test {
    private val ep = Endpoint("192.168.9.33", "192.168.9.0/24", "wlp2s0", 44)
    @Test fun supportsPrivateNetworksAndPartialOctets() {
        assertTrue(Port53.eligible(ep))
        assertTrue(Port53.eligible(Endpoint("10.8.11.9", "10.8.8.0/21", "usb0", 12)))
        assertTrue(Port53.eligible(Endpoint("172.31.0.2", "172.31.0.0/30", "eth0.9", 1)))
        assertTrue(Port53.eligible(Endpoint("172.16.0.1", "172.16.0.0/16", "wlan1", 5)))
    }
    @Test fun requiresHostAndExactNetwork() {
        for (ip in listOf("0.0.0.0", "127.0.0.1", "192.168.9.0", "192.168.9.255",
            "192.168.9.256", "192.168.9.01", "192.168.9.+5", "192.168.9.1/24", "name", "fd00::1")) {
            assertFalse(ip, Port53.eligible(ep.copy(address=ip)))
        }
        for (network in listOf("192.168.8.0/24","192.168.9.1/24","192.168.9.0/024",
            "192.168.0.0/15","192.168.9.32/31","192.168.9.33/32","192.168.9.0/24/24")) {
            assertFalse(network, Port53.eligible(ep.copy(subnet=network)))
        }
        for (base in listOf("172.15.0.","172.32.0.","100.64.0.","169.254.0.","224.0.0.","8.8.8.")) {
            assertFalse(base, Port53.eligible(Endpoint(base+"1",base+"0/24","wlan0",1)))
        }
    }
    @Test fun requiresRealInterfaceAndHandle() {
        assertFalse(Port53.eligible(ep.copy(handle=0)))
        for (name in listOf("", "lo", "a".repeat(16), "eth0\n", "eth0 1", "eth0/1")) {
            assertFalse(name, Port53.eligible(ep.copy(iface=name)))
        }
    }
    @Test fun successRequiresWaitAndNeverOverridesFailure() {
        val ok = "DROIDDNS_BIND_OK"
        assertEquals(BindStage.PENDING, BindStage.PENDING.next(ok))
        val waiting = BindStage.PENDING.next("DROIDDNS_BIND_WAIT")
        assertEquals(BindStage.WAIT, waiting.next("log: $ok"))
        assertEquals(BindStage.OK, waiting.next(ok))
        assertEquals(BindStage.FAILED, waiting.next("DROIDDNS_BIND_FAILED").next(ok))
        assertEquals(BindStage.TIMEOUT, waiting.next("DROIDDNS_BIND_TIMEOUT").next(ok))
    }
}
