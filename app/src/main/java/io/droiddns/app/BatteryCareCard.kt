package io.droiddns.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun BatteryCareCard() {
    val context = LocalContext.current
    val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle
    var reading by remember { mutableStateOf(BatteryReading()) }
    var refresh by remember { mutableIntStateOf(0) }
    var threshold by remember { mutableIntStateOf(BatteryCare.threshold(context)) }
    var settings by remember { mutableStateOf<BatterySettings?>(null) }
    var failed by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }

    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                reading = BatteryCare.from(intent)
            }
        }
        var registered = false
        fun start() {
            if (registered) return
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            registered = runCatching {
                val sticky = if (Build.VERSION.SDK_INT >= 33)
                    context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                else context.registerReceiver(receiver, filter)
                reading = BatteryCare.from(sticky)
            }.isSuccess
            if (!registered) reading = BatteryCare.read(context)
        }
        fun stop() {
            if (registered) context.unregisterReceiver(receiver)
            registered = false
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_STOP -> stop()
                Lifecycle.Event.ON_RESUME -> refresh++
                else -> Unit
            }
        }
        if (lifecycle == null) start() else lifecycle.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            stop()
        }
    }
    LaunchedEffect(refresh) {
        settings = withContext(Dispatchers.IO) { BatterySettings.read(context) }
    }
    fun open(page: BatteryPage) {
        failed = runCatching { context.startActivity(checkNotNull(page.target(context))) }.isFailure
        if (failed) refresh++
    }
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.widthIn(max = 620.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(appString(R.string.battery), Modifier.semantics { heading() }, style = type.titleMedium)
            BatterySummary(reading, threshold)
            settings?.let { available ->
                val direct = available.page == BatteryPage.CONTROL
                if (reading.showChargeAdvice(threshold)) {
                    Text(appString(R.string.battery_target), style = type.titleSmall, color = colors.primary)
                    Text(appString(R.string.battery_benefit), style = type.bodyMedium)
                    if (!direct) Text(appString(R.string.battery_no_control), style = type.bodySmall)
                }
                Text(appString(when (available.exempt) {
                    true -> R.string.battery_exempt
                    false -> R.string.battery_optimized
                    null -> R.string.battery_optimizer_unknown
                }), style = type.bodyMedium)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    available.page?.let { page ->
                        OutlinedButton({ open(page) }) {
                            Text(appString(when (page) {
                                BatteryPage.CONTROL -> R.string.battery_control
                                BatteryPage.BATTERY -> R.string.battery_menu
                                else -> R.string.battery_settings
                            }))
                        }
                    }
                    TextButton({ details = !details }) {
                        Text(appString(if (details) R.string.compat_less else R.string.battery_options))
                    }
                }
                if (failed) Text(appString(R.string.battery_open_failed), color = colors.error)
                if (details) {
                    HorizontalDivider()
                    val label = appString(R.string.battery_threshold, threshold)
                    Text(label, style = type.titleSmall)
                    val limits = BatteryCare.range
                    Slider(value = threshold.toFloat(), onValueChange = { value ->
                        val next = value.roundToInt().coerceIn(limits)
                        if (next != threshold) {
                            threshold = next
                            BatteryCare.setThreshold(context, next)
                        }
                    }, valueRange = limits.first.toFloat()..limits.last.toFloat(),
                        steps = limits.last - limits.first - 1,
                        modifier = Modifier.semantics { stateDescription = label })
                    Text(appString(R.string.battery_threshold_hint), style = type.bodySmall)
                    Text(appString(R.string.battery_control_info), style = type.bodySmall)
                    Text(appString(R.string.battery_setup), style = type.bodyMedium)
                    Text(appString(R.string.battery_background), style = type.bodyMedium)
                    if (available.optimizer) OutlinedButton({ open(BatteryPage.OPTIMIZATION) }) {
                        Text(appString(R.string.battery_optimization))
                    }
                }
            }
        }
    }
}

@Composable
private fun BatterySummary(reading: BatteryReading, threshold: Int) {
    val colors = MaterialTheme.colorScheme
    if (reading.present == false) {
        Text(appString(R.string.battery_absent))
        return
    }
    val state = when (reading.status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> R.string.battery_charging
        BatteryManager.BATTERY_STATUS_DISCHARGING -> R.string.battery_discharging
        BatteryManager.BATTERY_STATUS_FULL -> R.string.battery_full
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> R.string.battery_not_charging
        else -> R.string.battery_status_unknown
    }
    val health = when (reading.health) {
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> R.string.battery_overheat
        BatteryManager.BATTERY_HEALTH_COLD -> R.string.battery_cold
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> R.string.battery_voltage
        BatteryManager.BATTERY_HEALTH_DEAD -> R.string.battery_dead
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> R.string.battery_failure
        BatteryManager.BATTERY_HEALTH_GOOD -> R.string.battery_good
        else -> R.string.battery_health_unknown
    }
    val level = reading.percent?.let { appString(R.string.battery_percent, it) } ?: "—"
    val temp = reading.temperatureTenths?.let { appString(R.string.battery_temp, it / 10f) }
        ?: appString(R.string.battery_temp_unknown)
    Text("$level  ·  ${appString(state)}  ·  $temp", fontWeight = FontWeight.SemiBold)
    Text(appString(health), color = if (reading.abnormal) colors.error else colors.onSurface,
        style = MaterialTheme.typography.bodyMedium)
    if (reading.warning(threshold)) Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (reading.hot(threshold)) Text(appString(R.string.battery_hot, threshold), color = colors.error)
        if (reading.low) Text(appString(R.string.battery_low), color = colors.error)
        if (reading.abnormal) Text(appString(R.string.battery_check), color = colors.error)
    }
}
