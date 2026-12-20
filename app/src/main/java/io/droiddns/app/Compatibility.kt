package io.droiddns.app

import android.content.Context
import android.os.Build
import java.io.File

internal enum class EngineSupport { AVAILABLE, UNSUPPORTED_ABI, UNAVAILABLE }
internal enum class LanAccess { NEEDS_PERMISSION, NO_PRIVATE_ADDRESS, LOCAL_ONLY, SELECTED, LOST }
internal class AccountStatus(val setup: Boolean = false, val username: String? = null, val legacy: Boolean = false) {
    val configured get() = !setup && !legacy && !username.isNullOrBlank()
}

internal enum class HelperStatus {
    WAITING, TIMEOUT, FAILED, UNAVAILABLE, ROOT_MISSING, ROOT_DENIED, INTEGRITY,
    PERMISSIVE, SELINUX_UNKNOWN, BUSY, RESTRICTED
}

internal enum class WifiReview {
    CHECKING, PERMISSION, UNVERIFIED, CHANGED, READY;

    companion object {
        fun assess(permitted: Boolean, expected: WifiTrust?, actual: WifiTrust?) = when {
            !permitted -> PERMISSION
            actual == null -> UNVERIFIED
            expected != null && expected != actual -> CHANGED
            else -> READY
        }
    }
}

internal val Snapshot.liveSession: Boolean
    get() = phase == Phase.HEALTHY || phase == Phase.DEGRADED || phase == Phase.CHECKING

internal val Snapshot.helperStatus: HelperStatus?
    get() = when {
        phase == Phase.STARTING && port == 53 && reason == "BIND_WAIT" -> HelperStatus.WAITING
        // A failed service may already have released its endpoint and reset its port.
        phase != Phase.FAILED -> null
        reason == "BIND_TIMEOUT" -> HelperStatus.TIMEOUT
        reason == "BIND_FAILED" -> HelperStatus.FAILED
        reason == "BIND_UNAVAILABLE" -> HelperStatus.UNAVAILABLE
        reason == "ROOT_MISSING" -> HelperStatus.ROOT_MISSING
        reason == "ROOT_DENIED" -> HelperStatus.ROOT_DENIED
        reason == "BIND_INTEGRITY" -> HelperStatus.INTEGRITY
        reason == "BIND_PERMISSIVE" -> HelperStatus.PERMISSIVE
        reason == "BIND_SELINUX_UNKNOWN" -> HelperStatus.SELINUX_UNKNOWN
        reason == "BIND_BUSY" -> HelperStatus.BUSY
        reason == "BIND_RESTRICTED" -> HelperStatus.RESTRICTED
        else -> null
    }

internal enum class BindResult {
    OK, EACCES, EPERM, EADDRINUSE, EADDRNOTAVAIL, FAILED;

    val allowsHelper get() = this == OK || this == EACCES || this == EPERM

    companion object {
        // Some Android socket wrappers keep the errno name but drop its cause.
        // Only accept exact symbolic error names. Never display raw exceptions.
        private val errorName = Regex("""\b(EACCES|EPERM|EADDRINUSE|EADDRNOTAVAIL)\b""")
        fun fromMessage(message: String?): BindResult =
            errorName.find(message.orEmpty())?.let { valueOf(it.value) } ?: FAILED
    }
}

internal data class Binding(val tcp: BindResult, val udp: BindResult) {
    val ready get() = tcp == BindResult.OK && udp == BindResult.OK
    val allowsHelper get() = tcp.allowsHelper && udp.allowsHelper
    operator fun contains(result: BindResult) = tcp == result || udp == result
}

/** Diagnostics need loopback as well. The port helper binds only the selected LAN address. */
internal data class PortCheck(val selected: Binding, val loopback: Binding?) {
    val ready get() = selected.ready && loopback?.ready != false
    operator fun contains(result: BindResult) = result in selected || loopback?.contains(result) == true
}

