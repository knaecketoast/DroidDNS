package io.droiddns.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build

/** One notification per incident, independent of the persistent DNS notification. */
internal enum class BatteryAlert {
    FAULT, HOT, LOW;

    companion object {
        fun next(reading: BatteryReading, threshold: Int, previous: BatteryAlert?): BatteryAlert? {
            // A small hysteresis avoids a new alert on each tenth of a degree.
            val temperature = reading.temperatureTenths
            return when {
                reading.present == false -> null
                reading.abnormal -> FAULT
                reading.hot(threshold) -> HOT
                previous == HOT && temperature != null && temperature > (threshold - 2) * 10 -> HOT
                reading.low -> LOW
                else -> null
            }
        }
    }
}

/** Observe Android's battery reports only for the lifetime of the existing foreground service. */
internal class BatteryAlerts(private val context: Context) {
    private val id = 2
    private val channel = "battery_warnings"
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var last: BatteryAlert? = null
    private var listening = false
    private val preferencesChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (listening) update(BatteryCare.read(context), reset = true)
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (listening && intent.action == Intent.ACTION_BATTERY_CHANGED)
                update(BatteryCare.from(intent))
        }
    }

    fun start() {
        if (listening || manager == null) return
        // An unavailable notification service must not interrupt DNS.
        runCatching {
            refreshChannel()
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = if (Build.VERSION.SDK_INT >= 33)
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(receiver, filter)
            listening = true
            BatteryCare.preferences(context).registerOnSharedPreferenceChangeListener(preferencesChanged)
            update(BatteryCare.from(sticky),reset = true)
        }.onFailure { stop() }
    }

    private fun refreshChannel() {
        manager?.createNotificationChannel(NotificationChannel(channel,
            LanguageStore.localized(context).getString(R.string.battery_alert_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun languageChanged() {
        if (listening) runCatching {
            refreshChannel()
            if (last != null && manager?.activeNotifications?.any { it.id == id } == true)
                update(BatteryCare.read(context), forceLanguage = true)
        }
    }

    private fun update(reading: BatteryReading, reset: Boolean = false, forceLanguage: Boolean = false) {
        val notifications = manager ?: return
        runCatching {
            val threshold = BatteryCare.threshold(context)
            val alert = BatteryAlert.next(reading, threshold, if (reset) null else last)
            if (alert == null) {
                if (last != null || reset) notifications.cancel(id)
                last = null
                return
            }
            if (!reset && !forceLanguage && alert == last) return
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                return
            if (!notifications.areNotificationsEnabled()) return
            val text = LanguageStore.localized(context)
            val body = when (alert) {
                BatteryAlert.FAULT -> text.getString(R.string.battery_check)
                BatteryAlert.HOT -> text.getString(R.string.battery_hot, threshold)
                BatteryAlert.LOW -> text.getString(R.string.battery_low)
            }
            val open = PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE)
            notifications.notify(id, Notification.Builder(context,channel)
                .setContentTitle(text.getString(R.string.battery_alert_channel))
                .setSmallIcon(R.drawable.ic_shield).setContentIntent(open)
                .setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true).setOnlyAlertOnce(last == alert).build())
            last = alert
        }
    }

    fun stop() {
        if (listening) {
            listening = false
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { BatteryCare.preferences(context).unregisterOnSharedPreferenceChangeListener(preferencesChanged) }
        }
        runCatching { manager?.cancel(id) }
        last = null
    }
}
