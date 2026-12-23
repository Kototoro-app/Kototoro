package org.skepsun.kototoro.settings.compose

import androidx.compose.runtime.Composable
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage

@Composable
fun TrackerTitlePreference(
    value: TrackingTitleLanguage,
    onValueChange: (TrackingTitleLanguage) -> Unit,
    enabled: Boolean = true,
    iconRes: Int? = null,
    summary: String = uiString("tracker_title_fallback"),
) {
    SettingsChoicePreference(
        title = uiString("tracker_title_language"),
        summary = summary,
        iconRes = iconRes,
        enabled = enabled,
        value = value,
        options = TrackingTitleLanguage.entries.map { mode ->
            val label = when (mode) {
                TrackingTitleLanguage.DEFAULT -> uiString("tracker_title_default")
                TrackingTitleLanguage.SYSTEM -> uiString("tracker_title_system")
                TrackingTitleLanguage.ENGLISH -> uiString("tracker_title_en")
                TrackingTitleLanguage.NATIVE -> uiString("tracker_title_native")
                TrackingTitleLanguage.ROMAJI -> uiString("tracker_title_romaji")
                TrackingTitleLanguage.CHINESE -> uiString("tracker_title_zh")
            }
            SettingsChoiceOption(mode, label)
        },
        onValueChange = onValueChange,
    )
}
