package org.skepsun.kototoro.core.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.settings.compose.SettingsCollapsiblePreferenceGroup

/**
 * The playback settings page shared by Android's `PlaybackSettingsScreen` and desktop's
 * `DesktopPlaybackSettingsPage`.
 *
 * Values are the keys the hosts already persist (Android's `ReaderBackground` / `VideoDecoderMode` names); the shared
 * page does not read preferences or own player state. Choice labels come from the host because Android resolves the
 * option arrays and the desktop catalog resolves its own translations.
 */
data class PlaybackSettingsUiState(
    /** Background and the two opacities are null on hosts whose player does not apply them (Android): no row then. */
    val background: String?,
    val decoderMode: String,
    val controlsAlpha: Int? = null,
    val gradientAlpha: Int? = null,
)

/** Android's icons for the same rows; desktop passes none because its settings pages have no leading artwork. */
data class PlaybackSettingsRowIcons(
    val background: Painter? = null,
    val decoderMode: Painter? = null,
    val controlsAlpha: Painter? = null,
    val gradientAlpha: Painter? = null,
    val aiSettings: Painter? = null,
    val orientation: Painter? = null,
    val watchedThreshold: Painter? = null,
    val glassControls: Painter? = null,
    val streamingQuality: Painter? = null,
)

/** A host-owned on/off row, like Android's glass controls; hosts whose player lacks the feature leave it out. */
data class PlaybackSettingsToggle(
    val title: String,
    val summary: String?,
    val checked: Boolean,
    val onChange: (Boolean) -> Unit,
)

/** Android's extra door to the AI settings page; hosts without that screen leave it out. */
data class PlaybackSettingsAction(
    val title: String,
    val summary: String?,
    val onClick: () -> Unit,
)

/**
 * Android's choice of the orientation the player opens in; desktop windows have no orientation and leave it out.
 * The title and labels come from the host like [PlaybackSettingsAction]'s.
 */
data class PlaybackSettingsChoice(
    val title: String,
    val selected: String,
    val options: List<PreferenceChoice<String>>,
    val onSelect: (String) -> Unit,
)

/**
 * Android's slider for how far into an episode it counts as watched; hosts whose player does not apply the rule leave
 * it out.
 */
data class PlaybackSettingsThreshold(
    val value: Int,
    val range: IntRange,
    val onChange: (Int) -> Unit,
)

/**
 * The preference ranges Android defines for the two opacity sliders. The desktop player also clamps its live values to
 * them, so both hosts keep one definition instead of copying the numbers.
 */
object PlaybackSettingsRanges {
    val controlsAlpha: IntRange = 30..100
    val gradientAlpha: IntRange = 0..100
}

private enum class PlaybackDialog { BACKGROUND, DECODER, ORIENTATION, STREAMING_QUALITY }

