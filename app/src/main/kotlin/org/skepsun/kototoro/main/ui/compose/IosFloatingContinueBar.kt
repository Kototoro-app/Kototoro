package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import com.kyant.shapes.Capsule
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.continuebar.ContinueBarScrollState
import org.skepsun.kototoro.core.ui.continuebar.FloatingContinueBarMetrics
import org.skepsun.kototoro.core.ui.continuebar.SharedContinueReadingBarContent
import org.skepsun.kototoro.core.ui.continuebar.advanceContinueBarScrollState
import org.skepsun.kototoro.core.ui.continuebar.advanceContinueBarTopOverscroll
import org.skepsun.kototoro.core.ui.continuebar.buildContinueReadingSubtitle
import org.skepsun.kototoro.core.ui.continuebar.formatContinueReadingProgress
import org.skepsun.kototoro.core.ui.continuebar.resolveContinueBarFlingState
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.rememberGlassControlPressIndication
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.compose.rememberCoverDominantColor
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.data.ResumeHistoryMetadata
import org.skepsun.kototoro.history.domain.historyChapterLabel
import org.skepsun.kototoro.parsers.model.Content
import kotlin.math.abs

private val ContinueBarCapsuleShape = Capsule()

// Deliberate scroll thresholds so small accidental scrolls or wobbles never trigger a morph.
private val ContinueBarCollapseThresholdDp = 72.dp
private val ContinueBarExpandThresholdDp = 108.dp
private val ContinueBarTopExpandZoneDp = 18.dp
private val ContinueBarMinUpNearTopDp = 24.dp
private val ContinueBarTopOverscrollExpandDp = 22.dp
private val ContinueBarCollapseFlingVelocityDp = 950.dp
private val ContinueBarExpandFlingVelocityDp = 1150.dp
private val ContinueBarCollapseFlingMinDistanceDp = 24.dp
private val ContinueBarExpandFlingMinDistanceDp = 32.dp

// Underdamped springs inspired by iOS Liquid Glass morph transitions:
// crisp, organic acceleration with a gentle, tactile bounce at settlement.
internal val ContinueBarCollapseSpring = spring<Float>(
    dampingRatio = 0.68f,
    stiffness = 220f,
    visibilityThreshold = 0.0005f,
)

internal val ContinueBarExpandSpring = spring<Float>(
    dampingRatio = 0.65f,
    stiffness = 195f,
    visibilityThreshold = 0.0005f,
)

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface IosContinueBarEntryPoint {
    val historyRepository: HistoryRepository
}

@Immutable
internal data class IosFloatingContinueBarData(
    val content: Content,
    val action: MainResumeAction,
    val coverModel: Any?,
    val reducedMotion: Boolean,
    val reducedVisualEffects: Boolean,
    val onClick: () -> Unit,
)

/**
 * Threshold-triggered, spring-driven controller for the iOS Glass floating Continue Reading bar.
 *
 * Unlike 1:1 scroll scrubbing, visual [progress] is never moved linearly by finger deltas.
 * Scroll deltas accumulate quietly until an intentional collapse/expand threshold (or decisive
 * fling / top return) is crossed, at which point an interruptible, velocity-preserving underdamped
 * spring animates between `0f` (expanded capsule) and `1f` (collapsed circular button).
 *
 * Consumers must read [progress] strictly in Layout or Draw phases to avoid scroll-frame
 * recompositions.
 */
