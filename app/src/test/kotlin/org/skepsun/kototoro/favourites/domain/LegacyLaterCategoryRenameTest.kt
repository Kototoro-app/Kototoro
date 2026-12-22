package org.skepsun.kototoro.favourites.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LegacyLaterCategoryRenameTest {

    private val legacy = setOf("Read later")

    private fun category(id: Long, title: String, createdAt: Long = id) = LaterCategoryCandidate(id, title, createdAt)

    @Test
    fun `the seeded Read later category is renamed`() {
        val categories = listOf(category(1, "Read later"), category(2, "Reading"))
        assertEquals(1L, legacyLaterCategoryToRename(categories, legacy, "Later", newTitleIsTranslated = true))
    }

    @Test
    fun `only the oldest of several Read later categories is renamed`() {
        val categories = listOf(category(5, "Read later", createdAt = 50), category(3, "Read later", createdAt = 10))
        assertEquals(3L, legacyLaterCategoryToRename(categories, legacy, "Later", newTitleIsTranslated = true))
    }

    @Test
    fun `a category the user renamed is left alone`() {
        val categories = listOf(category(1, "Watch later"), category(2, "read later"))
        assertNull(legacyLaterCategoryToRename(categories, legacy, "Later", newTitleIsTranslated = true))
    }

    @Test
    fun `nothing is renamed when a category already has the new name`() {
        val categories = listOf(category(1, "Read later"), category(2, "Later"))
        assertNull(legacyLaterCategoryToRename(categories, legacy, "Later", newTitleIsTranslated = true))
    }

    @Test
    fun `a language without a Later translation keeps its own name`() {
        val categories = listOf(category(1, "Прочитать позже"))
        assertNull(
            legacyLaterCategoryToRename(categories, setOf("Прочитать позже", "Read later"), "Later", newTitleIsTranslated = false),
        )
    }

    @Test
    fun `an English Read later is renamed to the translated name after a language change`() {
        val categories = listOf(category(1, "Read later"))
        assertEquals(1L, legacyLaterCategoryToRename(categories, setOf("稍后阅读", "Read later"), "稍后", newTitleIsTranslated = true))
    }
}
