package org.skepsun.kototoro.favourites.domain

import android.content.Context
import android.content.res.Configuration
import dagger.hilt.android.qualifiers.ApplicationContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.prefs.AppSettings
import java.util.Locale
import javax.inject.Inject

/**
 * Databases created before #996 seeded the default Favorites category as "Read later", which reads wrong in the anime
 * space (#991); new databases seed the media-neutral "Later". This renames that seeded category once, on Android only
 * (desktop and iOS never seed one).
 *
 * The category is an ordinary, editable, synced row, so the rename stays narrow: see [legacyLaterCategoryToRename].
 */
class LegacyLaterCategoryRename @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MangaDatabase,
    private val settings: AppSettings,
) {

    suspend operator fun invoke() {
        if (settings.isLegacyLaterCategoryRenamed) return
        val english = englishResources()
        val newTitle = context.getString(R.string.favourites_category_later)
        val legacyTitles = setOf(context.getString(R.string.read_later), english.getString(R.string.read_later))
        val dao = database.getFavouriteCategoriesDao()
        val categories = dao.findAll()
        val id = legacyLaterCategoryToRename(
            categories = categories.map { LaterCategoryCandidate(it.categoryId.toLong(), it.title, it.createdAt) },
            legacyTitles = legacyTitles,
            newTitle = newTitle,
            newTitleIsTranslated = isEnglish() || newTitle != english.getString(R.string.favourites_category_later),
        )
        if (id != null) {
            val category = categories.first { it.categoryId.toLong() == id }
            dao.update(id, newTitle, category.order, category.track, category.isVisibleInLibrary)
        }
        settings.isLegacyLaterCategoryRenamed = true
    }

    private fun isEnglish() = context.resources.configuration.locales[0].language == Locale.ENGLISH.language

    private fun englishResources() = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
    ).resources
}

data class LaterCategoryCandidate(val id: Long, val title: String, val createdAt: Long)

/**
 * The category to rename, or null to leave everything as it is:
 * - only when [newTitleIsTranslated]: a language without a "Later" translation would otherwise turn its own
 *   "Read later" into the English word;
 * - not when a category already has [newTitle], to avoid two categories with the same name;
 * - only a category still titled exactly one of [legacyTitles] (so a renamed one is the user's choice), and of those
 *   the oldest, which is the one the database seeded.
 */
fun legacyLaterCategoryToRename(
    categories: List<LaterCategoryCandidate>,
    legacyTitles: Set<String>,
    newTitle: String,
    newTitleIsTranslated: Boolean,
): Long? {
    if (!newTitleIsTranslated || newTitle in legacyTitles) return null
    if (categories.any { it.title == newTitle }) return null
    return categories.filter { it.title in legacyTitles }.minByOrNull { it.createdAt }?.id
}
