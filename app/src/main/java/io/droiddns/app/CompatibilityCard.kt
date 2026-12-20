package io.droiddns.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun CompatibilityCard(
    check: Compatibility?,
    ep: Endpoint,
    snapshot: Snapshot,
    reviewEnabled: Boolean,
    onReview: () -> Unit,
    onRefresh: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val failedToLoad = snapshot.phase == Phase.FAILED &&
        (snapshot.reason == "ENGINE_ABI" || snapshot.reason.endsWith(" LINKER"))
    val helper = snapshot.helperStatus
    val helperFailed = helper != null && helper != HelperStatus.WAITING
    val blocked = helperFailed || failedToLoad ||
        (check != null && !snapshot.active && !check.canStartDiagnostic && !check.canPrepareServer)
    var showGuide by remember(ep, helper) { mutableStateOf(false) }
    var details by remember(ep) { mutableStateOf(false) }
    Surface(
        Modifier.widthIn(max = 620.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (blocked) colors.errorContainer else colors.surfaceVariant,
        contentColor = if (blocked) colors.onErrorContainer else colors.onSurface
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (snapshot.phase == Phase.PAUSED) {
                Text(appString(R.string.wifi_paused), Modifier.semantics { heading() },
                    style = type.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(appString(R.string.wifi_wait), style = type.bodyMedium)
                Text(appString(R.string.wifi_stop), style = type.bodyMedium, fontWeight = FontWeight.SemiBold)
                return@Column
            }
            val title = when {
                helper == HelperStatus.WAITING -> R.string.server_wait_title
                helperFailed -> R.string.server_failed_title
                snapshot.active && snapshot.port == 53 -> R.string.server_title
                check == null -> R.string.compat_checking
                check.engine == EngineSupport.UNSUPPORTED_ABI -> R.string.compat_abi
                check.engine == EngineSupport.UNAVAILABLE || failedToLoad -> R.string.compat_binary
                check.activePort == 8053 -> R.string.compat_active
                check.canPrepareServer -> R.string.server_possible
                check.canStartDiagnostic -> R.string.compat_diagnostic
                else -> R.string.compat_blocked
            }
            Text(appString(title), Modifier.semantics { heading() },
                style = type.titleLarge, fontWeight = FontWeight.SemiBold)
            if (helper != null) {
                val message = when (helper) {
                    HelperStatus.WAITING -> R.string.server_wait
                    HelperStatus.TIMEOUT -> R.string.server_timeout
                    HelperStatus.FAILED -> R.string.server_failed
                    HelperStatus.UNAVAILABLE -> R.string.server_unavailable
                    HelperStatus.ROOT_MISSING -> R.string.server_no_root
                    HelperStatus.ROOT_DENIED -> R.string.server_root_denied
                    HelperStatus.INTEGRITY -> R.string.server_integrity
                    HelperStatus.PERMISSIVE -> R.string.server_permissive
                    HelperStatus.SELINUX_UNKNOWN -> R.string.server_selinux_unknown
                    HelperStatus.BUSY -> R.string.server_busy
                    HelperStatus.RESTRICTED -> R.string.server_restricted
                }
                Text(appString(message), style = type.bodyMedium)
            }
            if (!snapshot.active && (helper.needsRootHelp || (helper == null && check?.canPrepareServer == true))) {
                if (showGuide || helper.needsRootHelp) {
                    RootAccessHelp(check?.magiskAvailable == true, reviewEnabled, onReview)
                    if (showGuide) TextButton(onClick = { showGuide = false }) {
                        Text(appString(R.string.root_hide))
                    }
                } else {
                    OutlinedButton(onClick = { showGuide = true }) {
                        Text(appString(R.string.root_guide))
                    }
                }
            }
            if (check == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }
            if (check.engine == EngineSupport.UNSUPPORTED_ABI) {
                Text(appString(R.string.compat_abi_help), style = type.bodyMedium)
            } else if (check.engine == EngineSupport.UNAVAILABLE || failedToLoad) {
                Text(appString(R.string.compat_binary_help), style = type.bodyMedium)
            }
            if (!snapshot.active) {
                check.diagnostic?.takeUnless { it.ready }?.let { PortSummary(8053, it) }
                // Port 53 uses only the LAN address. Loopback is a diagnostic requirement.
                if (!check.canPrepareServer && ep != Endpoint.local) check.standard?.let { PortSummary(53, it.copy(loopback = null)) }
            }
            val network = when (check.lan) {
                LanAccess.NEEDS_PERMISSION -> R.string.compat_permission
                LanAccess.NO_PRIVATE_ADDRESS -> R.string.compat_no_lan
                LanAccess.LOCAL_ONLY -> if (snapshot.active) null else R.string.compat_local
                LanAccess.SELECTED -> when {
                    snapshot.active && snapshot.phase in listOf(Phase.STARTING, Phase.STOPPING) -> null
                    !snapshot.active && check.serverEndpoint == null -> R.string.server_address
                    else -> R.string.compat_lan
                }
                LanAccess.LOST -> R.string.compat_lost
            }
            if (network != null) Text(appString(network), style = type.bodyMedium)
            if (helper == null && !snapshot.active && !showGuide) {
                Text(appString(R.string.compat_root), style = type.bodyMedium)
            }
            if (snapshot.autoResume && snapshot.liveSession) {
                Text(appString(R.string.wifi_active), style = type.bodyMedium)
            }
            val ready = snapshot.port == 53 && snapshot.phase == Phase.HEALTHY
            if (snapshot.port == 53 && snapshot.phase == Phase.DEGRADED &&
                ((snapshot.udp == false) xor (snapshot.tcp == false))) {
                Text(appString(R.string.server_partial, if (snapshot.udp == false) "UDP" else "TCP"),
                    style = type.bodyMedium, color = colors.error)
            }
            Text(if (ready) appString(R.string.server_ready, snapshot.endpoint.address)
                else appString(R.string.compat_router), style = type.bodyMedium, fontWeight = FontWeight.Bold)
            if (details) {
                HorizontalDivider()
                snapshot.failureDetail?.let {
                    Text(appString(R.string.start_failure_details, it), style = type.bodySmall)
                }
                Text(appString(R.string.compat_app_bind), style = type.titleSmall)
                Text(if (ep == Endpoint.local) appString(R.string.local) else "${ep.iface} · ${ep.address}",
                    style = type.bodyMedium)
                PortDetails(53, check.standard, check.activePort)
                PortDetails(8053, check.diagnostic, check.activePort)
                Text(appString(if (check.suVisible) R.string.compat_su_visible else R.string.compat_su_unknown),
                    style = type.bodySmall)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { details = !details }) {
                    Text(appString(if (details) R.string.compat_less else R.string.compat_more))
                }
                OutlinedButton(onClick = onRefresh) { Text(appString(R.string.reload)) }
            }
        }
    }
}

