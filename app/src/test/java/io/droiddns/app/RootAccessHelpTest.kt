package io.droiddns.app

import org.junit.Assert.*
import org.junit.Test

class RootAccessHelpTest {
    @Test fun onlyRequestTheSuperuserTabOnTheVerifiedMagiskBuild() {
        assertEquals("superuser", MagiskLauncher.sectionFor(31100))
        for (code in listOf(0, 31000, 31101, 32000)) assertNull(MagiskLauncher.sectionFor(code))
    }

    @Test fun offersHelpForAccessProblemsOnly() {
        assertFalse(null.needsRootHelp)
        for (status in HelperStatus.entries) {
            assertEquals(status in setOf(HelperStatus.ROOT_DENIED, HelperStatus.TIMEOUT,
                HelperStatus.ROOT_MISSING), status.needsRootHelp)
        }
    }

    @Test fun shortcutOnlyForTheExpectedPackageAndSingleCurrentSigner() {
        val pkg = "com.topjohnwu.magisk"
        val cert = "b4cb83b4dad99f997dbe872f013aa16c14eec41d167021f371f7e1330f273ee6"
        assertTrue(MagiskLauncher.trusted(pkg, listOf(cert)))
        assertFalse(MagiskLauncher.trusted(pkg + ".other", listOf(cert)))
        assertFalse(MagiskLauncher.trusted(pkg, emptyList()))
        assertFalse(MagiskLauncher.trusted(pkg, listOf("0".repeat(64))))
        assertFalse(MagiskLauncher.trusted(pkg, listOf(cert, "0".repeat(64))))
    }
}