@Stable
internal class ContinueBarCollapseController(
    private val scope: CoroutineScope,
    private val collapseThresholdPx: Float,
    private val expandThresholdPx: Float,
    private val topExpandZonePx: Float,
    private val minUpwardScrollNearTopPx: Float,
    private val topOverscrollExpandThresholdPx: Float,
    private val collapseFlingVelocityPxPerSec: Float,
    private val expandFlingVelocityPxPerSec: Float,
    private val collapseFlingMinDistancePx: Float,
    private val expandFlingMinDistancePx: Float,
    reducedMotion: Boolean,
) {
    private val progressState = mutableFloatStateOf(0f)
    private val animatable = Animatable(0f)
    private var scrollState = ContinueBarScrollState()
    private var animationJob: Job? = null
    private var needsAnimatableResync = false

    internal var reducedMotion: Boolean = reducedMotion
        set(value) {
            field = value
            if (value && animationJob != null) {
                animationJob?.cancel()
                animationJob = null
                progressState.floatValue = if (scrollState.isCollapsed) 1f else 0f
                needsAnimatableResync = true
            }
        }

    /**
     * Live morph progress: `0f` = expanded floating bar, `1f` = collapsed circular button.
     * May overshoot slightly below `0f` or above `1f` during bouncy spring settling.
     */
    val progress: Float
        get() = progressState.floatValue

    val isCollapsedTarget: Boolean
        get() = scrollState.isCollapsed

    fun onScrollDelta(deltaY: Float) {
        if (!deltaY.isFinite() || deltaY == 0f) return
        val previousCollapsed = scrollState.isCollapsed
        val next = advanceContinueBarScrollState(
            current = scrollState,
            deltaY = deltaY,
            collapseThresholdPx = collapseThresholdPx,
            expandThresholdPx = expandThresholdPx,
            topExpandZonePx = topExpandZonePx,
            minUpwardScrollNearTopPx = minUpwardScrollNearTopPx,
        )
        scrollState = next
        if (next.isCollapsed != previousCollapsed) {
            animateToCollapsed(collapsed = next.isCollapsed, immediate = reducedMotion)
        }
    }

    fun onTopOverscroll(availableUpDeltaY: Float) {
        if (!availableUpDeltaY.isFinite() || availableUpDeltaY <= 0f) return
        val previousCollapsed = scrollState.isCollapsed
        val next = advanceContinueBarTopOverscroll(
            current = scrollState,
            availableUpDeltaY = availableUpDeltaY,
            topOverscrollExpandThresholdPx = topOverscrollExpandThresholdPx,
        )
        scrollState = next
        if (next.isCollapsed != previousCollapsed) {
            animateToCollapsed(collapsed = next.isCollapsed, immediate = reducedMotion)
        }
    }

    fun onScrollEnded(velocityY: Float) {
        val previousCollapsed = scrollState.isCollapsed
        val next = resolveContinueBarFlingState(
            current = scrollState,
            velocityY = velocityY,
            collapseFlingVelocityPxPerSec = collapseFlingVelocityPxPerSec,
            expandFlingVelocityPxPerSec = expandFlingVelocityPxPerSec,
            collapseFlingMinDistancePx = collapseFlingMinDistancePx,
            expandFlingMinDistancePx = expandFlingMinDistancePx,
        )
        scrollState = next
        if (next.isCollapsed != previousCollapsed) {
            animateToCollapsed(collapsed = next.isCollapsed, immediate = reducedMotion)
        }
    }

    fun animateToExpanded(
        immediate: Boolean = false,
        confirmAtTop: Boolean = true,
    ) {
        scrollState = ContinueBarScrollState(
            isCollapsed = false,
            accumulatedDeltaPx = 0f,
            estimatedScrollFromTopPx = if (confirmAtTop) 0f else null,
        )
        if (abs(progressState.floatValue) <= 0.001f && animationJob == null) {
            progressState.floatValue = 0f
            return
        }
        animateToCollapsed(collapsed = false, immediate = immediate || reducedMotion)
    }

    fun snapToExpanded(confirmAtTop: Boolean = true) {
        animationJob?.cancel()
        animationJob = null
        scrollState = ContinueBarScrollState(
            isCollapsed = false,
            accumulatedDeltaPx = 0f,
            estimatedScrollFromTopPx = if (confirmAtTop) 0f else null,
        )
        progressState.floatValue = 0f
        needsAnimatableResync = true
    }

    private fun animateToCollapsed(
        collapsed: Boolean,
        immediate: Boolean,
    ) {
        val target = if (collapsed) 1f else 0f
        if (immediate) {
            animationJob?.cancel()
            animationJob = null
            progressState.floatValue = target
            needsAnimatableResync = true
            return
        }
        val spec = if (collapsed) ContinueBarCollapseSpring else ContinueBarExpandSpring
        val job = scope.launch {
            if (needsAnimatableResync) {
                animatable.snapTo(progressState.floatValue)
                needsAnimatableResync = false
            }
            animatable.animateTo(
                targetValue = target,
                animationSpec = spec,
            ) {
                // Keep spring overshoot unclamped so the geometry solver delivers a real bounce.
                progressState.floatValue = value
            }
            progressState.floatValue = target
        }
        animationJob = job
        job.invokeOnCompletion {
            if (animationJob === job) {
                animationJob = null
            }
        }
    }
}

