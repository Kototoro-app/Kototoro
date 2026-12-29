package org.skepsun.kototoro.sourcescore

import android.database.sqlite.SQLiteFullException
import eu.kanade.tachiyomi.network.HttpException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateExpiredException
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import okhttp3.Headers
import org.jsoup.HttpStatusException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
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
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome

@OptIn(org.koitharu.kotatsu.parsers.InternalParsersApi::class)
class AndroidSourceFailureClassifierTest {

    private val source = object : ContentSource {
        override val name = "SITE"
        override val locale = "en"
        override val contentType = org.skepsun.kototoro.parsers.model.ContentType.MANGA
    }

    private fun classify(error: Throwable, validated: Boolean = true) =
        AndroidSourceFailureClassifier.classify(error, validated)

    @Test
    fun `cancellation and login walls drop the sample`() {
        assertNull(classify(CancellationException("stop")))
        assertNull(classify(AuthRequiredException(source)))
        assertNull(classify(org.koitharu.kotatsu.parsers.exception.AuthRequiredException(
            mockk<org.koitharu.kotatsu.parsers.model.MangaSource>(relaxed = true),
        )))
        assertNull(classify(HttpException(401)))
    }

    @Test
    fun `challenges are recorded unless the host knows it is a login requirement`() {
        val cf = CloudFlareProtectedException("https://example.test", source, Headers.Builder().build())
        assertEquals(SourceProbeOutcome.CHALLENGE, classify(cf))
        val interactive = InteractiveActionRequiredException(source, "https://example.test")
        assertEquals(SourceProbeOutcome.CHALLENGE, classify(interactive))
        assertNull(AndroidSourceFailureClassifier.classify(interactive, true, mayRequireLogin = true))
    }

    @Test
    fun `rate limits and missing works are never source failures`() {
        listOf(
            TooManyRequestExceptions("https://example.test", 0),
            org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions("https://example.test", 0),
            HttpException(429),
            HttpStatusException("rate", 429, "https://example.test"),
            IllegalStateException("HTTP error 429"),
        ).forEach { assertNull(classify(it), it.toString()) }

        listOf(
            ContentUnavailableException("gone"),
            org.koitharu.kotatsu.parsers.exception.ContentUnavailableException("gone"),
            NotFoundException("gone", "https://example.test"),
            org.koitharu.kotatsu.parsers.exception.NotFoundException("gone", "https://example.test"),
            HttpException(404),
            HttpException(410),
            HttpStatusException("gone", 410, "https://example.test"),
            IllegalStateException("Status=404"),
        ).forEach { assertNull(classify(it), it.toString()) }
    }

    @Test
    fun `extension incompatibilities and device problems drop the sample`() {
        listOf(
            UnsupportedSourceException("no", null),
            IncompatiblePluginException("p", null),
            MissingPluginHostClassesException("p", "h", listOf("x")),
            UnsupportedOperationException("no"),
            ProxyConfigException(),
            CertificateExpiredException(),
            SQLiteFullException(),
            StorageWriteException("root", "name", false),
            IllegalStateException("no space left on device"),
        ).forEach { assertNull(classify(it), it.toString()) }
    }

    @Test
    fun `transport failures need a validated network`() {
        listOf(
            UnknownHostException("no"),
            ConnectException("no"),
            SocketTimeoutException("no"),
            javax.net.ssl.SSLHandshakeException("no"),
        ).forEach { error ->
            assertEquals(SourceProbeOutcome.UNREACHABLE, classify(error, validated = true), error.toString())
            assertNull(classify(error, validated = false), error.toString())
        }
        // A connection cut off half way has no class of its own; an answer with a status did arrive.
        assertNull(classify(java.io.IOException("unexpected end of stream"), validated = false))
        assertEquals(SourceProbeOutcome.FAIL, classify(HttpException(500), validated = false))
    }

    @Test
    fun `source side errors are failures and wrapper causes are unwrapped`() {
        assertEquals(SourceProbeOutcome.FAIL, classify(HttpException(500)))
        assertEquals(SourceProbeOutcome.FAIL, classify(HttpException(403)))
        assertEquals(SourceProbeOutcome.FAIL, classify(HttpException(451)))
        assertEquals(SourceProbeOutcome.FAIL, classify(IllegalStateException("parse failed")))
        assertEquals(SourceProbeOutcome.FAIL, classify(RuntimeException("outer", IllegalArgumentException("broken"))))
        assertNull(classify(RuntimeException("outer", HttpException(404))))
        assertNull(classify(RuntimeException("outer", AuthRequiredException(source))))
        assertEquals(SourceProbeOutcome.CHALLENGE, classify(RuntimeException("outer", CloudFlareProtectedException(
            "https://example.test", source, Headers.Builder().build(),
        ))))
    }
}
