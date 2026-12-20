package org.skepsun.kototoro.favourites.domain

import org.skepsun.kototoro.core.ui.util.ReversibleHandle
import org.skepsun.kototoro.favourites.data.FavouriteEntity

data class FavouriteSelectionChange(
    val count: Int,
    val message: Int,
    val category: String?,
    val undo: ReversibleHandle,
)

/** Only rows changed by this operation belong to Undo. Never overwrite a subsequent edit. */
internal data class FavouriteEdit(val before: FavouriteEntity?, val after: FavouriteEntity) {
    fun restore(current: FavouriteEntity?, now: Long): FavouriteEntity? {
        if (current != after) return null
        // A newly inserted membership becomes a sync tombstone. An older tombstone retains its metadata.
        return before?.copy(updatedAt = now) ?: after.copy(deletedAt = now, updatedAt = now)
    }
}

internal fun List<FavouriteEdit>.changedTitles(): Int = mapTo(hashSetOf()) { it.after.mangaId }.size

internal fun List<FavouriteEntity>.edits(
    transform: (FavouriteEntity) -> FavouriteEntity,
): List<FavouriteEdit> = mapNotNull { row ->
    val after = transform(row)
    if (row == after) null else FavouriteEdit(row, after)
}
