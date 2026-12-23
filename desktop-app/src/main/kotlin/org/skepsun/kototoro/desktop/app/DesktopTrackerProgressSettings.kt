package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences

/** A local opt-in; never infer it from a signed-in tracker or an existing binding. */
internal class DesktopTrackerProgressSettings(private val preferences: SourcePreferences) {
    private val titleKey = "tracker_title_language"
    private val mutableTitleLanguage = MutableStateFlow(TrackingTitleLanguage.fromKey(
        (preferences.snapshot()[titleKey] as? SourcePreferenceValue.Text)?.value))
    val titleLanguage = mutableTitleLanguage.asStateFlow()
    fun setTitleLanguage(value: TrackingTitleLanguage) {
        preferences.edit(SourcePreferenceEdit(changes = mapOf(titleKey to SourcePreferenceValue.Text(value.key))))
        mutableTitleLanguage.value = value
    }

    private val mutableEnabled = MutableStateFlow(readEnabled())
    val enabled = mutableEnabled.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        preferences.edit(SourcePreferenceEdit(changes = mapOf(KEY to SourcePreferenceValue.Toggle(enabled))))
        mutableEnabled.value = readEnabled()
    }

    private fun readEnabled(): Boolean =
        (preferences.snapshot()[KEY] as? SourcePreferenceValue.Toggle)?.value == true

    private companion object {
        const val KEY = "tracker_two_way_progress_enabled"
    }
}
