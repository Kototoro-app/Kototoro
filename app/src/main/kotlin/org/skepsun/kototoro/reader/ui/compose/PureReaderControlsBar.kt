package org.skepsun.kototoro.reader.ui.compose

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ChromeReaderMode
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.ui.theme.buildMaterialKolorScheme
import kotlin.math.roundToInt

/**
 * The 4 simplified reading mode choices exposed in Kototoro Pure's dark manga reader.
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

@Immutable
internal data class PureDarkReaderPalette(
    val dockSurface: Color,
    val sheetSurface: Color,
    val itemSurface: Color,
    val activeContainer: Color,
    val activeContent: Color,
    val primaryAccent: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val border: Color,
)

/**
 * Derives a guaranteed-dark Monet HCT tonal palette for Kototoro Pure's manga reader chrome,
 * independent of whether the system theme is currently light or dark. Zero backdrop blur.
 */
@Composable
internal fun rememberPureDarkReaderPalette(): PureDarkReaderPalette {
    val seedPrimary = MaterialTheme.colorScheme.primary
    return remember(seedPrimary) {
        val darkScheme: ColorScheme = buildMaterialKolorScheme(
            seedColor = seedPrimary,
            darkTheme = true,
            isAmoled = false,
            expressive = true,
        )
        PureDarkReaderPalette(
            dockSurface = darkScheme.surfaceContainerHigh,
            sheetSurface = darkScheme.surfaceContainer,
            itemSurface = darkScheme.surfaceContainerHighest,
            activeContainer = darkScheme.primaryContainer,
            activeContent = darkScheme.onPrimaryContainer,
            primaryAccent = darkScheme.primary,
            onSurface = darkScheme.onSurface,
            onSurfaceVariant = darkScheme.onSurfaceVariant,
            border = darkScheme.outlineVariant.copy(alpha = 0.45f),
        )
    }
}

/**
 * Minimal dark Monet-accented top bar for the Pure manga reader:
 * Back pill + centered Chapter Title pill (tapping opens chapters). Zero MoreVert clutter, zero blur.
 */
