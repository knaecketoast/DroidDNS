package io.droiddns.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal val Snapshot.waitingForBoot get() = phase == Phase.STARTING && reason == "BOOT_WAIT"

internal val Snapshot.canApproveBoot get() =
    bootDnsReady && started > 0 && Port53.eligible(endpoint)

/** Volatile evidence for this confirmation only. A changed Android network handle
 * invalidates the review even when the AP and route still match. */
internal class AutostartReview(private val session: Snapshot, val pin: WifiTrust) {
    val endpoint = session.endpoint
    val offersHttps = session.lanAdmin && !session.lanFingerprint.isNullOrBlank()

    fun matches(now: Snapshot, current: WifiTrust?, https: Boolean): Boolean =
        session.canApproveBoot && now.canApproveBoot && session.started == now.started &&
            endpoint == now.endpoint && current == pin &&
            (!https || (offersHttps && now.lanAdmin && session.lanFingerprint == now.lanFingerprint))

    /** Run on IO. Stop can race with the keystore write, including via the notification. */
    fun save(ctx: Context, https: Boolean): Boolean {
        fun valid(): Boolean {
            if (!BootPrerequisites.allowed(ctx)) return false
            val fresh = WifiTrust.read(ctx, endpoint)
            return matches(ServerService.state.value, fresh, https)
        }
        if (!valid()) return false
        synchronized(BootApproval) {
            if (BootApproval.enabled(ctx) || !matches(ServerService.state.value, pin, https) ||
                !BootApproval.enable(ctx, pin, https)) return false
        }
        if (!valid()) {
            BootApproval.clear(ctx)
            return false
        }
        return BootApproval.enabled(ctx)
    }
}

private enum class Access(val hint: Int) {
    PRECISE(R.string.boot_precise), LOCATION(R.string.boot_location),
    BACKGROUND(R.string.boot_background), LAN(R.string.compat_permission),
    NOTIFICATIONS(R.string.boot_notifications), CHANNEL(R.string.boot_notifications)
}

private fun missingAccess(ctx: Context): Access? {
    if (BootPrerequisites.allowed(ctx)) return null
    fun denied(name: String) = ctx.checkSelfPermission(name) != PackageManager.PERMISSION_GRANTED
    val manager = ctx.getSystemService(NotificationManager::class.java)
    return when {
        denied(Manifest.permission.ACCESS_FINE_LOCATION) -> Access.PRECISE
        !WifiTrust.permitted(ctx) -> Access.LOCATION
        Build.VERSION.SDK_INT >= 29 && denied(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> Access.BACKGROUND
        !Networks.lanAllowed(ctx) -> Access.LAN
        manager?.areNotificationsEnabled() == true &&
            manager.getNotificationChannel("dns")?.importance == NotificationManager.IMPORTANCE_NONE -> Access.CHANNEL
        else -> Access.NOTIFICATIONS
    }
}

private fun openSettings(ctx: Context, access: Access): Boolean {
    // Keep permission guidance in the verified system Settings package.
    val settings = BatteryPage.SETTINGS.target(ctx)?.component?.packageName ?: return false
    val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
        .setPackage(settings)
    val page = when (access) {
        Access.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        Access.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        Access.CHANNEL -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, "dns")
        else -> app
    }
    return runCatching { ctx.startActivity(page.setPackage(settings)) }.isSuccess ||
        (page !== app && runCatching { ctx.startActivity(app) }.isSuccess)
}

@Composable
private fun AccessStep(access: Access, onResult: () -> Unit) {
    val ctx = LocalContext.current
    var failed by remember(access) { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        onResult()
    }
    Text(appString(access.hint), style = MaterialTheme.typography.bodyMedium)
    if (failed) Text(appString(R.string.battery_open_failed), color = MaterialTheme.colorScheme.error)
    if (access == Access.PRECISE && !asked) {
        OutlinedButton(onClick = {
            permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }) { Text(appString(R.string.boot_grant)) }
    } else {
        OutlinedButton(onClick = { failed = !openSettings(ctx, access) }) {
            Text(appString(R.string.battery_settings))
        }
    }
}

