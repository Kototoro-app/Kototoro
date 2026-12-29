package org.skepsun.kototoro.sourcescore.domain

/** What a source serves, as the score service names it. The community features' `comic` is `manga` here. */
enum class SourceMedium(val wire: String) {
    MANGA("manga"),
    NOVEL("novel"),
    VIDEO("video"),
    ;

    companion object {
        fun ofWire(wire: String?): SourceMedium? = entries.firstOrNull { it.wire == wire }
    }
}

/** The operations a source is judged by. [weight] is the operation's share of the stability score. */
enum class SourceOp(val wire: String, val weight: Double) {
    SEARCH("search", 0.25),
    DETAILS("details", 0.30),
    CHAPTERS("chapters", 0.10),
    CONTENT("content", 0.35),
    ;

    companion object {
        fun ofWire(wire: String?): SourceOp? = entries.firstOrNull { it.wire == wire }
    }
}

/** How one operation ended. An outcome that says nothing about the source is never reported at all. */
enum class SourceProbeOutcome {
    /** A usable answer. */
    OK,

    /** The source answered normally with nothing in it; also counted as an answer. */
    EMPTY,

    /** A failure that is the source's own. */
    FAIL,

    /** Ended at a browser verification. Not a [FAIL], so one verification is not punished twice. */
    CHALLENGE,

    /**
     * The source could not be reached, which is as likely the reader's own network. It counts as [FAIL] only when
     * another source answered around the same time.
     */
    UNREACHABLE,
}

/** One finished operation. It names no work, address or query; [latencyMillis] is null when nothing was timed. */
data class SourceProbeEvent(
    val source: String,
    val contentType: String,
    val op: SourceOp,
    val outcome: SourceProbeOutcome,
    val latencyMillis: Long? = null,
)

/** Takes finished operations. Implementations never block, suspend or throw. */
fun interface SourceProbeSink {
    fun record(event: SourceProbeEvent)
}
