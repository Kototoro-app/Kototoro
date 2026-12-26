package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.continuebar.buildContinueReadingSubtitle
import org.skepsun.kototoro.core.ui.continuebar.formatContinueReadingProgress
import org.skepsun.kototoro.core.ui.theme.LocalAmoledTheme
import org.skepsun.kototoro.core.ui.theme.buildCoverTintedGradientColors
import org.skepsun.kototoro.core.ui.theme.buildMaterialKolorScheme
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.compose.rememberCoverDominantColor
import org.skepsun.kototoro.history.data.ResumeHistoryMetadata
import org.skepsun.kototoro.history.domain.historyChapterLabel
import org.skepsun.kototoro.parsers.model.Content

internal const val PURE_CONTINUE_BAR_HIDE_THRESHOLD_DP = 36f
internal const val PURE_CONTINUE_BAR_SHOW_THRESHOLD_DP = 18f

/**
 * Scroll-direction visibility state for [PureSplitContinueBar].
 *
 * Sign convention matches Compose NestedScroll `Offset.y`:
 * - `deltaY < 0f`: scrolling DOWN the list (finger dragging upward) -> accumulates toward hiding.
 * - `deltaY > 0f`: scrolling UP toward the top (finger dragging downward) -> accumulates toward showing.
 */
internal data class PureContinueBarScrollState(
    val isVisible: Boolean = true,
    val accumulatedDownPx: Float = 0f,
    val accumulatedUpPx: Float = 0f,
)

/**
 * Pure, deterministic scroll-direction visibility state machine for Kototoro Pure's floating
 * Continue Reading bar.
 *
 * - Default on open / tab switch: visible immediately whenever a resume item exists.
 * - Scrolling DOWN: accumulates downward scroll delta; hides once downward drag reaches ~36dp.
 * - Scrolling UP ANYWHERE on the page (without requiring reaching top first): shows immediately
 *   once upward scroll reaches ~18dp or the list reaches its top edge.
 * - Direction reversals reset the opposite accumulator so micro finger jitter never flickers.
 */
internal object PureContinueBarScrollVisibility {

    fun initial(): PureContinueBarScrollState = PureContinueBarScrollState(
        isVisible = true,
        accumulatedDownPx = 0f,
        accumulatedUpPx = 0f,
    )

    fun resetVisible(): PureContinueBarScrollState = initial()

    fun onScroll(
        state: PureContinueBarScrollState,
        deltaY: Float,
        hideThresholdPx: Float,
        showThresholdPx: Float,
        reachedTop: Boolean = false,
    ): PureContinueBarScrollState {
        if (reachedTop) {
            return PureContinueBarScrollState(
                isVisible = true,
                accumulatedDownPx = 0f,
                accumulatedUpPx = 0f,
            )
        }
        if (!deltaY.isFinite() || deltaY == 0f) {
            return state
        }
        val safeHideThreshold = hideThresholdPx.coerceAtLeast(1f)
        val safeShowThreshold = showThresholdPx.coerceAtLeast(1f)
        return if (deltaY < 0f) {
            val nextDown = state.accumulatedDownPx + (-deltaY)
            if (state.isVisible && nextDown >= safeHideThreshold) {
                PureContinueBarScrollState(
                    isVisible = false,
                    accumulatedDownPx = 0f,
                    accumulatedUpPx = 0f,
                )
            } else {
                state.copy(
                    accumulatedDownPx = if (state.isVisible) nextDown else 0f,
                    accumulatedUpPx = 0f,
                )
            }
        } else {
            val nextUp = state.accumulatedUpPx + deltaY
            if (!state.isVisible && nextUp >= safeShowThreshold) {
                PureContinueBarScrollState(
                    isVisible = true,
                    accumulatedDownPx = 0f,
                    accumulatedUpPx = 0f,
                )
            } else {
                state.copy(
                    accumulatedDownPx = 0f,
                    accumulatedUpPx = if (!state.isVisible) nextUp else 0f,
                )
            }
        }
    }

