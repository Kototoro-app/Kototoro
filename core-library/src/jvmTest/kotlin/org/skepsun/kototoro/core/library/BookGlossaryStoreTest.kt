package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.core.db.migrations.sharedDatabaseMigrations
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.tracking.discovery.CharacterNamesApi
import kotlin.test.Test
import kotlin.test.assertEquals

class BookGlossaryStoreTest {
    private val book = glossaryBookKey("FIXTURE", 42)

    private fun fixture(block: suspend (MangaDatabase) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("glossary").toFile()
        val database = Room.databaseBuilder<MangaDatabase>(directory.resolve("library.db").absolutePath)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*sharedDatabaseMigrations())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            block(database)
        } finally {
            database.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `terms are added, replaced in place and removed`() = fixture { database ->
        val store = BookGlossaryStore(database)
        store.save(book, null, DictPair("シード", "种子"))
        store.save(book, null, DictPair(" ベル ", "贝尔"))
        assertEquals(
            listOf(DictPair("ベル", "贝尔"), DictPair("シード", "希德")),
            store.save(book, "シード", DictPair("シード", "希德")),
        )
        store.remove(book, "ベル")
        assertEquals(listOf(DictPair("シード", "希德"), DictPair("ベル", "贝尔", excluded = true)), store.get(book))
        assertEquals(emptyList(), store.get(glossaryBookKey("FIXTURE", 43)))
    }

    @Test
    fun `a removed term only comes back when the reader adds it`() = fixture { database ->
        val store = BookGlossaryStore(database)
        store.save(book, null, DictPair("ベル", "贝尔"))
        val removed = store.remove(book, "ベル")
        assertEquals(removed, store.addFound(book, listOf(DictPair("ベル", "铃"))))
        assertEquals(listOf(DictPair("ベル", "贝儿")), store.add(book, listOf(DictPair("ベル", "贝儿"))))
    }

    @Test
    fun `the time only changes with the terms`() = fixture { database ->
        var time = 1L
        val store = BookGlossaryStore(database) { time++ }
        store.save(book, null, DictPair("ベル", "贝尔"))
        store.addFound(book, listOf(DictPair("ベル", "铃")))
        assertEquals(1L, database.getTranslationDictionaryDao().get(book)?.updatedAt)
    }

    @Test
    fun `terms added at the same time are all kept`() = fixture { database ->
        val store = BookGlossaryStore(database)
        coroutineScope {
            List(20) { index -> async(Dispatchers.IO) { store.save(book, null, DictPair("name$index", "$index")) } }.awaitAll()
        }
        assertEquals(20, store.get(book).size)
    }

    @Test
    fun `character names of a linked work are added once`() = fixture { database ->
        database.getMangaDao().upsert(manga())
        val sites = database.getTrackingSiteDao()
        sites.upsertItem(TrackingSiteItemEntity(BANGUMI, 99, "Work", null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, "https://bgm.tv/subject/99", 1, 1))
        sites.upsertLink(TrackingSiteLinkEntity(BANGUMI, 99, 42, "FIXTURE", 1f, true, 1, 1))
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond(
                """{"data":[{"character":{"id":1,"name":"ベル","nameCN":"贝儿"}}],"total":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        val store = BookGlossaryStore(database)
        val names = WorkCharacterNames(database, CharacterNamesApi(client))
        assertEquals(listOf(BANGUMI), names.links(42).map { it.source.site.id })
        assertEquals(emptyList(), names.links(43))

        val done = HashMap<String, Set<String>>()
        val fill = GlossaryNameFill(names::links, names::load, store::get, { key, pairs -> store.addFound(key, pairs) },
            object : GlossaryNameFill.DoneLinks {
                override fun get(bookKey: String) = done[bookKey].orEmpty()
                override fun set(bookKey: String, links: Set<String>) { done[bookKey] = links }
            })
        assertEquals(1, fill.fill(book, 42, "zh-Hans-CN"))
        assertEquals(listOf(DictPair("ベル", "贝儿")), store.get(book))
        val used = requests
        assertEquals(0, fill.fill(book, 42, "zh-Hans-CN"))
        assertEquals(used, requests)
    }

    private fun manga() = MangaEntity(
        id = 42, title = "Fixture", altTitles = null, url = "/fixture", publicUrl = "https://example.org/fixture",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null, state = null,
        authors = null, source = "FIXTURE",
    )

    private companion object {
        const val BANGUMI = 5
    }
}
