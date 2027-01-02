package org.skepsun.kototoro.core.logs

/** The recorder has no API accepting text, exceptions, requests or any other user-controlled payload. */
internal enum class DiagnosticEvent {
    COMIC_READER_OPEN, COMIC_READER_CLOSE, NOVEL_READER_OPEN, NOVEL_READER_CLOSE,
    CONTENT_HTTP_START, CONTENT_HTTP_END, CONTENT_HTTP_REDIRECT, CONTENT_HTTP_CLIENT_ERROR,
    CONTENT_HTTP_SERVER_ERROR, CONTENT_HTTP_OTHER, CONTENT_DNS_FAILURE, CONTENT_TIMEOUT,
    CONTENT_TLS_FAILURE, CONTENT_NETWORK_FAILURE, CONTENT_CANCELLED
}

internal class DiagnosticSession(private val nowMs: () -> Long) {
    enum class State { IDLE, RECORDING, STOPPED }
    private var state = State.IDLE
    private var sequence = 0L
    // Zero means off. Publish only after initialization under the monitor.
    // Reading this snapshot never acquires a lock; active operations recheck it under the lock.
    @Volatile private var activeToken = 0L
    private var start = 0L
    private val lines = ArrayDeque<String>()
    private var dropped = 0L
    private var duration = 0L

    @Synchronized fun begin() {
        if (status() != State.IDLE) return
        sequence++
        start = nowMs()
        state = State.RECORDING
        activeToken = sequence
    }

    @Synchronized fun status(): State {
        if (state == State.RECORDING) elapsedWhileRecording()
        return state
    }

    /** Called only under the session monitor while recording. */
    private fun elapsedWhileRecording(): Long {
        val elapsed = (nowMs() - start).coerceIn(0, MAX_MS)
        if (elapsed == MAX_MS) {
            duration = elapsed
            state = State.STOPPED
            activeToken = 0L
        }
        return elapsed
    }

    // Capture the generation before entering the monitor. In particular, an event
    // queued in generation A must never be appended to generation B.
    fun token(): Long? {
        val candidate = activeToken
        if (candidate == 0L) return null
        synchronized(this) {
            return candidate.takeIf { it == activeToken && status() == State.RECORDING }
        }
    }

    fun record(event: DiagnosticEvent) = recordActive(event, activeToken)

    fun record(event: DiagnosticEvent, token: Long?) {
        recordActive(event, token ?: return)
    }

    private fun recordActive(event: DiagnosticEvent, token: Long) {
        if (token == 0L || token != activeToken) return
        synchronized(this) {
            if (token != activeToken) return
            val delta = elapsedWhileRecording()
            if (delta == MAX_MS) return
            if (lines.size == MAX_EVENTS) {
                lines.removeFirst()
                dropped++
            }
            lines.addLast("+${delta}ms ${event.name}")
        }
    }

    @Synchronized fun stop() {
        if (state == State.RECORDING) {
            duration = elapsedWhileRecording()
            state = State.STOPPED
            activeToken = 0L
        }
    }

    @Synchronized fun clear() {
        activeToken = 0L
        lines.clear()
        duration = 0L
        dropped = 0L
        state = State.IDLE
    }

    // Once stopped, the exact same immutable text is previewed, shared or saved.
    @Synchronized fun report(build: Int, sdk: Int): String? {
        if (status() != State.STOPPED) return null
        return buildString {
            appendLine("Kototoro Android diagnostics v1")
            appendLine("build=$build sdk=$sdk duration_ms=$duration omitted=$dropped")
            for (line in lines) appendLine(line)
        }
    }

    companion object {
        const val MAX_MS = 10 * 60_000L
        const val MAX_EVENTS = 256
    }
}

internal val appDiagnostics = DiagnosticSession { android.os.SystemClock.elapsedRealtime() }
