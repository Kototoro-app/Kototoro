package org.skepsun.kototoro.core.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.text.uiString

/** The display preferences both hosts already persist; device-specific controls stay in the host. */
data class ReaderDisplaySettingsUiState(
    /** Null, like [hideMenuBlur], on hosts that place the row elsewhere (Android folds both away). */
    val chapterTitleAtBottom: Boolean?,
    /** Null on hosts whose reader draws no page number (Android). */
    val pageNumbers: Boolean? = null,
    val liveSeek: Boolean = false,
    val hideMenuBlur: Boolean? = false,
)

data class ReaderDisplaySettingsIcons(
    val chapterTitleAtBottom: Painter? = null,
    val pageNumbers: Painter? = null,
    val liveSeek: Painter? = null,
    val hideMenuBlur: Painter? = null,
)

/** Shared display group, including labels, summaries, switch semantics and TV focus. Hosts own scrolling. */
@Composable
fun ReaderDisplaySettingsContent(
    state: ReaderDisplaySettingsUiState,
    onChapterTitleAtBottomChange: (Boolean) -> Unit = {},
    onPageNumbersChange: (Boolean) -> Unit = {},
    onHideMenuBlurChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icons: ReaderDisplaySettingsIcons = ReaderDisplaySettingsIcons(),
    pageNumbersSummary: String? = uiString("show_pages_numbers_summary"),
    platformControlsBefore: (@Composable ColumnScope.() -> Unit)? = null,
    platformControlsAfter: (@Composable ColumnScope.() -> Unit)? = null,
    onLiveSeekChange: (Boolean) -> Unit = {},
    sliderPreview: (@Composable (enabled: Boolean) -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().testTag("reader-display-settings-content")) {
        SettingsSectionHeader(uiString("reader_settings_group_display"))
        SettingsGroup {
            if (platformControlsBefore != null) {
                platformControlsBefore()
                SettingsRowDivider()
            }
            SettingsSwitchRow(uiString("reader_live_seek"), uiString("reader_live_seek_summary"),
                state.liveSeek, enabled, onLiveSeekChange, testTag = "reader-setting-live-seek",
                leadingIcon = icons.liveSeek,
                modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
            if (sliderPreview != null) {
                SettingsRowDivider()
                sliderPreview(enabled && !state.liveSeek)
            }
            if (state.chapterTitleAtBottom != null) {
                SettingsRowDivider()
                ReaderChapterTitleSettingsRow(state.chapterTitleAtBottom, onChapterTitleAtBottomChange,
                    enabled = enabled, icon = icons.chapterTitleAtBottom)
            }
            if (state.pageNumbers != null) {
                SettingsRowDivider()
                SettingsSwitchRow(uiString("show_pages_numbers"), pageNumbersSummary,
                    state.pageNumbers, enabled, onPageNumbersChange, testTag = "reader-setting-page-numbers",
                    leadingIcon = icons.pageNumbers,
                    modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
            }
            if (state.hideMenuBlur != null) {
                SettingsRowDivider()
                ReaderHideMenuBlurSettingsRow(state.hideMenuBlur, onHideMenuBlurChange,
                    enabled = enabled, icon = icons.hideMenuBlur)
            }
            if (platformControlsAfter != null) {
                SettingsRowDivider()
                platformControlsAfter()
            }
        }
    }
}

@Composable
fun ReaderChapterTitleSettingsRow(
    atBottom: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    SettingsSwitchRow(uiString("reader_chapter_title_at_bottom"),
        uiString("reader_chapter_title_at_bottom_summary"), atBottom,
        enabled, onChange, testTag = "reader-setting-chapter-title-bottom", leadingIcon = icon,
        modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
}

@Composable
fun ReaderHideMenuBlurSettingsRow(
    hidden: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    SettingsSwitchRow(uiString("reader_hide_menu_blur"), uiString("reader_hide_menu_blur_summary"),
        hidden, enabled, onChange, testTag = "reader-setting-hide-menu-blur", leadingIcon = icon,
        modifier = Modifier.tvFocusable(enabled = enabled, addFocusTarget = false))
}
