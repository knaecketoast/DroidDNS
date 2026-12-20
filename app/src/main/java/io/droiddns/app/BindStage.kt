package io.droiddns.app

internal enum class BindStage { PENDING, WAIT, OK, TIMEOUT, FAILED;
    // Accept only whole, fixed status lines. Ignore user-controlled log content.
    fun next(line: String): BindStage = when {
        this == PENDING && line == "DROIDDNS_BIND_WAIT" -> WAIT
        this == WAIT && line == "DROIDDNS_BIND_OK" -> OK
        this == WAIT && line == "DROIDDNS_BIND_TIMEOUT" -> TIMEOUT
        (this == PENDING || this == WAIT) && line == "DROIDDNS_BIND_FAILED" -> FAILED
        else -> this
    }
}
