package org.skepsun.kototoro.core.dictionary

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.db.MangaDatabase

private val glossaryJson = Json { ignoreUnknownKeys = true }
private val pairsSerializer = ListSerializer(DictPair.serializer())

/** The terms of a stored glossary; a damaged row counts as empty. */
fun TranslationDictionaryEntity.pairs(): List<DictPair> =
    runCatching { glossaryJson.decodeFromString(pairsSerializer, pairsJson) }.getOrDefault(emptyList())

/** Terms of both sides are kept, removals included; where they differ the side that was changed last is right. */
fun mergeGlossaries(newer: List<DictPair>, older: List<DictPair>): List<DictPair> =
    (newer + older).filter { it.original.isNotBlank() }.distinctBy { it.original.trim().lowercase() }

/** Adds the glossary of a book from a backup to the one that is stored. */
suspend fun MangaDatabase.mergeRestoredGlossary(bookKey: String, pairs: List<DictPair>, updatedAt: Long) {
    if (bookKey.isBlank() || pairs.isEmpty()) return
    val local = getTranslationDictionaryDao().get(bookKey)
    val localPairs = local?.pairs().orEmpty()
    val isNewer = local == null || updatedAt > local.updatedAt
    val merged = if (isNewer) mergeGlossaries(pairs, localPairs) else mergeGlossaries(localPairs, pairs)
    if (local != null && merged == localPairs) return
    getTranslationDictionaryDao().upsert(
        TranslationDictionaryEntity(
            bookKey = bookKey,
            pairsJson = glossaryJson.encodeToString(pairsSerializer, merged),
            updatedAt = maxOf(updatedAt, local?.updatedAt ?: 0L),
        ),
    )
}
