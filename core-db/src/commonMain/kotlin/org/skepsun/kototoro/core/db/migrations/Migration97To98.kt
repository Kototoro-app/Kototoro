package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import org.skepsun.kototoro.sourcescore.data.SourceScoreTables

/** Source quality scores: this device's own daily counts, and the last downloaded public snapshot. */
open class Migration97To98 : Migration(97, 98) {
    override fun migrate(connection: SQLiteConnection) {
        for (statement in SourceScoreTables.statements) connection.execSQL(statement)
    }
}
