package org.skepsun.kototoro.reader.ui.compose

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ChromeReaderMode
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChoiceChips
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChromeTopBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderFloatingControlButton
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionGroup
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSection
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSwitchRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressDock
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.forEInk
import org.skepsun.kototoro.reader.ui.compose.design.materialReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.readerControlContentColor
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelHost
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelSurfaceMode
import kotlin.math.roundToInt

/**
 * The 4 simplified reading mode choices exposed in Kototoro Pure's manga reader.
 */
internal enum class PureReaderModeChoice {
    AUTO,
    WEBTOON,
    RTL,
    LTR,
}

internal fun resolvePureReaderModeChoice(
    currentMode: ReaderMode,
    isAutoModeSelected: Boolean,
): PureReaderModeChoice = when {
    isAutoModeSelected -> PureReaderModeChoice.AUTO
    currentMode == ReaderMode.WEBTOON -> PureReaderModeChoice.WEBTOON
    currentMode == ReaderMode.REVERSED -> PureReaderModeChoice.RTL
    else -> PureReaderModeChoice.LTR
}

/** What Auto does. With webtoon as the default it does not detect anything, see `ReaderModeSession.redetect`. */
@StringRes
internal fun pureAutoModeSubtitleRes(defaultMode: ReaderMode): Int = if (defaultMode == ReaderMode.WEBTOON) {
    R.string.pure_reader_mode_auto_webtoon_subtitle
} else {
    R.string.pure_reader_mode_auto_subtitle
}

internal fun isPureDoublePageEnabled(
    landscapeEnabled: Boolean,
    foldableEnabled: Boolean,
): Boolean = landscapeEnabled || foldableEnabled

internal fun isPureDoublePageSwitchEnabled(mode: ReaderMode): Boolean =
    mode == ReaderMode.STANDARD || mode == ReaderMode.REVERSED

/**
 * Pure reader top bar unified with the main app's MD3E [ReaderChromeTopBar]:
 * Back capsule + centered [ReaderChapterTitleChip] (opens chapters) + trailing Mode/Layout capsule.
 * Inherits the active MaterialKolor HCT theme cleanly with zero backdrop blur.
 */
@Composable
internal fun PureReaderTopBar(
    title: String,
    subtitle: String,
    showSecondaryControls: Boolean,
    onNavigateBack: () -> Unit,
    onChaptersClick: () -> Unit,
    onModeOptionsClick: () -> Unit,
    modifier: Modifier = Modifier,
    titleFocusRequester: FocusRequester? = null,
) {
    ReaderChromeTopBar(
        title = title,
        subtitle = subtitle,
        chapterTitleAtBottom = false,
        backDescription = stringResource(androidx.appcompat.R.string.abc_action_bar_up_description),
        optionsDescription = stringResource(R.string.pure_reader_control_mode),
        onNavigateBack = onNavigateBack,
        onChapters = onChaptersClick,
        onOptions = onModeOptionsClick,
        modifier = modifier,
        titleFocusRequester = titleFocusRequester,
        contentColor = readerControlContentColor(),
        showSecondaryControls = showSecondaryControls,
    )
}

/**
 * Floating MD3E reader controls column unified with the main app's [ReaderFloatingControlButton]
 * architecture, focused strictly on Pure's 4 manga essentials:
 * 1. 阅读模式 (Reading Mode + Landscape/Foldable Double-Page)
 * 2. 亮度 (Brightness)
 * 3. 章节 (Chapters)
 * 4. 书签 (Bookmark)
 */
