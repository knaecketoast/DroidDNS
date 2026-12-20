package io.droiddns.app

import org.junit.Assert.*
import org.junit.Test

class CompatibilityTest {
    private val local = Endpoint.local
    private val lan = Endpoint("192.0.2.7", "192.0.2.0/24", "wlan0", 8)
    private val ok = Binding(BindResult.OK, BindResult.OK)
    private val denied = Binding(BindResult.EACCES, BindResult.EPERM)
    private val busyTcp = Binding(BindResult.EADDRINUSE, BindResult.OK)
    private val privateLan = Endpoint("192.168.22.9", "192.168.22.0/24", "eth-usb.7", 25L)
    private val login = AccountStatus(username = "local-user")

    private fun assess(
        ep: Endpoint = lan,
        endpoints: List<Endpoint> = listOf(local, lan),
        active: Int? = null,
        permission: Boolean = true,
        abis: List<String> = listOf("arm64-v8a"),
        executable: Boolean = true,
        su: Boolean = false,
        probe: (Endpoint, Int) -> Binding = { _, _ -> ok }
    ) = Compatibility.assess(ep, endpoints, active, permission, abis, executable, su, probe)

    @Test fun detectsSystemExtSuEvenWhenAnotherLocationIsInaccessible() {
        assertTrue(Compatibility.hasVisibleSu {
            if (it == "/system/bin/su") throw SecurityException()
            it == "/system_ext/bin/su"
        })
        assertTrue(Compatibility.hasVisibleSu { it == "/system/system_ext/bin/su" })
        assertTrue(Compatibility.hasVisibleSu { it == "/system/xbin/su" })
    }

    @Test fun inaccessibleAndUntrustedPathsDoNotSignalRoot() {
        assertFalse(Compatibility.hasVisibleSu { throw SecurityException() })
        assertFalse(Compatibility.hasVisibleSu { it == "/sdcard/su" || it == "/data/local/tmp/su" })
        assertFalse(Compatibility.hasVisibleSu { false })
    }

    @Test fun privilegedPortDeniedStillAllowsDiagnosticWithOrWithoutVisibleSu() {
        for (su in listOf(false, true)) {
            val result = assess(su = su) { _, port -> if (port == 53) denied else ok }
            assertEquals(su, result.suVisible)
            assertEquals(EngineSupport.AVAILABLE, result.engine)
            assertEquals(LanAccess.SELECTED, result.lan)
            assertFalse(result.standard!!.ready)
            assertTrue(BindResult.EACCES in result.standard!!)
            assertTrue(BindResult.EPERM in result.standard!!)
            assertTrue(result.canStartDiagnostic)
        }
    }

    @Test fun occupiedPortIsDistinctFromMissingPermissions() {
        val result = assess { _, port -> if (port == 53) busyTcp else ok }
        val standard = requireNotNull(result.standard)
        assertTrue(BindResult.EADDRINUSE in standard)
        assertFalse(BindResult.EACCES in standard)
        assertEquals(BindResult.OK, standard.selected.udp)
        assertFalse(standard.ready)
        assertTrue(result.canStartDiagnostic)
    }

    @Test fun socketWrapperWithoutErrnoCauseCanOnlyReportKnownErrorNames() {
        assertEquals(BindResult.EACCES, BindResult.fromMessage("bind failed: EACCES (Permission denied)"))
        assertEquals(BindResult.EADDRINUSE, BindResult.fromMessage("bind failed: EADDRINUSE"))
        assertEquals(BindResult.EADDRNOTAVAIL, BindResult.fromMessage("EADDRNOTAVAIL"))
        assertEquals(BindResult.EPERM, BindResult.fromMessage("EPERM"))
        for (unknown in listOf(null, "OK", "Embedded_EPERM_SUFFIX", "Unexpected socket error")) {
            assertEquals(BindResult.FAILED, BindResult.fromMessage(unknown))
        }
    }

    @Test fun bothProtocolsAndBothAddressesRequiredEvenIfStandardPortIsFree() {
        for (address in listOf(local, lan)) {
            for (error in BindResult.entries.filter { it != BindResult.OK }) {
                for (partial in listOf(Binding(error, BindResult.OK), Binding(BindResult.OK, error))) {
                    val result = assess(su = true) { target, port ->
                        if (port == 8053 && target == address) partial else ok
                    }
                    assertTrue(result.standard!!.ready)
                    assertTrue(error in result.diagnostic!!)
                    assertFalse(result.canStartDiagnostic)
                }
            }
        }
    }

    @Test fun neverProbesTheRunningServicePortOnEitherAddress() {
        for (port in listOf(53, 8053)) {
            val probes = mutableListOf<Pair<Endpoint,Int>>()
            val result = assess(active = port) { target, candidate ->
                probes += target to candidate
                ok
            }
            val other = if (port == 53) 8053 else 53
            assertEquals(listOf(lan to other, local to other), probes)
            assertNull(if (port == 53) result.standard else result.diagnostic)
            assertFalse(result.canStartDiagnostic)
        }
    }