@Composable
private fun PortSummary(port: Int, result: PortCheck) {
    val messages = buildList {
        if (result.ready) add(R.string.compat_port_free)
        if (BindResult.EADDRINUSE in result) add(R.string.compat_port_busy)
        if (BindResult.EACCES in result || BindResult.EPERM in result) add(R.string.compat_port_denied)
        if (BindResult.EADDRNOTAVAIL in result) add(R.string.compat_port_lost)
        if (BindResult.FAILED in result) add(R.string.compat_port_unknown)
    }
    messages.forEach { Text(appString(it, port), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun PortDetails(port: Int, result: PortCheck?, activePort: Int?) {
    if (result == null) {
        if (activePort == port) Text(appString(R.string.compat_skipped, port),
            style = MaterialTheme.typography.bodySmall)
        return
    }
    Text(appString(R.string.port_row, port.toString(), appString(result.selected.udp.label()),
        appString(result.selected.tcp.label())),
        style = MaterialTheme.typography.bodyMedium)
    result.loopback?.takeIf { port == 8053 }?.let {
        Text(appString(R.string.port_row, "127.0.0.1", appString(it.udp.label()),
            appString(it.tcp.label())), style = MaterialTheme.typography.bodySmall)
    }
}

private fun BindResult.label() = when (this) {
    BindResult.OK -> R.string.port_free
    BindResult.EADDRINUSE -> R.string.port_used
    BindResult.EACCES, BindResult.EPERM -> R.string.port_denied
    BindResult.EADDRNOTAVAIL -> R.string.port_lost
    BindResult.FAILED -> R.string.port_unknown
}
