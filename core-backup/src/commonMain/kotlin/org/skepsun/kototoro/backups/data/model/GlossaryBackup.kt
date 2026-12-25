package org.skepsun.kototoro.backups.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.skepsun.kototoro.core.dictionary.DictPair

/** The translation glossary of one book. Removed terms are included, so that they stay removed. */
@Serializable
class GlossaryBackup(
    @SerialName("book_key") val bookKey: String,
    @SerialName("terms") val terms: List<Term> = emptyList(),
    @SerialName("updated_at") val updatedAt: Long = 0L,
) {
    @Serializable
    class Term(
        @SerialName("original") val original: String,
        @SerialName("translation") val translation: String = "",
        @SerialName("excluded") val excluded: Boolean = false,
    )

    constructor(bookKey: String, updatedAt: Long, pairs: List<DictPair>) : this(
        bookKey = bookKey,
        terms = pairs.map { Term(it.original, it.translation, it.excluded) },
        updatedAt = updatedAt,
    )

    fun toPairs(): List<DictPair> = terms.map { DictPair(it.original, it.translation, it.excluded) }
}
