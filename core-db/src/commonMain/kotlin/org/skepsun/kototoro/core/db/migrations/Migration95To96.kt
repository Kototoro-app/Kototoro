package org.skepsun.kototoro.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Keep opaque ComicK identities and nullable/fractional progress without changing existing numeric columns. */
open class Migration95To96 : Migration(95, 96) {
    override fun migrate(connection: SQLiteConnection) {
        for (statement in statements) connection.execSQL(statement)
    }

    companion object {
        val statements = listOf(
            "ALTER TABLE scrobblings ADD COLUMN remote_hid TEXT",
            "ALTER TABLE scrobblings ADD COLUMN raw_progress TEXT",
            "ALTER TABLE scrobblings ADD COLUMN raw_volume TEXT",
            "ALTER TABLE tracking_site_items ADD COLUMN remote_hid TEXT",
        )
    }
}