/** Placed inside a dashboard Section. No Wi-Fi identifier is read merely by displaying the card. */
@Composable
internal fun AutostartCard(snapshot: Snapshot, enabled: Boolean, refresh: Int, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val eligible = remember(refresh, snapshot.canApproveBoot, snapshot.endpoint) {
        snapshot.canApproveBoot && WifiTrust.isWifi(ctx, snapshot.endpoint)
    }
    var preparing by remember(enabled, eligible, snapshot.started, snapshot.endpoint) { mutableStateOf(false) }
    var error by remember(refresh, snapshot.started) { mutableIntStateOf(0) }
    var permissionsRevision by remember { mutableIntStateOf(0) }
    val access = remember(refresh, permissionsRevision, preparing, enabled, snapshot.phase) {
        if (preparing || enabled) missingAccess(ctx) else null
    }
    Text(appString(R.string.boot_title), Modifier.semantics { heading() }, style = type.titleMedium)
    if (enabled) {
        Text(appString(if (BootApproval.https(ctx)) R.string.boot_on_https else R.string.boot_on_dns),
            color = colors.primary)
        Text(appString(R.string.boot_unlock), style = type.bodySmall)
        if (access != null) {
            Text(appString(R.string.boot_blocked), color = colors.error)
            AccessStep(access) { permissionsRevision++ }
        }
        OutlinedButton(onClick = {
            val waiting = ServerService.state.value.waitingForBoot
            if (!BootApproval.clear(ctx)) error = R.string.boot_clear_failed
            if (waiting) ServerService.end(ctx)
            else if (ServerService.state.value.active) ServerService.refreshNote(ctx)
            onChanged()
        }) { Text(appString(R.string.boot_disable)) }
    } else if (!eligible) {
        Text(appString(R.string.boot_requirement), style = type.bodyMedium)
    } else if (!preparing) {
        Text(appString(R.string.boot_off), style = type.bodyMedium)
        OutlinedButton(onClick = { error = 0; preparing = true }) { Text(appString(R.string.boot_setup)) }
    } else {
        // Retain the first available identity across trips to Android settings.
        // A roam must not silently change which AP the user is about to approve.
        var initial by remember { mutableStateOf<WifiTrust?>(null) }
        var reading by remember(refresh, access) { mutableStateOf(true) }
        LaunchedEffect(refresh, access) {
            if (initial == null && WifiTrust.permitted(ctx)) {
                initial = withContext(Dispatchers.IO) { WifiTrust.read(ctx, snapshot.endpoint) }
            }
            reading = false
        }
        Text(appString(R.string.boot_privacy), style = type.bodyMedium)
        if (access != null) AccessStep(access) { permissionsRevision++ }
        else {
            var busy by remember { mutableStateOf(false) }
            var review by remember(refresh, snapshot.lanAdmin, snapshot.lanFingerprint) {
                mutableStateOf<AutostartReview?>(null)
            }
            Button(enabled = !busy && !reading, onClick = {
                busy = true
                error = 0
                scope.launch {
                    val candidate = withContext(Dispatchers.IO) {
                        if (!BootPrerequisites.allowed(ctx)) null
                        else WifiTrust.read(ctx, snapshot.endpoint)?.let { AutostartReview(snapshot, it) }
                    }
                    busy = false
                    if (candidate == null || !candidate.matches(ServerService.state.value, initial, candidate.offersHttps)) {
                        error = R.string.boot_unverified
                        preparing = false
                    } else review = candidate
                }
            }) { Text(appString(if (busy || reading) R.string.wifi_checking else R.string.boot_review)) }
            review?.let { checked ->
                AutostartDialog(checked, busy, onDismiss = { review = null }) { https ->
                    if (!busy) {
                        busy = true
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { checked.save(ctx, https) }
                            busy = false
                            review = null
                            if (!saved) error = R.string.boot_save_failed
                            else if (ServerService.state.value.active) ServerService.refreshNote(ctx)
                            onChanged()
                        }
                    }
                }
            }
        }
        TextButton(onClick = { preparing = false; error = 0 }) { Text(appString(R.string.setup_cancel)) }
    }
    if (error != 0) Text(appString(error), color = colors.error)
}

@Composable
private fun AutostartDialog(review: AutostartReview, busy: Boolean, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    var https by remember(review) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(appString(R.string.boot_confirm)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(appString(R.string.boot_scope, review.endpoint.address, review.endpoint.subnet))
                Text(appString(R.string.boot_unlock))
                Text(appString(R.string.boot_consent))
                if (review.offersHttps) {
                    Row(Modifier.fillMaxWidth().toggleable(https, enabled = !busy, role = Role.Checkbox,
                        onValueChange = { https = it }), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = https, onCheckedChange = null, enabled = !busy)
                        Text(appString(R.string.boot_include_https), Modifier.padding(start = 10.dp))
                    }
                }
                Text(appString(if (https) R.string.boot_https_warning else R.string.boot_dns_only))
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = { onConfirm(https) }) { Text(appString(R.string.boot_enable)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(appString(R.string.setup_cancel)) }
        }
    )
}
