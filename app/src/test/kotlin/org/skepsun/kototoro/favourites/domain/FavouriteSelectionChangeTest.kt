package org.skepsun.kototoro.favourites.domain

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.favourites.data.FavouriteEntity

class FavouriteSelectionChangeTest {
    private fun row(id: Long) = FavouriteEntity(id, 1, 12, false, 13, 0, 14, "A")

    @Test fun mixedPinCountsTitlesAndRestoresOnlyChangedMemberships() {
        val pinned = row(1).copy(isPinned = true)
        val entries = listOf(pinned, row(2), row(2).copy(categoryId = 2), row(3))
        val changes = entries.edits { it.copy(isPinned = true) }
        assertEquals(2, changes.changedTitles())
        assertEquals(entries.drop(1), changes.map { it.restore(it.after, 14) })
        assertTrue(changes.none { it.before == pinned })
        assertTrue(changes.all { it.restore(it.after.copy(folder = "B"), 22) == null })
    }

    @Test fun twoNewMembershipsUndoDoesNotRemoveTheThird() {
        val existing = row(1)
        val deleted = row(2).copy(deletedAt = 1)
        val changes = listOf(FavouriteEdit(deleted, row(2)), FavouriteEdit(null, row(3)))
        assertEquals(2, changes.changedTitles())
        val result = listOf(existing) + changes.mapNotNull { it.restore(it.after, 30) }
        assertEquals(listOf(existing), result.filter { it.deletedAt == 0L })
        assertEquals(deleted.copy(updatedAt = 30), result[1])
        assertEquals(30L, result[2].deletedAt)
    }

    @Test fun folderAndRemoveUndoKeepOriginalSortAndPin() {
        val rows = listOf(row(1), row(2).copy(isPinned = true, folder = "B"))
        val moved = rows.edits { it.copy(folder = "B") }
        assertEquals(1, moved.changedTitles())
        val removed = rows.edits { it.copy(deletedAt = 123) }
        assertEquals(rows, removed.map { it.restore(it.after, 14) })
        assertEquals(0, rows.edits { it }.changedTitles())
    }
}