@Composable
internal fun PureReaderControlsBar(
    modeSheetOpen: Boolean,
    brightnessOverlayOpen: Boolean,
    chaptersOpen: Boolean,
    bookmarkAdded: Boolean,
    showLabels: Boolean,
    onModeClick: () -> Unit,
    onBrightnessClick: () -> Unit,
    onChaptersClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onBookmarkLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .then(
                if (showLabels) {
                    Modifier
                        .width(IntrinsicSize.Max)
                        .widthIn(max = 200.dp)
                } else {
                    Modifier
                },
            )
            .testTag("pure-reader-controls-bar"),
    ) {
        ReaderFloatingControlButton(
            icon = rememberVectorPainter(Icons.AutoMirrored.Rounded.ChromeReaderMode),
            contentDescription = stringResource(R.string.pure_reader_control_mode),
            label = stringResource(R.string.pure_reader_control_mode),
            active = modeSheetOpen,
            showLabel = showLabels,
            onClick = onModeClick,
            modifier = Modifier.testTag("pure-reader-control-mode"),
        )
        ReaderFloatingControlButton(
            icon = rememberVectorPainter(Icons.Rounded.Brightness6),
            contentDescription = stringResource(R.string.pure_reader_control_brightness),
            label = stringResource(R.string.pure_reader_control_brightness),
            active = brightnessOverlayOpen,
            showLabel = showLabels,
            onClick = onBrightnessClick,
            modifier = Modifier.testTag("pure-reader-control-brightness"),
        )
        ReaderFloatingControlButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = stringResource(R.string.pure_reader_control_chapters),
            label = stringResource(R.string.pure_reader_control_chapters),
            active = chaptersOpen,
            showLabel = showLabels,
            onClick = onChaptersClick,
            modifier = Modifier.testTag("pure-reader-control-chapters"),
        )
        ReaderFloatingControlButton(
            icon = painterResource(
                if (bookmarkAdded) R.drawable.ic_bookmark_added else R.drawable.ic_bookmark,
            ),
            contentDescription = stringResource(
                if (bookmarkAdded) R.string.bookmark_remove else R.string.bookmark_add,
            ),
            label = stringResource(R.string.pure_reader_control_bookmark),
            active = bookmarkAdded,
            showLabel = showLabels,
            onClick = onBookmarkClick,
            onLongClick = onBookmarkLongClick,
            modifier = Modifier.testTag("pure-reader-control-bookmark"),
        )
    }
}

/**
 * Compact MD3E brightness slider docked above the main app's page scrubber using [ReaderProgressDock].
 * Inherits the active MaterialKolor HCT theme cleanly (zero backdrop blur, zero hardcoded dark palette).
 */