    fun shouldShow(
        useSplitButtonContinueBar: Boolean,
        isLandscapeNavigation: Boolean,
        isTvPresentation: Boolean,
        isResumeEnabled: Boolean,
        hasResumeContent: Boolean,
        isSettingsRoute: Boolean,
        isSearchOverlayMounted: Boolean,
        scrollState: PureContinueBarScrollState,
    ): Boolean = useSplitButtonContinueBar &&
        !isLandscapeNavigation &&
        !isTvPresentation &&
        isResumeEnabled &&
        hasResumeContent &&
        !isSettingsRoute &&
        !isSearchOverlayMounted &&
        scrollState.isVisible
}

/**
 * Snapshot-state-backed controller for [PureSplitContinueBar] scroll visibility.
 *
 * Accumulates per-frame scroll deltas without triggering recomposition; only flips [isVisible]
 * (a Compose `mutableStateOf`) when a threshold is actually crossed or reset occurs.
 */
@Stable
internal class PureContinueBarVisibilityController(
    private val hideThresholdPx: Float,
    private val showThresholdPx: Float,
) {
    private var state = PureContinueBarScrollVisibility.initial()

    var isVisible: Boolean by mutableStateOf(true)
        private set

    fun onScrollDelta(deltaY: Float, reachedTop: Boolean = false) {
        val next = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = deltaY,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
            reachedTop = reachedTop,
        )
        state = next
        if (isVisible != next.isVisible) {
            isVisible = next.isVisible
        }
    }

    fun onReachedTop() {
        onScrollDelta(deltaY = 0f, reachedTop = true)
    }

    fun resetVisible() {
        state = PureContinueBarScrollVisibility.resetVisible()
        if (!isVisible) {
            isVisible = true
        }
    }
}

@Composable
internal fun rememberPureContinueBarVisibilityController(
    key: Any? = Unit,
): PureContinueBarVisibilityController {
    val density = LocalDensity.current
    return remember(key, density) {
        with(density) {
            PureContinueBarVisibilityController(
                hideThresholdPx = PURE_CONTINUE_BAR_HIDE_THRESHOLD_DP.dp.toPx(),
                showThresholdPx = PURE_CONTINUE_BAR_SHOW_THRESHOLD_DP.dp.toPx(),
            )
        }
    }
}

@Immutable
internal data class PureSplitContinueBarData(
    val content: Content,
    val coverModel: Any?,
    val onContinueClick: () -> Unit,
    val onOpenDetailsClick: () -> Unit,
)