internal data class Compatibility(
    val engine: EngineSupport,
    val lan: LanAccess,
    val suVisible: Boolean,
    val activePort: Int?,
    val standard: PortCheck?,
    val diagnostic: PortCheck?,
    val serverEndpoint: Endpoint? = null,
    val wifiOption: Boolean = false,
    val magiskAvailable: Boolean = false
) {
    // Neither the presence of su nor an unrestricted app port proves that a
    // privileged helper is installed, authorized or reachable from the LAN.
    val canStartDiagnostic get() = activePort == null && engine == EngineSupport.AVAILABLE &&
        lan != LanAccess.LOST && diagnostic?.ready == true

    val canPrepareServer get() = activePort == null && engine == EngineSupport.AVAILABLE &&
        lan == LanAccess.SELECTED && serverEndpoint != null && standard?.selected?.allowsHelper == true

    fun canStartServer(selected: Endpoint, account: AccountStatus?) =
        canPrepareServer && selected == serverEndpoint && account?.configured == true

    companion object {
        private val packagedAbis = setOf("arm64-v8a", "armeabi-v7a", "x86_64")
        // Check a few known system locations, never a caller-controlled search path.
        // Some systems place su in system_ext. Visibility varies by UID.
        internal val suPaths = listOf(
            "/system/bin/su", "/system/xbin/su", "/system_ext/bin/su",
            "/system/system_ext/bin/su", "/product/bin/su", "/vendor/bin/su",
            "/sbin/su", "/su/bin/su"
        )

        internal fun hasVisibleSu(isFile: (String) -> Boolean): Boolean =
            suPaths.any { path ->
                try { isFile(path) } catch (_: SecurityException) { false }
            }

        /** Blocking, local checks only. Never invoke su or start the engine. */
        fun read(context: Context, ep: Endpoint, endpoints: List<Endpoint>, activePort: Int?): Compatibility {
            val binary = context.applicationInfo.nativeLibraryDir?.let { File(it, "libadguardhome.so") }
            val check = assess(
                ep, endpoints, activePort, Networks.lanAllowed(context),
                Build.SUPPORTED_ABIS.toList(),
                executable = runCatching { binary != null && binary.isFile && binary.canExecute() }.getOrDefault(false),
                suVisible = hasVisibleSu { File(it).isFile },
                probe = Networks::check
            )
            return check.copy(
                wifiOption = check.canPrepareServer && WifiTrust.isWifi(context, ep),
                magiskAvailable = check.canPrepareServer && MagiskLauncher.available(context)
            )
        }

        fun assess(
            ep: Endpoint,
            endpoints: List<Endpoint>,
            activePort: Int?,
            lanAllowed: Boolean,
            abis: List<String>,
            executable: Boolean,
            suVisible: Boolean,
            probe: (Endpoint, Int) -> Binding
        ): Compatibility {
            val engine = when {
                abis.none { it in packagedAbis } -> EngineSupport.UNSUPPORTED_ABI
                !executable -> EngineSupport.UNAVAILABLE
                else -> EngineSupport.AVAILABLE
            }
            val lan = when {
                ep != Endpoint.local && (!lanAllowed || ep !in endpoints) -> LanAccess.LOST
                !lanAllowed -> LanAccess.NEEDS_PERMISSION
                endpoints.none { it != Endpoint.local } -> LanAccess.NO_PRIVATE_ADDRESS
                ep == Endpoint.local -> LanAccess.LOCAL_ONLY
                else -> LanAccess.SELECTED
            }
            fun check(port: Int): PortCheck? {
                // A service in STARTING, RESTARTING or STOPPING also owns its port.
                if (port == activePort || lan == LanAccess.LOST) return null
                val selected = probe(ep, port)
                val loopback = if (ep != Endpoint.local) probe(Endpoint.local, port) else null
                return PortCheck(selected, loopback)
            }
            val serverEndpoint = ep.takeIf { lan == LanAccess.SELECTED && Port53.eligible(it) }
            return Compatibility(engine, lan, suVisible, activePort, check(53), check(8053), serverEndpoint)
        }
    }
}

/** Report only fixed categories. Never forward a command, address or an engine log line. */
internal fun bindFailureReason(status: String, exit: Int?, helperRequested: Boolean): String {
    val helper = exit?.let(BindRequest::failure)
    return when {
        helper != null && helper != "BIND_FAILED" -> helper
        status.endsWith(" EADDRINUSE") -> "ENGINE_EADDRINUSE"
        status.endsWith(" EADDRNOTAVAIL") -> "NETWORK_CHANGED"
        status.endsWith(" CONFIG") -> "ENGINE_CONFIG"
        status.endsWith(" LINKER") -> "ENGINE_ABI"
        !helperRequested -> "ENGINE_PRE_BIND"
        else -> "BIND_FAILED"
    }
}
