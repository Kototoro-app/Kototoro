package org.skepsun.kototoro.video.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.KototoroSlider
import org.skepsun.kototoro.core.ui.gestures.mouseDragScroll
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.theme.LocalIsIosInterfaceStyle
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import androidx.compose.foundation.layout.RowScope
import kotlin.math.roundToInt
import kotlin.math.roundToLong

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
    /** Absolute playback positions for this work. Nonpositive values mean no marker. */
    val introEndMs: Long = 0L,
    val outroStartMs: Long = 0L,
)

/** Optional host thumbnail provider. Other hosts keep their original timeline behavior. */
data class VideoTimelineScrub(
    val sessionKey: Any,
    val frame: VideoTimelineFrame?,
    val onPreview: (Long) -> Unit,
    /** Null indicates cancellation; a position indicates one committed seek. */
    val onFinish: (Long?) -> Unit,
    /** Host authority may change before the next composition (lock, media switch, lifecycle). */
    val isCurrent: () -> Boolean = { true },
)

data class VideoTimelineFrame(val bucket: Long, val bitmap: ImageBitmap)
fun videoTimelineFrameBucket(positionMs: Long): Long = positionMs.coerceAtLeast(0L) / 1_000L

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
    compactPreview: Boolean = false,
    timelineScrub: VideoTimelineScrub? = null,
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
        val floating = LocalFloatingPlayerControls.current
        if (compactPreview) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                VideoPlayerCenterControls(state, onAction, primaryFocusRequester = null)
            }
        } else if (floating) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
            ) {
                VideoPlayerTopControls(
                    state = state,
                    onAction = onAction,
                    primaryFocusRequester = null,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
                VideoPlayerCenterControls(
                    state = state,
                    onAction = onAction,
                    primaryFocusRequester = primaryFocusRequester,
                    modifier = Modifier.align(Alignment.Center),
                )
                VideoPlayerBottomControls(
                    state = state,
                    onAction = onAction,
                    onInteractionStart = onInteractionStart,
                    onInteractionEnd = onInteractionEnd,
                    noteButtonFocusRequester = noteButtonFocusRequester,
                    timelineScrub = timelineScrub,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    transportInCenter = true,
                )
            }
        } else Column(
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
                timelineScrub = timelineScrub,
            )
        }
    }
}

