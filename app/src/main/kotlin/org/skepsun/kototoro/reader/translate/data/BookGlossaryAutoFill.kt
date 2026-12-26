package org.skepsun.kototoro.reader.translate.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryRepository
import org.skepsun.kototoro.core.library.GlossaryNameFill
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import javax.inject.Inject
import javax.inject.Singleton

/** Adds the character names of a work to its glossary; the rules are those of [GlossaryNameFill]. */
@Singleton
class BookGlossaryAutoFill internal constructor(
    dictionary: TranslationDictionaryRepository,
    characterNames: BookCharacterNames,
    done: GlossaryNameFill.DoneLinks,
) {
    @Inject
    constructor(
        dictionary: TranslationDictionaryRepository,
        characterNames: BookCharacterNames,
        @ApplicationContext context: Context,
    ) : this(dictionary, characterNames, PreferenceDoneLinks(context))

    private val names = GlossaryNameFill(
        links = characterNames::links,
        load = characterNames::load,
        terms = { dictionary.get(it).pairs },
        add = { key, pairs -> dictionary.mergeDiscoveredPairs(key, pairs) },
        done = done,
        onError = { it.printStackTraceDebug() },
    )
    private val changed = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Keys of the books whose glossary got new names. */
    val changes: SharedFlow<String> = changed.asSharedFlow()

    /** @return how many names were added. */
    suspend fun fill(bookKey: String, mangaId: Long, targetLang: String): Int =
        names.fill(bookKey, mangaId, targetLang).also { if (it > 0) changed.tryEmit(bookKey) }

    /** Whether the work is linked, but [fill] found nothing to add on any of the sites. */
    suspend fun isWithoutNames(mangaId: Long, targetLang: String): Boolean = names.isWithoutNames(mangaId, targetLang)
}

private class PreferenceDoneLinks(context: Context) : GlossaryNameFill.DoneLinks {
    private val prefs = context.getSharedPreferences("book_glossary_auto", Context.MODE_PRIVATE)

    override fun get(bookKey: String): Set<String> = prefs.getStringSet(bookKey, null).orEmpty().toSet()

    override fun set(bookKey: String, links: Set<String>) = prefs.edit { putStringSet(bookKey, links) }
}
