package org.skepsun.kototoro.core.dictionary

object TranslationDictionaryPolicy {

    /**
     * The terms for the prompt that translates [texts]. Only terms that occur are given to the model, and never more
     * than [MAX_PROMPT_TERMS]: the size of a glossary must not take the context from the text itself.
     */
    fun selectForPrompt(texts: List<String>, pairs: List<DictPair>): List<DictPair> =
        texts.asSequence().flatMap { selectRelevant(it, pairs) }.distinctBy { normalize(it.original) }
            .take(MAX_PROMPT_TERMS).toList()

    const val MAX_PROMPT_TERMS = 40

    /** The terms that occur in [text], and the parts of names that occur in it without the rest of the name. */
    fun selectRelevant(text: String, pairs: List<DictPair>): List<DictPair> =
        relevantMatches(text, pairs)
            .distinctBy { normalize(it.original) }
            .sortedByDescending { it.original.length }

    /** Preserve competing translations until the caller has decided whether ambiguity is acceptable. */
    internal fun relevantMatches(text: String, pairs: List<DictPair>): List<DictPair> {
        val normalizedText = normalize(text)
        if (normalizedText.isBlank()) return emptyList()
        val active = pairs
            .filterNot(DictPair::excluded)
            .mapNotNull { pair ->
                val original = pair.original.trim()
                val translation = pair.translation.trim()
                if (original.isBlank() || translation.isBlank()) return@mapNotNull null
                pair.copy(original = original, translation = translation)
            }
        val whole = active.filter {
            if (it in PresetGlossary) {
                PresetGlossary.occursAsWord(it.original, text)
            } else {
                normalize(it.original) in normalizedText
            }
        }
        val excluded = pairs.filter(DictPair::excluded).mapTo(HashSet()) { normalize(it.original) }
        val shortened = active
            .filterNot { it in PresetGlossary }
            .flatMap { GlossarySuggestions.shortenedIn(text, it) }
            .filterNot { part -> part.original in excluded || whole.any { part.original in it.original } }
        return whole + shortened
    }

    fun mergeDiscovered(existing: List<DictPair>, discovered: List<DictPair>): List<DictPair> {
        val result = ArrayList<DictPair>(existing.size + discovered.size)
        val seen = HashSet<String>()
        fun append(pair: DictPair) {
            val original = pair.original.trim()
            val translation = pair.translation.trim()
            if (original.isBlank() || translation.isBlank()) return
            if (seen.add(normalize(original))) {
                result += pair.copy(original = original, translation = translation)
            }
        }
        existing.forEach(::append)
        discovered.forEach(::append)
        return result
    }

    fun applyManualEdits(current: List<DictPair>, edited: List<DictPair>): List<DictPair> {
        val active = mergeDiscovered(emptyList(), edited)
        val removed = current.map { it.copy(excluded = true) }
        return mergeDiscovered(active, removed)
    }

    private fun normalize(value: String): String = value.trim().lowercase()
}
