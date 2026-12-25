package org.skepsun.kototoro.reader.translate.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.dictionary.PresetGlossary
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.reader.translate.domain.OnnxReaderTranslationEngine
import org.skepsun.kototoro.reader.translate.domain.PageTextHistory
import javax.inject.Inject
import javax.inject.Singleton

/** Looks for names in what is read, for works whose tracking sites do not list any characters. */
@Singleton
class BookNameFinder internal constructor(
    private val engine: OnnxReaderTranslationEngine,
    private val textHistory: PageTextHistory,
    private val dictionary: TranslationDictionaryRepository,
    private val store: Store,
) {
    @Inject
    constructor(
        engine: OnnxReaderTranslationEngine,
        textHistory: PageTextHistory,
        dictionary: TranslationDictionaryRepository,
        @ApplicationContext context: Context,
    ) : this(engine, textHistory, dictionary, PreferenceStore(context))

    /** Keeps the names of each book that wait for a translation, and those the reader does not want. */
    internal interface Store {
        fun names(bookKey: String, isIgnored: Boolean): Set<String>
        fun setNames(bookKey: String, isIgnored: Boolean, names: Set<String>)
    }

    private val lock = Mutex()
    private val checkedChapters = HashSet<Long>()
    private val changed = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Keys of the books in which new names were found. */
    val changes: SharedFlow<String> = changed.asSharedFlow()

    /**
     * Looks through the chapter once, as soon as enough of its [pageIds] were read. Names only wait to be translated
     * by the reader; nothing is added to the glossary.
     *
     * @return how many names of the chapter wait for a translation, whether or not they were found before.
     */
    suspend fun check(bookKey: String, chapterId: Long, pageIds: List<Long>, targetLang: String): Int = lock.withLock {
        if (pageIds.isEmpty() || chapterId in checkedChapters || !engine.canFindNames()) return 0
        if (textHistory.countOf(pageIds) < minOf(MIN_PAGES, pageIds.size)) return 0
        val texts = textHistory.textsOf(pageIds)
        if (texts.isEmpty()) return 0
        checkedChapters += chapterId
        val answer = try {
            engine.findNames(texts)
        } catch (e: CancellationException) {
            checkedChapters -= chapterId
            throw e
        }
        val names = GlossarySuggestions.recurringNames(answer.orEmpty(), texts).map { GlossaryName(it) }
        val pairs = dictionary.get(bookKey).pairs
        val known = pairs.mapTo(HashSet()) { it.original.lowercase() }
        store.names(bookKey, isIgnored = true).mapTo(known) { it.lowercase() }
        // Names that keep their characters in the translation do not need the reader.
        val found = GlossarySuggestions.of(names, targetLang, pairs)
            .filter { it.translation.isEmpty() }
            .map { it.original }
            .filterNot { it.lowercase() in known || PresetGlossary.isCommonWord(it) }
        if (found.isNotEmpty()) {
            store.setNames(bookKey, isIgnored = false, store.names(bookKey, isIgnored = false) + found)
            changed.tryEmit(bookKey)
        }
        found.size
    }

    /** Names that wait for a translation. */
    fun waitingNames(bookKey: String): List<String> = store.names(bookKey, isIgnored = false).sorted()

    /** The reader does not want to be asked about [names] again. */
    fun ignore(bookKey: String, names: Collection<String>) {
        val ignored = takeWaiting(bookKey, names)
        if (ignored.isNotEmpty()) {
            store.setNames(bookKey, isIgnored = true, store.names(bookKey, isIgnored = true) + ignored)
        }
    }

    /** The glossary now has [names], so they no longer wait. */
    fun onAdded(bookKey: String, names: Collection<String>) {
        takeWaiting(bookKey, names)
    }

    private fun takeWaiting(bookKey: String, names: Collection<String>): Set<String> {
        val waiting = store.names(bookKey, isIgnored = false)
        val taken = waiting.intersect(names.toSet())
        if (taken.isNotEmpty()) store.setNames(bookKey, isIgnored = false, waiting - taken)
        return taken
    }

    private companion object {
        /** Fewer pages rarely mention a name twice. */
        const val MIN_PAGES = 8
    }
}

private class PreferenceStore(context: Context) : BookNameFinder.Store {
    private val prefs = context.getSharedPreferences("book_glossary_found", Context.MODE_PRIVATE)

    override fun names(bookKey: String, isIgnored: Boolean): Set<String> =
        prefs.getStringSet(key(bookKey, isIgnored), null).orEmpty().toSet()

    override fun setNames(bookKey: String, isIgnored: Boolean, names: Set<String>) = prefs.edit {
        if (names.isEmpty()) remove(key(bookKey, isIgnored)) else putStringSet(key(bookKey, isIgnored), names)
    }

    private fun key(bookKey: String, isIgnored: Boolean) = if (isIgnored) "ignored:$bookKey" else "waiting:$bookKey"
}
