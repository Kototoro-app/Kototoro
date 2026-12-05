package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * A folder inside a favourites category: works of one category that share a folder name show as a single folder
 * card that opens to list them. The name lives on the membership row, so a work leaves its folder when it leaves the
 * category, and renaming or dissolving a folder is one update.
 */
open class Migration91To92 : Migration(91, 92) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(ADD_FOLDER)
    }

    companion object {
        const val ADD_FOLDER = "ALTER TABLE `favourites` ADD COLUMN `folder` TEXT DEFAULT NULL"
    }
}
