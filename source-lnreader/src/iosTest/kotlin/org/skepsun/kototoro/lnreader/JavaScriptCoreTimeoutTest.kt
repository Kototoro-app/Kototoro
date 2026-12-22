package org.skepsun.kototoro.lnreader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** A runaway plugin script fails its call after the time limit and does not hold up the calls after it. */
class JavaScriptCoreTimeoutTest {
    private val plugin = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        var storage_1 = require("@libs/storage");
        class Runaway {
            constructor() { this.id = "runaway"; this.name = "Runaway"; this.site = "https://runaway.example/"; this.version = "1.0.0"; }
            async popularNovels(page) {
                if (page === 1) { while (true) {} }
                if (page === 2) { while (true) { storage_1.storage.get("spin"); } }
                return [{ name: "Fine", path: "novel/fine" }];
            }
            async searchNovels() { return []; }
            async parseNovel(path) { return { path, name: path, chapters: [] }; }
            async parseChapter() { return ""; }
        }
        exports.default = new Runaway();
    """.trimIndent()

    @Test
    fun runawayScriptsTimeOutAndLaterCallsStillWork() = runBlockingTest {
        val metadata = LNReaderPluginMetadata.extractFromCode(plugin, "runaway")!!
        val installed = LNReaderInstalledPlugin(metadata.sourceId, metadata.name, plugin)
        val runtime = LNReaderSourceRuntime(::createTestEngine, FakeHttp(emptyMap()), InMemoryLNReaderStorage(),
            { listOf(installed) }, callTimeoutMillis = 1_500)
        for (offset in listOf(0, 1)) {
            val started = TimeSource.Monotonic.markNow()
            val error = assertFailsWith<LNReaderJsException> { runtime.getList(installed.id, offset, null, null) }
            assertTrue("timed out" in error.message.orEmpty(), error.message)
            assertTrue(started.elapsedNow().inWholeMilliseconds < 10_000, "took ${started.elapsedNow()}")
        }
        assertEquals(listOf("Fine"), runtime.getList(installed.id, 2, null, null).map { it.title })
    }

    /** Declarations a plugin exposes as getters run plugin code too: [getter] spins, under the same limit as its calls. */
    private fun runawayGetter(getter: String) = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        var storage_1 = require("@libs/storage");
        class RunawayGetter {
            constructor() { this.id = "getter-$getter"; this.name = "Getter"; this.site = "https://getters.example/"; this.version = "1.0.0"; }
            get $getter() { while (true) { storage_1.storage.get("spin"); } }
            async popularNovels() { return [{ name: "Fine", path: "novel/x" }]; }
            async searchNovels() { return []; }
            async parseNovel(path) { return { path, name: path, chapters: [] }; }
            async parseChapter() { return ""; }
        }
        exports.default = new RunawayGetter();
    """.trimIndent()

    private fun runtimeFor(code: String): Pair<LNReaderSourceRuntime, String> {
        val metadata = LNReaderPluginMetadata.extractFromCode(code, "getter")!!
        val installed = LNReaderInstalledPlugin(metadata.sourceId, metadata.name, code)
        return LNReaderSourceRuntime(::createTestEngine, FakeHttp(emptyMap()), InMemoryLNReaderStorage(),
            { listOf(installed) }, callTimeoutMillis = 1_000) to installed.id
    }

    private suspend fun bounded(block: suspend () -> Unit) {
        val started = TimeSource.Monotonic.markNow()
        block()
        assertTrue(started.elapsedNow().inWholeMilliseconds < 10_000, "took ${started.elapsedNow()}")
    }

    @Test
    fun runawayDeclarationGettersTimeOut() = runBlockingTest {
        // imageRequestInit is read before every call.
        runtimeFor(runawayGetter("imageRequestInit")).let { (runtime, id) ->
            bounded {
                val error = assertFailsWith<LNReaderJsException> { runtime.getList(id, 0, null, null) }
                assertTrue("timed out" in error.message.orEmpty(), error.message)
            }
        }
        runtimeFor(runawayGetter("filters")).let { (runtime, id) ->
            bounded { assertTrue(runtime.getFilterOptions(id).tagGroups.isEmpty()) }
        }
        runtimeFor(runawayGetter("pluginSettings")).let { (runtime, id) ->
            bounded {
                val error = assertFailsWith<LNReaderJsException> { runtime.getPreferences(id) }
                assertTrue("timed out" in error.message.orEmpty(), error.message)
            }
        }
    }

    @Test
    fun anAbandonedEngineRefusesFurtherWork() = runBlockingTest {
        val engine = JavaScriptCoreEngine()
        engine.defineFunction("ping") { "pong" }
        val result = kotlinx.coroutines.withTimeoutOrNull(500) { engine.evaluate("while (true) { ping(); }", "<spin>") }
        assertEquals(null, result)
        assertTrue(engine.abandoned)
        assertFailsWith<IllegalStateException> { engine.evaluate("1 + 1", "<after>") }
        engine.close()
    }
}
