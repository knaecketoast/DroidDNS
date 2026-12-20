package io.droiddns.app

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private var showCredentials by mutableStateOf(false)
    private var setupOpen by mutableStateOf(false)
    private var refresh by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); refresh++ }
    override fun onStop() { showCredentials = false; setupOpen = false; super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = if (dark) darkColorScheme(primary=Color(0xFF8BE0B9),background=Color(0xFF0D1614),
                surface=Color(0xFF15201C),surfaceVariant=Color(0xFF1E2D27),onPrimary=Color(0xFF063929))
            else lightColorScheme(primary=Color(0xFF006647),background=Color(0xFFF4F8F5),
                surface=Color.White,surfaceVariant=Color(0xFFE0F0E7))
            LocalizedTheme(colors) { language, changeLanguage ->
                val snapshot by ServerService.state.collectAsState()
                val paused = snapshot.phase == Phase.PAUSED
                val bootWait = snapshot.waitingForBoot || (snapshot.phase == Phase.STOPPING && snapshot.reason == "BOOT_WAIT")
                var console by remember { mutableStateOf(false) }
                var licenses by rememberSaveable { mutableStateOf(false) }
                val pageScroll = rememberScrollState()
                LaunchedEffect(snapshot.helperStatus, paused) {
                    // The button may be below the fold on a small phone.
                    if (paused) console = false
                    if (paused || snapshot.helperStatus != null) pageScroll.scrollTo(0)
                }
                val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
                val context = this@MainActivity
                var approvalRevision by remember { mutableIntStateOf(0) }
                val autostart = remember(refresh, approvalRevision, snapshot) { BootApproval.enabled(context) }
                var account by remember(refresh) { mutableStateOf<AccountStatus?>(null) }
                LaunchedEffect(refresh) {
                    account = withContext(Dispatchers.IO) {
                        runCatching {
                            val engine = Engine(context)
                            if (engine.needsSetup()) AccountStatus(setup = true)
                            else engine.login().let { AccountStatus(username = it.username, legacy = it.legacy) }
                        }.getOrElse { AccountStatus() }
                    }
                }
                val endpoints = remember(refresh,snapshot.active,paused,bootWait) {
                    if (paused || bootWait) listOf(Endpoint.local) else Networks.list(context)
                }
                var selection by remember { mutableStateOf(Endpoint.local) }
                val selected = selection.takeIf { it in endpoints } ?: Endpoint.local
                val ep = if (snapshot.active) snapshot.endpoint else selected
                var lanAdmin by remember(ep) { mutableStateOf(false) }
                val activePort = snapshot.port.takeIf { snapshot.active }
                val port = 8053
                var compatibility by remember(ep,refresh,activePort,paused,bootWait) { mutableStateOf<Compatibility?>(null) }
                var autoResume by remember(selected, activePort) { mutableStateOf(false) }
                // Session-only opt-in. Never retain WLAN identifiers in saved state.
                var pinned by remember(selected, autoResume, activePort) { mutableStateOf<WifiTrust?>(null) }
                var review by remember(selected, autoResume, activePort, refresh) { mutableStateOf(WifiReview.CHECKING) }
                val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    refresh++
                }
                val wifiOption = compatibility?.wifiOption == true
                LaunchedEffect(selected, autoResume, activePort, refresh, wifiOption) {
                    if (!autoResume || activePort != null || !wifiOption) return@LaunchedEffect
                    val allowed = WifiTrust.permitted(context)
                    val current = if (allowed) withContext(Dispatchers.IO) { WifiTrust.read(context, selected) } else null
                    review = WifiReview.assess(allowed, pinned, current)
                    if (review == WifiReview.READY && pinned == null) pinned = current
                }
                val canStartServer = !snapshot.active && compatibility?.canStartServer(selected, account) == true &&
                    (!autoResume || (wifiOption && pinned != null && review == WifiReview.READY))
                var confirmServer by remember(selected, lanAdmin, activePort, autoResume) { mutableStateOf(false) }
                var askingForNotifications by remember { mutableStateOf(false) }
                var selectionExpired by remember { mutableStateOf(false) }
                // Ask before confirmation so the system dialog cannot cover the helper window.
                val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    askingForNotifications = false
                    refresh++
                }
                val reviewEnabled = canStartServer && !askingForNotifications
                val reviewServerStart: () -> Unit = {
                    confirmServer = true
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        askingForNotifications = true
                        notificationPermission.launch("android.permission.POST_NOTIFICATIONS")
                    }
                }
                LaunchedEffect(ep,refresh,activePort,paused,bootWait) {
                    if (paused || bootWait) return@LaunchedEffect
                    if (selection !in endpoints) selection = Endpoint.local
                    compatibility = withContext(Dispatchers.IO) {
                        Compatibility.read(context,ep,endpoints,activePort)
                    }
                }
                var uptime by remember { mutableLongStateOf(0) }
                LaunchedEffect(snapshot.started) {
                    while (isActive && snapshot.started > 0) {
                        uptime = (SystemClock.elapsedRealtime() - snapshot.started)/1000
                        delay(5000)
                    }
                }
                Surface(Modifier.fillMaxSize(),color=colors.background) {
                    if (licenses) {
                        LicensesPage { licenses = false }
                    } else if (console && snapshot.api == true && snapshot.liveSession) {
                        BackHandler { console = false }
                        Console { console = false }
                    } else Column(Modifier.safeDrawingPadding().verticalScroll(pageScroll).padding(16.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Row(Modifier.widthIn(max=620.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.ic_shield),null,Modifier.size(42.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(appString(R.string.brand), style=MaterialTheme.typography.headlineSmall,
                                    fontWeight=FontWeight.Bold)
                                val mode = if (!snapshot.active) "AdGuard Home" else
                                    appString(if (snapshot.port == 53) R.string.server_mode else R.string.mode)
                                Text(mode, style=MaterialTheme.typography.bodySmall)
                            }
                            val languageName = appString(language.label)
                            val change = appString(R.string.language_change, languageName)
                            Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(max = 136.dp)) {
                                FilledTonalButton(
                                    onClick = { licenses = true },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = colors.surfaceVariant, contentColor = colors.primary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Text(appString(R.string.licenses), fontWeight = FontWeight.SemiBold)
                                }
                                TextButton(changeLanguage, Modifier.semantics { contentDescription = change }) {
                                    Text(languageName)
                                }
                            }
                        }
                        if ((account?.setup == true || account?.legacy == true) && !snapshot.active) Section {
                            Text(appString(R.string.setup_title), style=MaterialTheme.typography.titleMedium)
                            Text(appString(if (account?.legacy == true) R.string.upgrade_login else R.string.setup_intro))
                            Button({ setupOpen = true }, modifier=Modifier.fillMaxWidth()) {
                                Text(appString(R.string.setup_action))
                            }
                        } else if (!snapshot.active && account != null && account?.username == null) Section {
                            Text(appString(R.string.account_locked), color=colors.error)
                        }
                        if (!bootWait) CompatibilityCard(compatibility, ep, snapshot, reviewEnabled, reviewServerStart) { refresh++ }
                        Section {
                            val label = when(snapshot.phase) {
                                Phase.OFF -> R.string.off
                                Phase.STARTING -> if (bootWait) R.string.boot_wait else R.string.starting
                                Phase.CHECKING -> R.string.checking
                                Phase.HEALTHY -> R.string.healthy
                                Phase.DEGRADED -> R.string.degraded
                                Phase.PAUSED -> R.string.wifi_paused_status
                                Phase.RESTARTING -> R.string.restarting
                                Phase.STOPPING -> R.string.stopping
                                Phase.FAILED -> R.string.failed
                            }
                            Text(appString(label),style=MaterialTheme.typography.titleLarge,
                                color=if (snapshot.phase in listOf(Phase.FAILED,Phase.DEGRADED)) colors.error else colors.primary)
                            if (snapshot.helperStatus == null && snapshot.phase != Phase.STOPPING) when (snapshot.reason) {
                                "NETWORK_LOST", "NETWORK_CHANGED", "DNS_NETWORK_CHANGED" ->
                                    Text(appString(R.string.session_changed))
                                "ENGINE_ABI" -> Text(appString(R.string.compat_binary_help))
                                "DNS_TIMEOUT" -> Text(appString(R.string.session_timeout))
                                "WIFI_UNVERIFIED" -> Text(appString(R.string.wifi_unverified))
                                "WIFI_CHANGED" -> Text(appString(R.string.wifi_changed))
                                "RESUME_FAILED" -> Text(appString(R.string.wifi_resume_failed))
                                "", "BIND_WAIT", "WIFI_WAIT", "BOOT_WAIT" -> Unit
                                else -> Text(appString(sessionMessage(snapshot.reason)))
                            }
                            if (snapshot.active) {
                                if (!bootWait) {
                                    Text("${ep.iface}  ·  ${ep.address}  ·  DNS ${snapshot.port}")
                                    if (snapshot.port == 53) Text(ep.subnet)
                                }
                                if (snapshot.started > 0 && !paused) Value(R.string.uptime,
                                    appString(R.string.uptime_value, uptime / 60, uptime % 60))
                                FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                    Button({ServerService.end(context)}) {
                                        Text(appString(if (autostart) R.string.boot_stop else R.string.stop))
                                    }
                                    if (snapshot.port == port) {
                                        OutlinedButton({ServerService.begin(context,ep,snapshot.port,snapshot.lanAdmin)}) { Text(appString(R.string.restart)) }
                                    }
                                }
                                if (snapshot.liveSession) {
                                    LanAdminOption(snapshot, ep, lanAdmin) { lanAdmin = it }
                                }
                            } else {
                                Text(appString(R.string.network),fontWeight=FontWeight.SemiBold)
                                if (selectionExpired) Text(appString(R.string.compat_lost), color=colors.error)
                                if (!Networks.lanAllowed(context)) {
                                    OutlinedButton({ permission.launch(arrayOf("android.permission.ACCESS_LOCAL_NETWORK")) }) {
                                        Text(appString(R.string.allow))
                                    }
                                }
                                endpoints.forEach { option ->
                                    Row(Modifier.fillMaxWidth().clickable {
                                        selectionExpired = false
                                        selection = option
                                    }.padding(vertical=5.dp),
                                        verticalAlignment=Alignment.CenterVertically) {
                                        RadioButton(option==selected,null)
                                        Spacer(Modifier.width(10.dp))
                                        Text(if(option==Endpoint.local) appString(R.string.local)
                                            else "${option.iface}  ·  ${option.address}\n${option.subnet}")
                                    }
                                }
                                if (selected!=Endpoint.local) Text(appString(R.string.hint),style=MaterialTheme.typography.bodySmall)
                                LanAdminOption(snapshot, ep, lanAdmin) { lanAdmin = it }
                                if (compatibility?.serverEndpoint == selected) {
                                    if (wifiOption || autoResume) {
                                        WifiResumeOption(autoResume, if (wifiOption) review else WifiReview.UNVERIFIED) { enabled ->
                                            autoResume = enabled
                                            if (enabled && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                                                != PackageManager.PERMISSION_GRANTED) {
                                                location.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                                                    Manifest.permission.ACCESS_COARSE_LOCATION))
                                            }
                                        }
                                    }
                                    Button(onClick = reviewServerStart, enabled = reviewEnabled, modifier = Modifier.fillMaxWidth()) {
                                        Text(appString(R.string.server_prepare))
                                    }
                                    if (account?.configured == false) {
                                        Text(appString(R.string.server_login), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                OutlinedButton({
                                    ServerService.begin(context,selected,port,lanAdmin)
                                    if (Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                                        permission.launch(arrayOf("android.permission.POST_NOTIFICATIONS"))
                                },enabled=compatibility?.canStartDiagnostic == true && account?.username != null,
                                    modifier=Modifier.fillMaxWidth()) {
                                    Text(appString(R.string.start))
                                }
                            }
                        }
                        Section {
                            AutostartCard(snapshot, autostart, refresh) { approvalRevision++ }
                        }
                        if (snapshot.liveSession) Section {
                            Text(appString(R.string.info),style=MaterialTheme.typography.titleMedium)
                            listOf("UDP" to snapshot.udp,"TCP" to snapshot.tcp,
                                appString(R.string.filter) to snapshot.filter,
                                appString(R.string.upstream) to snapshot.upstream,appString(R.string.web_check) to snapshot.api).forEach { (key,b) ->
                                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                                    Text(key)
                                    Text(if(b==null) "—" else appString(if(b) R.string.done else R.string.no),
                                        color=if(b==false) colors.error else colors.primary)
                                }
                            }
                            Value(R.string.count,snapshot.queries?.toString() ?: "—")
                            Value(R.string.blocked,snapshot.blocked?.toString() ?: "—")
                            if (snapshot.port == port) Value(R.string.retry,snapshot.restarts.toString())
                            Text(appString(R.string.stats),style=MaterialTheme.typography.bodySmall)
                            Text(appString(R.string.test),style=MaterialTheme.typography.bodySmall)
                        }
                        if (snapshot.api == true && snapshot.liveSession) Section {
                            Text(appString(R.string.admin),style=MaterialTheme.typography.titleMedium)
                            Text("http://127.0.0.1:8080")
                            Text(appString(R.string.detail))
                            account?.username?.let { Value(R.string.setup_name,it) }
                            if (account?.legacy == true) {
                                OutlinedButton({ showCredentials=true }) { Text(appString(R.string.password)) }
                            } else if (account?.username != null) {
                                Text(appString(R.string.login_hint),style=MaterialTheme.typography.bodySmall)
                            }
                            Button({ console=true }) { Text(appString(R.string.open)) }
                        }
                        BatteryCareCard()
                    }
                }
                if (confirmServer && !askingForNotifications && canStartServer) {
                    ConfirmServerDialog(selected, lanAdmin, autoResume, onDismiss = { confirmServer = false }) {
                        if (confirmServer && !ServerService.state.value.active) {
                            confirmServer = false
                            if (selected !in Networks.list(context)) {
                                selectionExpired = true
                                selection = Endpoint.local
                                refresh++
                            } else if (autoResume && (pinned == null || WifiTrust.read(context, selected) != pinned)) {
                                refresh++
                            } else {
                                ServerService.begin(context, selected, 53, lanAdmin, autoResume = autoResume, confirmed = pinned)
                            }
                        }
                    }
                }
                if (setupOpen && (account?.setup == true || account?.legacy == true) && !snapshot.active) {
                    val upgrade = account?.legacy == true
                    SetupDialog(onDismiss = { setupOpen = false; refresh++ }) { username, password ->
                        withContext(Dispatchers.IO) {
                            val engine = Engine(context)
                            if (upgrade) engine.replaceLegacyLogin(username,password)
                            else engine.provision(username, password)
                            true
                        }
                    }
                }
                if (showCredentials && snapshot.liveSession && snapshot.api==true && account?.legacy == true) {
                    var value by remember { mutableStateOf("…") }
                    DisposableEffect(Unit) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        onDispose {window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
                    }
                    LaunchedEffect(Unit) {
                        value = withContext(Dispatchers.IO) {
                            runCatching { Engine(context).login().takeIf { it.legacy }?.secret }.getOrNull() ?: "—"
                        }
                        delay(30000)
                        showCredentials=false
                    }
                    AlertDialog(onDismissRequest={showCredentials=false},title={Text(appString(R.string.secure))},
                        properties=androidx.compose.ui.window.DialogProperties(
                            securePolicy=androidx.compose.ui.window.SecureFlagPolicy.SecureOn),
                        text={SelectionContainer { Text(value) }},confirmButton={
                            TextButton({showCredentials=false}) {Text(appString(R.string.close))}
                        })
                }
            }
        }
    }
}