/** The floating style's transport: previous, play/pause and next as three glass circles in the middle of the screen. */
@Composable
private fun VideoPlayerCenterControls(
    state: VideoPlayerControlState,
    onAction: (VideoPlayerAction) -> Unit,
    primaryFocusRequester: FocusRequester?,
    modifier: Modifier = Modifier,
) {
    // The top and bottom bars get their white foreground from a Surface; this row has none, so without it the icons
    // would take the theme's dark content colour.
    CompositionLocalProvider(LocalContentColor provides PlayerControlsForeground) {
    Row(
        modifier = modifier.graphicsLayer { alpha = state.controlsAlpha },
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIconButton(
            icon = { Icon(VideoPlayerIcons.SkipPrevious, contentDescription = null) },
            contentDescription = "Previous chapter",
            enabled = state.hasPreviousChapter,
            onClick = { onAction(VideoPlayerAction.PreviousChapter) },
            size = 52.dp,
        )
        PlayerIconButton(
            icon = {
                Icon(
                    imageVector = if (state.isPlaying) VideoPlayerIcons.Pause else VideoPlayerIcons.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                )
            },
            contentDescription = if (state.isPlaying) "Pause" else "Play",
            onClick = { onAction(VideoPlayerAction.TogglePlayback) },
            focusRequester = primaryFocusRequester,
            size = 68.dp,
        )
        PlayerIconButton(
            icon = { Icon(VideoPlayerIcons.SkipNext, contentDescription = null) },
            contentDescription = "Next chapter",
            enabled = state.hasNextChapter,
            onClick = { onAction(VideoPlayerAction.NextChapter) },
            size = 52.dp,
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
    val floating = LocalFloatingPlayerControls.current
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (floating) {
                    Modifier
                } else {
                    Modifier.background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = state.scrimAlpha), Color.Transparent),
                        ),
                    )
                },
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
            @Composable
            fun TitleText(modifier: Modifier) {
                Column(modifier = modifier, verticalArrangement = Arrangement.Center) {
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
            }
            if (floating) {
                // The title pill is only as wide as its text (an ellipsis only when the row is too short for it);
                // the box around it takes the free space, which keeps the buttons at the end of the bar.
                Box(
                    modifier = Modifier.weight(1f).padding(horizontal = FloatingButtonGap),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    TitleText(
                        Modifier
                            .heightIn(min = floatingPlayerButtonDiameter(isTvPresentation))
                            .playerSurface(CircleShape)
                            .padding(horizontal = 20.dp),
                    )
                }
            } else {
                TitleText(Modifier.weight(1f).padding(horizontal = 6.dp))
            }
            Row(
                horizontalArrangement = if (floating) Arrangement.spacedBy(FloatingButtonGap) else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
            actions()
            if (state.supportsAspectRatio) PlayerActionButton(
                text = state.aspectRatioLabel,
                icon = VideoPlayerIcons.AspectRatio,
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
    /** The floating style draws play/previous/next in the middle of the screen; the host then leaves them out here. */
    transportInCenter: Boolean = false,
    timelineScrub: VideoTimelineScrub? = null,
) {
    val tokens = LocalInterfaceStyleTokens.current
    val floating = LocalFloatingPlayerControls.current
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
            .then(
                if (floating) {
                    Modifier
                } else {
                    Modifier.background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = state.scrimAlpha)),
                        ),
                    )
                },
            ),
        color = Color.Transparent,
        contentColor = PlayerControlsForeground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .graphicsLayer { alpha = state.controlsAlpha }
                .padding(
                    horizontal = if (floating) 12.dp else tokens.screenHorizontalPadding,
                    vertical = if (floating) 10.dp else 8.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (floating) 10.dp else 4.dp),
        ) {
            if (state.skipForwardMs > 0L && state.canSeek) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PlayerActionButton(
                        text = "+${state.skipForwardMs / 1000}s",
                        icon = VideoPlayerIcons.FastForward,
                        contentDescription = "Skip forward ${state.skipForwardMs / 1000} seconds",
                        onClick = { onAction(VideoPlayerAction.SkipForward(state.skipForwardMs)) },
                    )
                }
            }
            if (floating) {
                // One standalone glass bar that holds the times and the track, like a single floating control.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .playerSurface(CircleShape)
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = formatPlaybackTime(state.positionMs), style = MaterialTheme.typography.labelLarge)
                    PlayerSeekSlider(
                        state = state,
                        progress = progress,
                        onAction = onAction,
                        colors = sliderColors,
                        timelineScrub = timelineScrub,
                        thickTrack = true,
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    )
                    Text(text = formatPlaybackTime(state.durationMs), style = MaterialTheme.typography.labelLarge)
                }
            } else Row(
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
                    timelineScrub = timelineScrub,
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
                        PlayerActionButton(
                            text = label,
                            icon = VideoPlayerIcons.HighQuality,
                            contentDescription = "${uiString("video_quality")}, $label",
                            textContentDescription = null,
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
                        PlayerMarkerButton(
                            label = uiString("video_mark_intro"),
                            icon = VideoPlayerIcons.MarkIntro,
                            positionMs = state.introEndMs,
                            onClick = { onAction(VideoPlayerAction.ToggleIntroMarker) },
                        )
                    }
                    if (state.supportsIntroOutroMarkers && actionLayout.showsInline(VideoPlayerActionSlot.OUTRO_MARKER)) {
                        PlayerMarkerButton(
                            label = uiString("video_mark_outro"),
                            icon = VideoPlayerIcons.MarkOutro,
                            positionMs = state.outroStartMs,
                            onClick = { onAction(VideoPlayerAction.ToggleOutroMarker) },
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .testTag("video-actions")
                        .semantics { this[VideoPlayerActionsTierKey] = actionLayout.tier }
                        .mouseDragScroll(actionsScrollState, Orientation.Horizontal)
                        .horizontalScroll(actionsScrollState)
                        .widthIn(min = maxWidth)
                        // Floating circles sit right at the scroll viewport's edge and would be clipped flat there.
                        .then(if (floating) Modifier.padding(horizontal = 4.dp) else Modifier),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    @Composable
                    fun StartGroup() {
                    if (!transportInCenter) {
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
                    }
                    leadingActions()
                    if (expandedControls && !floating) {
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
                        PlayerActionButton(
                            text = state.playbackSpeedLabel,
                            icon = VideoPlayerIcons.Speed,
                            contentDescription = "${uiString("video_playback_speed")}, ${state.playbackSpeedLabel}",
                            textContentDescription = null,
                            onClick = { onAction(VideoPlayerAction.OpenPlaybackSpeed(speedAnchorBounds)) },
                            modifier = Modifier.onGloballyPositioned {
                                speedAnchorBounds = it.boundsInWindowIntRect()
                            },
                        )
                    }
                    trailingActions()
                    MarkerActions()
                    }
                    @Composable
                    fun EndGroup() {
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
                    if (floating) {
                        // Floating buttons keep one fixed gap; the two groups sit at either end instead of every
                        // button being pushed apart.
                        Row(horizontalArrangement = Arrangement.spacedBy(FloatingButtonGap), verticalAlignment = Alignment.CenterVertically) {
                            StartGroup()
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(FloatingButtonGap), verticalAlignment = Alignment.CenterVertically) {
                            EndGroup()
                        }
                    } else {
                        StartGroup()
                        EndGroup()
                    }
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

/** The one gap between floating buttons, on the top bar and the bottom row alike. */
private val FloatingButtonGap = 12.dp

private fun floatingPlayerButtonDiameter(isTvPresentation: Boolean) = if (isTvPresentation) 48.dp else 44.dp

private val PlayerControlsForeground = Color.White
private val PlayerPillShape = CircleShape
private val PlayerPillBackground = Color.Black.copy(alpha = 0.35f)
private val PlayerPillBorder = Color.White.copy(alpha = 0.18f)

/** In the floating style the pills are drawn by [playerSurface] themselves, so the button adds nothing on top. */
@Composable
private fun playerPillBackground(): Color =
    if (LocalFloatingPlayerControls.current) Color.Transparent else PlayerPillBackground

@Composable
private fun playerPillBorder(): Color =
    if (LocalFloatingPlayerControls.current) Color.Transparent else PlayerPillBorder

/**
 * The surface behind a floating control. It is a plain translucent dark fill with a highlight rim by default: the video
 * sits on a separate native surface that cannot be blurred, and a drawn imitation of glass looks dated. When the host can sample the video
 * it supplies real glass through [LocalPlayerGlass] instead.
 */
@Composable
private fun Modifier.playerSurface(shape: Shape): Modifier {
    val glass = LocalPlayerGlass.current
    if (glass != null) return glass(this, shape)
    return this
        .clip(shape)
        .background(Color.Black.copy(alpha = 0.45f))
        // The rim is brighter at the top, like light catching the edge.
        .border(0.8.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f))), shape)
}

/**
 * Whether the controls float as separate round buttons over the video (the Android player) instead of the edge
 * gradients and text pills the other hosts keep.
 */
val LocalFloatingPlayerControls = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * When the host can sample the video (it draws it on a texture, not a separate native surface) it supplies real glass
 * here; without it the controls use the plain translucent fill above.
 */
val LocalPlayerGlass = androidx.compose.runtime.staticCompositionLocalOf<((Modifier, Shape) -> Modifier)?> { null }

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
    size: androidx.compose.ui.unit.Dp? = null,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val floating = LocalFloatingPlayerControls.current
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
    if (floating && !isTvPresentation) {
        // The glass is drawn on a box of exactly the button's size. The IconButton inside keeps its larger touch
        // target but cannot widen the glass, so the gap between neighbouring buttons stays what the row asked for.
        val diameter = size ?: floatingPlayerButtonDiameter(isTvPresentation)
        Box(
            modifier = modifier
                .size(diameter)
                .alpha(if (enabled) 1f else 0.4f)
                .playerSurface(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier
                    .requiredSize(diameter)
                    .semantics { this.contentDescription = contentDescription },
                content = icon,
            )
        }
        return
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(size ?: if (isTvPresentation) floatingPlayerButtonDiameter(isTvPresentation) else 36.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (floating) Modifier.playerSurface(CircleShape) else Modifier)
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
    thickTrack: Boolean = false,
    timelineScrub: VideoTimelineScrub? = null,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var isFocused by remember { mutableStateOf(false) }
    val focusShape = RoundedCornerShape(8.dp)
    val providerKey = timelineScrub?.sessionKey
    val durationMs = state.durationMs
    val latestProvider by rememberUpdatedState(timelineScrub)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val thumbSize = if (LocalIsIosInterfaceStyle.current) 16.dp else 20.dp
    val thumbInsetPx = with(density) { thumbSize.toPx() / 2f }
    // Pointer ownership must outlive a media-generation/lock change. Removing the
    // custom pointer node mid-gesture would let the underlying Material slider
    // process the old UP as a fresh real seek.
    var targetMs by remember { mutableStateOf<Long?>(null) }
    var activeKey by remember { mutableStateOf<Any?>(null) }
    var timelineBounds by remember { mutableStateOf<IntRect?>(null) }
    var pointerOwnsSlider by remember { mutableStateOf(false) }
    val hasTouchPreview = timelineScrub != null && !isTvPresentation
    val scrub = hasTouchPreview && state.canSeek && state.controlsVisible && !state.isScreenLocked
    val latestScrub by rememberUpdatedState(scrub)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestRtl by rememberUpdatedState(rtl)
    val latestInset by rememberUpdatedState(thumbInsetPx)
    val scrubTouch = if (!hasTouchPreview) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            val provider = latestProvider ?: return@awaitEachGesture
            if (!latestScrub || !provider.isCurrent()) return@awaitEachGesture
            val gestureKey = provider.sessionKey
            val gestureDuration = latestDuration
            val gestureRtl = latestRtl
            val pointer = down.id
            val initialWidth = size.width.toFloat()
            val inset = latestInset.coerceAtMost(initialWidth / 2f)
            fun position(x: Float): Long {
                val fraction = ((x - inset) / (initialWidth - inset * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
                return (gestureDuration.toDouble() * if (gestureRtl) 1 - fraction else fraction).roundToLong()
            }
            fun validSession() = provider.isCurrent() && latestScrub && latestProvider?.sessionKey == gestureKey &&
                latestDuration == gestureDuration && latestRtl == gestureRtl && size.width.toFloat() == initialWidth
            pointerOwnsSlider = true
            activeKey = gestureKey
            var committed: Long? = null
            var reported: Long? = null
            var finished = false
            fun finish(positionMs: Long?) {
                if (!finished) {
                    finished = true
                    provider.onFinish(positionMs)
                }
            }
            fun preview(x: Float) {
                val time = position(x)
                targetMs = time
                if (reported != time) {
                    reported = time
                    provider.onPreview(time)
                }
            }
            try {
                down.consume()
                preview(down.position.x)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointer } ?: break
                    if (!validSession() || event.changes.any { it.id != pointer && it.pressed } || change.isConsumed) {
                        // Cancel the result, but keep swallowing the remainder of this
                        // pointer sequence so it cannot seek the next/locked media.
                        finish(null)
                        targetMs = null
                        activeKey = null
                    }
                    if (finished) event.changes.forEach { it.consume() } else change.consume()
                    if (!change.pressed) {
                        val released = if (!finished && change.previousPressed) position(change.position.x) else null
                        // Keep ownership through Final; if cancelled before that pass, don't commit.
                        awaitPointerEvent(PointerEventPass.Final)
                        if (validSession()) committed = released
                        if (event.changes.any { it.pressed }) {
                            do {
                                val rest = awaitPointerEvent(PointerEventPass.Initial)
                                rest.changes.forEach { it.consume() }
                                awaitPointerEvent(PointerEventPass.Final)
                            } while (rest.changes.any { it.pressed })
                        }
                        break
                    }
                    if (!finished) preview(change.position.x)
                }
            } finally {
                finish(if (validSession()) committed else null)
                targetMs = null
                activeKey = null
                pointerOwnsSlider = false
            }
        }
    }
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
            )
            .testTag("video-seek-slider")
            .then(if (scrub) Modifier.onGloballyPositioned { timelineBounds = it.boundsInWindowIntRect() } else Modifier)
            .then(scrubTouch),
        contentAlignment = Alignment.Center,
    ) {
        val displayed = targetMs?.takeIf { scrub && activeKey == providerKey && timelineScrub?.isCurrent() == true }
        val fraction = if (displayed != null && durationMs > 0) displayed.toDouble() / durationMs else progress.toDouble()
        KototoroSlider(
            value = fraction.toFloat().coerceIn(0f, 1f),
            onValueChange = {
                // Accessibility and keyboard can still set progress when no pointer owns the track.
                if (!pointerOwnsSlider && (!hasTouchPreview || (latestScrub && latestProvider?.isCurrent() == true))) {
                    onAction(VideoPlayerAction.SeekTo((it * state.durationMs).toLong()))
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusProperties { canFocus = !isTvPresentation },
            enabled = state.canSeek && (!hasTouchPreview || scrub),
            colors = colors,
            compactThumb = true,
            trackHeight = if (thickTrack) 6.dp else 2.dp,
        )
        if (displayed != null) {
            val image = timelineScrub?.frame?.takeIf { it.bucket == videoTimelineFrameBucket(displayed) }
            TimelineThumbnailPopup(displayed, fraction.toFloat(), thumbInsetPx.roundToInt(), rtl, timelineBounds, image?.bitmap)
        }
    }
}

/** Non-interactive popup: its placement never changes the player's layout or drag target. */
@Composable
private fun TimelineThumbnailPopup(
    positionMs: Long,
    progress: Float,
    thumbInsetPx: Int,
    rtl: Boolean,
    timelineBounds: IntRect?,
    bitmap: ImageBitmap?,
) {
    val gapPx = with(LocalDensity.current) { 7.dp.roundToPx() }
    val edgePx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val provider = remember(progress, thumbInsetPx, rtl, gapPx, edgePx, timelineBounds) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val fraction = if (rtl) 1f - progress else progress
                // Popup's implicit anchor may cover the whole control row instead of the
                // slider. Use the measured seek track so the card follows the actual thumb.
                val track = timelineBounds ?: anchorBounds
                val trackWidth = (track.width - 2 * thumbInsetPx).coerceAtLeast(0)
                val thumb = track.left + thumbInsetPx + (trackWidth * fraction).roundToInt()
                val maxLeft = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
                val margin = edgePx.coerceAtMost(maxLeft / 2)
                return IntOffset(
                    (thumb - popupContentSize.width / 2).coerceIn(margin, maxLeft - margin),
                    (track.top - popupContentSize.height - gapPx).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
                )
            }
        }
    }
    Popup(
        popupPositionProvider = provider,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Surface(
            modifier = Modifier.testTag("video-scrub-preview"),
            shape = RoundedCornerShape(10.dp),
            color = Color(0xF2212121),
            contentColor = Color.White,
            shadowElevation = 4.dp,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (bitmap != null) Box(
                    modifier = Modifier.width(160.dp).height(90.dp).background(Color.Black)
                        .testTag("video-scrub-preview-image"),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                Text(
                    text = formatPlaybackTime(positionMs),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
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
            .height(if (isTvPresentation) 40.dp else if (LocalFloatingPlayerControls.current) 40.dp else 32.dp)
            .then(if (LocalFloatingPlayerControls.current) Modifier.playerSurface(PlayerPillShape) else Modifier)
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
            containerColor = playerPillBackground(),
            contentColor = PlayerControlsForeground,
        ),
        border = BorderStroke(0.5.dp, playerPillBorder()),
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
private fun PlayerMarkerButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    positionMs: Long,
    onClick: () -> Unit,
) {
    val timestamp = videoMarkerTime(positionMs)
    val floating = LocalFloatingPlayerControls.current
    val description = if (timestamp == null) label else "$label $timestamp"
    // Keep the same focus target as a marker is set or cleared with a TV remote.
    PlayerTextButton(
        text = if (floating) timestamp.orEmpty() else description,
        contentDescription = if (floating || timestamp != null) description else null,
        leadingIcon = icon.takeIf { floating },
        onClick = onClick,
    )
}

/**
 * A labelled action. The floating style keeps to icon-only circles like the rest of its controls, so the label moves
 * into the accessibility description; the other styles keep their text pill.
 */
@Composable
private fun PlayerActionButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textContentDescription: String? = contentDescription,
) {
    if (LocalFloatingPlayerControls.current) {
        PlayerIconButton(
            icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
            contentDescription = contentDescription,
            onClick = onClick,
            modifier = modifier,
        )
    } else {
        PlayerTextButton(
            text = text,
            contentDescription = textContentDescription,
            modifier = modifier,
            onClick = onClick,
        )
    }
}

@Composable
private fun PlayerTextButton(
    text: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val glassy = LocalFloatingPlayerControls.current
    val iconDiameter = floatingPlayerButtonDiameter(isTvPresentation)
    var isFocused by remember { mutableStateOf(false) }
    TvTextButton(
        onClick = onClick,
        modifier = modifier
            .height(if (leadingIcon != null) iconDiameter else if (isTvPresentation || glassy) 40.dp else 32.dp)
            .then(if (leadingIcon != null && text.isEmpty()) Modifier.width(iconDiameter) else Modifier)
            .then(if (glassy) Modifier.playerSurface(PlayerPillShape) else Modifier)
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
            containerColor = playerPillBackground(),
            contentColor = PlayerControlsForeground,
        ),
        border = BorderStroke(if (glassy) 0.dp else 0.5.dp, playerPillBorder()),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(20.dp))
            if (text.isNotEmpty()) Spacer(Modifier.width(4.dp))
        }
        if (text.isNotEmpty()) Text(
            text = text,
            color = PlayerControlsForeground,
            style = MaterialTheme.typography.labelMedium,
            maxLines = if (contentDescription != null) 1 else Int.MAX_VALUE,
            overflow = if (contentDescription != null) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
    }
}