@Composable
internal fun PureReaderTopBar(
    title: String,
    subtitle: String,
    showChapterChip: Boolean,
    onNavigateBack: () -> Unit,
    onChaptersClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberPureDarkReaderPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = palette.dockSurface,
            contentColor = palette.onSurface,
            border = BorderStroke(1.dp, palette.border),
            tonalElevation = 0.dp,
            shadowElevation = 4.dp,
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .clickable(onClick = onNavigateBack)
                .testTag("pure-reader-back"),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(androidx.appcompat.R.string.abc_action_bar_up_description),
                    tint = palette.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        if (showChapterChip) {
            Surface(
                shape = CircleShape,
                color = palette.dockSurface,
                contentColor = palette.onSurface,
                border = BorderStroke(1.dp, palette.border),
                tonalElevation = 0.dp,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onChaptersClick)
                    .testTag("pure-reader-title-chip"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Sleek dark Monet-accented floating MD3E tonal pill dock (ZERO backdrop blur) exposing ONLY 4 controls:
 * 1. 阅读模式 (Reading Mode)
 * 2. 亮度 (Brightness)
 * 3. 章节 (Chapters)
 * 4. 书签 (Bookmark)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PureReaderControlsBar(
    modeSheetOpen: Boolean,
    brightnessOverlayOpen: Boolean,
    chaptersOpen: Boolean,
    bookmarkAdded: Boolean,
    onModeClick: () -> Unit,
    onBrightnessClick: () -> Unit,
    onChaptersClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onBookmarkLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberPureDarkReaderPalette()
    Surface(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .testTag("pure-reader-controls-bar"),
        shape = RoundedCornerShape(32.dp),
        color = palette.dockSurface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.border),
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PureReaderControlPillItem(
                icon = Icons.AutoMirrored.Rounded.ChromeReaderMode,
                label = stringResource(R.string.pure_reader_control_mode),
                active = modeSheetOpen,
                palette = palette,
                testTag = "pure-reader-control-mode",
                onClick = onModeClick,
                modifier = Modifier.weight(1f),
            )
            PureReaderControlPillItem(
                icon = Icons.Rounded.Brightness6,
                label = stringResource(R.string.pure_reader_control_brightness),
                active = brightnessOverlayOpen,
                palette = palette,
                testTag = "pure-reader-control-brightness",
                onClick = onBrightnessClick,
                modifier = Modifier.weight(1f),
            )
            PureReaderControlPillItem(
                icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                label = stringResource(R.string.pure_reader_control_chapters),
                active = chaptersOpen,
                palette = palette,
                testTag = "pure-reader-control-chapters",
                onClick = onChaptersClick,
                modifier = Modifier.weight(1f),
            )
            PureReaderControlPillItem(
                icon = if (bookmarkAdded) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                label = stringResource(R.string.pure_reader_control_bookmark),
                active = bookmarkAdded,
                palette = palette,
                testTag = "pure-reader-control-bookmark",
                onClick = onBookmarkClick,
                onLongClick = onBookmarkLongClick,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureReaderControlPillItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    palette: PureDarkReaderPalette,
    testTag: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val containerColor by animateColorAsState(
        targetValue = if (active) palette.activeContainer else Color.Transparent,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "pure_reader_pill_bg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (active) palette.activeContent else palette.onSurfaceVariant,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "pure_reader_pill_fg",
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(containerColor)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(21.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Compact dark Monet brightness slider overlay docked right above [PureReaderControlsBar].
 * Adjusts the host Activity's window brightness directly (`0.05f..1.0f`) or resets to system default.
 */
@Composable
internal fun PureReaderBrightnessOverlay(
    brightness: Float?,
    onBrightnessChange: (Float?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberPureDarkReaderPalette()
    val effectiveValue = brightness ?: 0.5f
    val percentLabel = if (brightness == null) {
        stringResource(R.string.pure_reader_brightness_system)
    } else {
        "${(brightness * 100f).roundToInt()}%"
    }

    Surface(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .testTag("pure-reader-brightness-overlay"),
        shape = RoundedCornerShape(24.dp),
        color = palette.dockSurface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.border),
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        tint = palette.primaryAccent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.pure_reader_brightness_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.onSurface,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = percentLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.primaryAccent,
                    )
                    val isSystem = brightness == null
                    Surface(
                        shape = CircleShape,
                        color = if (isSystem) palette.activeContainer else palette.itemSurface,
                        contentColor = if (isSystem) palette.activeContent else palette.onSurfaceVariant,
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
                }
            }
            Slider(
                value = effectiveValue,
                onValueChange = { raw ->
                    onBrightnessChange(raw.coerceIn(0.05f, 1.0f))
                },
                valueRange = 0.05f..1.0f,
                colors = SliderDefaults.colors(
                    thumbColor = palette.primaryAccent,
                    activeTrackColor = palette.primaryAccent,
                    inactiveTrackColor = palette.itemSurface,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Compact dark tonal modal sheet containing ONLY the 4 Pure manga reading modes:
 * 自动 (Auto) / 条漫 (Webtoon) / 左翻 (R→L) / 右翻 (L→R).
 *
 * Rendered in-window with zero backdrop blur so fullscreen reading stays locked at 120Hz with
 * zero immersive-bar flicker.
 */
@Composable
internal fun PureReaderModeModalSheet(
    visible: Boolean,
    selectedChoice: PureReaderModeChoice,
    onSelectChoice: (PureReaderModeChoice) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (visible) {
        BackHandler(onBack = onDismiss)
    }
    val palette = rememberPureDarkReaderPalette()
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .navigationBarsPadding()
                    .testTag("pure-reader-mode-sheet"),
                shape = RoundedCornerShape(28.dp),
                color = palette.sheetSurface,
                contentColor = palette.onSurface,
                border = BorderStroke(1.dp, palette.border),
                tonalElevation = 0.dp,
                shadowElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Subtle handle
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(palette.onSurfaceVariant.copy(alpha = 0.4f)),
                    )
                    Text(
                        text = stringResource(R.string.pure_reader_mode_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onSurface,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val items = listOf(
                            PureModeRowSpec(
                                choice = PureReaderModeChoice.AUTO,
                                title = stringResource(R.string.pure_reader_mode_auto),
                                subtitle = stringResource(R.string.pure_reader_mode_auto_subtitle),
                                icon = Icons.Rounded.AutoAwesome,
                            ),
                            PureModeRowSpec(
                                choice = PureReaderModeChoice.WEBTOON,
                                title = stringResource(R.string.pure_reader_mode_webtoon),
                                subtitle = stringResource(R.string.pure_reader_mode_webtoon_subtitle),
                                icon = Icons.Rounded.ViewAgenda,
                            ),
                            PureModeRowSpec(
                                choice = PureReaderModeChoice.RTL,
                                title = stringResource(R.string.pure_reader_mode_rtl),
                                subtitle = stringResource(R.string.pure_reader_mode_rtl_subtitle),
                                icon = Icons.Rounded.SwapHoriz,
                            ),
                            PureModeRowSpec(
                                choice = PureReaderModeChoice.LTR,
                                title = stringResource(R.string.pure_reader_mode_ltr),
                                subtitle = stringResource(R.string.pure_reader_mode_ltr_subtitle),
                                icon = Icons.AutoMirrored.Rounded.ChromeReaderMode,
                            ),
                        )
                        items.forEachIndexed { index, spec ->
                            val isSelected = spec.choice == selectedChoice
                            val shape = when (index) {
                                0 -> RoundedCornerShape(
                                    topStart = 20.dp,
                                    topEnd = 20.dp,
                                    bottomStart = 6.dp,
                                    bottomEnd = 6.dp,
                                )
                                items.lastIndex -> RoundedCornerShape(
                                    topStart = 6.dp,
                                    topEnd = 6.dp,
                                    bottomStart = 20.dp,
                                    bottomEnd = 20.dp,
                                )
                                else -> RoundedCornerShape(6.dp)
                            }
                            Surface(
                                shape = shape,
                                color = if (isSelected) palette.activeContainer else palette.itemSurface,
                                contentColor = if (isSelected) palette.activeContent else palette.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .semantics {
                                        role = Role.RadioButton
                                        selected = isSelected
                                    }
                                    .clickable {
                                        onSelectChoice(spec.choice)
                                        onDismiss()
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = spec.icon,
                                        contentDescription = null,
                                        tint = if (isSelected) palette.activeContent else palette.primaryAccent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = spec.title,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelected) palette.activeContent else palette.onSurface,
                                        )
                                        Text(
                                            text = spec.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) {
                                                palette.activeContent.copy(alpha = 0.82f)
                                            } else {
                                                palette.onSurfaceVariant
                                            },
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = palette.activeContent,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                }
            }
        }
    }
}

private data class PureModeRowSpec(
    val choice: PureReaderModeChoice,
    val title: String,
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
