package org.skepsun.kototoro.favourites.domain.library

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Works the user put in a folder fold into one cell, which keeps the place of its first work. */
class FavouriteFoldersTest {

    @Test
    fun `a folder takes the place of its first work and keeps its works in order`() {
        val folders = mapOf(2L to "Angel", 4L to "Angel", 5L to "Other")
        val cells = groupFavouriteFolders(listOf(1L, 2L, 3L, 4L, 5L)) { folders[it] }
        assertEquals(
            listOf(
                FavouriteFolderEntry.Work(1L),
                FavouriteFolderEntry.Folder("Angel", listOf(2L, 4L)),
                FavouriteFolderEntry.Work(3L),
                FavouriteFolderEntry.Folder("Other", listOf(5L)),
            ),
            cells,
        )
    }

    @Test
    fun `blank folder names are no folder`() {
        val cells = groupFavouriteFolders(listOf(1L, 2L)) { if (it == 1L) "  " else null }
        assertEquals(listOf(FavouriteFolderEntry.Work(1L), FavouriteFolderEntry.Work(2L)), cells)
    }

    @Test
    fun `folder names of a category are distinct and sorted`() {
        fun member(id: Long, folder: String?) = FavouriteMembership(id, 1L, false, 0, 0, 0, folder)
        assertEquals(
            listOf("angel", "Bravo"),
            favouriteFolderNames(listOf(member(1, "Bravo"), member(2, "angel"), member(3, null), member(4, "Bravo"))),
        )
    }
}
