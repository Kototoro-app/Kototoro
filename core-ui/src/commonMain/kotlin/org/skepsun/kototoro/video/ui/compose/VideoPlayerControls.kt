package org.skepsun.kototoro.video.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.KototoroSlider
import org.skepsun.kototoro.core.ui.gestures.mouseDragScroll
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import androidx.compose.foundation.layout.RowScope
import kotlin.math.roundToInt

/** Immutable projection of playback state consumed by the Compose player chrome. */
data class VideoPlayerControlState(
    val title: String = "",
    val subtitle: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val controlsVisible: Boolean = true,
    val isScreenLocked: Boolean = false,
    val canSeek: Boolean = false,
    val hasPreviousChapter: Boolean = false,
    val hasNextChapter: Boolean = false,
    val chapterGroupLabel: String? = null,
    val playbackSpeedLabel: String = "1.00x",
    val qualityLabel: String? = null,
    val aspectRatioLabel: String = "Fit",
    /** Host capabilities: Android has notes, intro/outro markers, a screen lock and a rotation button. */
    val supportsNotes: Boolean = true,
    val supportsIntroOutroMarkers: Boolean = true,
    val supportsScreenLock: Boolean = true,
    /** Whether the host can change the video's aspect ratio. */
    val supportsAspectRatio: Boolean = true,
    /** False shows a fullscreen toggle (by [isFullscreen]) instead of Android's rotation button. */
    val showsRotation: Boolean = true,
    val isFullscreen: Boolean = false,
    /** The top bar's overflow button (Android's player options menu). */
    val supportsMore: Boolean = true,
    /** Android's `video_controls_alpha` and `video_gradient_alpha`: the controls' and the edge gradients' strength. */
    val controlsAlpha: Float = 1f,
    val scrimAlpha: Float = 0.72f,
    /** Length of the pill above the seek bar's right end (Aniyomi's "+85s"); 0 hides it. */
    val skipForwardMs: Long = 85_000L,
)

/** Events emitted by Compose. The Activity or a ViewModel owns the Media3 side effects. */
sealed interface VideoPlayerAction {
    data object NavigateBack : VideoPlayerAction
    data object TogglePlayback : VideoPlayerAction
    data class SeekTo(val positionMs: Long) : VideoPlayerAction
    /** Jumps ahead by [deltaMs] from the current position, clamped to the duration by the host. */
    data class SkipForward(val deltaMs: Long) : VideoPlayerAction
    data object PreviousChapter : VideoPlayerAction
    data object NextChapter : VideoPlayerAction
    data object CycleAspectRatio : VideoPlayerAction
    data class OpenSubtitles(val anchorBounds: IntRect) : VideoPlayerAction
    data class OpenAudioTracks(val anchorBounds: IntRect) : VideoPlayerAction
    data class OpenChapterSelection(val anchorBounds: IntRect) : VideoPlayerAction
    data class OpenPlaybackSpeed(val anchorBounds: IntRect) : VideoPlayerAction
    data object ToggleIntroMarker : VideoPlayerAction
    data object ToggleOutroMarker : VideoPlayerAction
    data class OpenQuality(val anchorBounds: IntRect) : VideoPlayerAction
    data class OpenMore(val anchorBounds: IntRect) : VideoPlayerAction
    data object ToggleFullscreen : VideoPlayerAction
    data object ToggleScreenLock : VideoPlayerAction
    data object AddNote : VideoPlayerAction
}

/**
 * Compose-only player chrome. Video frames remain outside this component: Media3 renders them
 * through its native Surface while this UI sends declarative [VideoPlayerAction] events.
 */
