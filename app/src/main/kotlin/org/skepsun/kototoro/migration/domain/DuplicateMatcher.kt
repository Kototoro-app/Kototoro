package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.util.ChineseConverter
import org.skepsun.kototoro.migration.data.LibraryRow
import org.skepsun.kototoro.parsers.model.ContentType

/** Exact (normalized) title or alt-title matching; no fuzzy matching on purpose. */
object DuplicateMatcher {

    /** Normalized keys; traditional Chinese is folded to simplified so 繁/简 releases match. */
    fun keys(title: String, altTitles: Collection<String>): Set<String> =
        (listOf(title) + altTitles)
            .map { TitleNormalizer.normalize(ChineseConverter.t2s(it)) }
            .filterTo(mutableSetOf()) { it.isNotEmpty() }

    fun find(
        id: Long,
        title: String,
        altTitles: Collection<String>,
        family: ContentType?,
        library: List<LibraryRow>,
    ): List<LibraryRow> {
        val targetKeys = keys(title, altTitles)
        if (targetKeys.isEmpty()) return emptyList()
        val targetFamily = family?.contentFamily()
        return library.filter { row ->
            row.id != id &&
                row.contentFamily() == targetFamily &&
                keys(row.title, row.altTitleList).any { it in targetKeys }
        }
    }

    /** Same-source duplicates remain in the list but cannot be migrated into each other. */
    fun canSwitchSource(row: LibraryRow, targetSource: String): Boolean = row.source != targetSource

    private fun LibraryRow.contentFamily() =
        contentType?.let { name -> ContentType.entries.firstOrNull { it.name == name } }?.contentFamily()
}
