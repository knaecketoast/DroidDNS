package io.droiddns.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.edit

internal data class BatteryReading(
    val percent: Int? = null,
    val temperatureTenths: Int? = null,
    val status: Int = BatteryManager.BATTERY_STATUS_UNKNOWN,
    val health: Int = BatteryManager.BATTERY_HEALTH_UNKNOWN,
    val present: Boolean? = null,
    val low: Boolean = false
) {
    val abnormal get() = when (health) {
        BatteryManager.BATTERY_HEALTH_OVERHEAT, BatteryManager.BATTERY_HEALTH_COLD,
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE, BatteryManager.BATTERY_HEALTH_DEAD,
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> true
        else -> false
    }

    fun hot(threshold: Int) = temperatureTenths?.let { it >= threshold * 10 } == true
    fun warning(threshold: Int) = hot(threshold) || abnormal || low
    fun showChargeAdvice(threshold: Int) = present != false && !warning(threshold)
}

internal object BatteryCare {
    const val DEFAULT = 40
    val range = 30..50
    private const val KEY = "warning_celsius"

    internal fun preferences(context: Context) =
        context.getSharedPreferences("battery_care", Context.MODE_PRIVATE)

    fun threshold(context: Context): Int = runCatching {
        preferences(context).getInt(KEY, DEFAULT).takeIf { it in range } ?: DEFAULT
    }.getOrDefault(DEFAULT)

    fun setThreshold(context: Context, value: Int) {
        require(value in range)
        preferences(context).edit { putInt(KEY, value) }
    }

    fun read(context: Context): BatteryReading = runCatching {
        from(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
    }.getOrDefault(BatteryReading())

    fun from(intent: Intent?): BatteryReading {
        if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return BatteryReading()
        val present = if (intent.hasExtra(BatteryManager.EXTRA_PRESENT))
            intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) else null
        if (present == false) return BatteryReading(present = false)
        val temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return BatteryReading(
            percent = percentage(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)),
            temperatureTenths = temperature.takeUnless { it == Int.MIN_VALUE },
            status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
            health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN),
            present = present,
            low = Build.VERSION.SDK_INT >= 28 && intent.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false)
        )
    }

    fun percentage(level: Int, scale: Int): Int? =
        if (scale > 0 && level in 0..scale) (level * 100L / scale).toInt() else null
}

/** A system settings entry is only a navigation target. It cannot certify a charge limit. */
internal enum class BatteryPage(val action: String, private val owner: String? = null) {
    CONTROL("org.lineageos.lineageparts.CHARGING_CONTROL_SETTINGS", "org.lineageos.lineageparts"),
    BATTERY(Intent.ACTION_POWER_USAGE_SUMMARY),
    SETTINGS(Settings.ACTION_SETTINGS),
    OPTIMIZATION(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);

    fun accepts(packageName: String, system: Boolean, enabled: Boolean, exported: Boolean) =
        system && enabled && exported && (owner == null || packageName == owner)

    @Suppress("DEPRECATION")
    fun target(context: Context): Intent? = runCatching {
        val intent = Intent(action).setPackage(owner)
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
        val activity = context.packageManager.queryIntentActivities(intent, flags)
            .mapNotNull { it.activityInfo }.singleOrNull { info ->
                accepts(info.packageName, info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    info.enabled && info.applicationInfo.enabled, info.exported) &&
                    (info.permission.isNullOrEmpty() ||
                        context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
            } ?: return@runCatching null
        intent.setComponent(ComponentName(activity.packageName, activity.name))
    }.getOrNull()
}

internal data class BatterySettings(val page: BatteryPage?, val optimizer: Boolean, val exempt: Boolean?) {
    companion object {
        fun read(context: Context) = BatterySettings(
            listOf(BatteryPage.CONTROL, BatteryPage.BATTERY, BatteryPage.SETTINGS)
                .firstOrNull { it.target(context) != null },
            BatteryPage.OPTIMIZATION.target(context) != null,
            runCatching {
                context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName)
            }.getOrNull()
        )
    }
}
