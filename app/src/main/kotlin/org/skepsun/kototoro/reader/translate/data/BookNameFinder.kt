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
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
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

    /**
     * Keeps the names of each book that wait for the reader, with the translation a model proposed or an empty text,
     * and those the reader does not want.
     */
    internal interface Store {
        fun names(bookKey: String, isIgnored: Boolean): Map<String, String>
        fun setNames(bookKey: String, isIgnored: Boolean, names: Map<String, String>)
    }

    private val lock = Mutex()
    private val checkedChapters = HashSet<Long>()
    private val askedNames = HashSet<Pair<String, String>>()
    private val changed = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Keys of the books in which new names were found. */
    val changes: SharedFlow<String> = changed.asSharedFlow()

    /**
     * Looks through the chapter once, as soon as enough of its [pageIds] were read. Names only wait to be confirmed
     * by the reader; nothing is added to the glossary.
     *
     * @return how many names of the chapter wait for the reader, whether or not they were found before.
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
        store.names(bookKey, isIgnored = true).keys.mapTo(known) { it.lowercase() }
        // Names that keep their characters in the translation do not need the reader.
        val found = GlossarySuggestions.of(names, targetLang, pairs)
            .filter { it.translation.isEmpty() }
            .map { it.original }
            .filterNot { it.lowercase() in known || PresetGlossary.isCommonWord(it) }
        if (found.isNotEmpty()) {
            val missing = found - store.names(bookKey, isIgnored = false).filterValues(String::isNotEmpty).keys
            val guesses = guessOrRetry(chapterId, missing, targetLang)
            // The reader may have changed the names in the meantime.
            val waiting = store.names(bookKey, isIgnored = false)
            val added = found.associateWith { guesses[it] ?: waiting[it].orEmpty() }
            store.setNames(bookKey, isIgnored = false, waiting + added)
            changed.tryEmit(bookKey)
        }
        found.size
    }

    private suspend fun guessOrRetry(chapterId: Long, names: List<String>, targetLang: String) = try {
        guess(names, targetLang)
    } catch (e: CancellationException) {
        checkedChapters -= chapterId
        throw e
    }

    /** Translations a model proposes for [names]. They are only a help, so a failure leaves them out. */
    suspend fun guess(names: List<String>, targetLang: String): Map<String, String> =
        guessOrNull(names, targetLang).orEmpty()

    /** Null when the model did not answer, so that it can be asked again. */
    private suspend fun guessOrNull(names: List<String>, targetLang: String): Map<String, String>? =
        runCatchingCancellable { engine.guessNames(names, targetLang) }
            .onFailure { it.printStackTraceDebug() }
            .getOrNull()

    /** Whether names wait that a model could still propose a translation for. */
    fun canPropose(bookKey: String, targetLang: String): Boolean =
        engine.canFindNames() && namesToPropose(bookKey, targetLang).isNotEmpty()

    /** Proposes translations for waiting names that have none, such as after the model or the language was changed. */
    suspend fun propose(bookKey: String, targetLang: String): Unit = lock.withLock {
        val names = namesToPropose(bookKey, targetLang)
        if (names.isEmpty() || !engine.canFindNames()) return
        val guesses = guessOrNull(names, targetLang) ?: return
        // Names without a usable answer are not asked for again each time.
        names.mapTo(askedNames) { it to targetLang }
        val waiting = store.names(bookKey, isIgnored = false)
        val added = guesses.filterKeys { waiting[it]?.isEmpty() == true }
        if (added.isEmpty()) return
        store.setNames(bookKey, isIgnored = false, waiting + added)
        changed.tryEmit(bookKey)
    }

    private fun namesToPropose(bookKey: String, targetLang: String): List<String> =
        store.names(bookKey, isIgnored = false).filterValues(String::isEmpty).keys
            .filter { GlossarySuggestions.canGuess(it, targetLang) && (it to targetLang) !in askedNames }

    /** Names that wait for the reader, some with a proposed translation. */
    fun waitingNames(bookKey: String): List<GlossaryName> = store.names(bookKey, isIgnored = false).toSortedMap()
        .map { (name, guess) -> GlossaryName(name, guess.takeIf(String::isNotEmpty), isGuess = true) }

    /** The reader does not want to be asked about [names] again. */
    fun ignore(bookKey: String, names: Collection<String>) {
        val ignored = takeWaiting(bookKey, names)
        if (ignored.isNotEmpty()) {
            store.setNames(bookKey, isIgnored = true, store.names(bookKey, isIgnored = true) + ignored.associateWith { "" })
        }
    }

    /** The glossary now has [names], so they no longer wait. */
    fun onAdded(bookKey: String, names: Collection<String>) {
        takeWaiting(bookKey, names)
    }

    private fun takeWaiting(bookKey: String, names: Collection<String>): Set<String> {
        val waiting = store.names(bookKey, isIgnored = false)
        val taken = waiting.keys.intersect(names.toSet())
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

    override fun names(bookKey: String, isIgnored: Boolean): Map<String, String> =
        prefs.getStringSet(key(bookKey, isIgnored), null).orEmpty()
            .associate { it.substringBefore(SEPARATOR) to it.substringAfter(SEPARATOR, "") }

    override fun setNames(bookKey: String, isIgnored: Boolean, names: Map<String, String>) = prefs.edit {
        val key = key(bookKey, isIgnored)
        if (names.isEmpty()) {
            remove(key)
        } else {
            putStringSet(key, names.mapTo(HashSet()) { (name, guess) -> if (guess.isEmpty()) name else name + SEPARATOR + guess })
        }
    }

    private fun key(bookKey: String, isIgnored: Boolean) = if (isIgnored) "ignored:$bookKey" else "waiting:$bookKey"

    private companion object {
        const val SEPARATOR = '\t'
    }
}
