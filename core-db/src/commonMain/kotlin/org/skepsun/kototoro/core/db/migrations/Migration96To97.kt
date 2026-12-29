package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Records whether a title's reading mode was detected or chosen by hand. Older rows do not say, so they stay NULL
 * and keep the mode they have.
 */
open class Migration96To97 : Migration(96, 97) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(ADD_MODE_ORIGIN)
    }

    companion object {
        const val ADD_MODE_ORIGIN = "ALTER TABLE `preferences` ADD COLUMN `mode_origin` INTEGER"
    }
}
