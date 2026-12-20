package io.droiddns.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.*
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors

enum class Phase { OFF, STARTING, CHECKING, HEALTHY, DEGRADED, RESTARTING, PAUSED, STOPPING, FAILED }
data class Snapshot(
    val phase: Phase = Phase.OFF,
    val endpoint: Endpoint = Endpoint.local,
    val port: Int = 0,
    val udp: Boolean? = null,
    val tcp: Boolean? = null,
    val filter: Boolean? = null,
    val upstream: Boolean? = null,
    val api: Boolean? = null,
    val queries: Long? = null,
    val blocked: Long? = null,
    val started: Long = 0,
    val restarts: Int = 0,
    val reason: String = "",
    val failureDetail: String? = null,
    val lanAdmin: Boolean = false,
    val lanFingerprint: String? = null,
    val autoResume: Boolean = false
) {
    val active get() = phase != Phase.OFF && phase != Phase.FAILED
}

internal enum class ServerTransport { LOCAL, WIFI, ETHERNET }

internal data class ServerSession(val token: Int, val endpoint: Endpoint, val transport: ServerTransport) {
    fun accepts(current: Int, state: Snapshot, handle: Long) =
        token == current && state.active && state.phase != Phase.STOPPING &&
            endpoint != Endpoint.local && endpoint == state.endpoint && endpoint.handle == handle

    fun matches(available: List<Endpoint>, actual: ServerTransport?) =
        endpoint in available && actual == transport
}

