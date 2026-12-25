package org.skepsun.kototoro.desktop.runtime

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.data.model.GlossaryBackup
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryEntity
import org.skepsun.kototoro.core.dictionary.pairs
import org.skepsun.kototoro.core.library.restoreGlossary
import java.nio.file.Path

/** Translation glossaries in Kototoro ZIP archives, on the real shared Room schema. */
class DesktopGlossaryBackupTest {
    @TempDir lateinit var directory: Path
    private val book = "MIHON_1:42"

    private suspend fun MangaDatabase.terms(key: String = book) = getTranslationDictionaryDao().get(key)?.pairs()

    private fun backup(updatedAt: Long, vararg pairs: DictPair) = GlossaryBackup(book, updatedAt, pairs.toList())

    @Test
    fun `an archive carries terms and removed terms`() = runBlocking<Unit> {
        val archive = directory.resolve("library.zip")
        val terms = listOf(DictPair("山城恋", "山城恋"), DictPair("ベル", "贝尔"), DictPair("先生", "", excluded = true))
        DesktopRuntime.open(directory.resolve("first")).use { first ->
            first.database.restoreGlossary(backup(100L, *terms.toTypedArray()))
            DesktopLibraryBackup(first.database).export(archive)
        }
        DesktopRuntime.open(directory.resolve("second")).use { second ->
            val backups = DesktopLibraryBackup(second.database)
            backups.preview(archive).use {
                assertEquals(1, it.counts[BackupSection.GLOSSARIES])
                backups.restore(it)
            }
            assertEquals(terms, second.database.terms())
            assertEquals(100L, second.database.getTranslationDictionaryDao().get(book)?.updatedAt)
        }
    }

    @Test
    fun `an archive without glossaries leaves the stored ones alone`() = runBlocking<Unit> {
        val archive = directory.resolve("empty.zip")
        DesktopRuntime.open(directory.resolve("first")).use { DesktopLibraryBackup(it.database).export(archive) }
        DesktopRuntime.open(directory.resolve("second")).use { second ->
            second.database.restoreGlossary(backup(100L, DictPair("ベル", "贝尔")))
            val backups = DesktopLibraryBackup(second.database)
            backups.preview(archive).use {
                assertFalse(BackupSection.GLOSSARIES in it.counts)
                backups.restore(it)
            }
            assertEquals(listOf(DictPair("ベル", "贝尔")), second.database.terms())
        }
    }

    @Test
    fun `the later change wins and terms of both sides are kept`() = runBlocking<Unit> {
        DesktopRuntime.open(directory.resolve("library")).use { runtime ->
            val database = runtime.database
            database.restoreGlossary(backup(100L, DictPair("ベル", "贝尔"), DictPair("Bell", "钟")))
            database.restoreGlossary(backup(50L, DictPair("ベル", "旧译"), DictPair("若雲", "若云")))
            assertEquals(
                listOf(DictPair("ベル", "贝尔"), DictPair("Bell", "钟"), DictPair("若雲", "若云")),
                database.terms(),
            )
            database.restoreGlossary(backup(200L, DictPair("bell", "贝尔"), DictPair("ベル", "", excluded = true)))
            assertEquals(
                listOf(DictPair("bell", "贝尔"), DictPair("ベル", "", excluded = true), DictPair("若雲", "若云")),
                database.terms(),
            )
            assertEquals(200L, database.getTranslationDictionaryDao().get(book)?.updatedAt)
        }
    }

    @Test
    fun `a damaged row is replaced and an empty backup row does nothing`() = runBlocking<Unit> {
        DesktopRuntime.open(directory.resolve("library")).use { runtime ->
            val database = runtime.database
            database.getTranslationDictionaryDao().upsert(TranslationDictionaryEntity(book, "not json", 300L))
            database.restoreGlossary(backup(400L))
            assertEquals("not json", database.getTranslationDictionaryDao().get(book)?.pairsJson)
            database.restoreGlossary(backup(100L, DictPair("ベル", "贝尔")))
            assertEquals(listOf(DictPair("ベル", "贝尔")), database.terms())
        }
    }
}