@Composable
internal fun PureReaderBrightnessOverlay(
    brightness: Float?,
    onBrightnessChange: (Float?) -> Unit,
    onDismiss: () -> Unit,
    showCloseButton: Boolean = false,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismiss)
    val effectiveValue = brightness ?: 0.5f
    val percentLabel = if (brightness == null) {
        stringResource(R.string.pure_reader_brightness_system)
    } else {
        "${(brightness * 100f).roundToInt()}%"
    }
    val colors = MaterialTheme.colorScheme

    ReaderProgressDock(
        isIosStyle = false,
        modifier = modifier.testTag("pure-reader-brightness-overlay"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Brightness6,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.pure_reader_brightness_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = percentLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.primary,
                    )
                    val isSystem = brightness == null
                    Surface(
                        shape = CircleShape,
                        color = if (isSystem) colors.primaryContainer else colors.surfaceContainerHigh,
                        contentColor = if (isSystem) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                onBrightnessChange(if (isSystem) 0.5f else null)
                            },
                    ) {
                        Text(
                            text = stringResource(R.string.pure_reader_brightness_system),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    if (showCloseButton) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.close),
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            Slider(
                value = effectiveValue,
                onValueChange = { raw ->
                    onBrightnessChange(raw.coerceIn(0.05f, 1.0f))
                },
                valueRange = 0.05f..1.0f,
                colors = SliderDefaults.colors(
                    thumbColor = colors.primary,
                    activeTrackColor = colors.primary,
                    inactiveTrackColor = colors.surfaceContainerHighest,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Anchored MD3E sheet unified with the main app's [ReaderPanelHost] and [ReaderChoiceChips] /
 * [ReaderOptionSwitchRow], exposing ONLY Pure's manga essentials:
 * - Reading Mode: 自动 (Auto) / 条漫 (Webtoon) / 左翻 (R→L) / 右翻 (L→R)
 * - Landscape / Foldable Double-Page toggle
 * - Smart zoom toggle
 *
 * Uses [ReaderPanelSurfaceMode.Opaque] (zero backdrop blur) and inherits the user's MaterialKolor
 * HCT theme cleanly in Light, Dark, and AMOLED modes.
 */
@Composable
internal fun PureReaderModeModalSheet(
    visible: Boolean,
    currentMode: ReaderMode,
    defaultMode: ReaderMode,
    selectedChoice: PureReaderModeChoice,
    doublePageEnabled: Boolean,
    smartZoomEnabled: Boolean,
    eInkMode: Boolean,
    onSelectChoice: (PureReaderModeChoice) -> Unit,
    onDoublePageChanged: (Boolean) -> Unit,
    onSmartZoomChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val colorScheme = MaterialTheme.colorScheme
    val panelColors = remember(colorScheme, eInkMode) {
        val base = materialReaderPanelColors(colorScheme)
        if (eInkMode) base.forEInk() else base
    }
    val surfaceMode = if (eInkMode) ReaderPanelSurfaceMode.EInk else ReaderPanelSurfaceMode.Opaque
    val modeChoices = listOf(
        PureModeChoiceSpec(
            choice = PureReaderModeChoice.AUTO,
            label = stringResource(R.string.pure_reader_mode_auto),
            subtitle = stringResource(pureAutoModeSubtitleRes(defaultMode)),
            icon = Icons.Rounded.AutoAwesome,
        ),
        PureModeChoiceSpec(
            choice = PureReaderModeChoice.WEBTOON,
            label = stringResource(R.string.pure_reader_mode_webtoon),
            subtitle = stringResource(R.string.pure_reader_mode_webtoon_subtitle),
            icon = Icons.Rounded.ViewAgenda,
        ),
        PureModeChoiceSpec(
            choice = PureReaderModeChoice.RTL,
            label = stringResource(R.string.pure_reader_mode_rtl),
            subtitle = stringResource(R.string.pure_reader_mode_rtl_subtitle),
            icon = Icons.Rounded.SwapHoriz,
        ),
        PureModeChoiceSpec(
            choice = PureReaderModeChoice.LTR,
            label = stringResource(R.string.pure_reader_mode_ltr),
            subtitle = stringResource(R.string.pure_reader_mode_ltr_subtitle),
            icon = Icons.AutoMirrored.Rounded.ChromeReaderMode,
        ),
    )
    val selectedIndex = modeChoices.indexOfFirst { it.choice == selectedChoice }.coerceAtLeast(0)
    val doublePageSwitchEnabled = isPureDoublePageSwitchEnabled(currentMode)

    ReaderPanelHost(
        colors = panelColors,
        surfaceMode = surfaceMode,
        onDismissRequest = onDismiss,
        usePeekAnchor = true,
        collapseHeaderWhenExpanded = false,
        modifier = modifier.testTag("pure-reader-mode-sheet"),
        header = {
            val activePanelColors = currentReaderPanelColors()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ReaderOptionSection(title = stringResource(R.string.pure_reader_mode_sheet_title)) {
                    ReaderChoiceChips(
                        options = modeChoices.map { it.label },
                        selectedIndex = selectedIndex,
                        onSelected = { index ->
                            onSelectChoice(modeChoices[index].choice)
                        },
                        icon = { index ->
                            Icon(
                                imageVector = modeChoices[index].icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        height = 60.dp,
                        modifier = Modifier.testTag("pure-reader-mode-chips"),
                    )
                    Text(
                        text = modeChoices[selectedIndex].subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = activePanelColors.contentSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                ReaderOptionGroup {
                    ReaderOptionSwitchRow(
                        label = stringResource(R.string.pure_reader_double_page_title),
                        subtitle = stringResource(
                            if (doublePageSwitchEnabled) {
                                R.string.pure_reader_double_page_summary
                            } else {
                                R.string.pure_reader_double_page_paged_only
                            },
                        ),
                        checked = doublePageEnabled,
                        enabled = doublePageSwitchEnabled,
                        onCheckedChange = onDoublePageChanged,
                        modifier = Modifier.testTag("pure-reader-double-page-switch"),
                    )
                    ReaderOptionSwitchRow(
                        label = stringResource(R.string.reader_smart_zoom),
                        subtitle = stringResource(R.string.reader_smart_zoom_model_hint),
                        checked = smartZoomEnabled,
                        onCheckedChange = onSmartZoomChanged,
                        modifier = Modifier.testTag("pure-reader-smart-zoom-switch"),
                    )
                }
            }
        },
        content = {},
    )
}

private data class PureModeChoiceSpec(
    val choice: PureReaderModeChoice,
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
)

internal fun Context.applyPureReaderWindowBrightness(brightness: Float?) {
    val activity = findHostActivity() ?: return
    val window = activity.window ?: return
    val params = window.attributes
    params.screenBrightness = brightness?.coerceIn(0.05f, 1.0f)
        ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    window.attributes = params
}

internal fun Context.readPureReaderWindowBrightness(): Float? {
    val activity = findHostActivity() ?: return null
    val current = activity.window?.attributes?.screenBrightness
        ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    return if (current in 0.01f..1.0f) current else null
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
