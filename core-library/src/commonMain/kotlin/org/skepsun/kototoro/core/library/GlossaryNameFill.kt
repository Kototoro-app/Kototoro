package org.skepsun.kototoro.core.library

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossaryName
import org.skepsun.kototoro.core.dictionary.GlossarySuggestion
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions

/** Adds the character names of a work to its glossary, once for each tracking site the work is linked to. */
class GlossaryNameFill(
    private val links: suspend (mangaId: Long) -> List<CharacterNamesLink>,
    private val load: suspend (links: List<CharacterNamesLink>, targetLang: String) -> List<GlossaryName>,
    private val terms: suspend (bookKey: String) -> List<DictPair>,
    private val add: suspend (bookKey: String, pairs: List<DictPair>) -> Unit,
    private val done: DoneLinks,
    private val onError: (Throwable) -> Unit = {},
) {
    /** Remembers which links of a book were read. */
    interface DoneLinks {
        operator fun get(bookKey: String): Set<String>
        operator fun set(bookKey: String, links: Set<String>)
    }

    private val lock = Mutex()

    /** Links without names that can be added; asked again after a restart, since sites are extended over time. */
    private val empty = HashSet<String>()

    /**
     * Only adds names whose translation is reasonably certain, and never replaces or brings back a term the reader
     * changed or removed. A site that cannot be reached is tried again the next time.
     *
     * @return how many names were added.
     */
    suspend fun fill(bookKey: String, mangaId: Long, targetLang: String): Int = lock.withLock {
        var added = 0
        for (link in links(mangaId)) {
            val id = link.id(targetLang)
            if (id in done[bookKey] || id in empty) continue
            val names = attempt { load(listOf(link), targetLang) }.onFailure(onError).getOrNull() ?: continue
            if (names.isEmpty()) {
                empty += id
                continue
            }
            val pairs = GlossarySuggestions.of(names, targetLang, terms(bookKey))
                .filter(GlossarySuggestion::isRecommended)
                .map { DictPair(it.original, it.translation) }
            if (pairs.isEmpty() && terms(bookKey).isEmpty()) {
                empty += id
                continue
            }
            if (pairs.isNotEmpty()) {
                add(bookKey, pairs)
                added += pairs.size
            }
            done[bookKey] = done[bookKey] + id
        }
        added
    }

    /** Whether the work is linked, but [fill] found nothing to add on any of the sites. */
    suspend fun isWithoutNames(mangaId: Long, targetLang: String): Boolean = lock.withLock {
        val links = links(mangaId)
        links.isNotEmpty() && links.all { it.id(targetLang) in empty }
    }
}
