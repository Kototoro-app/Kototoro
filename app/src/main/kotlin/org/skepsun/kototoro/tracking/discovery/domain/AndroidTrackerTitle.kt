package org.skepsun.kototoro.tracking.discovery.domain

import org.skepsun.kototoro.tracking.domain.decodeTrackerTitles
import org.skepsun.kototoro.tracking.domain.trackingDisplayTitle
import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import org.skepsun.kototoro.tracking.discovery.trackerTitleVariants

internal fun JSONObject.accountTitleVariants(service: Int): String? =
    org.skepsun.kototoro.tracking.domain.encodeTrackerTitles(workTitleVariants(service))

internal fun JSONObject.workTitleVariants(service: Int): Map<String, String> {
    val keys = when (service) {
        1 -> listOf("english", "japanese", "russian")
        2 -> listOf("title")
        3 -> listOf("alternative_titles")
        4 -> listOf("titles")
        5 -> listOf("name", "name_cn")
        7 -> listOf("en_title", "title_en", "title_romaji", "alt_titles")
        9 -> listOf("original_name", "original_title", "original_language", "translations", "kototoro_title_translation")
        else -> return emptyMap()
    }
    val subset = JSONObject()
    for (key in keys) if (!isNull(key)) subset.put(key, get(key))
    return trackerTitleVariants(service, Json.parseToJsonElement(subset.toString()).jsonObject)
}

/** Installed once from AppSettings. Reading mode in a composable observes preference changes. */
internal object AndroidTrackerTitles {
    const val KEY_TITLE_LANGUAGE = "tracker_title_language"
    private var prefs: android.content.SharedPreferences? = null
    private val selected = kotlinx.coroutines.flow.MutableStateFlow(TrackingTitleLanguage.DEFAULT)
    val changes: kotlinx.coroutines.flow.StateFlow<TrackingTitleLanguage> = selected
    var mode by androidx.compose.runtime.mutableStateOf(TrackingTitleLanguage.DEFAULT)
        private set

    @Synchronized
    fun initialize(preferences: android.content.SharedPreferences) {
        prefs = preferences
        reload()
    }

    /**
     * Takes over a language written to the preferences directly, as a restore does; without one it is the default.
     * Works on any thread. The lock keeps [mode], [changes] and the stored value together when the user chooses a
     * language at the same time.
     */
    @Synchronized
    fun reload() {
        val stored = TrackingTitleLanguage.fromKey(prefs?.getString(KEY_TITLE_LANGUAGE, null))
        mode = stored
        selected.value = stored
    }

    @Synchronized
    fun chooseMode(value: TrackingTitleLanguage) {
        prefs?.edit()?.putString(KEY_TITLE_LANGUAGE, value.key)?.apply()
        mode = value
        selected.value = value
    }

    fun requestLanguage(): String? = org.skepsun.kototoro.tracking.domain.trackerRequestLanguage(
        mode.key, java.util.Locale.getDefault().toLanguageTag(),
    )

    fun display(default: String, variants: Map<String, String>): String =
        trackingDisplayTitle(default, variants, mode.key, java.util.Locale.getDefault().toLanguageTag())

    fun displayCached(default: String?, json: String?): String? = default?.let { display(it, decodeTrackerTitles(json)) }
}