/**
 * Cover-tinted MD3E 1.5 floating Continue Reading bar for Kototoro Pure.
 *
 * Displays the last-read manga's cover thumbnail, title, chapter/progress subtitle, and an
 * asymmetric MD3E [SplitButtonLayout] (`▶ Continue` primary action + `▾` trailing button opening
 * work details & chapters). When [AppSettings.isPureCoverAdaptiveTintEnabled] is enabled, tints
 * the card with an HCT WCAG-AA clamped gradient extracted from the cover (zero backdrop blur).
 * Collapses/hides cleanly on downward scroll and reappears on scroll up.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PureSplitContinueBar(
    data: PureSplitContinueBarData,
    appSettings: AppSettings,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val historyRepository = remember(context.applicationContext) {
        EntryPointAccessors
            .fromApplication<IosContinueBarEntryPoint>(context.applicationContext)
            .historyRepository
    }
    val rawMetadata by produceState<ResumeHistoryMetadata?>(
        initialValue = null,
        key1 = data.content.id,
        key2 = historyRepository,
    ) {
        historyRepository.observeResumeMetadata(data.content.id).collect { value = it }
    }
    val resumeMetadata = rawMetadata?.takeIf { it.contentId == data.content.id }
    val coverAdaptiveTintEnabled by appSettings.observeAsState(
        AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT,
    ) { isPureCoverAdaptiveTintEnabled }

    val baseColorScheme = LocalPureBaseColorScheme.current ?: MaterialTheme.colorScheme
    val isDark = baseColorScheme.isDarkTheme()
    val isAmoled = LocalAmoledTheme.current
    val actionLabel = stringResource(R.string.continue_reading)
    val belowOnePercentLabel = stringResource(R.string.details_progress_below_one_percent)
    val chapterLabel = remember(resumeMetadata, context) {
        resumeMetadata?.let { meta ->
            historyChapterLabel(
                title = meta.chapterTitle,
                number = meta.chapterNumber,
                volume = meta.chapterVolume,
            ) { volume, number ->
                if (volume != null) {
                    context.getString(R.string.chapter_volume_number, volume.toString(), number)
                } else {
                    context.getString(R.string.chapter_number, number)
                }
            }
        }
    }
    val progressLabel = remember(resumeMetadata?.progressPercent, belowOnePercentLabel) {
        formatContinueReadingProgress(
            percent = resumeMetadata?.progressPercent,
            belowOnePercentLabel = belowOnePercentLabel,
        )
    }
    val subtitle = remember(actionLabel, chapterLabel, progressLabel) {
        buildContinueReadingSubtitle(
            actionLabel = actionLabel,
            chapterLabel = chapterLabel,
            progressLabel = progressLabel,
        )
    }
    val titleText = data.content.title.ifBlank { stringResource(R.string.untitled_content) }

    val coverUrl = remember(data.content.coverUrl, data.content.largeCoverUrl) {
        data.content.coverUrl?.takeIfUsableImageUri()
            ?: data.content.largeCoverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (coverAdaptiveTintEnabled) {
        rememberCoverDominantColor(
            content = data.content,
            coverUrl = coverUrl,
        )
    } else {
        null
    }
    // Keep PureSplitContinueBar completely independent of Browse's active hero carousel theme:
    // it always derives its HCT scheme & gradient strictly from its OWN currently-reading cover
    // (or falls back to the user's base global Monet theme when cover tint is disabled/pending).
    val ownColorScheme = remember(coverAdaptiveTintEnabled, dominantColor, isDark, isAmoled, baseColorScheme) {
        if (coverAdaptiveTintEnabled && dominantColor != null) {
            buildMaterialKolorScheme(
                seedColor = dominantColor,
                darkTheme = isDark,
                isAmoled = isAmoled,
                expressive = true,
            )
        } else {
            baseColorScheme
        }
    }
    val gradientBrush = remember(coverAdaptiveTintEnabled, dominantColor, ownColorScheme.primary, isDark) {
        if (coverAdaptiveTintEnabled) {
            val (topColor, bottomColor) = buildCoverTintedGradientColors(
                coverColor = dominantColor,
                fallbackPrimary = ownColorScheme.primary,
                darkTheme = isDark,
            )
            Brush.verticalGradient(listOf(topColor, bottomColor))
        } else {
            null
        }
    }

    val cardShape = RoundedCornerShape(22.dp)
    val coverPainter = data.coverModel?.let { rememberAsyncImagePainter(it) }

    MaterialTheme(
        colorScheme = ownColorScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) +
            expandVertically(
                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                expandFrom = Alignment.Bottom,
            ),
        exit = fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) +
            shrinkVertically(
                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                shrinkTowards = Alignment.Bottom,
            ),
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            shape = cardShape,
            color = if (gradientBrush != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = if (gradientBrush != null) 0.dp else 4.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (gradientBrush != null) {
                            Modifier.background(gradientBrush, cardShape)
                        } else {
                            Modifier
                        },
                    )
                    .clickable(onClick = data.onOpenDetailsClick)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverPainter != null) {
                        Image(
                            painter = coverPainter,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle.fullText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val splitHeight = SplitButtonDefaults.SmallContainerHeight
                val buttonColors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
                SplitButtonLayout(
                    leadingButton = {
                        SplitButtonDefaults.LeadingButton(
                            onClick = data.onContinueClick,
                            modifier = Modifier.height(splitHeight),
                            shapes = SplitButtonDefaults.leadingButtonShapesFor(splitHeight),
                            colors = buttonColors,
                            contentPadding = PaddingValues(start = 12.dp, end = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.pure_continue_action),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    },
                    trailingButton = {
                        SplitButtonDefaults.TrailingButton(
                            onClick = data.onOpenDetailsClick,
                            modifier = Modifier.height(splitHeight),
                            shapes = SplitButtonDefaults.trailingButtonShapesFor(splitHeight),
                            colors = buttonColors,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.pure_continue_more_options),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }
    }
}
