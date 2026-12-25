package org.skepsun.kototoro.core.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryEntity
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryPolicy
import org.skepsun.kototoro.core.dictionary.pairs
import kotlin.time.Clock

/**
 * The glossaries of books in the shared `translation_dictionaries` table, for the platforms that open it with the
 * bundled driver. A removed term stays in the table as excluded, so that it is not added again on its own.
 */
class BookGlossaryStore(
    private val database: MangaDatabase,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val dao get() = database.getTranslationDictionaryDao()

    /** All terms, with the removed ones. */
    suspend fun get(bookKey: String): List<DictPair> = dao.get(bookKey)?.pairs().orEmpty()

    /** Adds terms that were found automatically; what the reader decided about a term stays. */
    suspend fun addFound(bookKey: String, found: List<DictPair>): List<DictPair> =
        update(bookKey) { TranslationDictionaryPolicy.mergeDiscovered(it, found) }

    /** Puts [term] in the place of [previous], or first when that is null. */
    suspend fun save(bookKey: String, previous: String?, term: DictPair): List<DictPair> = edit(bookKey) { terms ->
        val index = terms.indexOfFirst { it.original == previous }
        if (index < 0) listOf(term) + terms else terms.toMutableList().also { it[index] = term }
    }

    /** Adds terms the reader chose, also those that were removed before. */
    suspend fun add(bookKey: String, added: List<DictPair>): List<DictPair> = edit(bookKey) { added + it }

    suspend fun remove(bookKey: String, original: String): List<DictPair> =
        edit(bookKey) { terms -> terms.filterNot { it.original == original } }

    private suspend fun edit(bookKey: String, change: (List<DictPair>) -> List<DictPair>) = update(bookKey) { current ->
        TranslationDictionaryPolicy.applyManualEdits(current, change(current.filterNot(DictPair::excluded)))
    }

    private suspend fun update(bookKey: String, change: (List<DictPair>) -> List<DictPair>): List<DictPair> =
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val current = get(bookKey)
                val changed = change(current)
                if (changed != current) {
                    dao.upsert(TranslationDictionaryEntity(bookKey, json.encodeToString(serializer, changed), now()))
                }
                changed
            }
        }

    private companion object {
        val json = Json
        val serializer = ListSerializer(DictPair.serializer())
    }
}

/** The key of a book's glossary, the same on every platform. */
fun glossaryBookKey(sourceName: String, mangaId: Long): String = "$sourceName:$mangaId"
