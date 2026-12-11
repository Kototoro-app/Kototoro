package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

open class Migration92To93 : Migration(92, 93) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(CREATE_TABLE)
    }

    companion object {
        const val CREATE_TABLE = "CREATE TABLE IF NOT EXISTS `tracking_site_unlinks` (" +
            "`service` INTEGER NOT NULL, `source` TEXT NOT NULL, `url` TEXT NOT NULL, " +
            "`public_url` TEXT NOT NULL, `removed_at` INTEGER NOT NULL, " +
            "PRIMARY KEY(`service`, `source`, `url`, `public_url`))"
    }
}
