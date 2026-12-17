package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

open class Migration93To94 : Migration(93, 94) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(CREATE_TABLE)
    }

    companion object {
        const val CREATE_TABLE = "CREATE TABLE IF NOT EXISTS " +
            "tracker_progress (manga_id INTEGER NOT NULL, scope TEXT NOT NULL, imported_count INTEGER NOT NULL, " +
            "imported_chapter_id INTEGER, list_entry_id INTEGER, agreed_count INTEGER, PRIMARY KEY(manga_id, scope), " +
            "FOREIGN KEY(manga_id) REFERENCES manga(manga_id) ON UPDATE NO ACTION ON DELETE CASCADE)"
    }
}
