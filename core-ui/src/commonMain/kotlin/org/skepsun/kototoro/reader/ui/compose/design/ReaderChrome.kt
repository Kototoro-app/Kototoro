package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalSlider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import kotlin.math.roundToInt
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.settings.compose.SettingsMaterialIcons

private val ReaderPillCapsuleShape = Capsule()

/** Plain round ends clip without a mask; a long continuous capsule needs a new one for every frame. */
internal val ReaderRailShape = Capsule(RoundedCornerStyle.Circular)

private val ReaderChapterTitleChipShape = RoundedRectangle(24.dp)
private val ReaderFloatingLabelShape = RoundedRectangle(22.dp)

/**
 * The surfaces of the reader's floating chrome (top capsules, title chip, floating buttons, progress dock). Android
 * draws them in liquid glass; a host without one gets translucent Material surfaces.
 */
interface ReaderChromeSurfaces {
    @Composable
    fun Pill(shape: Shape, modifier: Modifier, content: @Composable () -> Unit)

    @Composable
    fun Dock(shape: Shape, modifier: Modifier, content: @Composable () -> Unit)
}

val LocalReaderChromeSurfaces = staticCompositionLocalOf<ReaderChromeSurfaces?> { null }

/**
 * Optional host press-indication resolver for interactive [ReaderTopControlSurface] buttons.
 *
 * Hosts that render liquid-glass pills (e.g. Android in iOS style) can return `null` on live glass
 * so the glass surface's own press reaction runs without a double wash, a lightweight glass press
 * tint on iOS fallback, or [LocalIndication.current] on Material / E-Ink styles. When not provided,
 * controls keep [LocalIndication.current].
 */
val LocalReaderChromeControlIndication =
    staticCompositionLocalOf<(@Composable (Color) -> Indication?)?> { null }

/** White on dark themes, the scheme's on-surface otherwise. */
@Composable
fun readerControlContentColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.onBackground.luminance() > 0.5f) Color.White else colors.onSurface
}

/** A floating reader control: a glass pill on Android, a translucent surface elsewhere. */
@Composable
fun ReaderTopControlSurface(
    shape: Shape,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val body: @Composable () -> Unit = {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().then(contentModifier),
        ) {
            content()
        }
    }
    val surfaces = LocalReaderChromeSurfaces.current
    if (surfaces != null) {
        surfaces.Pill(shape, modifier, body)
    } else {
        Surface(
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = ReaderControlTokens.ChromeShadowElevation,
            modifier = modifier,
            content = body,
        )
    }
}

