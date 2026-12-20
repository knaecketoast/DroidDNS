package io.droiddns.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.UserManager

/** Credential-encrypted state only. Never start from a package update, network broadcast or timer. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!BootPrerequisites.unlocked(context) || !BootApproval.enabled(context)) return
        // Use the short broadcast exemption immediately. All slow checks run in the service.
        runCatching { ServerService.afterBoot(context) }
            .onFailure { BootPrerequisites.notifyFailure(context) }
    }
}

internal object BootPrerequisites {
    private const val ERROR_ID = 3

    fun unlocked(ctx: Context) =
        ctx.getSystemService(UserManager::class.java)?.isUserUnlocked == true

    private fun visible(ctx: Context): Boolean {
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel("dns")?.importance != NotificationManager.IMPORTANCE_NONE &&
            (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
    }

    fun allowed(ctx: Context): Boolean = runCatching {
        unlocked(ctx) && visible(ctx) && Networks.lanAllowed(ctx) && WifiTrust.permitted(ctx) &&
            (Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED)
    }.getOrDefault(false)

    fun dismiss(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(ERROR_ID)
    }

    fun notifyFailure(ctx: Context) {
        runCatching {
            if (!visible(ctx)) return
            val text = LanguageStore.localized(ctx)
            val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE)
            val message = text.getString(R.string.boot_failed)
            val note = Notification.Builder(ctx, "dns").setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(text.getString(R.string.brand)).setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(open).build()
            ctx.getSystemService(NotificationManager::class.java)?.notify(ERROR_ID, note)
        }
    }
}

internal val Snapshot.bootDnsReady get() =
    port == 53 && (phase == Phase.HEALTHY || phase == Phase.DEGRADED) && udp == true && tcp == true

/** A cold start needs two independent, matching reads, including the live network handle.
 * Forget the first sample on any gap, ambiguous network, or rejected proof. */
internal class BootNetworkCheck {
    private var last: Pair<Endpoint, WifiTrust>? = null

    fun observe(ep: Endpoint?, proof: WifiTrust?, approved: Boolean): Boolean {
        val sample = if (ep != null && proof != null && approved && Port53.eligible(ep)) ep to proof else null
        val confirmed = sample != null && sample == last
        last = sample
        return confirmed
    }
}

/** Some older radios only see 2.4 GHz while the display is asleep. On those systems
 * a short wake can let Android discover a saved 5 GHz network on its own. Never
 * request a particular SSID, change the Wi-Fi setting, dismiss keyguard or use su.
 */
internal class WifiDiscovery {
    private var attempted = false
    private var lock: PowerManager.WakeLock? = null

    internal fun takeAttempt(elapsed: Long, enabled: Boolean, connected: Boolean, interactive: Boolean): Boolean {
        if (attempted || elapsed < 12_000 || !enabled || connected || interactive) return false
        attempted = true
        return true
    }

    @Suppress("DEPRECATION")
    fun checkConnection(ctx: Context, elapsed: Long) {
        if (attempted || elapsed < 12_000) return
        runCatching {
            val power = ctx.getSystemService(PowerManager::class.java) ?: return
            val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
            val connected = cm.allNetworks.any {
                cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
            if (!takeAttempt(elapsed, wifi.isWifiEnabled, connected, power.isInteractive)) return
            // Best effort on legacy ROMs. Newer platforms can reject wake-up or keep the
            // screen dark. Never request privileged access or retry a denied screen wake.
            lock = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "DroidDNS:BootWifi").apply {
                setReferenceCounted(false)
                acquire(10_000L)
            }
        }
    }

    fun close() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null
    }
}
