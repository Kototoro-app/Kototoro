package org.skepsun.kototoro.sync.google.domain

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.CategoryReconciliation
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.AppWidgetConfig
import org.skepsun.kototoro.favourites.data.FavouriteCategoryCoverStore
import org.skepsun.kototoro.favourites.data.FavouriteCategoryDisplayPreferences
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.widget.shelf.ShelfWidgetProvider
import java.util.UUID
import javax.inject.Inject

/**
 * Runs [CategoryReconciliation] on Kototoro Pure's library before it is merged with Drive.
 *
 * Categories and favourites change in one transaction. Preferences cannot take part in it, so the new numbers are
 * written to a journal first: an interrupted run is finished by the next one, or forgotten if the transaction never
 * went through.
 */
class PureCategoryReconciler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MangaDatabase,
    private val settings: AppSettings,
    private val displayPreferences: FavouriteCategoryDisplayPreferences,
    private val coverStore: FavouriteCategoryCoverStore,
) {

    @Serializable
    private class Journal(val token: String, val moves: List<Move>)

    @Serializable
    private class Move(val from: Long, val createdAt: Long, val to: Long)

    private val journalPrefs = context.getSharedPreferences("pure_category_remap", Context.MODE_PRIVATE)

    suspend fun reconcile(cloud: GoogleDriveSyncSnapshot?) {
        finishPreferences()
        if (cloud == null) return
        val reconciliation = CategoryReconciliation(cloud)
        database.withTransaction {
            val changes = reconciliation.plan(database.getFavouriteCategoriesDao().dump())
            if (changes.isEmpty()) return@withTransaction
            val moves = changes.filter { it.from.categoryId != it.toId }
                .map { Move(it.from.categoryId.toLong(), it.from.createdAt, it.toId.toLong()) }
            if (moves.isNotEmpty()) {
                val journal = Journal(UUID.randomUUID().toString(), moves)
                journalPrefs.edit(commit = true) { putString(KEY_JOURNAL, Json.encodeToString(Journal.serializer(), journal)) }
            }
            reconciliation.apply(database, changes)
        }
        finishPreferences()
    }

    private suspend fun finishPreferences() {
        val stored = journalPrefs.getString(KEY_JOURNAL, null) ?: return
        val journal = Json.decodeFromString(Journal.serializer(), stored)
        val first = journal.moves.first()
        val isApplied = database.getFavouriteCategoriesDao().findIncludingDeleted(first.from)?.createdAt != first.createdAt
        if (isApplied) {
            val mapping = journal.moves.associate { it.from to it.to }
            settings.remapFavouriteCategories(mapping, journal.token)
            displayPreferences.remapCategories(mapping, journal.token)
            coverStore.remapCategories(mapping, journal.token)
            val widgets = AppWidgetManager.getInstance(context)
                ?.getAppWidgetIds(ComponentName(context, ShelfWidgetProvider::class.java)) ?: IntArray(0)
            for (id in widgets) {
                AppWidgetConfig(context, ShelfWidgetProvider::class.java, id).remapCategories(mapping, journal.token)
            }
        }
        journalPrefs.edit(commit = true) { remove(KEY_JOURNAL) }
    }

    private companion object {
        const val KEY_JOURNAL = "journal"
    }
}
