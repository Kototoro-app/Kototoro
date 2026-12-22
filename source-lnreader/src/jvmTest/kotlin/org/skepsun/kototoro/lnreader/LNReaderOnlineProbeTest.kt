package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.Charset
import java.time.Duration
import kotlin.test.assertTrue

/**
 * Real plugins from the official repository, opt-in: `-PlnreaderOnline=<id,id,...> [-PlnreaderProxy=host:port]`.
 * Installs each plugin as a catalog install would, then lists, opens the first work and reads its first chapter.
 */
class LNReaderOnlineProbeTest {
    private val client = HttpClient.newBuilder()
        .proxy(ProxySelector.getDefault())
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(20))
        .build()

    private val http = object : LNReaderHttp {
        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = withContext(Dispatchers.IO) {
            val builder = HttpRequest.newBuilder(URI(request.url)).timeout(Duration.ofSeconds(30))
            request.headers.forEach { (name, value) -> runCatching { builder.header(name, value) } }
            if (request.headers.none { it.first.equals("User-Agent", true) }) {
                builder.header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148")
            }
            val body = request.body?.let { HttpRequest.BodyPublishers.ofByteArray(it) } ?: HttpRequest.BodyPublishers.noBody()
            builder.method(request.method, body)
            val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
            LNReaderHttpResponse(response.statusCode(), "", response.uri().toString(),
                response.headers().map().flatMap { (name, values) -> values.map { name to it } }, response.body())
        }

        override fun decode(bytes: ByteArray, charset: String): String? =
            runCatching { String(bytes, Charset.forName(charset)) }.getOrNull()
    }

    private val exchanges = java.util.concurrent.ConcurrentHashMap<String, RecordedResponse>()

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    private val recording = object : LNReaderHttp {
        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = http.execute(request).also {
            exchanges[recordingKey(request)] = RecordedResponse(it.status, it.finalUrl,
                it.headers.map { (name, value) -> listOf(name, value) }, kotlin.io.encoding.Base64.encode(it.body))
        }

        override fun decode(bytes: ByteArray, charset: String): String? = http.decode(bytes, charset)
    }

    /** With `-PlnreaderRecord=<file>`, the first plugin's traffic is saved for [LNReaderReplayTest] on other engines. */
    @Test
    fun officialPlugins() = runBlocking {
        val ids = System.getProperty("lnreaderOnline")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        assumeTrue(!ids.isNullOrEmpty(), "set -PlnreaderOnline to run")
        val index = LNReaderRepositoryIndex.parse(text(LNReaderRepositoryIndex.OFFICIAL_REPO_URL))
        for (id in ids!!) {
            val info = index.first { it.id == id }
            val code = info.metadata.withMetadataHeader(text(info.url))
            val plugin = LNReaderInstalledPlugin(info.sourceId, info.name, code)
            exchanges.clear()
            val runtime = LNReaderSourceRuntime(::QuickJsTestEngine, recording, InMemoryLNReaderStorage(), { listOf(plugin) },
                log = { level, message -> if (level == "error") println("[$id] $message") })
            val list = runtime.getList(plugin.id, 0, null, null)
            println("[$id] list: ${list.size} works, first=${list.firstOrNull()?.title} ${list.firstOrNull()?.url}")
            assertTrue(list.isNotEmpty(), "$id returned no works")
            val details = runtime.getDetails(list.first(), SourceDetailsFetchMode.FORCE_REFRESH)
            val chapters = details.chapters.orEmpty()
            println("[$id] details: ${details.title} by ${details.authors}, ${chapters.size} chapters, tags=${details.tags.size}")
            assertTrue(chapters.isNotEmpty(), "$id returned no chapters")
            val text = runtime.getChapterContent(chapters.first(), null)?.html.orEmpty()
            println("[$id] chapter '${chapters.first().title}': ${text.length} chars: ${text.take(160).replace('\n', ' ')}")
            assertTrue(text.isNotBlank(), "$id returned an empty chapter")
            System.getProperty("lnreaderRecord")?.takeIf { id == ids.first() }?.let { file ->
                java.io.File(file).writeText(recordingJson.encodeToString(LNReaderRecording.serializer(), LNReaderRecording(
                    plugin.id, plugin.name, plugin.code, HashMap(exchanges), list.map { it.title }, chapters.size, text.length)))
            }
        }
    }

    private suspend fun text(url: String): String = withContext(Dispatchers.IO) {
        client.send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(30)).build(),
            HttpResponse.BodyHandlers.ofString()).body()
    }
}