@Composable
internal fun rememberContinueBarCollapseController(
    reducedMotion: Boolean,
    key: Any? = Unit,
): ContinueBarCollapseController {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val controller = remember(key, density) {
        with(density) {
            ContinueBarCollapseController(
                scope = scope,
                collapseThresholdPx = ContinueBarCollapseThresholdDp.toPx(),
                expandThresholdPx = ContinueBarExpandThresholdDp.toPx(),
                topExpandZonePx = ContinueBarTopExpandZoneDp.toPx(),
                minUpwardScrollNearTopPx = ContinueBarMinUpNearTopDp.toPx(),
                topOverscrollExpandThresholdPx = ContinueBarTopOverscrollExpandDp.toPx(),
                collapseFlingVelocityPxPerSec = ContinueBarCollapseFlingVelocityDp.toPx(),
                expandFlingVelocityPxPerSec = ContinueBarExpandFlingVelocityDp.toPx(),
                collapseFlingMinDistancePx = ContinueBarCollapseFlingMinDistanceDp.toPx(),
                expandFlingMinDistancePx = ContinueBarExpandFlingMinDistanceDp.toPx(),
                reducedMotion = reducedMotion,
            )
        }
    }
    controller.reducedMotion = reducedMotion
    return controller
}

/**
 * Single physical Liquid Glass Continue Reading capsule that morphs with bouncy spring physics
 * between an expanded Apple Music–inspired floating bar above the bottom navigation
 * (`progress = 0f`) and the existing circular Continue Reading button beside it (`progress = 1f`).
 *
 * Metadata is observed strictly while this composable is active and keyed by `data.content.id`,
 * so ineligible styles/layouts and inactive Spaces never subscribe to history/chapter queries
 * and switching titles immediately clears any previous subtitle.
 */
