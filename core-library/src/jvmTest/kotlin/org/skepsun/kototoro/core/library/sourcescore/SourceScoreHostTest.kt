package org.skepsun.kototoro.core.library.sourcescore

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*

class SourceScoreHostTest {
    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val prefs = object : ScorePreferences {
        val values = ConcurrentHashMap<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?): Boolean {
            if (value == null) values.remove(key) else values[key] = value
            return true
        }
    }
    private var secret: String? = null
    private val keys = ScoreKeyStore({ secret }, { "01".repeat(32).also { secret = it } }, { secret = null })
    private val engine = MockEngine { request ->
        assertEquals("/v1/sources/scores", request.url.encodedPath)
        assertEquals("CN", request.url.parameters["region"])
        respond("""{"schema":1,"algo":1,"region":"CN","generated_at":${System.currentTimeMillis() / 1000},
            "window_days":30,"priors":{"manga":{"st":0.6}},"sources":[
            {"id":"A2","m":"manga","st":0.95,"pop":0.5,"n":100,"nr":30,"ch":0.0,"ops":[null,0.9,null,null]},
            {"id":"B2","m":"manga","st":0.1,"pop":0.5,"n":100,"nr":10,"ch":0.0,"ops":[null,0.1,null,null]}]}""")
    }
    private val client = HttpClient(engine)
    private val host = SourceScoreHost(db, SourceScoreApi(client, "https://fixture.invalid"), prefs, keys, "Asia/Shanghai")

    @AfterTest
    fun close() {
        host.close()
        client.close()
        db.close()
    }

    @Test
    fun downloadIsOptInAndDisablingRestoresOrder() = runBlocking {
        val sources = listOf("B2", "A2").map { SourceRef(it, "zh", "MANGA") }
        host.refresh()
        assertTrue(engine.requestHistory.isEmpty())
        assertEquals(sources, host.recommended(sources) { it })
        assertTrue(host.configure(true, false, "CN"))
        host.refresh()
        assertEquals(sources.reversed(), host.recommended(sources) { it })
        val quality = host.discovery()
        assertTrue(quality(sources.last())!!.stable)
        assertNull(quality(sources.first()))
        assertNull(quality(SourceRef("A2", "zh", "HENTAI_MANGA")))
        assertNull(quality(SourceRef("A2", "zh", "NOVEL")))
        assertEquals(1, engine.requestHistory.size)
        assertFalse(host.state.value.settings.upload)
        assertNull(secret)
        assertTrue(host.configure(false, false, "CN"))
        assertNull(host.discovery()(sources.last()))
        host.refresh()
        assertEquals(0, db.getSourceScoreDao().count())
        assertEquals(sources, host.recommended(sources) { it })
    }

    @Test
    fun authorizationStartsTomorrowAndCanBeRevokedWithoutNetwork() = runBlocking {
        host.refresh()
        assertTrue(host.setUpload(true, false))
        assertEquals(SourceScoreDays.today(System.currentTimeMillis()) + 1,
            prefs.read("upload")!!.substringBefore('\n').toLong())
        assertNotNull(secret)
        assertTrue(host.setUpload(false, true))
        assertFalse(host.state.value.settings.upload)
        assertNull(secret)
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun onlyExplicitFirstPagesAreRecordedAndClearRemovesThem() = runBlocking {
        val delegate = object : SourceRuntime by RoutedSourceRuntime(emptyList()) {
            override suspend fun getList(
                sourceName: String, offset: Int, order: String?, filter: SourceFilter?,
            ): List<SourceContent> = emptyList()
        }
        val runtime = host.probing(delegate) { SourceRef(it, "zh", "MANGA") }
        runtime.getList("SITE", 0, null, null)
        withContext(ProbeOrigin.User) {
            runtime.getList("SITE", 1, null, null)
            runtime.getList("SITE", 0, null, null)
            runtime.getList("LOCAL", 0, null, null)
        }
        host.refresh()
        val row = db.getSourceProbeDao().findSince(0).single()
        assertEquals("SITE", row.source)
        assertEquals(1, row.empty)
        assertTrue(host.clear())
        assertTrue(db.getSourceProbeDao().findSince(0).isEmpty())
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun unavailableCredentialStoreNeverEnablesUpload() = runBlocking {
        secret = ""
        assertFalse(host.setUpload(true, false))
        assertFalse(host.state.value.settings.upload)
        assertNull(prefs.read("upload"))
    }
}
