package org.skepsun.kototoro.sourcescore

import okio.IOException
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceErrorCode
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourceRateLimitException
import org.skepsun.kototoro.core.source.SourceRemoteException
import org.skepsun.kototoro.core.source.SourceUnavailableException
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a failure says about the source, from the types shared by every host. Null means nothing, and is preferred when
 * in doubt: a lost sample costs little, a wrong failure pushes a good source down. A host that knows its extension
 * libraries' own exceptions asks them first and falls back to this.
 */
object SourceFailureAttribution {

    private const val MAX_DEPTH = 16

    /** One missing work, not a broken source. The libraries name the status only in their messages. */
    private val HTTP_GONE = Regex("""(?:HTTP error|Status=|status code:?|HTTP)\s*(?:404|410)\b""", RegexOption.IGNORE_CASE)

    fun outcomeOf(error: Throwable): SourceProbeOutcome? {
        val chain = generateSequence(error) { current -> current.cause?.takeIf { it !== current } }.take(MAX_DEPTH).toList()
        if (chain.any { it is CancellationException }) return null
        if (chain.any { it is SourceChallengeException || it.remoteCode == SourceErrorCode.CHALLENGE_REQUIRED }) {
            return SourceProbeOutcome.CHALLENGE
        }
        if (SourceRateLimitException.find(error) != null) return null
        if (chain.any { it.message?.let(HTTP_GONE::containsMatchIn) == true }) return null
        if (chain.any(::isHostProblem)) return null
        // A transport reports a parse failure and a dead network alike.
        if (chain.any { it is IOException || it.remoteCode == SourceErrorCode.RUNTIME_FAILURE }) {
            return SourceProbeOutcome.UNREACHABLE
        }
        return SourceProbeOutcome.FAIL
    }

    private fun isHostProblem(error: Throwable): Boolean = when (error) {
        is SourceUnavailableException, is SourceInvalidArgumentException, is SourceOperationUnsupportedException,
        is UnsupportedOperationException,
        // Linkage failures, missing host classes and unimplemented host APIs.
        is Error,
        -> true
        is SourceRemoteException -> error.error.code != SourceErrorCode.RUNTIME_FAILURE
        else -> false
    }

    private val Throwable.remoteCode: SourceErrorCode? get() = (this as? SourceRemoteException)?.error?.code
}
