package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

open class Migration94To95 : Migration(94, 95) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(ADD_TITLES)
        connection.execSQL(ADD_ACCOUNT_TITLES)
    }

    companion object {
        const val ADD_ACCOUNT_TITLES = "ALTER TABLE scrobblings ADD COLUMN remote_title_variants TEXT"
        const val ADD_TITLES = "ALTER TABLE tracking_site_items ADD COLUMN title_variants TEXT"
    }
}
