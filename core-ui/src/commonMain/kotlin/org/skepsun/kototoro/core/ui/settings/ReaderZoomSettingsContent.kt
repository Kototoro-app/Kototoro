package org.skepsun.kototoro.core.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.text.uiString

/** Different crop editors keep their original storage and commit semantics in the host. */
sealed interface ReaderCropSetting {
    data class CurrentMode(val checked: Boolean, val onChange: (Boolean) -> Unit) : ReaderCropSetting
    data class ByReaderType(
        val selected: Set<String>,
        val options: List<PreferenceChoice<String>>,
        val onChange: (Set<String>) -> Unit,
    ) : ReaderCropSetting
}

data class ReaderZoomSettingsUiState(
    val fitMode: String,
    val animation: String,
    val animationEnabled: Boolean = true,
)

data class ReaderZoomSettingsIcons(
    val fit: Painter? = null,
    val crop: Painter? = null,
    val animation: Painter? = null,
)

/** Shared zoom/crop/animation group; the rows are public so a host can also place them in a group of its own. */
@Composable
fun ReaderZoomSettingsContent(
    state: ReaderZoomSettingsUiState,
    fitOptions: List<PreferenceChoice<String>>,
    animationOptions: List<PreferenceChoice<String>>,
    crop: ReaderCropSetting,
    onFitChange: (String) -> Unit,
    onAnimationChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icons: ReaderZoomSettingsIcons = ReaderZoomSettingsIcons(),
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    Column(modifier.fillMaxWidth().testTag("reader-zoom-settings-content")) {
        SettingsSectionHeader(uiString("reader_settings_group_zoom_scroll"))
        SettingsGroup {
            ReaderFitSettingsRow(state.fitMode, fitOptions, onFitChange, enabled, icons.fit, renderDialog)
            SettingsRowDivider()
            ReaderCropSettingsRow(crop, enabled, icons.crop, renderDialog)
            SettingsRowDivider()
            ReaderAnimationSettingsRow(state.animation, animationOptions, onAnimationChange,
                enabled && state.animationEnabled, icons.animation, renderDialog)
        }
    }
}

@Composable
fun ReaderFitSettingsRow(
    fitMode: String,
    options: List<PreferenceChoice<String>>,
    onChange: (String) -> Unit,
    enabled: Boolean = true,
    icon: Painter? = null,
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    var dialogVisible by remember { mutableStateOf(false) }
    SettingsValueRow(uiString("scale_mode"), null,
        options.firstOrNull { it.value == fitMode }?.label,
        enabled, { dialogVisible = true }, testTag = "reader-setting-fit", leadingIcon = icon,
        modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
    if (dialogVisible) {
        PreferenceChoiceDialog(
            title = uiString("scale_mode"), selected = fitMode, options = options,
            onSelect = onChange, onDismiss = { dialogVisible = false }, enabled = enabled,
            tagPrefix = "reader-fit", renderDialog = renderDialog)
    }
}

@Composable
fun ReaderCropSettingsRow(
    crop: ReaderCropSetting,
    enabled: Boolean = true,
    icon: Painter? = null,
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    when (crop) {
        is ReaderCropSetting.CurrentMode -> SettingsSwitchRow(
            uiString("crop_pages"), null, crop.checked, enabled, crop.onChange,
            testTag = "reader-setting-crop", leadingIcon = icon,
            modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
        is ReaderCropSetting.ByReaderType -> {
            var dialogVisible by remember { mutableStateOf(false) }
            SettingsValueRow(
                uiString("crop_pages"), null,
                crop.options.filter { it.value in crop.selected }.joinToString { it.label }
                    .ifBlank { uiString("none") },
                enabled, { dialogVisible = true },
                testTag = "reader-setting-crop", leadingIcon = icon,
                modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
            if (dialogVisible) {
                PreferenceMultiChoiceDialog(
                    title = uiString("crop_pages"), selected = crop.selected, options = crop.options,
                    onValueChange = crop.onChange, onDismiss = { dialogVisible = false }, enabled = enabled,
                    tagPrefix = "reader-crop", renderDialog = renderDialog,
                )
            }
        }
    }
}

@Composable
fun ReaderAnimationSettingsRow(
    animation: String,
    options: List<PreferenceChoice<String>>,
    onChange: (String) -> Unit,
    enabled: Boolean = true,
    icon: Painter? = null,
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    var dialogVisible by remember { mutableStateOf(false) }
    SettingsValueRow(uiString("pages_animation"), null,
        options.firstOrNull { it.value == animation }?.label,
        enabled, { dialogVisible = true }, testTag = "reader-setting-animation", leadingIcon = icon,
        modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
    if (dialogVisible) {
        PreferenceChoiceDialog(
            title = uiString("pages_animation"), selected = animation, options = options,
            onSelect = onChange, onDismiss = { dialogVisible = false }, enabled = enabled,
            tagPrefix = "reader-animation", renderDialog = renderDialog)
    }
}
