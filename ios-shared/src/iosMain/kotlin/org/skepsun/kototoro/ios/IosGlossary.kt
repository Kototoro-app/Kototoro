package org.skepsun.kototoro.ios

import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.BookDictionary
import org.skepsun.kototoro.core.dictionary.pairs
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.dictionary.PresetGlossary
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryPolicy
import org.skepsun.kototoro.core.library.BookGlossaryStore
import org.skepsun.kototoro.core.library.GlossaryNameFill
import org.skepsun.kototoro.core.library.WorkCharacterNames
import org.skepsun.kototoro.core.library.glossaryBookKey
import org.skepsun.kototoro.tracking.discovery.CharacterNamesApi
import platform.Foundation.NSUserDefaults

/** A name or term with the translation it always gets. */
data class IosGlossaryTerm(val original: String, val translation: String)

/** A character name that can be added; [translation] is empty when the reader has to enter it. */
data class IosGlossarySuggestion(val original: String, val translation: String, val isRecommended: Boolean)

/** The glossary as one translation uses it. */
class IosGlossaryTerms internal constructor(private val pairs: List<DictPair>) {
    /** The terms to give the model with [texts]: only those that occur, and never more than fit beside the text. */
    fun select(texts: List<String>): List<IosGlossaryTerm> =
        TranslationDictionaryPolicy.selectForPrompt(texts, pairs).map { IosGlossaryTerm(it.original, it.translation) }
}

/** Android's glossaries of books on iOS: the same table, rules and tracking sites. Languages are BCP 47 tags. */
class IosGlossary internal constructor(library: IosLibrary) {
    private val database = library.database
    private val store = BookGlossaryStore(library.database)
    private val names = WorkCharacterNames(library.database, CharacterNamesApi(IosTracking.client)) {
        NSUserDefaults.standardUserDefaults.stringForKey("tracking.bangumi.apiBase") ?: CharacterNamesApi.BANGUMI_API
    }
    private val nameFill = GlossaryNameFill(
        links = names::links,
        load = names::load,
        terms = store::get,
        add = { key, pairs -> store.addFound(key, pairs) },
        done = DefaultsDoneLinks,
    )

    @Throws(Exception::class)
    suspend fun terms(content: IosSourceContent): List<IosGlossaryTerm> = store.get(content.key).toTerms()

    /** Saves a term in the place of the one whose original was [previous], or as a new one. */
    @Throws(Exception::class)
    suspend fun save(
        content: IosSourceContent,
        previous: String?,
        original: String,
        translation: String,
    ): List<IosGlossaryTerm> = store.save(content.key, previous, DictPair(original, translation)).toTerms()

    @Throws(Exception::class)
    suspend fun add(content: IosSourceContent, suggestions: List<IosGlossarySuggestion>): List<IosGlossaryTerm> =
        store.add(content.key, suggestions.map { DictPair(it.original, it.translation) }).toTerms()

    @Throws(Exception::class)
    suspend fun remove(content: IosSourceContent, original: String): List<IosGlossaryTerm> =
        store.remove(content.key, original).toTerms()

    /** Titles of the sites the work is linked to that list characters. */
    @Throws(Exception::class)
    suspend fun trackers(content: IosSourceContent): List<String> =
        names.links(content.value.id).map { it.source.site.title }

    /** The character names of the linked sites that the glossary does not have yet. */
    @Throws(Exception::class)
    suspend fun trackerNames(content: IosSourceContent, target: String): List<IosGlossarySuggestion> {
        val found = names.load(names.links(content.value.id), target)
        return GlossarySuggestions.of(found, target, store.get(content.key))
            .map { IosGlossarySuggestion(it.original, it.translation, it.isRecommended) }
    }

    /** Adds the character names that are certain, once for each linked site; how many were added. */
    @Throws(Exception::class)
    suspend fun fill(content: IosSourceContent, target: String): Int =
        nameFill.fill(content.key, content.value.id, target)

    /** What a translation from [source] (null when unknown) into [target] uses, with the built-in terms if [presets]. */
    @Throws(Exception::class)
    suspend fun forTranslation(
        content: IosSourceContent,
        source: String?,
        target: String,
        presets: Boolean,
    ): IosGlossaryTerms {
        val pairs = store.get(content.key)
        return IosGlossaryTerms(if (presets) PresetGlossary.extend(pairs, source ?: "auto", target) else pairs)
    }

    /** The translation to start from for a new term: names in Chinese characters keep them in Chinese. */
    fun defaultTranslation(original: String, target: String): String =
        GlossarySuggestions.defaultTranslation(original, target)

    fun hasPresets(target: String): Boolean = PresetGlossary.isAvailableFor(target)

    private val IosSourceContent.key get() = glossaryBookKey(value.source.name, value.id)

    /** The exact book row, including exclusions. No preset, name fill or tracking lookup. */
    @Throws(Exception::class)
    suspend fun prepareNameReview(
        content: IosSourceContent,
        revision: String,
        source: String,
        target: String,
        lines: List<IosReviewLine>,
        incognito: Boolean,
        pure: Boolean,
        gemmaReady: Boolean,
    ): IosNameReview {
        val key = content.key
        val dao = database.getTranslationDictionaryDao()
        val row = if (incognito || pure || !gemmaReady) null else dao.get(key)
        return IosNameReview(
            revision, BookDictionary(key, row?.pairs().orEmpty(), row?.updatedAt ?: 0),
            source, target, lines, incognito, pure, gemmaReady,
            database.invalidationTracker.createFlow("translation_dictionaries"),
        ) { dao.get(key) == row }
    }

    private fun List<DictPair>.toTerms() =
        filterNot(DictPair::excluded).map { IosGlossaryTerm(it.original, it.translation) }

    private object DefaultsDoneLinks : GlossaryNameFill.DoneLinks {
        private fun key(bookKey: String) = "book_glossary_auto.$bookKey"

        override fun get(bookKey: String): Set<String> =
            NSUserDefaults.standardUserDefaults.stringArrayForKey(key(bookKey)).orEmpty()
                .filterIsInstance<String>().toSet()

        override fun set(bookKey: String, links: Set<String>) =
            NSUserDefaults.standardUserDefaults.setObject(links.toList(), key(bookKey))
    }
}
