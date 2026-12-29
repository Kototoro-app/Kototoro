package org.skepsun.kototoro.reader.translate.domain

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class GoogleHtmlTranslationTest {

    private val requests = CopyOnWriteArrayList<Request>()

    @Test
    fun `markup characters and line breaks survive a round trip`() {
        val texts = listOf("a < b && c > \"d\"", "<script>alert(1)</script>", "literal &lt;b&gt;", "one\r\ntwo\n\nthree\rfour")

        val html = GoogleHtmlTranslation.encode(texts)

        assertFalse(html.contains("<script"))
        assertEquals(
            listOf(texts[0], texts[1], texts[2], "one\ntwo\n\nthree\nfour"),
            GoogleHtmlTranslation.decode(html, texts.size),
        )
    }

    @Test
    fun `private use characters are not line breaks`() {
        val texts = listOf("a\uE000b\nc")

        assertEquals(texts, GoogleHtmlTranslation.decode(GoogleHtmlTranslation.encode(texts), 1))
    }

    @Test
    fun `batches are limited by their encoded length`() {
        val texts = List(60) { "$it" + "&\n".repeat(60) + "end" }

        val batches = GoogleHtmlTranslation.batches(texts)

        assertEquals(texts, batches.flatten())
        assertTrue(texts.sumOf { it.length } < 3 * GoogleHtmlTranslation.MAX_HTML_CHARS)
        assertTrue(batches.size > 3)
        assertTrue(batches.all { GoogleHtmlTranslation.encode(it).length <= GoogleHtmlTranslation.MAX_HTML_CHARS })
        // A batch is only closed when the next text really does not fit.
        batches.zipWithNext { batch, next ->
            val fuller = GoogleHtmlTranslation.encode(batch + next.first())
            assertTrue(fuller.length > GoogleHtmlTranslation.MAX_HTML_CHARS)
        }
    }

    @Test
    fun `single text is split by its encoded length`() {
        for (text in listOf("<&>".repeat(1500), "a\rb\r\n".repeat(900), "x".repeat(9000))) {
            val pieces = GoogleHtmlTranslation.splitForHtml(text)

            assertEquals(text.replace("\r\n", "\n").replace('\r', '\n'), pieces.joinToString(""))
            assertTrue(pieces.size > 1)
            pieces.forEach {
                assertTrue(GoogleHtmlTranslation.encode(listOf(it)).length <= GoogleHtmlTranslation.MAX_HTML_CHARS)
            }
        }
    }

    @Test
    fun `line break next to a cut is kept`() = runTest {
        val result = GoogleHtmlTranslation.translatePieces(listOf("one.", "\ntwo. ", "three"), "en") { it }

        assertEquals("one.\ntwo. three", result)
    }

    @Test
    fun `reply is ordered by id and reduced to plain text`() {
        val html = """<p id="1">it&#39;s <b onclick="x()">two</b><script>bad()</script></p>
            <p id="0">one <br> more</p>"""

        assertEquals(listOf("one\nmore", "it's two"), GoogleHtmlTranslation.decode(html, 2))
    }

    @Test
    fun `damaged documents are rejected`() {
        val damaged = listOf(
            "one two",
            """<p id="0">one two</p>""",
            """<p id="0">one</p><p id="0">two</p>""",
            """<p id="0">one two</p><p id="1"> </p>""",
            """<p id="0">one</p> stray <p id="1">two</p>""",
            """<p id="0">one</p><p id="1">two</p><p id="2">three</p>""",
        )

        damaged.forEach { assertNull(GoogleHtmlTranslation.decode(it, 2), it) }
    }

    @Test
    fun `split is lossless and prefers sentence ends`() {
        val english = "The price is 3.50 now. \"Really?\" she asked. ".repeat(40)
        val pieces = GoogleHtmlTranslation.split(english, 200)
        assertEquals(english, pieces.joinToString(""))
        assertTrue(pieces.all { it.length <= 200 })
        assertTrue(pieces.dropLast(1).all { it.trimEnd().endsWith('.') || it.trimEnd().endsWith("?\"") })

        val chinese = "他说：“走吧。”然后离开了。".repeat(40)
        val chinesePieces = GoogleHtmlTranslation.split(chinese, 100)
        assertEquals(chinese, chinesePieces.joinToString(""))
        assertTrue(chinesePieces.all { it.endsWith("。") || it.endsWith("。”") })

        val emoji = "😀".repeat(50)
        val emojiPieces = GoogleHtmlTranslation.split(emoji, 25)
        assertEquals(emoji, emojiPieces.joinToString(""))
        assertTrue(emojiPieces.none { it.last().isHighSurrogate() })
    }

    @Test
    fun `neighbouring texts share one html request`() = runTest {
        val texts = listOf("Alice & Bob arrived.", "\"Hello,\"\nshe said.", "The end.")

        val result = translate(texts) { it.uppercaseText() }

        assertEquals(texts.associateWith { it.uppercase() }, result)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("dict-chrome-ex", request.url.queryParameter("client"))
        assertEquals("html", request.url.queryParameter("format"))
        assertEquals("zh-CN", request.url.queryParameter("tl"))
        assertNull(request.url.queryParameter("q"))
        assertEquals(GoogleHtmlTranslation.encode(texts), request.query())
    }

    @Test
    fun `single line stays a plain request`() = runTest {
        val result = translate(listOf("a < b")) { "ok" }

        assertEquals(mapOf("a < b" to "ok"), result)
        assertEquals("GET", requests.single().method)
        assertNull(requests.single().url.queryParameter("format"))
        assertEquals("a < b", requests.single().query())
    }

    @Test
    fun `nested reply of the auto detecting endpoint is read`() = runTest {
        val result = translate(listOf("one", "two"), nested = true) { it.uppercaseText() }

        assertEquals(mapOf("one" to "ONE", "two" to "TWO"), result)
    }

    @Test
    fun `lost markup falls back to plain text for every text`() = runTest {
        val result = translate(listOf("one", "two")) { if (it.isHtml()) "ONE TWO" else it.query().uppercase() }

        assertEquals(mapOf("one" to "ONE", "two" to "TWO"), result)
        assertEquals(listOf("POST", "GET", "GET"), requests.map { it.method })
    }

    @Test
    fun `unavailable service is not asked for html again`() = runTest {
        val texts = List(3) { "$it" + "x".repeat(1400) + "\ny" } + List(3) { "$it" + "z".repeat(1400) }
        for (code in listOf(403, 429, 503, null)) {
            requests.clear()
            val result = translate(texts, failureCode = code ?: 0) {
                if (!it.isHtml()) it.query().uppercase() else if (code == null) throw IOException("offline") else null
            }

            assertEquals(texts.associateWith { it.uppercase() }, result)
            assertEquals(1, requests.count { it.isHtml() })
        }
    }

    @Test
    fun `refused batch does not stop later batches`() = runTest {
        val texts = List(6) { "$it" + "x".repeat(1800) }
        for (code in listOf(400, 413, 200)) {
            requests.clear()
            val result = translate(texts, failureCode = code) {
                if (it.isHtml() && it.query().contains(">0x")) null else it.uppercaseText()
            }

            assertEquals(texts.associateWith { it.uppercase() }, result)
            assertEquals(3, requests.count { it.isHtml() })
            // Only the two texts of the first batch, each cut in two for the URL.
            assertEquals(4, requests.count { !it.isHtml() })
        }
    }

    @Test
    fun `repeated piece is requested as plain text once`() = runTest {
        val piece = GoogleHtmlTranslation.splitForHtml("x".repeat(9000)).first()
        val text = piece + piece

        val result = translate(listOf(text)) { if (it.isHtml()) null else it.query().uppercase() }

        assertEquals(text.uppercase(), result[text])
        val plain = requests.filterNot { it.isHtml() }
        assertEquals(GoogleHtmlTranslation.split(piece, GoogleHtmlTranslation.MAX_PLAIN_CHARS).size, plain.size)
    }

    @Test
    fun `long text is cut into bounded requests and joined`() = runTest {
        val text = (100 until 500).joinToString(" ") { "Sentence $it of the book." }

        val viaHtml = translate(listOf(text), target = "ar") { it.uppercaseText() }
        assertEquals(text.uppercase(), viaHtml[text])
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.isHtml() })

        requests.clear()
        val viaPlain = translate(listOf(text), target = "ar") { if (it.isHtml()) null else it.query().uppercase() }
        assertEquals(text.uppercase(), viaPlain[text])
        assertTrue(requests.filterNot { it.isHtml() }.all { it.query().length <= GoogleHtmlTranslation.MAX_PLAIN_CHARS })
    }

    @Test
    fun `failed piece never yields a truncated translation`() = runTest {
        val text = "A sentence of the novel. ".repeat(400).trim() + " LAST"

        val result = translate(listOf(text)) {
            if (it.isHtml() || it.query().endsWith("LAST")) null else it.query()
        }

        assertEquals(mapOf(text to ""), result)
    }

    @Test
    fun `cancellation is not turned into a fallback`() = runTest {
        val failure = runCatching {
            GoogleHtmlTranslation.translatePieces(listOf("one"), "en") { throw CancellationException("stop") }
        }.exceptionOrNull()

        assertTrue(failure is CancellationException)
    }

    @Test
    fun `other online engines keep one request per text`() = runTest {
        val result = translate(listOf("one", "two"), provider = "FREE_YANDEX") { "ok" }

        assertEquals(mapOf("one" to "ok", "two" to "ok"), result)
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.url.queryParameter("format") == null })
    }

    @Test
    fun `pure edition never asks a translation service`() = runTest {
        assumeTrue(EditionProfile.isPure, "Standard translates; the tests above cover it")

        for (provider in listOf("FREE_GOOGLE", "FREE_YANDEX")) {
            val result = requestTranslation(listOf("one", "two\nlines"), provider = provider) { "ok" }

            assertEquals(emptyMap<String, String>(), result)
        }
        assertTrue(requests.isEmpty())
    }

    private fun Request.isHtml() = url.queryParameter("format") == "html"

    private fun Request.query(): String {
        val form = body as? FormBody ?: return url.queryParameter("q").orEmpty()
        return (0 until form.size).first { form.name(it) == "q" }.let(form::value)
    }

    /** Stands in for the service: translates the text between the tags only. */
    private fun Request.uppercaseText(): String = Regex("""(<[^>]*>|&\w+;)|[^<&]+""").replace(query()) {
        if (it.groupValues[1].isEmpty()) it.value.uppercase() else it.value
    }

    private suspend fun translate(
        texts: List<String>,
        target: String = "zh",
        provider: String = "FREE_GOOGLE",
        nested: Boolean = false,
        failureCode: Int = 400,
        reply: (Request) -> String?,
    ): Map<String, String> {
        assumeFalse(EditionProfile.isPure, "Pure has no translation, so there are no requests or replies to check")
        return requestTranslation(texts, target, provider, nested, failureCode, reply)
    }

    private suspend fun requestTranslation(
        texts: List<String>,
        target: String = "zh",
        provider: String = "FREE_GOOGLE",
        nested: Boolean = false,
        failureCode: Int = 400,
        reply: (Request) -> String?,
    ): Map<String, String> {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { readerTranslationMode } returns ReaderTranslationMode.API_ONLY
            every { readerTranslationApiProviderPreset } returns provider
            every { readerTranslationOnnxModelId } returns ""
            every { remoteTranslationConsentedEndpoints } returns
                setOf("FREE_GOOGLE|translate.googleapis.com", "FREE_YANDEX|api.browser.yandex.com")
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            val text = reply(chain.request())
            val body = when {
                provider == "FREE_YANDEX" -> """[{"text":"$text"}]"""
                nested -> JSONArray().put(JSONArray().put(text).put("en")).toString()
                else -> JSONArray().put(text).toString()
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (text == null) failureCode else 200).message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        return ReaderTranslationCoordinator(
            settings = settings,
            textCache = mockk(relaxed = true),
            onnxTranslationEngine = mockk(relaxed = true),
            okHttpClient = client,
            jsonMediaType = "application/json; charset=utf-8".toMediaType(),
            defaultOpenAiModel = "",
            openAiTranslationSystemPrompt = "",
            maxOpenAiBatchSize = 8,
            thinkTagRegex = Regex("(?is)<think>.*?</think>"),
            buildTextCacheKey = { text, _, _ -> text },
            sanitizeTranslation = { it.trim() },
            isAcceptableTranslation = { _, translated, _, _ -> translated.isNotBlank() },
            log = {},
            oneLine = { value, _ -> value },
        ).translateBlocksCached(texts, "en", target, useCache = false)
    }
}
