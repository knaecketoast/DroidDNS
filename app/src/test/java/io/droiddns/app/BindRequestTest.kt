package io.droiddns.app

import org.junit.Assert.*
import org.junit.Test

class BindRequestTest {
    @Test fun exitBeforePrivilegeRequestDoesNotBlameRoot() {
        assertEquals("ENGINE_PRE_BIND", bindFailureReason("EXIT_1", null, false))
        assertEquals("ENGINE_EADDRINUSE", bindFailureReason("EXIT_1 EADDRINUSE", null, false))
        assertEquals("ENGINE_CONFIG", bindFailureReason("EXIT_1 CONFIG", null, false))
        assertEquals("NETWORK_CHANGED", bindFailureReason("EXIT_1 EADDRNOTAVAIL", null, false))
        assertEquals("ENGINE_ABI", bindFailureReason("EXIT_1 LINKER", null, false))
    }

    @Test fun keepsTheSpecificHelperOutcomeWhenTheEngineExitsEarly() {
        assertEquals("BIND_BUSY", bindFailureReason("EXIT_1", 72, true))
        assertEquals("ROOT_DENIED", bindFailureReason("PROCESS_ALIVE", 1, true))
        assertEquals("ROOT_DENIED", bindFailureReason("PROCESS_ALIVE", 13, true))
        assertEquals("BIND_RESTRICTED", bindFailureReason("EXIT_1 EACCES", 73, true))
        assertEquals("BIND_FAILED", bindFailureReason("EXIT_1", 75, true))
        assertEquals("BIND_FAILED", bindFailureReason("PROCESS_ALIVE", null, true))
    }

    @Test fun distinguishPolicyPortAddressAndRootFailures() {
        assertNull(BindRequest.failure(0))
        for ((exit,status) in mapOf(1 to HelperStatus.ROOT_DENIED, 13 to HelperStatus.ROOT_DENIED,
            255 to HelperStatus.ROOT_DENIED,
            70 to HelperStatus.PERMISSIVE, 71 to HelperStatus.SELINUX_UNKNOWN,
            72 to HelperStatus.BUSY, 73 to HelperStatus.RESTRICTED,
            75 to HelperStatus.FAILED, 127 to HelperStatus.FAILED, 137 to HelperStatus.FAILED)) {
            val reason = checkNotNull(BindRequest.failure(exit))
            assertEquals(status, Snapshot(phase=Phase.FAILED,reason=reason).helperStatus)
        }
        assertEquals("NETWORK_CHANGED", BindRequest.failure(74))
    }

    @Test fun abortWhenEngineExitsDuringAuthorization() {
        for (stage in BindStage.entries) {
            for (alive in listOf(false, true)) {
                val failure = runCatching { BindRequest.checkPeer(stage, alive) }.exceptionOrNull()
                if (alive && stage in setOf(BindStage.WAIT,BindStage.OK)) assertNull(failure)
                else assertEquals(if (stage == BindStage.TIMEOUT) "BIND_TIMEOUT" else "BIND_FAILED",failure?.message)
            }
        }
    }

    private val dir = "/data/app/~~random_-42==/io.droiddns.app-G_s-7==/lib/arm64"
    private val ep = Endpoint("192.168.9.33", "192.168.9.0/24", "wlan0", 44)
    @Test fun onlyInstalledHelperWithExactTarget() {
        assertEquals("exec '$dir/libdgbind.so' '10001' '192.168.9.33/24' 'wlan0'",
            BindRequest.command(dir,10001,ep))
        for (arch in listOf("arm64","arm","x86_64")) {
            assertNotNull(BindRequest.command("/data/app/io.droiddns.app-1/lib/$arch",19999,ep))
        }
    }
    @Test fun rejectsSubstitutionOrExtraArguments() {
        for (prefix in listOf("/data/local/tmp","/data/user/0/io.droiddns.app","/data/app/..",
            "/data/app/other","/data/app/~~broken'","/data/app/~~wrong;","/data/app/~~x\n")) {
            assertNull(BindRequest.command(prefix + "/io.droiddns.app-1/lib/arm",10020,ep))
        }
        for (s in listOf("x'","x\n","x;id","x id","x|id","x`id`","x$(id)","x\\","*","/lo")) {
            assertNull(BindRequest.command(dir,10011,ep.copy(iface = s)))
            assertNull(BindRequest.command(dir,10011,ep.copy(subnet = ep.subnet+s)))
            assertNull(BindRequest.command(dir,10011,ep.copy(address = ep.address+s)))
            assertNull(BindRequest.command(dir+s,10011,ep))
        }
        for (uid in listOf(0,2000,9999,20000,110011)) assertNull(BindRequest.command(dir,uid,ep))
        assertNull(BindRequest.command(dir,10001,Endpoint.local))
    }
    @Test fun errorsActionableOnlyAfterFailure() {
        val missing = Snapshot(phase=Phase.FAILED,reason="ROOT_MISSING")
        assertEquals(HelperStatus.ROOT_MISSING,missing.helperStatus)
        assertEquals(HelperStatus.ROOT_DENIED,missing.copy(reason="ROOT_DENIED").helperStatus)
        assertEquals(HelperStatus.INTEGRITY,missing.copy(reason="BIND_INTEGRITY").helperStatus)
        assertNull(missing.copy(phase=Phase.STOPPING).helperStatus)
    }
}