class ServerService : Service() {
    companion object {
        val state = MutableStateFlow(Snapshot())
        private const val STOP = "io.droiddns.app.STOP"
        private const val START = "io.droiddns.app.START"
        private const val BOOT = "io.droiddns.app.BOOT"

        internal fun afterBoot(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java).setAction(BOOT))
        }

        internal fun refreshNote(ctx: Context) {
            if (!state.value.active) return
            runCatching {
                val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
                if (manager.areNotificationsEnabled()) manager.notify(1, buildNote(ctx))
            }
        }

        private fun buildNote(ctx: Context): Notification {
            val text = LanguageStore.localized(ctx)
            val launch = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(ctx, 1, Intent(ctx, ServerService::class.java)
                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
            val status = if (state.value.reason == "BOOT_WAIT") R.string.boot_wait else R.string.supervision
            val stopText = if (BootApproval.enabled(ctx)) R.string.boot_stop else R.string.stop
            return Notification.Builder(ctx, "dns").setContentTitle(text.getString(R.string.brand))
                .setContentText(text.getString(status)).setSmallIcon(R.drawable.ic_shield)
                .setContentIntent(launch).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, text.getString(stopText), stop).build()).build()
        }

        private fun transport(caps: NetworkCapabilities): ServerTransport? {
            if (!Networks.lanTransport(caps)) return null
            val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            return when {
                wifi && !ethernet -> ServerTransport.WIFI
                ethernet && !wifi -> ServerTransport.ETHERNET
                else -> null
            }
        }

        @Suppress("DEPRECATION")
        private fun transport(ctx: Context, ep: Endpoint): ServerTransport? {
            if (ep == Endpoint.local) return ServerTransport.LOCAL
            return runCatching {
                val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
                val network = cm.allNetworks.singleOrNull { it.networkHandle == ep.handle }
                    ?: return@runCatching null
                cm.getNetworkCapabilities(network)?.let { transport(it) }
            }.getOrNull()
        }

        private var pendingTrust: Pair<String, WifiTrust>? = null

        internal fun begin(ctx: Context, ep: Endpoint, port: Int, lanAdmin: Boolean = false,
                           autoResume: Boolean = false, confirmed: WifiTrust? = null) {
            val ticket = java.util.UUID.randomUUID().toString()
            pendingTrust = if (autoResume && port == 53)
                confirmed?.let { ticket to it } else null
            val intent = Intent(ctx, ServerService::class.java).setAction(START)
                .putExtra("autoResume",autoResume).putExtra("ticket",ticket)
                .putExtra("lanAdmin",lanAdmin)
                .putExtra("address",ep.address).putExtra("subnet",ep.subnet)
                .putExtra("iface",ep.iface).putExtra("transport",transport(ctx, ep)?.name)
                .putExtra("handle",ep.handle).putExtra("port",port)
            ctx.startForegroundService(intent)
        }
        fun end(ctx: Context) { ctx.startService(Intent(ctx, ServerService::class.java).setAction(STOP)) }
    }

    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val engine by lazy { Engine(applicationContext) }
    private var loop: Job? = null
    @Volatile private var generation = 0
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var bootStarting = false
    private val batteryAlerts by lazy { BatteryAlerts(applicationContext) }
    private var trusted: WifiTrust? = null

    private fun current(session: ServerSession): Boolean = runCatching {
        val ep = session.endpoint
        val available = if (ep == Endpoint.local) listOf(Endpoint.local) else Networks.list(this)
        session.matches(available, transport(this, ep))
    }.getOrDefault(false)

    // Each registration belongs to one generation. Android delivers callbacks on
    // main, in order. Never query ConnectivityManager for a snapshot inside one.
    private fun watch(session: ServerSession): Deferred<Unit> {
        val ready = CompletableDeferred<Unit>()
        if (session.endpoint == Endpoint.local) {
            ready.complete(Unit)
            return ready
        }
        val cm = checkNotNull(getSystemService(ConnectivityManager::class.java))
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val observer = object : ConnectivityManager.NetworkCallback() {
            private var linkConfirmed = false
            private var transportConfirmed = false

            private fun relevant(network: Network) =
                session.accepts(generation, state.value, network.networkHandle)

            private fun confirm(valid: () -> Boolean) {
                if (!runCatching { Networks.lanAllowed(this@ServerService) && valid() }.getOrDefault(false)) {
                    lost(session, "NETWORK_CHANGED")
                } else if (linkConfirmed && transportConfirmed) ready.complete(Unit)
            }

            override fun onLost(network: Network) {
                if (relevant(network)) lost(session, "NETWORK_LOST")
            }

            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                if (!relevant(network)) return
                linkConfirmed = true
                confirm { Networks.matches(session.endpoint, network, link) }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!relevant(network)) return
                transportConfirmed = true
                confirm { transport(caps) == session.transport }
            }
        }
        cm.registerNetworkCallback(request, observer, Handler(mainLooper))
        callback = observer
        return ready
    }

    private fun unwatch() {
        val old = callback ?: return
        callback = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(old) }
    }

    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)!!
        notifications.createNotificationChannel(NotificationChannel("dns", "DNS", NotificationManager.IMPORTANCE_LOW))
        var lastLanguage = LanguageStore.current.value
        foreground(false)
        batteryAlerts.start()
        scope.launch(Dispatchers.Main.immediate) {
            LanguageStore.current.collect { language ->
                if (language == lastLanguage) return@collect
                lastLanguage = language
                batteryAlerts.languageChanged()
                refreshNote(this@ServerService)
            }
        }
    }

    private fun foreground(wifi: Boolean) {
        val note = buildNote(this)
        if (Build.VERSION.SDK_INT < 29) {
            startForeground(1,note)
            return
        }
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val location = if (wifi) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        startForeground(1,note,base or location)
    }

    // Only the private receiver can request this path. Never accept a network or port in the broadcast.
    private fun startAfterBoot(): Int {
        if (state.value.active || !BootApproval.enabled(this)) {
            if (!state.value.active) stopSelf()
            return START_NOT_STICKY
        }
        val token = ++generation
        pendingTrust = null
        state.value = Snapshot(phase = Phase.STARTING, port = 53, reason = "BOOT_WAIT")
        refreshNote(this)
        loop = scope.launch {
            try {
                LanguageStore.load(this@ServerService)
                if (!BootApproval.claim(this@ServerService)) {
                    withContext(Dispatchers.Main) { if (token == generation) shutdown() }
                    return@launch
                }
                check(LanguageStore.current.value != null &&
                    BootPrerequisites.allowed(this@ServerService)) { "BOOT_CHECK" }
                withContext(Dispatchers.Main.immediate) {
                    ensureActive()
                    check(token == generation) { "BOOT_CHECK" }
                    runCatching { foreground(true) }.getOrElse { error("BOOT_CHECK") }
                }
                val (ep, grant) = waitForBootNetwork(token)
                ensureActive()
                val https = BootApproval.https(this@ServerService)
                check(bootAuthorized(grant, https)) { "BOOT_CHECK" }
                val session = ServerSession(token, ep, ServerTransport.WIFI)
                withContext(Dispatchers.Main.immediate) {
                    ensureActive()
                    if (token != generation) return@withContext
                    check(current(session) && BootApproval.enabled(this@ServerService)) { "BOOT_CHECK" }
                    runSession(session, 53, https, true, grant, boot = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val reason = if (code(e) == "BOOT_TIMEOUT") "BOOT_TIMEOUT" else "BOOT_CHECK"
                withContext(Dispatchers.Main) { if (token == generation) shutdown(reason) }
            }
        }
        return START_NOT_STICKY
    }

    private fun bootAuthorized(pin: WifiTrust, https: Boolean) =
        BootPrerequisites.allowed(this) && BootApproval.matches(this, pin) && BootApproval.https(this) == https

    private suspend fun waitForBootNetwork(token: Int): Pair<Endpoint, WifiTrust> {
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = startedAt + 300_000L
        val radio = WifiDiscovery()
        try {
            val samples = BootNetworkCheck()
            while (token == generation && SystemClock.elapsedRealtime() < deadline) {
                currentCoroutineContext().ensureActive()
                check(BootApproval.enabled(this) && BootPrerequisites.allowed(this)) { "BOOT_CHECK" }
                val ep = runCatching { Networks.list(this).singleOrNull { WifiTrust.isWifi(this, it) } }.getOrNull()
                if (ep == null) radio.checkConnection(this, SystemClock.elapsedRealtime() - startedAt)
                val pin = ep?.let { WifiTrust.read(this, it) }
                // During boot, Wi-Fi association and DHCP may race, or an AP may change.
                // Never use a partial or stale route, even during the last second of the wait.
                val authorized = pin != null && BootApproval.matches(this, pin)
                if (samples.observe(ep, pin, authorized)) return checkNotNull(ep) to checkNotNull(pin)
                delay(2_000)
            }
            error("BOOT_TIMEOUT")
        } finally {
            radio.close()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == BOOT) {
            if (!state.value.active) bootStarting = true
            return startAfterBoot()
        }
        if (intent?.action != START) {
            if (intent?.action == STOP) {
                BootApproval.clear(this)
                BootPrerequisites.dismiss(this)
            }
            bootStarting = false
            shutdown()
            return START_NOT_STICKY
        }
        bootStarting = false
        BootPrerequisites.dismiss(this)
        val port = intent.getIntExtra("port",0)
        val lanAdmin = intent.getBooleanExtra("lanAdmin",false)
        val auto = intent.getBooleanExtra("autoResume",false)
        val grant = pendingTrust?.takeIf { it.first == intent.getStringExtra("ticket") }?.second
        pendingTrust = null
        trusted = null
        val token = ++generation
        loop?.cancel()
        unwatch()
        val session = runCatching {
            val ep = Endpoint(
                requireNotNull(intent.getStringExtra("address")), requireNotNull(intent.getStringExtra("subnet")),
                requireNotNull(intent.getStringExtra("iface")), intent.getLongExtra("handle",-1)
            )
            val kind = ServerTransport.valueOf(requireNotNull(intent.getStringExtra("transport")))
            ServerSession(token, ep, kind)
        }.getOrNull()
        if (session == null || (port != 8053 && (port != 53 || !Port53.eligible(session.endpoint))) ||
            (lanAdmin && session.endpoint == Endpoint.local) || !current(session)) {
            shutdown("NETWORK_CHANGED")
            return START_NOT_STICKY
        }
        val ep = session.endpoint
        if (auto && (port != 53 || session.transport != ServerTransport.WIFI || grant == null ||
                !WifiTrust.permitted(this) || runCatching { foreground(true) }.isFailure ||
                WifiTrust.read(this, ep) != grant)) {
            shutdown("WIFI_UNVERIFIED")
            return START_NOT_STICKY
        }
        runSession(session, port, lanAdmin, auto, grant, boot = false)
        return START_NOT_STICKY
    }

    private fun runSession(session: ServerSession, port: Int, lanAdmin: Boolean,
                           auto: Boolean, grant: WifiTrust?, boot: Boolean) {
        val ep = session.endpoint
        val token = session.token
        trusted = grant.takeIf { auto }
        state.value = Snapshot(Phase.STARTING,ep,port,lanAdmin=lanAdmin,autoResume=auto)
        if (boot) refreshNote(this)
        val ready = runCatching { watch(session) }.getOrElse {
            shutdown("NETWORK_CHANGED")
            return
        }
        loop = scope.launch {
            var attempt: RootBinder? = null
            try {
                engine.stop()
                check(withTimeoutOrNull(8_000L) { ready.await() } != null) { "NETWORK_CHANGED" }
                var retries = 0
                var failures = 0
                while (isActive && token == generation) {
                    check(current(session)) { "NETWORK_CHANGED" }
                    ensureActive()
                    val binder = if (port == 53) {
                        check(!engine.needsSetup() && !engine.login().legacy &&
                            Networks.check(ep, 53).allowsHelper) { "BIND_UNAVAILABLE" }
                        RootBinder.prepare(this@ServerService,ep).also { attempt = it }
                    } else null
                    ensureActive()
                    check(current(session)) { "NETWORK_CHANGED" }
                    if (auto) check(grant != null && WifiTrust.read(this@ServerService,ep) == grant) { "WIFI_UNVERIFIED" }
                    if (boot) check(bootAuthorized(checkNotNull(grant), lanAdmin)) { "BOOT_CHECK" }
                    engine.start(ep.address,ep.subnet,port,lanAdmin,ep.iface.takeIf { port == 53 },auto,
                        language = checkNotNull(LanguageStore.current.value).tag)
                    if (binder != null) awaitBinding(session, binder, if (boot) grant else null, lanAdmin)
                    ensureActive()
                    check(current(session)) { "NETWORK_CHANGED" }
                    if (auto) {
                        monitorWifi(session, checkNotNull(grant))
                        return@launch
                    }
                    val at = SystemClock.elapsedRealtime()
                    publish(token,Snapshot(Phase.CHECKING,ep,port,started=at,restarts=retries,lanAdmin=lanAdmin))
                    delay(1600)
                    while (isActive && token == generation && engine.isAlive()) {
                        check(current(session)) { "NETWORK_CHANGED" }
                        // DNS/API timeouts must not block engine.stop() on the single lifecycle worker.
                        val previous = state.value
                        val snap = withContext(Dispatchers.IO) { health(previous) }
                        publish(token,snap)
                        if (!engine.isAlive()) break
                        if (snap.phase == Phase.HEALTHY) {
                            failures = 0
                            if (SystemClock.elapsedRealtime()-at > 300000) retries = 0
                        } else if (snap.udp == false && snap.tcp == false && ++failures >= 3) break
                        // A broken upstream does not warrant a restart.
                        repeat(if (snap.phase == Phase.HEALTHY) 60 else 5) {
                            if (engine.isAlive()) delay(1000)
                            if (ep != Endpoint.local) check(Networks.lanAllowed(this@ServerService)) { "NETWORK_CHANGED" }
                        }
                    }
                    ensureActive()
                    val reason = if (engine.isAlive()) "DNS_TIMEOUT" else engine.diagnostic()
                    // Keep the failure evidence until shutdown. Starting a new
                    // bind after failure requires fresh local authorization.
                    if (port == 53) error(if (reason == "DNS_TIMEOUT") reason else "BIND_FAILED")
                    engine.stop()
                    check(retries < 4) { reason }
                    retries++
                    failures = 0
                    publish(token,Snapshot(Phase.RESTARTING,ep,port,restarts=retries,reason=reason,lanAdmin=lanAdmin))
                    delay(1000L shl retries)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val original = code(e)
                val binder = attempt
                val failure = if (original == "BIND_FAILED" && binder != null) {
                    val stage = engine.bindStage()
                    val helper = if (binder.used) binder.exitCode?.toString() ?: "?" else "–"
                    val status = engine.diagnostic()
                    val message = bindFailureReason(status, binder.exitCode, binder.used)
                    message to "$stage · $helper · $status"
                } else original to null
                withContext(Dispatchers.Main) {
                    if (token == generation) shutdown(failure.first, failure.second)
                }
            }
        }
    }

    // Called on the main thread. Retire the old callback generation before
    // dispatching the pause, even when a health check is still in flight.
    private fun lost(session: ServerSession, reason: String) {
        if (session.token != generation) return
        val before = state.value
        val grant = trusted
        if (grant == null || !before.canPause(session)) {
            shutdown(reason)
            return
        }
        val token = ++generation
        loop?.cancel()
        unwatch()
        state.value = before.paused()
        loop = scope.launch {
            try {
                engine.pauseTraffic(true)
                val next = waitForWifi(token, before.endpoint, grant)
                val ready = withContext(Dispatchers.Main.immediate) {
                    if (token != generation) throw CancellationException("session replaced")
                    state.value = state.value.copy(endpoint = next.endpoint)
                    watch(next)
                }
                check(withTimeoutOrNull(8_000L) { ready.await() } != null) { "WIFI_CHANGED" }
                ensureActive()
                check(token == generation && current(next) &&
                    WifiTrust.read(this@ServerService,next.endpoint) == grant) { "WIFI_CHANGED" }
                engine.pauseTraffic(false)
                monitorWifi(next,grant)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val error = code(e).takeIf { it == "WIFI_CHANGED" || it == "WIFI_UNVERIFIED" ||
                    it.startsWith("WIFI_PAUSE_") || it.startsWith("WIFI_RESUME_") || it == "WIFI_ENGINE_EXIT"
                } ?: "RESUME_FAILED"
                withContext(Dispatchers.Main) { if (token == generation) shutdown(error) }
            }
        }
    }

    private suspend fun waitForWifi(token: Int, previous: Endpoint, grant: WifiTrust): ServerSession {
        val startedAt = SystemClock.elapsedRealtime()
        val radio = if (BootApproval.matches(this, grant)) WifiDiscovery() else null
        try {
            var confirmed: Endpoint? = null
            while (token == generation) {
                delay(2_000)
                check(engine.isAlive()) { "WIFI_ENGINE_EXIT" }
                check(Networks.lanAllowed(this) && WifiTrust.permitted(this)) { "WIFI_UNVERIFIED" }
                val candidates = Networks.list(this).filter { Port53.eligible(it) && it.iface == previous.iface }
                val candidate = candidates.singleOrNull { it.sameRoute(previous) }
                if (candidate == null) {
                    check(candidates.isEmpty()) { "WIFI_CHANGED" }
                    if (radio != null && BootApproval.enabled(this)) {
                        radio.checkConnection(this, SystemClock.elapsedRealtime() - startedAt)
                    }
                    confirmed = null
                    continue
                }
                val pin = WifiTrust.read(this, candidate)
                if (pin == null) {
                    // DHCP and association can complete before Android discloses the AP.
                    confirmed = null
                    continue
                }
                check(pin == grant) { "WIFI_CHANGED" }
                if (confirmed == candidate) return ServerSession(token, candidate, ServerTransport.WIFI)
                confirmed = candidate
            }
            throw CancellationException("session replaced")
        } finally {
            radio?.close()
        }
    }

    private suspend fun monitorWifi(session: ServerSession, grant: WifiTrust) {
        val token = session.token
        val before = state.value
        val at = before.started.takeIf { it > 0 } ?: SystemClock.elapsedRealtime()
        publish(token, before.copy(phase=Phase.CHECKING, started=at, reason=""))
        var failures = 0
        var next = SystemClock.elapsedRealtime() + 1_500L
        while (token == generation) {
            currentCoroutineContext().ensureActive()
            check(engine.isAlive()) { "RESUME_FAILED" }
            if (!current(session) || WifiTrust.read(this,session.endpoint) != grant) {
                withContext(Dispatchers.Main.immediate) { lost(session, "WIFI_CHANGED") }
                return
            }
            if (SystemClock.elapsedRealtime() >= next) {
                val previous = state.value
                val snap = withContext(Dispatchers.IO) { health(previous) }
                publish(token,snap)
                failures = if (snap.udp == false && snap.tcp == false) failures + 1 else 0
                check(failures < 3) { "RESUME_FAILED" }
                next = SystemClock.elapsedRealtime() + if (snap.phase == Phase.HEALTHY) 60_000L else 5_000L
            }
            delay((next - SystemClock.elapsedRealtime()).coerceIn(250L, 5_000L))
        }
    }

    private suspend fun awaitBinding(session: ServerSession, binder: RootBinder, bootGrant: WifiTrust?, https: Boolean) {
        var waiting = false
        val deadline = SystemClock.elapsedRealtime() + 50_000L
        while (session.token == generation) {
            currentCoroutineContext().ensureActive()
            check(current(session)) { "NETWORK_CHANGED" }
            val stage = engine.bindStage()
            when (stage) {
                BindStage.OK -> {
                    check(waiting && engine.isAlive()) { "BIND_FAILED" }
                    return
                }
                BindStage.WAIT -> if (!waiting) {
                    waiting = true
                    publish(session.token, state.value.copy(reason = "BIND_WAIT"))
                    binder.bind {
                        check(session.token == generation && current(session) &&
                            (trusted == null || WifiTrust.read(this,session.endpoint) == trusted)) { "NETWORK_CHANGED" }
                        if (bootGrant != null) check(bootAuthorized(bootGrant, https)) { "BOOT_CHECK" }
                        BindRequest.checkPeer(engine.bindStage(),engine.isAlive())
                    }
                }
                BindStage.TIMEOUT -> error("BIND_TIMEOUT")
                BindStage.FAILED -> error("BIND_FAILED")
                BindStage.PENDING -> Unit
            }
            if (!engine.isAlive()) {
                // Drain the final status line after process termination.
                delay(100)
                error(if (engine.bindStage() == BindStage.TIMEOUT) "BIND_TIMEOUT" else "BIND_FAILED")
            }
            check(SystemClock.elapsedRealtime() < deadline) { "BIND_TIMEOUT" }
            delay(250)
        }
        throw CancellationException("session replaced")
    }

    private fun CoroutineScope.health(prev: Snapshot): Snapshot {
        val port = prev.port
        fun query(tcp: Boolean, domain: String): Boolean {
            ensureActive()
            val host = if (port == 53) prev.endpoint.address else "127.0.0.1"
            return DnsCheck.test(host,port,tcp,domain)
        }
        val udp = query(false,"ok.test")
        val tcp = query(true,"ok.test")
        val filtered = udp && query(false,"blocked.test")
        val up = udp && query(false,"example.org")
        ensureActive()
        val api = runCatching { engine.api("/control/status") }
        val status = api.getOrNull()
        val ok = status?.optBoolean("running") == true && !status.optBoolean("dhcp_available", true)
        ensureActive()
        val stats = if (ok) runCatching { engine.api("/control/stats") }.getOrNull() else null
        ensureActive()
        val fingerprint = if (ok && prev.lanAdmin) runCatching {
            LanAdminCheck.verify(applicationContext, prev.endpoint)
        }.getOrNull() else null
        val adminOk = !prev.lanAdmin || fingerprint != null
        return prev.copy(phase=if (udp && tcp && filtered && up && ok && adminOk) Phase.HEALTHY else Phase.DEGRADED,
            lanFingerprint=fingerprint,
            udp=udp,tcp=tcp,filter=filtered,upstream=up,api=ok,
            queries=stats?.optLong("num_dns_queries",-1)?.takeIf { it >= 0 },
            blocked=stats?.optLong("num_blocked_filtering",-1)?.takeIf { it >= 0 },
            reason=api.exceptionOrNull()?.let { code(it) } ?: when {
                !ok -> "API_STATUS"
                !adminOk -> "LAN_HTTPS"
                else -> ""
            })
    }

    private fun code(e: Throwable) = e.message?.takeIf { it.matches(Regex("[A-Z_0-9 ]{1,56}")) }
        ?: e.javaClass.simpleName

    private suspend fun publish(token: Int, snapshot: Snapshot): Unit = withContext(Dispatchers.Main.immediate) {
        if (token != generation) return@withContext
        // A successful socket handoff does not yet prove the engine answers DNS.
        if (bootStarting && snapshot.bootDnsReady) {
            bootStarting = false
            BootPrerequisites.dismiss(this@ServerService)
        }
        state.value = snapshot
        if (BuildConfig.DEBUG) Log.i("DroidDNS", "${snapshot.phase} udp=${snapshot.udp} tcp=${snapshot.tcp} filter=${snapshot.filter} upstream=${snapshot.upstream} api=${snapshot.api} ${snapshot.reason}")
    }
    private fun shutdown(reason: String = "", detail: String? = null) {
        if (bootStarting && reason.isNotBlank()) BootPrerequisites.notifyFailure(this)
        bootStarting = false
        val token = ++generation
        trusted = null
        loop?.cancel()
        unwatch()
        state.value = state.value.copy(phase=Phase.STOPPING)
        scope.launch {
            val error = runCatching { engine.stop() }.exceptionOrNull()?.let { code(it) } ?: reason
            withContext(Dispatchers.Main) {
                if (token == generation) {
                    publish(token,Snapshot(if (error.isBlank()) Phase.OFF else Phase.FAILED,reason=error,failureDetail=detail))
                    stopSelf()
                }
            }
        }
    }
    override fun onDestroy() {
        batteryAlerts.stop()
        ++generation
        trusted = null
        unwatch()
        scope.cancel()
        worker.executor.execute { runCatching { engine.stop() } }
        worker.close()
        if (state.value.active) state.value = Snapshot()
        super.onDestroy()
    }
}
