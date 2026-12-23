package org.skepsun.kototoro.migration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.migration.domain.MigrationChapter
import org.skepsun.kototoro.migration.domain.MigrationChapterMapper

class MigrationChapterMapperTest {

    @Test
    fun `chapter number identity includes volume`() {
        val old = listOf(MigrationChapter(1, 2, 1f, null, 0))
        val target = listOf(MigrationChapter(10, 1, 1f, null, 0), MigrationChapter(20, 2, 1f, null, 0))
        assertEquals(mapOf(1L to 20L), MigrationChapterMapper.map(old, target))
    }

    @Test
    fun `equal sized fallback branches retain first appearance order`() {
        val old = listOf(MigrationChapter(1, 0, 0f, "missing", 0))
        val target = listOf(MigrationChapter(10, 0, 0f, "B", 0), MigrationChapter(20, 0, 0f, "A", 0))
        assertEquals(mapOf(1L to 10L), MigrationChapterMapper.map(old, target))
    }

    @Test
    fun `index fallback keeps legacy end clamping for negative and oversized indices`() {
        val target = listOf(MigrationChapter(10, 0, 1f, null, 0), MigrationChapter(20, 0, 2f, null, 0))
        assertEquals(20L, MigrationChapterMapper.idAtIndex(target, -1))
        assertEquals(20L, MigrationChapterMapper.idAtIndex(target, 99))
    }

    @Test
    fun `strict mapping tolerates a different volume only when the number is unique on both sides`() {
        val old = listOf(MigrationChapter(1, 1, 5f, null, 0))
        val target = listOf(MigrationChapter(10, 2, 5f, null, 0), MigrationChapter(20, 2, 6f, null, 0))
        assertEquals(mapOf(1L to 10L), MigrationChapterMapper.map(old, target, strict = true))

        val duplicateTarget = listOf(MigrationChapter(10, 2, 5f, null, 0), MigrationChapter(20, 3, 5f, null, 0))
        assertEquals(emptyMap<Long, Long>(), MigrationChapterMapper.map(old, duplicateTarget, strict = true))

        val duplicateSource = listOf(
            MigrationChapter(1, 1, 5f, null, 0), MigrationChapter(2, 2, 5f, null, 0),
        )
        val otherVolumeTarget = listOf(MigrationChapter(10, 3, 5f, null, 0), MigrationChapter(20, 3, 6f, null, 0))
        assertEquals(emptyMap<Long, Long>(), MigrationChapterMapper.map(duplicateSource, otherVolumeTarget, strict = true))
    }

    @Test
    fun `strict mapping positions unnumbered chapters only when branch sizes match`() {
        val old = listOf(MigrationChapter(1, 0, 0f, null, 0))
        val sameSize = listOf(MigrationChapter(10, 0, 0f, null, 0))
        val differentSize = sameSize + MigrationChapter(20, 0, 0f, null, 0)
        assertEquals(mapOf(1L to 10L), MigrationChapterMapper.map(old, sameSize, strict = true))
        assertEquals(emptyMap<Long, Long>(), MigrationChapterMapper.map(old, differentSize, strict = true))
    }

    @Test
    fun `strict mapping falls back to the largest target branch`() {
        val old = listOf(MigrationChapter(1, 3, 5f, "missing", 0))
        val target = listOf(
            MigrationChapter(10, 1, 5f, "A", 0), MigrationChapter(20, 1, 6f, "A", 0),
            MigrationChapter(30, 1, 5f, "B", 0),
        )
        assertEquals(mapOf(1L to 10L), MigrationChapterMapper.map(old, target, strict = true))
    }
}
