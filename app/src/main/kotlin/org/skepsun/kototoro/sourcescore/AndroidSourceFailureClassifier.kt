package org.skepsun.kototoro.sourcescore

import android.database.sqlite.SQLiteFullException
import coil3.network.HttpException as CoilHttpException
import eu.kanade.tachiyomi.network.HttpException as MihonHttpException
import org.jsoup.HttpStatusException
import org.skepsun.kototoro.core.exceptions.CloudFlareException
import org.skepsun.kototoro.core.exceptions.IncompatiblePluginException
import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import org.skepsun.kototoro.core.exceptions.MissingPluginHostClassesException
import org.skepsun.kototoro.core.exceptions.ProxyConfigException
import org.skepsun.kototoro.core.exceptions.StorageWriteException
import org.skepsun.kototoro.core.exceptions.UnsupportedSourceException
import org.skepsun.kototoro.parsers.exception.AuthRequiredException
import org.skepsun.kototoro.parsers.exception.ContentUnavailableException
import org.skepsun.kototoro.parsers.exception.NotFoundException
import org.skepsun.kototoro.parsers.exception.TooManyRequestExceptions
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException
import org.koitharu.kotatsu.parsers.exception.AuthRequiredException as LegacyAuthRequiredException
import org.koitharu.kotatsu.parsers.exception.ContentUnavailableException as LegacyContentUnavailableException
import org.koitharu.kotatsu.parsers.exception.NotFoundException as LegacyNotFoundException
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions as LegacyTooManyRequestExceptions

/**
 * Android's edition of §4.4 failure attribution. Walks the cause chain and answers what one failed source operation
 * says about the source; null means drop the sample. Being unsure is always answered with null rather than a failure
 * that could push a good source down.
 */
object AndroidSourceFailureClassifier {

    private const val MAX_DEPTH = 16

    private val GONE_IN_MESSAGE = Regex(
        """(?:HTTP error|Status=|status code:?|HTTP)\s*(?:404|410)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val RATE_LIMITED_IN_MESSAGE = Regex(
        """(?:HTTP error|Status=|status code:?|HTTP)\s*429\b""",
        RegexOption.IGNORE_CASE,
    )
    private val NO_SPACE = Regex("""no space left|ENOSPC|disk full""", RegexOption.IGNORE_CASE)
    private val CERT_TIME = Regex("""certificate.*(expired|not yet valid)|not yet valid.*certificate""", RegexOption.IGNORE_CASE)

    /** Whether [classify] needs to be told if the source may be waiting for a login. */
    fun mayBeLoginWall(error: Throwable): Boolean = causeChain(error).any { it is InteractiveActionRequiredException }

    /**
     * [isNetworkVerified] must come from the system itself and be false when in doubt: without it no transport error
     * is blamed on the source.
     */
    fun classify(
        error: Throwable,
        isNetworkVerified: Boolean,
        mayRequireLogin: Boolean = false,
    ): SourceProbeOutcome? {
        val chain = causeChain(error)

        // 1. Cancellation is the caller's, never the source's.
        if (chain.any { it is CancellationException }) return null

        // 3. Login, age verification: not an answer about source health.
        if (chain.any {
                it is AuthRequiredException || it is LegacyAuthRequiredException || httpCode(it) == 401
            }
        ) return null

        // 4. Browser verification / challenge, unless it may as well have been a login wall.
        if (chain.any { it is CloudFlareException }) return SourceProbeOutcome.CHALLENGE
        if (chain.any { it is InteractiveActionRequiredException }) {
            return if (mayRequireLogin) null else SourceProbeOutcome.CHALLENGE
        }

        // 5. Rate limits are mostly caused by this device asking too fast.
        if (chain.any {
                it is TooManyRequestExceptions ||
                    it is LegacyTooManyRequestExceptions ||
                    httpCode(it) == 429 ||
                    it.message?.let(RATE_LIMITED_IN_MESSAGE::containsMatchIn) == true
            }
        ) return null

        // 6. One missing work, not a broken source.
        if (chain.any {
                it is ContentUnavailableException ||
                    it is LegacyContentUnavailableException ||
                    it is NotFoundException ||
                    it is LegacyNotFoundException ||
                    httpCode(it) == 404 ||
                    httpCode(it) == 410 ||
                    it.message?.let(GONE_IN_MESSAGE::containsMatchIn) == true
            }
        ) return null

        // 7. Host/extension compatibility problems.
        if (chain.any {
                it is UnsupportedSourceException ||
                    it is IncompatiblePluginException ||
                    it is MissingPluginHostClassesException ||
                    it is UnsupportedOperationException ||
                    it is LinkageError
            }
        ) return null

        // 8. Problems of this device: proxy configuration, certificate clock skew, full disk.
        if (chain.any {
                it is ProxyConfigException ||
                    it is CertificateExpiredException ||
                    it is CertificateNotYetValidException ||
                    it is SQLiteFullException ||
                    it is StorageWriteException ||
                    it.message?.let(NO_SPACE::containsMatchIn) == true ||
                    it.message?.let(CERT_TIME::containsMatchIn) == true
            }
        ) return null

        // 9. Transport errors are only recorded when the system vouches for internet access; the recorder still
        // waits for another source to answer around the same time.
        if (chain.any(::isNetworkProblem)) {
            return if (isNetworkVerified) SourceProbeOutcome.UNREACHABLE else null
        }
        // A connection cut off half way is a plain IOException. With a status code the site did answer.
        if (!isNetworkVerified && chain.any { it is IOException } && chain.none { httpCode(it) != null }) return null

        // 10. HTTP 5xx/403/451, parse failures and every other source-side error.
        return SourceProbeOutcome.FAIL
    }

    private fun causeChain(error: Throwable): List<Throwable> = buildList {
        val seen = HashSet<Throwable>()
        var current: Throwable? = error
        while (current != null && size < MAX_DEPTH && seen.add(current)) {
            add(current)
            current = current.cause?.takeIf { it !== current }
        }
    }

    private fun isNetworkProblem(error: Throwable): Boolean {
        if (error is UnknownHostException || error is ConnectException || error is NoRouteToHostException ||
            error is SocketTimeoutException || error is SSLException
        ) return true
        val name = error.javaClass.name
        return name == "java.net.http.HttpTimeoutException" ||
            name == "io.ktor.client.plugins.HttpRequestTimeoutException" ||
            name == "io.ktor.client.network.sockets.ConnectTimeoutException" ||
            name == "io.ktor.client.network.sockets.SocketTimeoutException"
    }

    private fun httpCode(error: Throwable): Int? = when (error) {
        is MihonHttpException -> error.code
        is CoilHttpException -> error.response.code
        is HttpStatusException -> error.statusCode
        else -> null
    }
}
