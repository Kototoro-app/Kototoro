package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.flow.MutableStateFlow

/** Host-owned, explicit failure; never interpreted as an empty list, missing metadata or a bad alternate URL. */
class LNReaderResourceLimitException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    companion object {
        fun find(error: Throwable): LNReaderResourceLimitException? =
            generateSequence(error) { it.cause }.take(16).filterIsInstance<LNReaderResourceLimitException>().firstOrNull()
    }
}

/**
 * Staged real-Cheerio operation admission. Only the platform may create this budget after reserving the
 * corresponding engine heap and host ingress allowance. The default compatibility backend has no such budget.
 * The tests also exercise it with synthetic inputs on platform engines.
 *
 * The retained response limit covers simultaneous pending/completed responses (until JS takes the response),
 * not only the HTTP calls running at the moment. Byte accounting is cumulative across all pages in this operation.
 */
class LNReaderResourceBudget(val heapMiB: Int) {
    init {
        require(heapMiB in setOf(64, 96, 128))
    }

    val maxResponseBytes: Long = (if (heapMiB == 64) 2L else 4L) * MIB
    val maxEnvelopeChars: Long = maxResponseBytes * 3
    private val maxIngressBytes = heapMiB * MIB

    private data class State(
        val outstanding: Set<String> = emptySet(),
        val requests: Int = 0,
        val ingress: Long = 0,
        val failure: LNReaderResourceLimitException? = null,
    )

    private val state = MutableStateFlow(State())

    fun fail(error: LNReaderResourceLimitException): LNReaderResourceLimitException {
        while (true) {
            val previous = state.value
            previous.failure?.let { return it }
            if (state.compareAndSet(previous, previous.copy(failure = error))) return error
        }
    }

    fun throwIfFailed() {
        state.value.failure?.let { throw it }
    }

    fun beginRequest(id: String, inputChars: Long = 0) {
        if (inputChars > maxEnvelopeChars || id.length > 128) {
            throw fail(LNReaderResourceLimitException("LNReader request exceeds the staged resource budget"))
        }
        while (true) {
            val previous = state.value
            previous.failure?.let { throw it }
            if (id in previous.outstanding || previous.outstanding.size >= MAX_OUTSTANDING ||
                previous.requests >= MAX_REQUESTS
            ) {
                throw fail(LNReaderResourceLimitException("LNReader exceeded its staged concurrent/request budget"))
            }
            if (state.compareAndSet(previous, previous.copy(
                    outstanding = previous.outstanding + id,
                    requests = previous.requests + 1,
                ))) return
        }
    }

    /** Check decompressed response size before construction of text/base64/JSON; HTTP also checks before reading. */
    fun acceptResponse(bytes: Long) {
        if (bytes < 0 || bytes > maxResponseBytes) {
            throw fail(LNReaderResourceLimitException("LNReader response exceeds the staged $maxResponseBytes-byte limit"))
        }
        while (true) {
            val previous = state.value
            previous.failure?.let { throw it }
            if (bytes > maxIngressBytes - previous.ingress) {
                throw fail(LNReaderResourceLimitException("LNReader operation exceeded its total ingress budget"))
            }
            if (state.compareAndSet(previous, previous.copy(ingress = previous.ingress + bytes))) return
        }
    }

    fun checkEnvelope(chars: Int) = checkEnvelope(chars.toLong())

    fun checkEnvelope(chars: Long) {
        if (chars > maxEnvelopeChars) {
            throw fail(LNReaderResourceLimitException("LNReader response envelope exceeds its staged resource budget"))
        }
        throwIfFailed()
    }

    /** Only after JS has taken the response, not when the network request completed. */
    fun consumed(id: String) {
        while (true) {
            val previous = state.value
            if (id !in previous.outstanding) return
            if (state.compareAndSet(previous, previous.copy(outstanding = previous.outstanding - id))) return
        }
    }

    companion object {
        private const val MIB = 1024L * 1024L
        private const val MAX_OUTSTANDING = 2
        // Merged chapter pagination supports 500 pages; permit up to two fetches per page and initial setup.
        private const val MAX_REQUESTS = 1024
    }
}
