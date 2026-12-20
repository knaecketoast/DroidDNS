package io.droiddns.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest

/** Only this command may be requested, once per locally approved foreground server start. */
internal object BindRequest {
    // The native helper reports coarse causes only. Never display or parse su
    // output. A zero exit still requires the separate engine handshake.
    fun failure(exit: Int): String? = when (exit) {
        0 -> null
        1, 13, 255 -> "ROOT_DENIED"
        70 -> "BIND_PERMISSIVE"
        71 -> "BIND_SELINUX_UNKNOWN"
        72 -> "BIND_BUSY"
        73 -> "BIND_RESTRICTED"
        74 -> "NETWORK_CHANGED"
        else -> "BIND_FAILED"
    }

    fun checkPeer(stage: BindStage, alive: Boolean) {
        if (stage == BindStage.TIMEOUT) error("BIND_TIMEOUT")
        check(alive && (stage == BindStage.WAIT || stage == BindStage.OK)) { "BIND_FAILED" }
    }

    private val installed = Regex(
        """/data/app/(?:~~[A-Za-z0-9_=-]+/)?io\.droiddns\.app-[A-Za-z0-9_=-]+/lib/(?:arm64|arm|x86_64)"""
    )

    fun command(dir: String, uid: Int, ep: Endpoint): String? {
        if (!installed.matches(dir) || uid !in 10000..19999 || !Port53.eligible(ep)) return null
        // su -c expects one string. All fields are strictly allowlisted, including
        // network values supplied by the OS. There is no shell input stream.
        val spec = ep.address + "/" + ep.subnet.substringAfter('/')
        return "exec '$dir/libdgbind.so' '$uid' '$spec' '${ep.iface}'"
    }
}

/**
 * A root manager can grant the entire UID permission to request root. This
 * policy limits our own calls, it cannot contain a compromised process.
 * No external intent, HTTP handler, config entry or filter can launch this.
 */
internal class RootBinder private constructor(private val su: String, private val command: String) {
    companion object {
        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        @Suppress("DEPRECATION")
        private fun signed(ctx: Context): Boolean {
            val pm = ctx.packageManager
            val sigs = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
            val cert = sigs?.singleOrNull() ?: return false
            return MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).hex() == BuildConfig.RELEASE_SIGNER_SHA256
        }

        private fun digest(file: File): String {
            val st = Os.lstat(file.path)
            check(OsConstants.S_ISREG(st.st_mode) && st.st_uid in setOf(0,1000) &&
                st.st_mode and (OsConstants.S_IWGRP or OsConstants.S_IWOTH) == 0 &&
                file.canExecute() && !file.canWrite())
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { stream ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = stream.read(buf)
                    if (n == -1) break
                    md.update(buf,0,n)
                }
            }
            return md.digest().hex()
        }

        fun prepare(ctx: Context, ep: Endpoint): RootBinder {
            val command = try {
                val app = ctx.applicationInfo
                check(ctx.packageName == "io.droiddns.app" && app.uid == AndroidProcess.myUid())
                check(!BuildConfig.DEBUG && app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0 && signed(ctx))
                val dir = checkNotNull(app.nativeLibraryDir)
                val fixed = checkNotNull(BindRequest.command(dir, app.uid, ep))
                check(File(app.sourceDir).parentFile == File(dir).parentFile?.parentFile)
                val pair = digest(File(dir,"libdgbind.so")) + "/" + digest(File(dir,"libadguardhome.so"))
                check(pair in BuildConfig.SERVER_PAIRS.split(','))
                fixed
            } catch (_: Exception) {
                error("BIND_INTEGRITY")
            }
            val su = Compatibility.suPaths.firstOrNull {
                runCatching { File(it).isFile && File(it).canExecute() }.getOrDefault(false)
            } ?: error("ROOT_MISSING")
            return RootBinder(su,command)
        }
    }

    var used = false
        private set
    var exitCode: Int? = null
        private set
    suspend fun bind(validate: () -> Unit) {
        check(!used) { "BIND_FAILED" }
        validate()
        used = true
        currentCoroutineContext().ensureActive()
        val p = try {
            ProcessBuilder(su, "-c", command).directory(File("/")).apply {
                environment().clear()
                environment()["PATH"] = "/system/bin"
                redirectOutput(File("/dev/null"))
                redirectError(File("/dev/null"))
            }.start()
        } catch (_: Exception) {
            error("ROOT_MISSING")
        }
        try {
            p.outputStream.close()
            val until = SystemClock.elapsedRealtime() + 32_000L
            while (p.isAlive) {
                check(SystemClock.elapsedRealtime() < until) { "BIND_TIMEOUT" }
                validate()
                delay(150)
            }
            val result = p.exitValue()
            exitCode = result
            BindRequest.failure(result)?.let { error(it) }
        } catch (e: IllegalStateException) {
            // The engine can report a failed exchange just before the helper exits.
            // Never delay revocation on a network change, timeout or cancellation.
            if (e.message == "BIND_FAILED" && p.isAlive) {
                delay(150)
            }
            throw e
        } finally {
            if (p.isAlive) p.destroyForcibly() else exitCode = p.exitValue()
        }
    }
}