/** Android's reader top bar: back, the title chip (unless it sits at the bottom) and the options button. */
@Composable
fun ReaderChromeTopBar(
    title: String,
    subtitle: String,
    chapterTitleAtBottom: Boolean,
    backDescription: String,
    optionsDescription: String,
    onNavigateBack: () -> Unit,
    onChapters: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier = Modifier,
    titleFocusRequester: FocusRequester? = null,
    optionsFocusRequester: FocusRequester? = null,
    backFocusRequester: FocusRequester? = null,
    contentColor: Color = readerChromeTextColor(),
    showSecondaryControls: Boolean = true,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        ReaderTopControlSurface(
            shape = ReaderPillCapsuleShape,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(48.dp),
        ) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier
                    .then(backFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .tvFocusable(shape = ReaderPillCapsuleShape, addFocusTarget = false)
                    .testTag("reader-back"),
            ) {
                Icon(
                    imageVector = ReaderChromeIcons.ArrowBack,
                    contentDescription = backDescription,
                    tint = contentColor,
                )
            }
        }
        if (showSecondaryControls && !chapterTitleAtBottom) {
            ReaderChapterTitleChip(
                title = title,
                subtitle = subtitle,
                onClick = onChapters,
                focusRequester = titleFocusRequester,
                contentColor = contentColor,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (showSecondaryControls) {
            ReaderTopControlSurface(
                shape = ReaderPillCapsuleShape,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(48.dp),
            ) {
                IconButton(
                    onClick = onOptions,
                    modifier = Modifier
                        .then(optionsFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                        .tvFocusable(shape = ReaderPillCapsuleShape, addFocusTarget = false)
                        .testTag("reader-options"),
                ) {
                    Icon(
                        imageVector = ReaderPanelIcons.MoreVert,
                        contentDescription = optionsDescription,
                        tint = contentColor,
                    )
                }
            }
        }
    }
}

/**
 * The work title + current chapter, opening the chapter list on tap. Shown in the top bar, or above the progress dock
 * when the chapter title is at the bottom — one-handed readers reach the bottom of the screen, not the top.
 */
@Composable
fun ReaderChapterTitleChip(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    height: Dp = 48.dp,
    contentColor: Color = readerChromeTextColor(),
) {
    val chapterControlShape = ReaderChapterTitleChipShape
    val hasChromeSurface = LocalReaderChromeSurfaces.current != null
    val indicationProvider = LocalReaderChromeControlIndication.current
    val clickIndication = if (indicationProvider != null) {
        indicationProvider(contentColor)
    } else {
        LocalIndication.current
    }
    ReaderTopControlSurface(
        shape = chapterControlShape,
        modifier = modifier
            .widthIn(min = 148.dp, max = 176.dp)
            .height(height),
        contentModifier = Modifier
            .then(if (hasChromeSurface) Modifier else Modifier.clip(chapterControlShape))
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .tvFocusable(shape = chapterControlShape, borderWidth = 2.dp, addFocusTarget = false)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = clickIndication,
                onClick = onClick,
            )
            .testTag("reader-chapters"),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
        ) {
            Text(
                text = title,
                color = contentColor,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = contentColor.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 13.sp),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** One of Android's floating reader controls (bookmark, auto scroll, save page...), with an optional label. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReaderFloatingControlButton(
    icon: Painter,
    contentDescription: String,
    label: String,
    active: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    contentColor: Color? = null,
) {
    val shape = if (showLabel) ReaderFloatingLabelShape else ReaderPillCapsuleShape
    val sizeModifier = if (showLabel) {
        Modifier.fillMaxWidth().height(44.dp)
    } else {
        Modifier.size(44.dp)
    }
    val controlColor = contentColor ?: if (active) MaterialTheme.colorScheme.primary else readerControlContentColor()
    val hasChromeSurface = LocalReaderChromeSurfaces.current != null
    val indicationProvider = LocalReaderChromeControlIndication.current
    val clickIndication = if (indicationProvider != null) {
        indicationProvider(controlColor)
    } else {
        LocalIndication.current
    }
    ReaderTopControlSurface(
        shape = shape,
        modifier = modifier.then(sizeModifier),
        contentModifier = Modifier
            .then(if (hasChromeSurface) Modifier else Modifier.clip(shape))
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = clickIndication,
                role = Role.Button,
                onClickLabel = contentDescription,
                onLongClickLabel = if (onLongClick != null) contentDescription else null,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize().padding(horizontal = if (showLabel) 8.dp else 0.dp),
        ) {
            Icon(
                painter = icon,
                contentDescription = contentDescription,
                tint = controlColor,
                modifier = Modifier.size(24.dp),
            )
            if (showLabel) {
                Text(
                    text = label,
                    color = controlColor,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun ReaderProgressDock(
    isIosStyle: Boolean,
    modifier: Modifier = Modifier,
    contentColor: Color? = null,
    vertical: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dockModifier = if (vertical) modifier else modifier
        .widthIn(max = ReaderControlTokens.DockMaxWidth)
        .fillMaxWidth()
    val body: @Composable () -> Unit = {
        CompositionLocalProvider(LocalContentColor provides (contentColor ?: readerControlContentColor())) {
            content()
        }
    }
    val surfaces = LocalReaderChromeSurfaces.current
    if (isIosStyle && surfaces != null) {
        surfaces.Dock(RoundedRectangle(22.dp), dockModifier, body)
    } else {
        Surface(
            modifier = dockModifier,
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
            shadowElevation = ReaderControlTokens.ChromeShadowElevation,
            content = body,
        )
    }
}

private val PreviewWidth = 104.dp
private val PreviewHeight = 148.dp

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ReaderProgressBar(
    value: Float,
    max: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    previousDescription: String,
    nextDescription: String,
    previousEnabled: Boolean = true,
    nextEnabled: Boolean = true,
    isIosStyle: Boolean = true,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    pageRuler: Boolean = false,
    wheelOnLeft: Boolean = false,
    rightToLeft: Boolean = false,
    animationsEnabled: Boolean = true,
    /** Capture the reading position before the first change, including keyboard and accessibility seeks. */
    onValueChangeStarted: () -> Unit = {},
    /** Sample the latest page while dragging. The final position is always committed on release. */
    onLiveSeek: (suspend (Int) -> Unit)? = null,
    /** Optional thumbnail above the controls while seeking. The ruler already displays the page number. */
    preview: (@Composable (Int) -> Unit)? = null,
) {
    var dragValue by remember(max) { mutableStateOf<Float?>(null) }
    val effectiveMax = max.coerceAtLeast(1f)
    // The pager acknowledges seeks asynchronously. Keep the released target visible until the
    // host reports a new position, with a bounded fallback for rejected or interrupted requests.
    var releasedPage by remember(max) { mutableStateOf<Float?>(null) }
    LaunchedEffect(releasedPage, value) {
        val target = releasedPage ?: return@LaunchedEffect
        if (target != value) delay(1500)
        if (releasedPage == target) releasedPage = null
    }
    val liveSeek by rememberUpdatedState(onLiveSeek)
    val sampledPage = if (pageRuler && (onLiveSeek != null || preview != null) && dragValue != null) {
        var sample by remember(max) { mutableStateOf(dragValue!!.roundToInt()) }
        LaunchedEffect(max) {
            snapshotFlow { dragValue?.roundToInt() }.conflate().collect { page ->
                if (page != null && dragValue?.roundToInt() == page) {
                    sample = page
                    liveSeek?.invoke(page)
                    // Limit decode work during a fling without waiting for the pointer to stop.
                    delay(80)
                }
            }
        }
        sample
    } else null
    val position = (dragValue ?: releasedPage ?: value).coerceIn(0f, effectiveMax)
    val displayedValue = if (pageRuler) position.roundToInt().toFloat() else position
    // Material 3 1.5 keeps the thumb/track slots only on the state overload; the range lives in the state.
    val sliderState = remember(effectiveMax) { SliderState(displayedValue, 0, 0f..effectiveMax) }
    sliderState.value = position
    if (vertical && !pageRuler) {
        Column(
            modifier = modifier.fillMaxHeight().padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconButton(onClick = onPreviousChapter, enabled = previousEnabled) {
                Icon(SettingsMaterialIcons.KeyboardArrowUp, previousDescription)
            }
            Text(
                text = "${displayedValue.toInt() + 1}/${max.toInt() + 1}",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            VerticalSlider(
                state = sliderState,
                onValueChange = {
                    dragValue = it
                    onValueChange(it)
                },
                onValueChangeFinished = {
                    dragValue = null
                    onValueChangeFinished()
                },
                modifier = Modifier.weight(1f).testTag("reader-page-slider"),
            )
            IconButton(onClick = onNextChapter, enabled = nextEnabled) {
                Icon(SettingsMaterialIcons.KeyboardArrowDown, nextDescription)
            }
        }
        return
    }
    var containerPosition by remember { mutableStateOf(IntOffset.Zero) }
    var trackPosition by remember { mutableStateOf(IntOffset.Zero) }
    var trackWidthPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val popupOffsetPx = with(density) { (if (preview != null) 48.dp + PreviewHeight else 48.dp).roundToPx() }
    val popupHalfWidthPx = with(density) { (if (preview != null) PreviewWidth / 2 else 28.dp).roundToPx() }
    val isTv = LocalUiPresentationConfig.current.isTv
    val previousRequester = remember { FocusRequester() }
    val nextRequester = remember { FocusRequester() }
    // A remote cannot drag. Left/right step the position, and at either end they hand focus to the
    // neighbouring chapter button: that button is otherwise unreachable (the slider owns the row).
    val mirror = pageRuler && !vertical && rightToLeft
    val stepPage: (Float) -> Boolean = { delta ->
        val next = (sliderState.value + delta).coerceIn(0f, effectiveMax)
        if (next != sliderState.value) {
            sliderState.value = next
            if (pageRuler) {
                onValueChangeStarted()
                releasedPage = next
            }
            dragValue = null
            onValueChange(next)
            onValueChangeFinished()
            true
        } else if (delta < 0f && previousEnabled) {
            previousRequester.requestFocus()
            true
        } else if (delta > 0f && nextEnabled) {
            nextRequester.requestFocus()
            true
        } else {
            true
        }
    }
    val backdrop = if (pageRuler && isIosStyle) LocalLiquidGlassBackdrop.current else null
    val trackLayer = if (backdrop != null) rememberLayerBackdrop() else null
    var sliderVisualPosition by remember(max) { mutableStateOf<Float?>(null) }
    val onDrag: (Float) -> Unit = { raw ->
        if (pageRuler && dragValue == null) onValueChangeStarted()
        dragValue = raw
        onValueChange(if (pageRuler) raw.roundToInt().toFloat() else raw)
    }
    val finish: () -> Unit = {
        sliderVisualPosition = null
        dragValue?.let { target ->
            if (pageRuler) releasedPage = target.roundToInt().toFloat()
            dragValue = null
            onValueChangeFinished()
        }
    }
    Box(
        modifier = modifier
            .then(if (pageRuler && !vertical) Modifier.widthIn(max = 480.dp) else Modifier)
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInWindow()
                containerPosition = IntOffset(position.x.roundToInt(), position.y.roundToInt())
            },
    ) {
        if (dragValue != null && (!pageRuler || preview != null)) {
            val fraction = if (pageRuler) 0.5f else displayedValue / effectiveMax
            Popup(
                alignment = if (vertical) Alignment.Center else Alignment.TopStart,
                offset = if (vertical) IntOffset.Zero else IntOffset(
                    trackPosition.x - containerPosition.x +
                        (trackWidthPx * fraction).roundToInt() - popupHalfWidthPx,
                    -popupOffsetPx,
                ),
                properties = PopupProperties(focusable = false),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // Keep the caption and image on the same sample while the wheel moves continuously.
                        val previewPage = sampledPage ?: displayedValue.toInt()
                        preview?.let { content ->
                            Box(Modifier.size(PreviewWidth, PreviewHeight).testTag("reader-slider-preview")) {
                                content(previewPage)
                            }
                        }
                        Text(
                            text = "${previewPage + 1}/${max.toInt() + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
            }
        }
        val button: @Composable (Boolean) -> Unit = { previous ->
            val enabled = if (previous) previousEnabled else nextEnabled
            val control: @Composable () -> Unit = {
                IconButton(
                    onClick = if (previous) onPreviousChapter else onNextChapter,
                    enabled = enabled,
                    modifier = Modifier
                        .size(if (pageRuler) 48.dp else 40.dp)
                        .focusRequester(if (previous) previousRequester else nextRequester)
                        .tvFocusable(shape = CircleShape, addFocusTarget = false)
                        .testTag(if (previous) "reader-previous-chapter" else "reader-next-chapter"),
                ) {
                    Icon(
                        when {
                            vertical && previous -> SettingsMaterialIcons.KeyboardArrowUp
                            vertical -> SettingsMaterialIcons.KeyboardArrowDown
                            previous != mirror -> ReaderPanelIcons.Prev
                            else -> ReaderPanelIcons.Next
                        },
                        if (previous) previousDescription else nextDescription,
                        tint = if (pageRuler) readerControlContentColor().copy(alpha = if (enabled) 1f else 0.35f)
                            else LocalContentColor.current,
                    )
                }
            }
            if (pageRuler) ReaderRulerSurface(backdrop, Modifier.size(48.dp), control) else control()
        }
        val slider: @Composable (Modifier) -> Unit = { trackModifier ->
            if (pageRuler) {
                ReaderLiquidProgressSlider(
                    value = position,
                    max = effectiveMax,
                    backdrop = backdrop,
                    trackLayer = trackLayer,
                    stateDescriptionText = "${displayedValue.toInt() + 1}/${max.toInt() + 1}",
                    onScrubValue = onDrag,
                    onScrubVisualPosition = { live ->
                        sliderVisualPosition = live
                    },
                    onScrubFinished = finish,
                    onSemanticSetProgress = { target ->
                        onValueChangeStarted()
                        dragValue = null
                        sliderVisualPosition = null
                        releasedPage = target.roundToInt().toFloat()
                        onValueChange(target.roundToInt().toFloat())
                        onValueChangeFinished()
                    },
                    animationsEnabled = animationsEnabled,
                    vertical = vertical,
                    modifier = trackModifier
                        .onGloballyPositioned { coordinates ->
                            val pos = coordinates.positionInWindow()
                            trackPosition = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                            trackWidthPx = coordinates.size.width
                        }
                        .tvFocusable(shape = RoundedRectangle(10.dp), addFocusTarget = false)
                        .onPreviewKeyEvent { event ->
                            if (!isTv || event.type != KeyEventType.KeyDown) false
                            else when (event.key) {
                                Key.DirectionLeft -> stepPage(if (mirror) 1f else -1f)
                                Key.DirectionRight -> stepPage(if (mirror) -1f else 1f)
                                else -> false
                            }
                        }
                        .testTag("reader-page-slider"),
                )
            } else {
                val interactions = remember { MutableInteractionSource() }
                Slider(
                    state = sliderState,
                    onValueChange = { onDrag(it) },
                    onValueChangeFinished = finish,
                    interactionSource = interactions,
                    thumb = {
                        Box(
                            Modifier.size(if (isIosStyle) 14.dp else 18.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                        )
                    },
                    track = { state ->
                        SliderDefaults.Track(
                            sliderState = state,
                            modifier = Modifier.height(if (isIosStyle) 4.dp else 10.dp),
                            thumbTrackGapSize = 0.dp,
                        )
                    },
                    modifier = trackModifier
                        .onGloballyPositioned { coordinates ->
                            val pos = coordinates.positionInWindow()
                            trackPosition = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                            trackWidthPx = coordinates.size.width
                        }
                        .tvFocusable(shape = RoundedRectangle(10.dp), addFocusTarget = false)
                        .onPreviewKeyEvent { event ->
                            if (!isTv || event.type != KeyEventType.KeyDown) false
                            else when (event.key) {
                                Key.DirectionLeft -> stepPage(-1f)
                                Key.DirectionRight -> stepPage(1f)
                                else -> false
                            }
                        }
                        .testTag("reader-page-slider"),
                )
            }
        }
        if (pageRuler) {
            val wheel: @Composable (Modifier) -> Unit = { wheelModifier ->
                ReaderPageRuler(
                    value = if (dragValue != null) sliderVisualPosition ?: position else position,
                    lastPage = max.toInt(),
                    // The pending page is a destination, not a pointer still holding the wheel.
                    animateChanges = animationsEnabled && dragValue == null,
                    backdrop = backdrop,
                    onDrag = onDrag,
                    onFinish = finish,
                    onCancel = { dragValue = null },
                    vertical = vertical,
                    modifier = wheelModifier,
                )
            }
            if (vertical) {
                // Independent edge targets leave the page between them free for reader gestures.
                val left = AbsoluteAlignment.CenterLeft
                val right = AbsoluteAlignment.CenterRight
                Column(
                    modifier = Modifier.align(if (wheelOnLeft) left else right).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    button(true)
                    wheel(Modifier.weight(1f))
                    button(false)
                }
                slider(Modifier.align(if (wheelOnLeft) right else left).padding(vertical = 8.dp))
            } else {
                // The book's direction controls both gestures and placement. Keep logical page
                // indices and the surrounding app's layout direction unchanged.
                val direction = if (mirror) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            button(true)
                            wheel(Modifier.weight(1f))
                            button(false)
                        }
                        slider(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                    }
                }
            }
        } else {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    button(true)
                    slider(Modifier.weight(1f))
                    button(false)
                }
            }
        }
    }
}

/** Android's zoom buttons at the end of the reader; [middle] may sit between them (e.g. the current zoom). */
@Composable
fun ReaderZoomControls(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    zoomInDescription: String,
    zoomOutDescription: String,
    modifier: Modifier = Modifier,
    zoomInEnabled: Boolean = true,
    zoomOutEnabled: Boolean = true,
    middle: (@Composable () -> Unit)? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.padding(12.dp),
    ) {
        IconButton(
            onClick = onZoomIn,
            enabled = zoomInEnabled,
            modifier = Modifier.size(48.dp).testTag("reader-zoom-in"),
        ) {
            Icon(ReaderPanelIcons.ZoomIn, zoomInDescription)
        }
        middle?.invoke()
        IconButton(
            onClick = onZoomOut,
            enabled = zoomOutEnabled,
            modifier = Modifier.size(48.dp).testTag("reader-zoom-out"),
        ) {
            Icon(ReaderPanelIcons.ZoomOut, zoomOutDescription)
        }
    }
}

/** Text on the top chrome, as Android picks it: white when the system is dark, black otherwise. */
@Composable
fun readerChromeTextColor(): Color = if (isSystemInDarkTheme()) Color.White else Color.Black

/** Chrome icons that come from AppCompat on Android rather than the app's drawables. */
object ReaderChromeIcons {
    /** AppCompat's `abc_ic_ab_back_material` (the Material "arrow back"), mirrored right to left. */
    val ArrowBack: ImageVector by lazy {
        readerPanelIcon(
            name = "ArrowBack",
            width = 24f,
            height = 24f,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = true,
            paths = listOf(IconPath("M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z", false)),
        )
    }
}