    @Test fun missingNetworkOrPermissionStillAllowsLocalDiagnostics() {
        val localOnly = assess(ep = local)
        assertEquals(LanAccess.LOCAL_ONLY, localOnly.lan)
        assertNull(localOnly.diagnostic!!.loopback)
        assertTrue(localOnly.canStartDiagnostic)
        val noLan = assess(ep = local, endpoints = listOf(local))
        assertEquals(LanAccess.NO_PRIVATE_ADDRESS, noLan.lan)
        assertTrue(noLan.canStartDiagnostic)
        val noPermission = assess(ep = local, endpoints = listOf(local), permission = false)
        assertEquals(LanAccess.NEEDS_PERMISSION, noPermission.lan)
        assertTrue(noPermission.canStartDiagnostic)
    }

    @Test fun revokedPermissionOrStaleLanSelectionSkipsAllProbes() {
        val never: (Endpoint, Int) -> Binding = { _, _ -> error("stale network") }
        for (result in listOf(
            assess(endpoints = listOf(local, lan.copy(handle = 9)), probe = never),
            assess(permission = false, probe = never)
        )) {
            assertEquals(LanAccess.LOST, result.lan)
            assertFalse(result.canStartDiagnostic)
        }
    }

    @Test fun unsupportedArchitectureAndMissingExecutableAreDifferent() {
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86_64")) {
            assertTrue(assess(abis = listOf("other", abi)).canStartDiagnostic)
        }
        for (abis in listOf(listOf("x86"), emptyList())) {
            val unsupported = assess(abis = abis, su = true)
            assertEquals(EngineSupport.UNSUPPORTED_ABI, unsupported.engine)
            assertFalse(unsupported.canStartDiagnostic)
        }
        val missing = assess(executable = false)
        assertEquals(EngineSupport.UNAVAILABLE, missing.engine)
        assertFalse(missing.canStartDiagnostic)
    }

    @Test fun serverAllowsOnlySuccessOrPermissionDenialOnBothLanSockets() {
        val allowed = setOf(BindResult.OK, BindResult.EACCES, BindResult.EPERM)
        for (tcp in BindResult.entries) for (udp in BindResult.entries) for (visible in listOf(false, true)) {
            val check = assess(ep = privateLan, endpoints = listOf(local, privateLan), su = visible) { target, port ->
                when {
                    port == 8053 -> ok
                    target == privateLan -> Binding(tcp, udp)
                    else -> busyTcp // Port 53 does not need loopback.
                }
            }
            assertEquals("$tcp / $udp", tcp in allowed && udp in allowed, check.canStartServer(privateLan, login))
            assertTrue(check.canStartDiagnostic)
        }
    }

    @Test fun serverRequiresCurrentSelectionAndOwnLoginEvenWhenDiagnosticsAreBusy() {
        val check = assess(ep = privateLan, endpoints = listOf(local, privateLan)) { _, port ->
            if (port == 8053) busyTcp else denied
        }
        assertFalse(check.canStartDiagnostic)
        assertTrue(check.canStartServer(privateLan, login))
        assertFalse(check.canStartServer(local, login))
        assertFalse(check.canStartServer(privateLan.copy(handle = 88L), login))
        for (incomplete in listOf(null, AccountStatus(), AccountStatus(setup = true),
            AccountStatus(username = "admin", legacy = true), AccountStatus(username = " "))) {
            assertFalse(check.canStartServer(privateLan, incomplete))
        }
    }

    @Test fun ineligibleServerAddressesKeepDiagnosticsAvailable() {
        for (ep in listOf(local, lan, Endpoint("fd12::2", "fd12::/64", "wifi1", 25L),
            privateLan.copy(address = "192.168.22.0"), privateLan.copy(address = "192.168.22.255"),
            privateLan.copy(subnet = "192.168.22.8/31"), privateLan.copy(iface = "wrong/name"))) {
            val check = assess(ep = ep, endpoints = listOf(local, ep))
            assertFalse(check.canStartServer(ep, login))
            assertTrue(check.canStartDiagnostic)
        }
    }

    @Test fun serverBlockedByActiveSessionMissingEngineOrLostNetwork() {
        val available = listOf(local, privateLan)
        for (check in listOf(
            assess(privateLan, available, active = 53),
            assess(privateLan, available, active = 8053),
            assess(privateLan, available, permission = false),
            assess(privateLan, listOf(local)),
            assess(privateLan, available, executable = false),
            assess(privateLan, available, abis = listOf("x86"))
        )) assertFalse(check.canStartServer(privateLan, login))
    }

    @Test fun helperStatusIsShownOnlyDuringTheMatchingPhase() {
        val waiting = Snapshot(phase = Phase.STARTING, port = 53, reason = "BIND_WAIT")
        assertEquals(HelperStatus.WAITING, waiting.helperStatus)
        assertNull(waiting.copy(port = 8053).helperStatus)
        for (phase in Phase.entries - Phase.STARTING) assertNull(waiting.copy(phase = phase).helperStatus)
        for ((reason, expected) in mapOf("BIND_TIMEOUT" to HelperStatus.TIMEOUT,
            "BIND_FAILED" to HelperStatus.FAILED, "BIND_UNAVAILABLE" to HelperStatus.UNAVAILABLE)) {
            assertEquals(expected, Snapshot(phase = Phase.FAILED, reason = reason).helperStatus)
            assertNull(waiting.copy(reason = reason).helperStatus)
        }
        assertNull(Snapshot(phase = Phase.FAILED, reason = "DNS_TIMEOUT").helperStatus)
    }
}