@Composable
fun VideoPlayerControls(
    state: VideoPlayerControlState,
    onAction: (VideoPlayerAction) -> Unit,
    onInteractionStart: () -> Unit = {},
    onInteractionEnd: () -> Unit = {},
    noteButtonFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val primaryFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTvPresentation, state.controlsVisible, state.isScreenLocked) {
        if (isTvPresentation && state.controlsVisible && !state.isScreenLocked) {
            withFrameNanos { }
            runCatching { primaryFocusRequester.requestFocus() }
        }
    }
    AnimatedVisibility(
        visible = state.controlsVisible && !state.isScreenLocked,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            VideoPlayerTopControls(
                state = state,
                onAction = onAction,
                primaryFocusRequester = primaryFocusRequester,
            )
            Spacer(modifier = Modifier.weight(1f))
            VideoPlayerBottomControls(
                state = state,
                onAction = onAction,
                onInteractionStart = onInteractionStart,
                onInteractionEnd = onInteractionEnd,
                primaryFocusRequester = primaryFocusRequester,
                noteButtonFocusRequester = noteButtonFocusRequester,
            )
        }
    }
}

@Composable
fun VideoPlayerTopControls(
    state: VideoPlayerControlState,
    onAction: (VideoPlayerAction) -> Unit,
    primaryFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    /** Host buttons before the track buttons (the desktop's cast). */
    actions: @Composable RowScope.() -> Unit = {},
) {
    var moreAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    var subtitleAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    var audioAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = state.scrimAlpha), Color.Transparent),
                ),
            ),
        color = Color.Transparent,
        contentColor = PlayerControlsForeground,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .graphicsLayer { alpha = state.controlsAlpha },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerIconButton(
                icon = { Icon(VideoPlayerIcons.ArrowBack, contentDescription = null) },
                contentDescription = "Back",
                onClick = { onAction(VideoPlayerAction.NavigateBack) },
            )
            Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(
                    text = state.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                state.subtitle?.takeIf(String::isNotBlank)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            actions()
            if (state.supportsAspectRatio) PlayerTextButton(
                text = state.aspectRatioLabel,
                contentDescription = "${uiString("video_aspect_ratio")}, ${state.aspectRatioLabel}",
                modifier = Modifier.widthIn(min = 40.dp, max = 80.dp),
                onClick = { onAction(VideoPlayerAction.CycleAspectRatio) },
            )
            PlayerIconButton(
                icon = { Icon(VideoPlayerIcons.Subtitles, contentDescription = null) },
                contentDescription = "Subtitles",
                onClick = { onAction(VideoPlayerAction.OpenSubtitles(subtitleAnchorBounds)) },
                modifier = Modifier.onGloballyPositioned {
                    subtitleAnchorBounds = it.boundsInWindowIntRect()
                },
            )
            PlayerIconButton(
                icon = { Icon(VideoPlayerIcons.Audiotrack, contentDescription = null) },
                contentDescription = "Audio tracks",
                onClick = { onAction(VideoPlayerAction.OpenAudioTracks(audioAnchorBounds)) },
                modifier = Modifier.onGloballyPositioned {
                    audioAnchorBounds = it.boundsInWindowIntRect()
                },
            )
            if (state.supportsMore) PlayerIconButton(
                icon = { Icon(VideoPlayerIcons.MoreVert, contentDescription = null) },
                contentDescription = uiString("options"),
                onClick = { onAction(VideoPlayerAction.OpenMore(moreAnchorBounds)) },
                modifier = Modifier.onGloballyPositioned {
                    moreAnchorBounds = it.boundsInWindowIntRect()
                },
            )
        }
    }
}

