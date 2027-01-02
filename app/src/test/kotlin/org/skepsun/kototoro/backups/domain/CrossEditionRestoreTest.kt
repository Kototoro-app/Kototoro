package org.skepsun.kototoro.backups.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.backups.data.BackupRepository.RestoreMode
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.core.library.ForeignCategory
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import java.util.Date

class CrossEditionRestoreTest {

    private val all = BackupSection.entries.toSet()

    @Test
    fun `a backup of the other edition brings its library and nothing else`() {
        for ((own, other) in listOf(
            BackupEdition.FULL to BackupEdition.PURE,
            BackupEdition.PURE to BackupEdition.FULL,
        )) {
            val sections = CrossEditionRestore.sections(all, other, own)
            for (section in listOf(
                BackupSection.SETTINGS, BackupSection.SETTINGS_READER_GRID, BackupSection.SOURCES,
                BackupSection.EXTENSION_REPOS, BackupSection.EXTENSION_GROUPS, BackupSection.SAVED_FILTERS,
                BackupSection.AUTH,
            )) assertFalse(section in sections, section.name)
            for (section in listOf(
                BackupSection.CATEGORIES, BackupSection.FAVOURITES, BackupSection.HISTORY, BackupSection.BOOKMARKS,
                BackupSection.STATS, BackupSection.TRACKS, BackupSection.TRACKING_BINDINGS,
            )) assertTrue(section in sections, section.name)
            assertEquals(RestoreMode.MERGE, CrossEditionRestore.mode(RestoreMode.SNAPSHOT_REPLACE, other, own))
        }
    }

    @Test
    fun `this edition's own backups and those of other apps keep their rules`() {
        for (own in BackupEdition.entries) for (edition in listOf(own, null)) {
            assertEquals(all, CrossEditionRestore.sections(all, edition, own))
            assertEquals(
                RestoreMode.SNAPSHOT_REPLACE,
                CrossEditionRestore.mode(RestoreMode.SNAPSHOT_REPLACE, edition, own),
            )
        }
    }

    @Test
    fun `categories are matched by identity and title, never by number alone`() {
        val local = listOf(category(1, "Reading", 10), category(2, "Renamed here", 20), category(3, "Gone", 30, deletedAt = 99))
        fun match(category: FavouriteCategoryEntity) = CrossEditionRestore.matchCategory(category, local)

        assertEquals(ForeignCategory.Existing(2), match(category(2, "Old name", 20)))
        assertEquals(ForeignCategory.Existing(1), match(category(7, "Reading", 70)))
        assertEquals(ForeignCategory.Missing(isIdFree = false), match(category(1, "Anime", 11)))
        assertEquals(ForeignCategory.Missing(isIdFree = true), match(category(8, "Anime", 11)))
        assertEquals(ForeignCategory.DeletedLocally, match(category(3, "Gone", 30)))
    }

    @Test
    fun `a category renumbered by an earlier merge is found again, also after its deletion here`() {
        val foreign = category(1, "Anime", 11)
        val merged = listOf(category(1, "Reading", 10), category(5, "Anime", 11))
        assertEquals(ForeignCategory.Existing(5), CrossEditionRestore.matchCategory(foreign, merged))
        val deleted = listOf(category(1, "Reading", 10), category(5, "Anime", 11, deletedAt = 99))
        assertEquals(ForeignCategory.DeletedLocally, CrossEditionRestore.matchCategory(foreign, deleted))
    }

    @Test
    fun `local copies of the two editions do not trim each other`() {
        val pure = BackupUtils.pureFileName(Date(1_790_000_000_000L))
        assertTrue(pure.startsWith("kototoro_pure-") && pure.endsWith(".bk.zip"))
        assertTrue(BackupUtils.isWrittenBy(BackupEdition.PURE, pure))
        assertFalse(BackupUtils.isWrittenBy(BackupEdition.FULL, pure))
        assertTrue(BackupUtils.isWrittenBy(BackupEdition.FULL, "kototoro_20261002-2315.bk.zip"))
        assertFalse(BackupUtils.isWrittenBy(BackupEdition.PURE, "kototoro_20261002-2315.bk.zip"))
        assertTrue(BackupUtils.parseBackupDateTime(pure) != null)
        // What released full apps do with the name; an unparsable one is not theirs to trim.
        assertFalse(pure.substringAfterLast('_').first().isDigit())
    }

    @Test
    fun `exports for other apps are neither counted nor trimmed as backups`() {
        listOf(
            "kototoro_mihon_20270102-1200.tachibk", "kototoro_aniyomi_20270102-1200.aniyomibk",
            "kototoro_usagi_20270102-1200.bk.zip", "kototoro_kotatsu_20270102-1200.bk.zip",
        ).forEach { assertTrue(BackupUtils.isExportForOtherApp(it), it) }
        listOf("kototoro_20270102-1200.bk.zip", "kotatsu_20270102-1200.bk.zip", "kototoro_pure-20270102-1200.bk.zip")
            .forEach { assertFalse(BackupUtils.isExportForOtherApp(it), it) }
    }

    private fun category(id: Int, title: String, createdAt: Long, deletedAt: Long = 0) = FavouriteCategoryEntity(
        categoryId = id, createdAt = createdAt, sortKey = id, title = title, order = "NEWEST", track = true,
        isVisibleInLibrary = true, deletedAt = deletedAt,
    )
}
