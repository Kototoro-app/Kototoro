package org.skepsun.kototoro.reader.translate.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossarySuggestion
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import javax.inject.Inject
import javax.inject.Singleton

/** Adds the character names of a work to its glossary, once for each tracking site the work is linked to. */
@Singleton
class BookGlossaryAutoFill internal constructor(
    private val dictionary: TranslationDictionaryRepository,
    private val characterNames: BookCharacterNames,
    private val done: DoneLinks,
) {
    @Inject
    constructor(
        dictionary: TranslationDictionaryRepository,
        characterNames: BookCharacterNames,
        @ApplicationContext context: Context,
    ) : this(dictionary, characterNames, PreferenceDoneLinks(context))

    /** Remembers which links of a book were read. */
    internal interface DoneLinks {
        operator fun get(bookKey: String): Set<String>
        operator fun set(bookKey: String, links: Set<String>)
    }

    private val lock = Mutex()

    /** Links without names that can be added; asked again after a restart, since sites are extended over time. */
    private val empty = HashSet<String>()
    private val changed = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Keys of the books whose glossary got new names. */
    val changes: SharedFlow<String> = changed.asSharedFlow()

    /**
     * Only adds names whose translation is reasonably certain, and never replaces or brings back a term the reader
     * changed or removed. A site that cannot be reached is tried again the next time.
     *
     * @return how many names were added.
     */
    suspend fun fill(bookKey: String, mangaId: Long, targetLang: String): Int = lock.withLock {
        var added = 0
        for (link in characterNames.links(mangaId)) {
            val id = link.id(targetLang)
            if (id in done[bookKey] || id in empty) continue
            val names = runCatchingCancellable { characterNames.load(listOf(link), targetLang) }
                .onFailure { it.printStackTraceDebug() }
                .getOrNull() ?: continue
            if (names.isEmpty()) {
                empty += id
                continue
            }
            val pairs = GlossarySuggestions.of(names, targetLang, dictionary.get(bookKey).pairs)
                .filter(GlossarySuggestion::isRecommended)
                .map { DictPair(it.original, it.translation) }
            if (pairs.isEmpty() && dictionary.get(bookKey).pairs.isEmpty()) {
                empty += id
                continue
            }
            if (pairs.isNotEmpty()) {
                dictionary.mergeDiscoveredPairs(bookKey, pairs)
                added += pairs.size
            }
            done[bookKey] = done[bookKey] + id
        }
        if (added > 0) changed.tryEmit(bookKey)
        added
    }

    /** Whether the work is linked, but [fill] found nothing to add on any of the sites. */
    suspend fun isWithoutNames(mangaId: Long, targetLang: String): Boolean = lock.withLock {
        val links = characterNames.links(mangaId)
        links.isNotEmpty() && links.all { it.id(targetLang) in empty }
    }

    private fun BookCharacterNames.Link.id(targetLang: String) = "${source.site.id}:${source.id}:$targetLang"
}

private class PreferenceDoneLinks(context: Context) : BookGlossaryAutoFill.DoneLinks {
    private val prefs = context.getSharedPreferences("book_glossary_auto", Context.MODE_PRIVATE)

    override fun get(bookKey: String): Set<String> = prefs.getStringSet(bookKey, null).orEmpty().toSet()

    override fun set(bookKey: String, links: Set<String>) = prefs.edit { putStringSet(bookKey, links) }
}
