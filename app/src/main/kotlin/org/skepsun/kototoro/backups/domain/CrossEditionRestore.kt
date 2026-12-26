package org.skepsun.kototoro.backups.domain

import org.skepsun.kototoro.backups.data.BackupRepository.RestoreMode
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity

internal val ownBackupEdition: BackupEdition
    get() = if (EditionProfile.isPure) BackupEdition.PURE else BackupEdition.FULL

/** The remote file names this app writes, and the only ones its retention and "clear" may delete. */
internal val ownRemoteNamespace: RemoteNamespace
    get() = if (EditionProfile.isPure) RemoteNamespace.PURE else RemoteNamespace.V3

internal val RemoteNamespace.edition: BackupEdition
    get() = if (this == RemoteNamespace.PURE) BackupEdition.PURE else BackupEdition.FULL

/**
 * Kototoro and Kototoro Pure share the manga library and keep their settings apart. A backup of the other edition is
 * therefore only ever merged, and only its library sections are read.
 */
internal object CrossEditionRestore {

    val LIBRARY_SECTIONS: Set<BackupSection> = linkedSetOf(
        BackupSection.INDEX,
        BackupSection.HISTORY,
        BackupSection.CATEGORIES,
        BackupSection.FAVOURITES,
        BackupSection.CONTENTS,
        BackupSection.BOOKMARKS,
        BackupSection.STATS,
        BackupSection.TRACKS,
        BackupSection.TRACK_LOGS,
        BackupSection.TRACKING_BINDINGS,
        BackupSection.SCROBBLING,
        // Tells what an uninstalled source delivers, which Pure needs to recognise manga; adds missing rows only.
        BackupSection.SOURCE_ORIGINS,
        BackupSection.WORK_HISTORY,
        BackupSection.WORK_FAVOURITES,
        BackupSection.WORK_STATS,
        BackupSection.ENTITY_GRAPH_ENTITIES,
        BackupSection.ENTITY_GRAPH_BINDINGS,
        BackupSection.ENTITY_GRAPH_RELATIONS,
        BackupSection.ENTITY_GRAPH_PREFS,
    )

    /** False for backups no Kototoro wrote; their own format rules apply. */
    fun isForeign(edition: BackupEdition?, own: BackupEdition = ownBackupEdition): Boolean =
        edition != null && edition != own

    fun sections(
        requested: Set<BackupSection>,
        edition: BackupEdition?,
        own: BackupEdition = ownBackupEdition,
    ): Set<BackupSection> =
        if (isForeign(edition, own)) requested.filterTo(LinkedHashSet()) { it in LIBRARY_SECTIONS } else requested

    fun mode(
        requested: RestoreMode,
        edition: BackupEdition?,
        own: BackupEdition = ownBackupEdition,
    ): RestoreMode = if (isForeign(edition, own)) RestoreMode.MERGE else requested

    /**
     * Finds the local category for one of the other edition's. Both apps number their categories themselves, so an id
     * alone proves nothing: it has to come with the same creation time, otherwise the title decides.
     *
     * Backups carry neither edit nor deletion times of categories. The local state therefore stands: a renamed category
     * keeps its local title, and one deleted here stays deleted ([ForeignCategory.DeletedLocally]).
     */
    fun matchCategory(
        candidate: FavouriteCategoryEntity,
        local: List<FavouriteCategoryEntity>,
    ): ForeignCategory {
        val match = local.firstOrNull {
            it.categoryId == candidate.categoryId && it.createdAt == candidate.createdAt
        } ?: local.firstOrNull {
            it.deletedAt == 0L && it.title == candidate.title
        } ?: local.firstOrNull {
            it.title == candidate.title && it.createdAt == candidate.createdAt
        }
        return when {
            match == null -> ForeignCategory.Missing(
                isIdFree = candidate.categoryId > 0 && local.none { it.categoryId == candidate.categoryId },
            )
            match.deletedAt == 0L -> ForeignCategory.Existing(match.categoryId.toLong())
            else -> ForeignCategory.DeletedLocally
        }
    }
}

internal sealed interface ForeignCategory {
    data class Existing(val localId: Long) : ForeignCategory
    data class Missing(val isIdFree: Boolean) : ForeignCategory
    data object DeletedLocally : ForeignCategory
}