@Composable
private fun WifiResumeOption(enabled: Boolean, review: WifiReview, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(appString(R.string.wifi_option), Modifier.weight(1f).padding(end = 10.dp))
        Switch(checked = enabled, onCheckedChange = null)
    }
    Text(appString(R.string.wifi_privacy), style = MaterialTheme.typography.bodySmall)
    if (enabled) {
        val text = when (review) {
            WifiReview.CHECKING -> R.string.wifi_checking
            WifiReview.PERMISSION -> R.string.wifi_permission
            WifiReview.UNVERIFIED -> R.string.wifi_unverified
            WifiReview.CHANGED -> R.string.wifi_changed
            WifiReview.READY -> R.string.wifi_ready
        }
        val good = review == WifiReview.CHECKING || review == WifiReview.READY
        Text(appString(text), style = MaterialTheme.typography.bodyMedium,
            color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        if (!good) Text(appString(R.string.wifi_optional), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ConfirmServerDialog(
    ep: Endpoint, lanAdmin: Boolean, autoResume: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(appString(R.string.server_confirm_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${ep.iface}  ·  ${ep.address}", fontWeight = FontWeight.SemiBold)
                Text(appString(R.string.server_scope, ep.subnet))
                if (lanAdmin) Text(appString(R.string.server_https))
                if (autoResume) Text(appString(R.string.wifi_confirm))
                Text(appString(R.string.root_prompt), fontWeight = FontWeight.SemiBold)
                Text(appString(R.string.server_helper))
                Text(appString(R.string.server_router), fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { Button(onClick = onConfirm) { Text(appString(R.string.server_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(appString(R.string.setup_cancel)) } }
    )
}

@Composable
private fun Section(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.widthIn(max=620.dp).fillMaxWidth(),shape=MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
    }
}
@Composable
private fun Value(label: Int, value: String) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(appString(label))
        Text(value,fontWeight=FontWeight.SemiBold)
    }
}

internal fun sessionMessage(reason: String): Int = when {
    reason == "BOOT_WAIT" -> R.string.boot_wait
    reason.startsWith("BOOT_") -> R.string.boot_failed
    reason == "ENGINE_PRE_BIND" -> R.string.engine_pre_bind
    reason.startsWith("WIFI_") -> R.string.wifi_resume_failed
    reason.startsWith("LAN_HTTPS") -> R.string.lan_admin_unconfirmed
    reason.startsWith("API_") || reason.startsWith("HTTP_") -> R.string.session_api
    reason.startsWith("LOGIN_") || reason.startsWith("ENGINE_CREDENTIAL") -> R.string.account_locked
    reason == "ENGINE_STORAGE" -> R.string.session_storage
    reason.endsWith("CONFIG") -> R.string.session_configuration
    reason.endsWith("EADDRINUSE") -> R.string.session_port_busy
    reason.endsWith("EADDRNOTAVAIL") -> R.string.session_changed
    reason.contains("LINKER") -> R.string.compat_binary_help
    else -> R.string.session_unexpected
}
