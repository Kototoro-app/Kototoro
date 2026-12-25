package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.backups.data.model.GlossaryBackup
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.dictionary.mergeRestoredGlossary
import org.skepsun.kototoro.core.dictionary.pairs

/** The glossaries of all books, for a backup. */
suspend fun MangaDatabase.dumpGlossaries(): List<GlossaryBackup> = getTranslationDictionaryDao().getAll()
    .map { GlossaryBackup(it.bookKey, it.updatedAt, it.pairs()) }
    .filter { it.terms.isNotEmpty() }

/** Merges, also when the rest of the library is replaced: a backup without a term never removes it here. */
suspend fun MangaDatabase.restoreGlossary(backup: GlossaryBackup) =
    mergeRestoredGlossary(backup.bookKey, backup.toPairs(), backup.updatedAt)
