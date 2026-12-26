package org.skepsun.kototoro.core.db

import android.content.res.Resources
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.library.PureCategoryIds
import org.skepsun.kototoro.parsers.model.SortOrder

class DatabasePrePopulateCallback(private val resources: Resources) : RoomDatabase.Callback() {

    override fun onCreate(db: SupportSQLiteDatabase) {
        val createdAt = System.currentTimeMillis()
        db.execSQL(
            "INSERT INTO favourite_categories (category_id, created_at, sort_key, title, `order`, track, show_in_lib, `deleted_at`) VALUES (?,?,?,?,?,?,?,?)",
            arrayOf<Any?>(
                // Null lets the database count, as the full app always has.
                if (EditionProfile.isPure) PureCategoryIds.fresh(createdAt, emptySet()) else null,
                createdAt,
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