@Composable
fun PlaybackSettingsContent(
    state: PlaybackSettingsUiState,
    decoderOptions: List<PreferenceChoice<String>>,
    onDecoderChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    backgroundOptions: List<PreferenceChoice<String>> = emptyList(),
    onBackgroundChange: (String) -> Unit = {},
    onControlsAlphaChange: (Int) -> Unit = {},
    onGradientAlphaChange: (Int) -> Unit = {},
    /** Space a floating top bar takes; the rows scroll beneath it. */
    contentPadding: PaddingValues = PaddingValues(0.dp),
    enabled: Boolean = true,
    icons: PlaybackSettingsRowIcons = PlaybackSettingsRowIcons(),
    aiSettings: PlaybackSettingsAction? = null,
    orientation: PlaybackSettingsChoice? = null,
    watchedThreshold: PlaybackSettingsThreshold? = null,
    glassControls: PlaybackSettingsToggle? = null,
    /** Android's app-wide quality for online playback. */
    streamingQuality: PlaybackSettingsChoice? = null,
    externalPlayerFallback: PlaybackSettingsToggle? = null,
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    var dialog by remember { mutableStateOf<PlaybackDialog?>(null) }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding).testTag("playback-settings-content"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(uiString("playback_settings"))
        SettingsGroup {
            if (state.background != null) {
                SettingsValueRow(uiString("video_background"), null,
                    backgroundOptions.firstOrNull { it.value == state.background }?.label, enabled,
                    { dialog = PlaybackDialog.BACKGROUND }, testTag = "playback-setting-background",
                    leadingIcon = icons.background)
            }
            if (orientation != null) {
                if (state.background != null) SettingsRowDivider()
                SettingsValueRow(orientation.title, null,
                    orientation.options.firstOrNull { it.value == orientation.selected }?.label, enabled,
                    { dialog = PlaybackDialog.ORIENTATION }, testTag = "playback-setting-orientation",
                    leadingIcon = icons.orientation)
            }
            if (streamingQuality != null) {
                SettingsRowDivider()
                SettingsValueRow(streamingQuality.title, null,
                    streamingQuality.options.firstOrNull { it.value == streamingQuality.selected }?.label, enabled,
                    { dialog = PlaybackDialog.STREAMING_QUALITY }, testTag = "playback-setting-streaming-quality",
                    leadingIcon = icons.streamingQuality)
            }
            if (watchedThreshold != null) {
                SettingsRowDivider()
                SettingsSliderRow(uiString("video_watched_threshold"), uiString("video_watched_threshold_summary"),
                    watchedThreshold.value, watchedThreshold.range, { "$it%" }, enabled, watchedThreshold.onChange,
                    step = 5, testTag = "playback-watched-threshold", leadingIcon = icons.watchedThreshold)
            }
            if (glassControls != null) {
                SettingsRowDivider()
                SettingsSwitchRow(glassControls.title, glassControls.summary, glassControls.checked, enabled,
                    glassControls.onChange, testTag = "playback-glass-controls", leadingIcon = icons.glassControls)
            }
            if (externalPlayerFallback != null) {
                SettingsRowDivider()
                SettingsSwitchRow(externalPlayerFallback.title, externalPlayerFallback.summary, externalPlayerFallback.checked,
                    enabled, externalPlayerFallback.onChange, testTag = "playback-external-mpv-fallback")
            }
            if (aiSettings != null) {
                SettingsRowDivider()
                SettingsValueRow(aiSettings.title, aiSettings.summary, null, enabled, aiSettings.onClick,
                    testTag = "playback-ai-settings", leadingIcon = icons.aiSettings)
            }
        }
        SettingsCollapsiblePreferenceGroup(
            title = uiString("playback_more_settings"),
            summary = uiString("playback_more_settings_summary"),
            enabled = enabled,
        ) {
            item("video_decoder_mode") {
                SettingsValueRow(uiString("video_decoder_mode"), null,
                    decoderOptions.firstOrNull { it.value == state.decoderMode }?.label, enabled,
                    { dialog = PlaybackDialog.DECODER }, testTag = "playback-setting-decoder",
                    leadingIcon = icons.decoderMode)
            }
            if (state.controlsAlpha != null) {
                item("video_controls_alpha") {
                    SettingsSliderRow(uiString("video_controls_alpha"), null, state.controlsAlpha,
                        PlaybackSettingsRanges.controlsAlpha, { "$it%" }, enabled,
                        { onControlsAlphaChange(it) }, testTag = "playback-controls-alpha",
                        leadingIcon = icons.controlsAlpha)
                }
            }
            if (state.gradientAlpha != null) {
                item("video_gradient_alpha") {
                    SettingsSliderRow(uiString("video_gradient_alpha"), null, state.gradientAlpha,
                        PlaybackSettingsRanges.gradientAlpha, { "$it%" }, enabled,
                        { onGradientAlphaChange(it) }, testTag = "playback-gradient-alpha",
                        leadingIcon = icons.gradientAlpha)
                }
            }
        }
    }
    when (dialog) {
        PlaybackDialog.BACKGROUND -> PreferenceChoiceDialog(
            title = uiString("video_background"), selected = state.background.orEmpty(),
            options = backgroundOptions, onSelect = onBackgroundChange,
            onDismiss = { dialog = null }, enabled = enabled,
            tagPrefix = "playback-background", renderDialog = renderDialog,
        )
        PlaybackDialog.DECODER -> PreferenceChoiceDialog(
            title = uiString("video_decoder_mode"), selected = state.decoderMode,
            options = decoderOptions, onSelect = onDecoderChange,
            onDismiss = { dialog = null }, enabled = enabled,
            tagPrefix = "playback-decoder", renderDialog = renderDialog,
        )
        PlaybackDialog.ORIENTATION -> if (orientation != null) {
            PreferenceChoiceDialog(
                title = orientation.title, selected = orientation.selected,
                options = orientation.options, onSelect = orientation.onSelect,
                onDismiss = { dialog = null }, enabled = enabled,
                tagPrefix = "playback-orientation", renderDialog = renderDialog,
            )
        }
        PlaybackDialog.STREAMING_QUALITY -> if (streamingQuality != null) {
            PreferenceChoiceDialog(
                title = streamingQuality.title, selected = streamingQuality.selected,
                options = streamingQuality.options, onSelect = streamingQuality.onSelect,
                onDismiss = { dialog = null }, enabled = enabled,
                tagPrefix = "playback-streaming-quality", renderDialog = renderDialog,
            )
        }
        null -> Unit
    }
}
