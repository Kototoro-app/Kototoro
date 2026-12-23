package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

open class Migration94To95 : Migration(94, 95) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(ADD_TITLES)
    }

    companion object {
        const val ADD_TITLES = "ALTER TABLE tracking_site_items ADD COLUMN title_variants TEXT"
    }
}
