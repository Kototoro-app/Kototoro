package org.skepsun.kototoro.core.db

import android.content.res.Resources
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import org.skepsun.kototoro.R
import org.skepsun.kototoro.parsers.model.SortOrder

class DatabasePrePopulateCallback(private val resources: Resources) : RoomDatabase.Callback() {

    override fun onCreate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO favourite_categories (created_at, sort_key, title, `order`, track, show_in_lib, `deleted_at`) VALUES (?,?,?,?,?,?,?)",
            arrayOf<Any?>(
                System.currentTimeMillis(),
                1,
                resources.getString(R.string.favourites_category_later),
                SortOrder.NEWEST.name,
                1,
                1,
                0L,
            )
        )
    }
}