@Composable
fun VideoPlayerBottomControls(
    state: VideoPlayerControlState,
    onAction: (VideoPlayerAction) -> Unit,
    onInteractionStart: () -> Unit = {},
    onInteractionEnd: () -> Unit = {},
    primaryFocusRequester: FocusRequester? = null,
    noteButtonFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    /** Host buttons after previous/next (the desktop's ten-second jumps). */
    leadingActions: @Composable () -> Unit = {},
    /** Host buttons before the intro/outro markers (the desktop's tracks, enhancement and volume). */
    trailingActions: @Composable () -> Unit = {},
) {
    val tokens = LocalInterfaceStyleTokens.current
    var chaptersAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    var speedAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    var qualityAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    val actionsScrollState = rememberScrollState()
    var moreAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    val progress = if (state.durationMs > 0L) {
        state.positionMs.toFloat() / state.durationMs.toFloat()
    } else {
        0f
    }
    val sliderColors = SliderDefaults.colors(
        thumbColor = PlayerControlsForeground,
        activeTrackColor = PlayerControlsForeground,
        inactiveTrackColor = PlayerControlsForeground.copy(alpha = 0.36f),
        disabledThumbColor = PlayerControlsForeground.copy(alpha = 0.38f),
        disabledActiveTrackColor = PlayerControlsForeground.copy(alpha = 0.38f),
        disabledInactiveTrackColor = PlayerControlsForeground.copy(alpha = 0.16f),
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .keepVisibleDuringTouch(onInteractionStart, onInteractionEnd)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = state.scrimAlpha)),
                ),
            ),
        color = Color.Transparent,
        contentColor = PlayerControlsForeground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = tokens.screenHorizontalPadding, vertical = 8.dp)
                .graphicsLayer { alpha = state.controlsAlpha },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (state.skipForwardMs > 0L && state.canSeek) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PlayerTextButton(
                        text = "+${state.skipForwardMs / 1000}s",
                        contentDescription = "Skip forward ${state.skipForwardMs / 1000} seconds",
                        onClick = { onAction(VideoPlayerAction.SkipForward(state.skipForwardMs)) },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerIconButton(
                    icon = {
                        Icon(
                            imageVector = if (state.isPlaying) VideoPlayerIcons.Pause else VideoPlayerIcons.PlayArrow,
                            contentDescription = null,
                        )
                    },
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    onClick = { onAction(VideoPlayerAction.TogglePlayback) },
                    focusRequester = primaryFocusRequester,
                )
                PlayerSeekSlider(
                    state = state,
                    progress = progress,
                    onAction = onAction,
                    colors = sliderColors,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                )
                Text(
                    text = formatPlaybackTime(state.positionMs),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
                Text(text = "/", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 2.dp))
                Text(text = formatPlaybackTime(state.durationMs), style = MaterialTheme.typography.labelMedium)
            }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                // The tier is the shared, tested rule (see VideoPlayerActionLayout): the row never needs a sideways
                // drag to reach play/previous/next/episodes/speed/fullscreen, whatever the window or font scale is.
                val fontScale = LocalDensity.current.fontScale
                val actionLayout = remember(maxWidth, fontScale) {
                    videoPlayerActionLayout(
                        availableWidth = maxWidth.value,
                        fontScale = fontScale,
                        supports = buildSet {
                            add(VideoPlayerActionSlot.PREVIOUS_CHAPTER)
                            add(VideoPlayerActionSlot.NEXT_CHAPTER)
                            add(VideoPlayerActionSlot.CHAPTERS)
                            add(VideoPlayerActionSlot.PLAYBACK_SPEED)
                            add(VideoPlayerActionSlot.FULLSCREEN)
                            if (state.qualityLabel != null) add(VideoPlayerActionSlot.QUALITY)
                            if (state.supportsNotes) add(VideoPlayerActionSlot.NOTES)
                            if (state.supportsIntroOutroMarkers) {
                                add(VideoPlayerActionSlot.INTRO_MARKER)
                                add(VideoPlayerActionSlot.OUTRO_MARKER)
                            }
                            if (state.supportsScreenLock) add(VideoPlayerActionSlot.SCREEN_LOCK)
                        },
                    )
                }
                val expandedControls = actionLayout.tier == VideoPlayerControlsTier.EXPANDED
                // A narrow row gives up the speed label's place first; it keeps working from the row's tail, which is
                // where the low-frequency actions already live.
                val speedInline = actionLayout.showsInline(VideoPlayerActionSlot.PLAYBACK_SPEED)
                @Composable
                fun ExtraActions() {
                    val qualityInline = actionLayout.showsInline(VideoPlayerActionSlot.QUALITY)
                    state.qualityLabel?.takeIf { qualityInline }?.let { label ->
                        PlayerTextButton(
                            text = label,
                            onClick = { onAction(VideoPlayerAction.OpenQuality(qualityAnchorBounds)) },
                            modifier = Modifier.onGloballyPositioned {
                                qualityAnchorBounds = it.boundsInWindowIntRect()
                            },
                        )
                    }
                    if (state.supportsNotes && actionLayout.showsInline(VideoPlayerActionSlot.NOTES)) PlayerIconButton(
                        icon = {
                            Icon(
                                imageVector = ReaderPanelIcons.Comment,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        contentDescription = uiString("video_add_note"),
                        onClick = { onAction(VideoPlayerAction.AddNote) },
                        focusRequester = noteButtonFocusRequester,
                    )
                }
                @Composable
                fun MarkerActions() {
                    if (state.supportsIntroOutroMarkers && actionLayout.showsInline(VideoPlayerActionSlot.INTRO_MARKER)) {
                        PlayerTextButton(uiString("video_mark_intro")) {
                            onAction(VideoPlayerAction.ToggleIntroMarker)
                        }
                    }
                    if (state.supportsIntroOutroMarkers && actionLayout.showsInline(VideoPlayerActionSlot.OUTRO_MARKER)) {
                        PlayerTextButton(uiString("video_mark_outro")) {
                            onAction(VideoPlayerAction.ToggleOutroMarker)
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .testTag("video-actions")
                        .semantics { this[VideoPlayerActionsTierKey] = actionLayout.tier }
                        .mouseDragScroll(actionsScrollState, Orientation.Horizontal)
                        .horizontalScroll(actionsScrollState)
                        .widthIn(min = maxWidth),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerIconButton(
                        icon = { Icon(VideoPlayerIcons.SkipPrevious, contentDescription = null) },
                        contentDescription = "Previous chapter",
                        enabled = state.hasPreviousChapter,
                        onClick = { onAction(VideoPlayerAction.PreviousChapter) },
                    )
                    PlayerIconButton(
                        icon = { Icon(VideoPlayerIcons.SkipNext, contentDescription = null) },
                        contentDescription = "Next chapter",
                        enabled = state.hasNextChapter,
                        onClick = { onAction(VideoPlayerAction.NextChapter) },
                    )
                    leadingActions()
                    if (expandedControls) {
                        PlayerChapterButton(
                            groupLabel = state.chapterGroupLabel,
                            onClick = { onAction(VideoPlayerAction.OpenChapterSelection(chaptersAnchorBounds)) },
                            modifier = Modifier.onGloballyPositioned {
                                chaptersAnchorBounds = it.boundsInWindowIntRect()
                            },
                        )
                    } else {
                        PlayerIconButton(
                            icon = { Icon(VideoPlayerIcons.GridView, contentDescription = null) },
                            contentDescription = "Chapters",
                            onClick = { onAction(VideoPlayerAction.OpenChapterSelection(chaptersAnchorBounds)) },
                            modifier = Modifier.onGloballyPositioned {
                                chaptersAnchorBounds = it.boundsInWindowIntRect()
                            },
                        )
                    }
                    // Only the slots this tier keeps inline are drawn. That is what makes "no sideways drag" real: the
                    // row's width follows the tested rule instead of however many extras a host declares, and every
                    // dropped slot is one tap away in the overflow menu below.
                    ExtraActions()
                    if (speedInline) {
                        PlayerTextButton(
                            text = state.playbackSpeedLabel,
                            onClick = { onAction(VideoPlayerAction.OpenPlaybackSpeed(speedAnchorBounds)) },
                            modifier = Modifier.onGloballyPositioned {
                                speedAnchorBounds = it.boundsInWindowIntRect()
                            },
                        )
                    }
                    trailingActions()
                    MarkerActions()
                    if (state.supportsScreenLock && actionLayout.showsInline(VideoPlayerActionSlot.SCREEN_LOCK)) {
                        PlayerIconButton(
                            icon = {
                                Icon(VideoPlayerIcons.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            contentDescription = "Lock controls",
                            onClick = { onAction(VideoPlayerAction.ToggleScreenLock) },
                        )
                    }
                    if (state.showsRotation) PlayerIconButton(
                        icon = {
                            Icon(
                                imageVector = ReaderPanelIcons.ScreenRotation,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        contentDescription = uiString("rotate_screen"),
                        onClick = { onAction(VideoPlayerAction.ToggleFullscreen) },
                    ) else PlayerIconButton(
                        icon = {
                            Icon(if (state.isFullscreen) VideoPlayerIcons.FullscreenExit else VideoPlayerIcons.Fullscreen,
                                contentDescription = null)
                        },
                        contentDescription = uiString("fullscreen_mode"),
                        onClick = { onAction(VideoPlayerAction.ToggleFullscreen) },
                        modifier = Modifier.testTag("video-fullscreen"),
                    )
                    // A host without an overflow menu is expected to widen its own row instead; it gets no dead button.
                    if (state.supportsMore && actionLayout.overflow.isNotEmpty()) PlayerIconButton(
                        icon = { Icon(VideoPlayerIcons.MoreVert, contentDescription = null) },
                        contentDescription = uiString("options"),
                        onClick = { onAction(VideoPlayerAction.OpenMore(moreAnchorBounds)) },
                        modifier = Modifier
                            .testTag("video-actions-overflow")
                            .onGloballyPositioned {
                                moreAnchorBounds = it.boundsInWindowIntRect()
                            },
                    )
                }
                if (actionsScrollState.canScrollBackward) {
                    PlayerScrollHint(
                        forward = false,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }
                if (actionsScrollState.canScrollForward) {
                    PlayerScrollHint(
                        forward = true,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }
        }
    }
}

private val PlayerControlsForeground = Color.White
private val PlayerPillShape = CircleShape
private val PlayerPillBackground = Color.Black.copy(alpha = 0.35f)
private val PlayerPillBorder = Color.White.copy(alpha = 0.18f)

@Composable
private fun PlayerScrollHint(forward: Boolean, modifier: Modifier = Modifier) {
    val pointsRight = forward == (LocalLayoutDirection.current == LayoutDirection.Ltr)
    val shade = Color.Black.copy(alpha = 0.7f)
    Canvas(
        modifier.testTag(if (forward) "video-actions-scroll-forward" else "video-actions-scroll-back")
            .width(16.dp).height(32.dp).background(
            Brush.horizontalGradient(if (pointsRight) listOf(Color.Transparent, shade) else listOf(shade, Color.Transparent)),
        ),
    ) {
        val centerX = size.width / 2
        val centerY = size.height / 2
        val direction = if (pointsRight) 1 else -1
        val arrow = Path().apply {
            moveTo(centerX + direction * 2.dp.toPx(), centerY)
            lineTo(centerX - direction * 1.dp.toPx(), centerY - 3.dp.toPx())
            lineTo(centerX - direction * 1.dp.toPx(), centerY + 3.dp.toPx())
            close()
        }
        drawPath(arrow, Color.White.copy(alpha = 0.85f))
    }
}

@Composable
private fun PlayerIconButton(
    icon: @Composable () -> Unit,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var isFocused by remember { mutableStateOf(false) }
    val focusModifier = if (isTvPresentation) {
        Modifier
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .onFocusChanged { isFocused = it.isFocused }
            .then(
                if (isFocused) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                } else {
                    Modifier
                },
            )
    } else {
        Modifier
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(if (isTvPresentation) 48.dp else 36.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .then(focusModifier)
            .semantics { this.contentDescription = contentDescription }
            .tvIconButtonRing(),
        content = icon,
    )
}

@Composable
private fun PlayerSeekSlider(
    state: VideoPlayerControlState,
    progress: Float,
    onAction: (VideoPlayerAction) -> Unit,
    colors: androidx.compose.material3.SliderColors,
    modifier: Modifier = Modifier,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var isFocused by remember { mutableStateOf(false) }
    val focusShape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (!isTvPresentation || !state.canSeek || event.type != KeyEventType.KeyDown) {
                    return@onKeyEvent false
                }
                val step = 10_000L
                val target = when (event.key) {
                    Key.DirectionLeft -> (state.positionMs - step).coerceAtLeast(0L)
                    Key.DirectionRight -> (state.positionMs + step).coerceAtMost(state.durationMs)
                    else -> return@onKeyEvent false
                }
                onAction(VideoPlayerAction.SeekTo(target))
                true
            }
            .then(if (isTvPresentation) Modifier.focusable(state.canSeek) else Modifier)
            .then(
                if (isTvPresentation && isFocused) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, focusShape)
                } else {
                    Modifier
                },
            ),
    ) {
        KototoroSlider(
            value = progress.coerceIn(0f, 1f),
            onValueChange = { onAction(VideoPlayerAction.SeekTo((it * state.durationMs).toLong())) },
            modifier = Modifier
                .fillMaxWidth()
                .focusProperties { canFocus = !isTvPresentation },
            enabled = state.canSeek,
            colors = colors,
            compactThumb = true,
            trackHeight = 2.dp,
        )
    }
}

private fun Modifier.keepVisibleDuringTouch(
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
): Modifier = pointerInput(onInteractionStart, onInteractionEnd) {
    awaitEachGesture {
        awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
        onInteractionStart()
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            onInteractionEnd()
        }
    }
}

@Composable
private fun PlayerChapterButton(
    groupLabel: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = groupLabel?.takeIf(String::isNotBlank)
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var isFocused by remember { mutableStateOf(false) }
    TvTextButton(
        onClick = onClick,
        modifier = modifier
            .height(if (isTvPresentation) 40.dp else 32.dp)
            .widthIn(max = 120.dp)
            .onFocusChanged { isFocused = it.isFocused }
            .then(
                if (isTvPresentation && isFocused) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, PlayerPillShape)
                } else {
                    Modifier
                },
            )
            .semantics {
                contentDescription = if (label == null) "Chapters" else "Chapters, $label"
            },
        shape = PlayerPillShape,
        colors = ButtonDefaults.textButtonColors(
            containerColor = PlayerPillBackground,
            contentColor = PlayerControlsForeground,
        ),
        border = BorderStroke(0.5.dp, PlayerPillBorder),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
    ) {
        Icon(
            imageVector = VideoPlayerIcons.GridView,
            contentDescription = null,
            tint = PlayerControlsForeground,
            modifier = Modifier.size(16.dp),
        )
        label?.let {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = it,
                color = PlayerControlsForeground,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun LayoutCoordinates.boundsInWindowIntRect(): IntRect {
    val position = positionInWindow()
    val topLeft = IntOffset(position.x.roundToInt(), position.y.roundToInt())
    return IntRect(
        left = topLeft.x,
        top = topLeft.y,
        right = topLeft.x + size.width,
        bottom = topLeft.y + size.height,
    )
}

@Composable
private fun PlayerTextButton(
    text: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    onClick: () -> Unit,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var isFocused by remember { mutableStateOf(false) }
    TvTextButton(
        onClick = onClick,
        modifier = modifier
            .height(if (isTvPresentation) 40.dp else 32.dp)
            .then(
                if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier,
            )
            .onFocusChanged { isFocused = it.isFocused }
            .then(
                if (isTvPresentation && isFocused) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, PlayerPillShape)
                } else {
                    Modifier
                },
            ),
        shape = PlayerPillShape,
        colors = ButtonDefaults.textButtonColors(
            containerColor = PlayerPillBackground,
            contentColor = PlayerControlsForeground,
        ),
        border = BorderStroke(0.5.dp, PlayerPillBorder),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
    ) {
        Text(
            text = text,
            color = PlayerControlsForeground,
            style = MaterialTheme.typography.labelMedium,
            maxLines = if (contentDescription != null) 1 else Int.MAX_VALUE,
            overflow = if (contentDescription != null) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
    }
}
