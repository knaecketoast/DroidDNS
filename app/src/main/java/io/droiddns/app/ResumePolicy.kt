package io.droiddns.app

/** Re-association may replace the Android handle, never the approved route. */
internal fun Endpoint.sameRoute(old: Endpoint) =
    Port53.eligible(this) && copy(handle = old.handle) == old && Port53.eligible(old)

internal fun Snapshot.canPause(session: ServerSession) =
    autoResume && port == 53 && session.endpoint == endpoint && session.transport == ServerTransport.WIFI &&
        phase in setOf(Phase.CHECKING, Phase.HEALTHY, Phase.DEGRADED)

internal fun Snapshot.paused() = Snapshot(
    phase = Phase.PAUSED, endpoint = endpoint, port = port, started = started, reason = "WIFI_WAIT",
    lanAdmin = lanAdmin, autoResume = true, restarts = restarts
)
