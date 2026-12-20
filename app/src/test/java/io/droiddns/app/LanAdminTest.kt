package io.droiddns.app

import org.junit.Assert.assertEquals
import org.junit.Test

class LanAdminTest {
    private fun host(address: String) = LanAdminCheck.authority(Endpoint(address, "", "test", 0))

    @Test fun hostMatchesBrowser() {
        assertEquals("10.2.3.4:8443", host("10.2.3.4"))
        assertEquals("[fd00::7]:8443", host("fd00:0:0:0:0:0:0:7"))
        assertEquals("[fd00::a:0:0:1:0]:8443", host("fd00:0:0:a:0:0:1:0"))
        assertEquals("[fc12:11:12:13::]:8443", host("fc12:11:12:13:0:0:0:0"))
        assertEquals("[fd00:0:4:5:6:7:8:9]:8443", host("fd00:0:4:5:6:7:8:9"))
    }
}
