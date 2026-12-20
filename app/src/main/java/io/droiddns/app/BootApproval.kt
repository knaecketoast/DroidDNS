package io.droiddns.app

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

internal data class BootStamp(val version: Int, val updated: Long, val boot: Int) {
    val valid get() = version > 0 && updated > 0 && boot >= 0
}

/** One authenticated preference. A second MAC over the Wi-Fi identity allows
 * consuming a boot before the access point is available, without storing it.
 */
internal class BootGrant private constructor(
    val stamp: BootStamp, val https: Boolean, private val wifi: ByteArray, private val seal: ByteArray
) {
    companion object {
        private const val FORMAT = 0x44444201
        private const val TAG = 32
        private const val SIZE = 4 + 4 + 8 + 4 + 1 + TAG + TAG

        fun decode(encoded: String): BootGrant? {
            if (encoded.length != ((SIZE + 2) / 3) * 4) return null
            val bytes = try { Base64.getDecoder().decode(encoded) } catch (_: IllegalArgumentException) { return null }
            if (bytes.size != SIZE || Base64.getEncoder().encodeToString(bytes) != encoded) return null
            val input = ByteBuffer.wrap(bytes)
            if (input.int != FORMAT) return null
            val stamp = BootStamp(input.int, input.long, input.int)
            if (!stamp.valid) return null
            val flag = input.get().toInt()
            if (flag !in 0..1) return null
            val wifi = ByteArray(TAG)
            val seal = ByteArray(TAG)
            input.get(wifi).get(seal)
            return BootGrant(stamp, flag == 1, wifi, seal)
        }

        fun approve(key: SecretKey, now: BootStamp, pin: WifiTrust, https: Boolean): BootGrant {
            require(now.valid)
            return sign(key, now, https, pin.bootTag(key))
        }

        private fun payload(stamp: BootStamp, https: Boolean, wifi: ByteArray) =
            ByteBuffer.allocate(SIZE - TAG).putInt(FORMAT).putInt(stamp.version).putLong(stamp.updated)
                .putInt(stamp.boot).put((if (https) 1 else 0).toByte()).put(wifi).array()

        private fun sign(key: SecretKey, now: BootStamp, https: Boolean, wifi: ByteArray): BootGrant {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(key)
            return BootGrant(now, https, wifi, mac.doFinal(payload(now, https, wifi)))
        }
    }

    fun encode(): String = Base64.getEncoder().encodeToString(payload(stamp, https, wifi) + seal)

    private fun authentic(key: SecretKey) =
        MessageDigest.isEqual(seal, sign(key, stamp, https, wifi).seal)

    fun claim(key: SecretKey, now: BootStamp, forceStopped: Boolean): BootGrant? {
        if (forceStopped || !now.valid || now.version != stamp.version || now.updated != stamp.updated ||
            now.boot <= stamp.boot || !authentic(key)) return null
        return sign(key, now, https, wifi)
    }

    fun matches(key: SecretKey, now: BootStamp, pin: WifiTrust): Boolean =
        now == stamp && authentic(key) && MessageDigest.isEqual(wifi, pin.bootTag(key))
}

/** All writers run in the same app process. The two cheap queries are UI
 * hints only. A boot requires a durable claim and a live, matching Wi-Fi pin.
 */
internal object BootApproval {
    private const val ALIAS = "io.droiddns.app.boot.v1"
    private const val RECORD = "approval"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("boot", Context.MODE_PRIVATE)

    private fun read(ctx: Context): BootGrant? = runCatching {
        if (ctx.isDeviceProtectedStorage) return null
        BootGrant.decode(prefs(ctx).getString(RECORD, null) ?: return null)
            ?.takeIf { it.stamp.version == BuildConfig.VERSION_CODE }
    }.getOrNull()

    fun enabled(ctx: Context): Boolean = read(ctx) != null
    fun https(ctx: Context): Boolean = read(ctx)?.https == true

    @Suppress("DEPRECATION")
    private fun stamp(ctx: Context): BootStamp {
        check(!ctx.isDeviceProtectedStorage && ctx.getSystemService(UserManager::class.java)?.isUserUnlocked == true)
        val updated = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
        return BootStamp(BuildConfig.VERSION_CODE, updated,
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT))
    }

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key() = checkNotNull(store().getKey(ALIAS, null) as? SecretKey)

    // A new manual approval replaces the previous key as well as the record.
    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build())
        return generator.generateKey()
    }

    // Android 15 may deliver BOOT_COMPLETED after a user force-stop. Only
    // consider this process start. Exit reasons can refer to an earlier boot.
    private fun forceStopped(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        val am = checkNotNull(ctx.getSystemService(ActivityManager::class.java))
        val current = am.getHistoricalProcessStartReasons(1).firstOrNull()
        return current != null && current.pid == Process.myPid() && current.wasForceStopped()
    }

    @SuppressLint("ApplySharedPref")
    private fun save(ctx: Context, approval: BootGrant) =
        prefs(ctx).edit().putString(RECORD, approval.encode()).commit()

    @Synchronized fun enable(ctx: Context, pin: WifiTrust, https: Boolean): Boolean {
        val ok = runCatching {
            val now = stamp(ctx)
            save(ctx, BootGrant.approve(generateKey(), now, pin, https))
        }.getOrDefault(false)
        if (!ok) clear(ctx)
        return ok
    }

    @SuppressLint("ApplySharedPref")
    @Synchronized fun clear(ctx: Context): Boolean {
        val removed = runCatching {
            !ctx.isDeviceProtectedStorage && prefs(ctx).edit().remove(RECORD).commit()
        }.getOrDefault(false)
        // If a write fails, invalidate any old record still on disk.
        if (!removed) runCatching { store().deleteEntry(ALIAS) }
        return removed
    }

    @Synchronized fun claim(ctx: Context): Boolean {
        val previous = read(ctx) ?: return false
        val saved = runCatching {
            val now = stamp(ctx)
            val stopped = forceStopped(ctx)
            if (!stopped && previous.stamp == now) return false // Duplicate, keep future boots armed.
            val next = previous.claim(key(), now, stopped)
            next != null && save(ctx, next)
        }.getOrDefault(false)
        if (!saved) clear(ctx)
        return saved
    }

    @Synchronized fun matches(ctx: Context, pin: WifiTrust): Boolean = runCatching {
        val approval = read(ctx) ?: return false
        approval.matches(key(), stamp(ctx), pin)
    }.getOrDefault(false)
}