@Composable
internal fun IosFloatingContinueBar(
    data: IosFloatingContinueBarData,
    collapseProgressProvider: () -> Float,
    expandedBarWidthPxProvider: () -> Int,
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

    val isDark = MaterialTheme.colorScheme.isDarkTheme()
    val isVideo = data.action == MainResumeAction.PLAY
    val actionLabel = stringResource(
        if (isVideo) R.string._continue_play else R.string.continue_reading,
    )
    val belowOnePercentLabel = stringResource(R.string.details_progress_below_one_percent)
    val chapterLabel = remember(resumeMetadata, isVideo, context) {
        resumeMetadata?.let { meta ->
            historyChapterLabel(
                title = meta.chapterTitle,
                number = meta.chapterNumber,
                volume = meta.chapterVolume,
            ) { volume, number ->
                when {
                    isVideo -> context.getString(R.string.history_episode_number, number)
                    volume != null -> context.getString(
                        R.string.chapter_volume_number,
                        volume.toString(),
                        number,
                    )
                    else -> context.getString(R.string.chapter_number, number)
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
    val accessibilityDescription = remember(actionLabel, titleText, chapterLabel, progressLabel) {
        listOfNotNull(actionLabel, titleText, chapterLabel, progressLabel).joinToString(", ")
    }

    val coverUrl = remember(data.content.coverUrl, data.content.largeCoverUrl) {
        data.content.coverUrl?.takeIfUsableImageUri()
            ?: data.content.largeCoverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (data.reducedVisualEffects) {
        null
    } else {
        rememberCoverDominantColor(
            content = data.content,
            coverUrl = coverUrl,
        )
    }
    val hasCover = data.coverModel != null
    val coverPainter = if (hasCover) rememberAsyncImagePainter(data.coverModel) else null
    val actionIconPainter = painterResource(data.action.iconRes)
    val expandedIconTint = MaterialTheme.colorScheme.onSurface
    val collapsedIconTint = if (hasCover) Color.White else MaterialTheme.colorScheme.onSurface
    val glassStyle = GlassDefaults.bottomBarChromeStyle().copy(
        containerAlpha = 0.84f,
        borderAlpha = 0.10f,
    )

    val pressFeedbackEnabled = !data.reducedMotion
    val pressIndication = rememberGlassControlPressIndication(
        componentRole = GlassComponentRole.BottomBar,
        pressFeedbackEnabled = pressFeedbackEnabled,
    )

    GlassSurface(
        modifier = modifier,
        shape = ContinueBarCapsuleShape,
        style = glassStyle,
        componentRole = GlassComponentRole.BottomBar,
        pressFeedbackEnabled = pressFeedbackEnabled,
    ) {
        // Keep click action, role, and full accessibility description on one single node so
        // TalkBack always sees exactly one labeled button in both expanded and collapsed states.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = pressIndication,
                    role = Role.Button,
                    onClickLabel = actionLabel,
                    onClick = data.onClick,
                )
                .clearAndSetSemantics {
                    contentDescription = accessibilityDescription
                    role = Role.Button
                },
        ) {
            SharedContinueReadingBarContent(
                title = titleText,
                subtitle = subtitle,
                hasCover = hasCover,
                collapseProgressProvider = collapseProgressProvider,
                expandedBarWidthPxProvider = expandedBarWidthPxProvider,
                actionIconPainter = actionIconPainter,
                expandedIconTint = expandedIconTint,
                collapsedIconTint = collapsedIconTint,
                coverWashColor = dominantColor,
                isDarkTheme = isDark,
                coverContent = { coverModifier ->
                    if (coverPainter != null) {
                        Image(
                            painter = coverPainter,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = coverModifier,
                        )
                    }
                },
            )
        }
    }
}

@Preview(name = "iOS Continue Bar Expanded", showBackground = true)
@Composable
private fun IosFloatingContinueBarExpandedPreview() {
    KototoroTheme {
        val subtitle = buildContinueReadingSubtitle("Continue reading", "Ch. 12", "35%")
        GlassSurface(
            modifier = Modifier
                .width(340.dp)
                .height(FloatingContinueBarMetrics.MinExpandedHeight),
            shape = Capsule(),
            style = GlassDefaults.bottomBarChromeStyle(),
            componentRole = GlassComponentRole.BottomBar,
        ) {
            SharedContinueReadingBarContent(
                title = "Sky Archive",
                subtitle = subtitle,
                hasCover = false,
                collapseProgressProvider = { 0f },
                expandedBarWidthPxProvider = { 0 },
                actionIconPainter = painterResource(MainResumeAction.READ.iconRes),
                expandedIconTint = MaterialTheme.colorScheme.onSurface,
                collapsedIconTint = MaterialTheme.colorScheme.onSurface,
                coverWashColor = Color(0xFF4A78C2),
                isDarkTheme = false,
                coverContent = {},
            )
        }
    }
}

@Preview(name = "iOS Continue Bar Collapsed", showBackground = true)
@Composable
private fun IosFloatingContinueBarCollapsedPreview() {
    KototoroTheme {
        val subtitle = buildContinueReadingSubtitle("Continue reading", "Ch. 12", "35%")
        GlassSurface(
            modifier = Modifier
                .width(56.dp)
                .height(56.dp),
            shape = Capsule(),
            style = GlassDefaults.bottomBarChromeStyle(),
            componentRole = GlassComponentRole.BottomBar,
        ) {
            SharedContinueReadingBarContent(
                title = "Sky Archive",
                subtitle = subtitle,
                hasCover = false,
                collapseProgressProvider = { 1f },
                expandedBarWidthPxProvider = { 0 },
                actionIconPainter = painterResource(MainResumeAction.READ.iconRes),
                expandedIconTint = MaterialTheme.colorScheme.onSurface,
                collapsedIconTint = MaterialTheme.colorScheme.onSurface,
                coverWashColor = null,
                isDarkTheme = false,
                coverContent = {},
            )
        }
    }
}
