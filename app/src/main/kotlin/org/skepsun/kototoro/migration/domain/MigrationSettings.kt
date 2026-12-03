package org.skepsun.kototoro.migration.domain

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import org.skepsun.kototoro.core.model.ContentTypeFamily
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MigrationSettings @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("migration", Context.MODE_PRIVATE)

    /** Ordered target source names for a content family, or null when never chosen. */
    fun getTargetSourceNames(family: ContentTypeFamily): List<String>? =
        prefs.getString(KEY_SOURCES_PREFIX + family.name, null)?.split('\n')?.filter { it.isNotEmpty() }

    fun setTargetSourceNames(family: ContentTypeFamily, names: List<String>) =
        prefs.edit { putString(KEY_SOURCES_PREFIX + family.name, names.joinToString("\n")) }

    var dataFlags: Set<MigrationDataFlag>
        get() = MigrationDataFlag.fromBits(prefs.getInt(KEY_FLAGS, MigrationDataFlag.toBits(MigrationDataFlag.ALL)))
        set(value) = prefs.edit { putInt(KEY_FLAGS, MigrationDataFlag.toBits(value)) }

    var matchMode: MatchMode
        get() = prefs.getString(KEY_MATCH_MODE, null)
            ?.let { name -> MatchMode.entries.firstOrNull { it.name == name } } ?: MatchMode.FIRST_HIT
        set(value) = prefs.edit { putString(KEY_MATCH_MODE, value.name) }

    var extraQuery: String
        get() = prefs.getString(KEY_EXTRA_QUERY, null).orEmpty()
        set(value) = prefs.edit { putString(KEY_EXTRA_QUERY, value) }

    var isDeepSearch: Boolean
        get() = prefs.getBoolean(KEY_DEEP_SEARCH, false)
        set(value) = prefs.edit { putBoolean(KEY_DEEP_SEARCH, value) }

    var hideUnmatched: Boolean
        get() = prefs.getBoolean(KEY_HIDE_UNMATCHED, false)
        set(value) = prefs.edit { putBoolean(KEY_HIDE_UNMATCHED, value) }

    var hideWithoutUpdates: Boolean
        get() = prefs.getBoolean(KEY_HIDE_NO_UPDATES, false)
        set(value) = prefs.edit { putBoolean(KEY_HIDE_NO_UPDATES, value) }

    var isDuplicateCheckEnabled: Boolean
        get() = prefs.getBoolean(KEY_DUPLICATE_CHECK, true)
        set(value) = prefs.edit { putBoolean(KEY_DUPLICATE_CHECK, value) }

    /** Key of the unhealthy-source set the user dismissed on the favourites banner. */
    var dismissedHealthKey: String?
        get() = prefs.getString(KEY_DISMISSED_HEALTH, null)
        set(value) = prefs.edit { putString(KEY_DISMISSED_HEALTH, value) }

    /** Duplicate groups (see [LibraryDuplicateGroup.key]) the user marked as not duplicates. */
    var ignoredDuplicateKeys: Set<String>
        get() = prefs.getStringSet(KEY_IGNORED_DUPLICATES, emptySet()).orEmpty()
        set(value) = prefs.edit { putStringSet(KEY_IGNORED_DUPLICATES, value) }

    /** Whether the duplicates finder also joins near titles (see [DuplicateGroupingRules]). */
    var isDuplicateFuzzy: Boolean
        get() = prefs.getBoolean(KEY_DUPLICATE_FUZZY, false)
        set(value) = prefs.edit { putBoolean(KEY_DUPLICATE_FUZZY, value) }

    /** Minimum title similarity for fuzzy duplicates, [MIN_DUPLICATE_THRESHOLD]..[MAX_DUPLICATE_THRESHOLD]. */
    var duplicateThreshold: Float
        get() = prefs.getFloat(KEY_DUPLICATE_THRESHOLD, DEFAULT_DUPLICATE_THRESHOLD)
            .coerceIn(MIN_DUPLICATE_THRESHOLD, MAX_DUPLICATE_THRESHOLD)
        set(value) = prefs.edit {
            putFloat(KEY_DUPLICATE_THRESHOLD, value.coerceIn(MIN_DUPLICATE_THRESHOLD, MAX_DUPLICATE_THRESHOLD))
        }

    /** The threshold to group with, or null for exact matching only. */
    val duplicateFuzzyThreshold: Double?
        get() = if (isDuplicateFuzzy) duplicateThreshold.toDouble() else null

    companion object {
        const val DEFAULT_DUPLICATE_THRESHOLD = 0.8f
        const val MIN_DUPLICATE_THRESHOLD = 0.5f
        const val MAX_DUPLICATE_THRESHOLD = 0.95f

        const val KEY_DUPLICATE_FUZZY = "duplicate_fuzzy"
        const val KEY_DUPLICATE_THRESHOLD = "duplicate_threshold"
        const val KEY_IGNORED_DUPLICATES = "ignored_duplicates"
        const val KEY_SOURCES_PREFIX = "sources_"
        const val KEY_FLAGS = "flags"
        const val KEY_MATCH_MODE = "match_mode"
        const val KEY_EXTRA_QUERY = "extra_query"
        const val KEY_DEEP_SEARCH = "deep_search"
        const val KEY_HIDE_UNMATCHED = "hide_unmatched"
        const val KEY_HIDE_NO_UPDATES = "hide_no_updates"
        const val KEY_DUPLICATE_CHECK = "duplicate_check"
        const val KEY_DISMISSED_HEALTH = "dismissed_health"
    }
}
