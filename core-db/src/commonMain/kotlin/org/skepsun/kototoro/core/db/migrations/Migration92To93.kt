package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

open class Migration92To93 : Migration(92, 93) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(CREATE_TABLE)
        connection.execSQL(CREATE_INDEX)
    }

    companion object {
        const val CREATE_TABLE = "CREATE TABLE IF NOT EXISTS `tracking_site_unlinks` (" +
            "`service` INTEGER NOT NULL, `manga_id` INTEGER NOT NULL, `removed_at` INTEGER NOT NULL, " +
            "PRIMARY KEY(`service`, `manga_id`), FOREIGN KEY(`manga_id`) REFERENCES `manga`(`manga_id`) " +
            "ON UPDATE NO ACTION ON DELETE CASCADE )"
        const val CREATE_INDEX = "CREATE INDEX IF NOT EXISTS `index_tracking_site_unlinks_manga_id` " +
            "ON `tracking_site_unlinks` (`manga_id`)"
    }
}
