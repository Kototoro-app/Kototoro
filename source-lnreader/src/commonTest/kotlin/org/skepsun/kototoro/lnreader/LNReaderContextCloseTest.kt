package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertTrue

/** A plugin context closed while one of its fetches is still running: the late result is dropped, nothing throws. */
class LNReaderContextCloseTest {
    private val metadata = LNReaderPluginMetadata.extractFromCode(FIXTURE_PLUGIN, "fixture")!!
    private val plugin = LNReaderInstalledPlugin(metadata.sourceId, metadata.name, FIXTURE_PLUGIN)

    /** Holds every request past cancellation (as a blocking platform call does) until [release] completes. */
    private class HeldHttp : LNReaderHttp {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        override val userAgent = "KototoroTest/1.0"

        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = withContext(NonCancellable) {
            entered.complete(Unit)
            release.await()
            LNReaderHttpResponse(200, "OK", request.url, emptyList(), "<html></html>".encodeToByteArray())
                .also { returned.complete(Unit) }
        }

        override fun decode(bytes: ByteArray, charset: String): String? = null
    }

    @Test
    fun aFetchFinishingAfterCloseIsDropped() = runBlockingTest {
        val http = HeldHttp()
        val logs = Channel<String>(Channel.UNLIMITED)
        val runtime = LNReaderSourceRuntime(::createTestEngine, http, InMemoryLNReaderStorage(), { listOf(plugin) },
            log = { level, message -> logs.trySend("$level:$message") })
        coroutineScope {
            val call = launch { runCatching { runtime.getList(plugin.id, 0, null, null) } }
            http.entered.await()
            // Cancelling the call closes its context while the fetch is still out.
            call.cancelAndJoin()
            http.release.complete(Unit)
            http.returned.await()
            delay(300)
        }
        logs.close()
        val failures = buildList { for (line in logs) if ("fetch failed" in line) add(line) }
        assertTrue(failures.isEmpty(), failures.toString())
    }
}
