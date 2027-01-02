package org.skepsun.kototoro.core.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.text.uiString

/** Persisted keys remain opaque: Android and desktop support different sets of reader modes and backgrounds. */
data class ReaderModeSettingsUiState(
    val mode: String,
    val detectMode: Boolean,
    /** Null on hosts that place [ReaderBackgroundSettingsRow] elsewhere (Android folds it away). */
    val background: String? = null,
)

data class ReaderModeSettingsIcons(
    val mode: Painter? = null,
    val detectMode: Painter? = null,
    val background: Painter? = null,
)

/** Shared reading-mode group; the host owns scrolling, persistence and any device-specific display controls. */
@Composable
fun ReaderModeSettingsContent(
    state: ReaderModeSettingsUiState,
    modeOptions: List<PreferenceChoice<String>>,
    backgroundOptions: List<PreferenceChoice<String>> = emptyList(),
    onModeChange: (String) -> Unit,
    onDetectModeChange: (Boolean) -> Unit,
    onBackgroundChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icons: ReaderModeSettingsIcons = ReaderModeSettingsIcons(),
    title: String = uiString("reader_settings_group_reading_mode"),
    platformSettings: (@Composable ColumnScope.() -> Unit)? = null,
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    var modeDialogVisible by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("reader-mode-settings-content")) {
        SettingsSectionHeader(title)
        SettingsGroup {
            SettingsValueRow(uiString("default_mode"), null,
                modeOptions.firstOrNull { it.value == state.mode }?.label,
                enabled, { modeDialogVisible = true }, testTag = "reader-setting-mode",
                leadingIcon = icons.mode,
                modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
            SettingsRowDivider()
            SettingsSwitchRow(uiString("detect_reader_mode"), uiString("detect_reader_mode_summary"),
                state.detectMode, enabled, onDetectModeChange, testTag = "reader-setting-detect-mode",
                leadingIcon = icons.detectMode,
                modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
            if (state.background != null) {
                SettingsRowDivider()
                ReaderBackgroundSettingsRow(state.background, backgroundOptions, onBackgroundChange,
                    enabled = enabled, icon = icons.background, renderDialog = renderDialog)
            }
            if (platformSettings != null) {
                SettingsRowDivider()
                platformSettings()
            }
        }
    }
    if (modeDialogVisible) {
        PreferenceChoiceDialog(
            title = uiString("default_mode"), selected = state.mode, options = modeOptions,
            onSelect = onModeChange, onDismiss = { modeDialogVisible = false }, enabled = enabled,
            tagPrefix = "reader-mode", renderDialog = renderDialog,
        )
    }
}

@Composable
fun ReaderBackgroundSettingsRow(
    background: String,
    options: List<PreferenceChoice<String>>,
    onChange: (String) -> Unit,
    enabled: Boolean = true,
    icon: Painter? = null,
    renderDialog: @Composable (PreferenceDialogContent) -> Unit = { PreferenceDialog(it) },
) {
    var dialogVisible by remember { mutableStateOf(false) }
    SettingsValueRow(uiString("reader_background"), null,
        options.firstOrNull { it.value == background }?.label,
        enabled, { dialogVisible = true }, testTag = "reader-setting-background", leadingIcon = icon,
        modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
    if (dialogVisible) {
        PreferenceChoiceDialog(
            title = uiString("reader_background"), selected = background, options = options,
            onSelect = onChange, onDismiss = { dialogVisible = false }, enabled = enabled,
            tagPrefix = "reader-background", renderDialog = renderDialog,
        )
    }
}

/** The novel rules entrances shared by the Android novel tab and desktop reader settings. */
@Composable
fun NovelRuleSettingsRows(
    onReplaceRulesClick: () -> Unit,
    onDictionaryRulesClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    replaceRulesIcon: Painter? = null,
    dictionaryRulesIcon: Painter? = null,
) {
    Column(modifier.fillMaxWidth()) {
        SettingsValueRow(uiString("replace_rules"), uiString("replace_rules_summary"), null,
            enabled, onReplaceRulesClick, testTag = "reader-setting-replace-rules", leadingIcon = replaceRulesIcon,
            modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
        SettingsRowDivider()
        SettingsValueRow(uiString("dictionary_rules"), uiString("dictionary_rules_summary"), null,
            enabled, onDictionaryRulesClick, testTag = "reader-setting-dictionary-rules", leadingIcon = dictionaryRulesIcon,
            modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
    }
}
