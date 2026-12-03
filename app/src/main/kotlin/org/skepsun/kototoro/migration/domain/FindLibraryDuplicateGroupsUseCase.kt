package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.core.db.MangaDatabase
import javax.inject.Inject

/**
 * The library's duplicate groups, minus the ones the user marked as "not duplicates". The duplicates
 * screen and the external-import summary both ask this, so the count shown after an import is exactly
 * what the screen lists.
 */
class FindLibraryDuplicateGroupsUseCase @Inject constructor(
    private val database: MangaDatabase,
    private val sourceHealthUseCase: SourceHealthUseCase,
    private val settings: MigrationSettings,
) {

    /** [fuzzyThreshold] defaults to the user's matching setting, so every caller lists the same groups. */
    suspend operator fun invoke(fuzzyThreshold: Double? = settings.duplicateFuzzyThreshold): List<LibraryDuplicateGroup> {
        val rows = database.getMigrationDao().findLibraryRows()
        val unhealthy = sourceHealthUseCase().filter { it.status.needsAttention }.mapTo(HashSet()) { it.source.name }
        val trackingIds = database.getMigrationDao().findLibraryTrackingIds()
        return DuplicateGrouper.group(rows, unhealthy, settings.ignoredDuplicateKeys, trackingIds, fuzzyThreshold)
    }
}
