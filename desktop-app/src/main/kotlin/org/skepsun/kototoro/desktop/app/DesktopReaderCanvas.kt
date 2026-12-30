package org.skepsun.kototoro.desktop.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.prefs.ReaderAnimation
import org.skepsun.kototoro.reader.core.PagedCameraTransform
import org.skepsun.kototoro.reader.core.PagedDragState
import org.skepsun.kototoro.reader.core.PagedMotionSnapshot
import org.skepsun.kototoro.reader.core.PagedSlot
import org.skepsun.kototoro.reader.core.PagedTransitionResolver
import org.skepsun.kototoro.reader.core.SceneReadingDirection
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.reader.domain.TapGridArea
import org.skepsun.kototoro.reader.render.compose.ScenePageTransition
import org.skepsun.kototoro.reader.render.compose.ScenePageTransitionRenderer
import org.skepsun.kototoro.reader.render.compose.resolveScenePageTransition
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderPageTransform
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderSimulationPageShadow
import org.skepsun.kototoro.reader.ui.compose.composeReaderPageCurl
import org.skepsun.kototoro.reader.ui.compose.readerTapGestures
import org.skepsun.kototoro.reader.ui.compose.rememberComposeReaderPageCurlState
import org.skepsun.kototoro.reader.ui.compose.trackComposeReaderPageCurl
import org.skepsun.kototoro.reader.ui.tapgrid.TapGridConfig
import org.skepsun.kototoro.reader.ui.compose.design.ReaderZoomControls
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * The paged reader, as Android's scene pager: the current slot and its neighbours sit on one strip moved by a turn
 * offset (in slots). Dragging hands over between panning a zoomed page and turning ([PagedDragState]), releases snap
 * with reader-core's thresholds, and every turn (keys, buttons, taps, wheel) animates with Android's transition
 * styles (slide, cover, paper curl) from the shared renderer. Geometry and camera bounds come from reader-core.
 */
@Composable
internal fun DesktopReaderCanvas(controller: DesktopController, state: DesktopAppState, focus: FocusRequester,
    enabled: Boolean, modifier: Modifier, controlsVisible: Boolean = true, onToggleControls: () -> Unit = {},
    autoScroll: DesktopReaderAutoScroll = remember { DesktopReaderAutoScroll() }, onShowMenu: () -> Unit = {},
    onRegisterTurnHandler: ((Boolean) -> Unit) -> (() -> Unit) = { {} }) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        // The reader chrome floats over the page (Android's layout), so the canvas takes the whole height.
        val canvasHeight = maxHeight.coerceAtLeast(1.dp)
        val width = constraints.maxWidth.coerceAtLeast(1)
        val height = with(density) { canvasHeight.roundToPx() }.coerceAtLeast(1)
        val settings = state.readerSettings
        val layout = remember(state.pages, state.chapter, state.readerImages, state.readerGeometry, settings,
            state.pageIndex, width, height) {
            DesktopReaderLayout(state.pages, state.chapter?.id ?: 0L, state.readerImages, settings,
                state.pageIndex, width, height, state.readerGeometry)
        }
        val slot = layout.slot ?: return@BoxWithConstraints
        val slotIndex = layout.slotIndex
        val vertical = settings.vertical
        val rightToLeft = settings.rightToLeft && !vertical
        val direction = settings.readingDirection
        // The turning axis: page width for horizontal reading, height for Android's vertical mode.
        val extent = if (vertical) height else width
        val physicalSign = if (rightToLeft) -1f else 1f
        val transition = resolveScenePageTransition(settings.animation)
        val animated = settings.animation != ReaderAnimation.NONE
        val loaded = slot.pageIds.all { it.value in state.readerImages }
        val scope = rememberCoroutineScope()
        // The chapter break page (chapter break setting) follows the last page group as its own full-screen page.
        val breakOpen = settings.chapterBreak && state.readerBreakChapterId != null &&
            state.readerBreakChapterId == state.chapter?.id

        // Turn offset in slots relative to the current slot: positive while moving forward.
        val travel = remember(state.chapter?.id) { Animatable(0f) }
        var settledSlot by remember(state.chapter?.id) { mutableIntStateOf(slotIndex) }
        var dragging by remember { mutableStateOf(false) }
        var committedByDrag by remember { mutableStateOf(false) }
        var swipeLastMillis by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
        var swipeTurned by remember { mutableStateOf(false) }
        var swipeTravel by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        LaunchedEffect(slotIndex) {
            val delta = slotIndex - settledSlot
            if (committedByDrag || delta == 0 || abs(delta) > 1 || !animated) {
                committedByDrag = false
                travel.snapTo(0f)
                settledSlot = slotIndex
            } else {
                // A turn from keys, buttons or taps: start where the previous slot rested and slide into place.
                travel.snapTo(-delta.toFloat())
                travel.animateTo(0f, tween(TURN_MILLIS))
                settledSlot = slotIndex
            }
        }

        // Resizing preserves scale and re-clamps offsets. New page groups/fit modes start at the reading edge.
        var motion by remember(state.chapter?.id, slot.progressAnchorPageId, slot.pageIds, settings, loaded) {
            mutableStateOf(PagedCameraTransform.initial(slot, rightToLeft))
        }
        var manipulated by remember(state.chapter?.id, slot.progressAnchorPageId, slot.pageIds, settings, loaded) {
            mutableStateOf(false)
        }
        var panAnimationJob by remember(state.chapter?.id, slot.progressAnchorPageId, slot.pageIds, settings, loaded) {
            mutableStateOf<Job?>(null)
        }
        var panTargetOffset by remember(state.chapter?.id, slot.progressAnchorPageId, slot.pageIds, settings, loaded) {
            mutableStateOf<Offset?>(null)
        }
        fun current() = if (manipulated) motion.constrained(slot) else PagedCameraTransform.initial(slot, rightToLeft)
        val camera = current()
        fun reset() {
            panAnimationJob?.cancel()
            panTargetOffset = null
            manipulated = false
            motion = PagedCameraTransform.initial(slot, rightToLeft)
        }
        fun transform(factor: Float = 1f, pan: Offset = Offset.Zero, anchor: Offset? = null) {
            panAnimationJob?.cancel()
            panTargetOffset = null
            motion = current().transform(slot, factor, pan.x, pan.y, anchor?.x ?: width / 2f, anchor?.y ?: height / 2f)
            manipulated = true
        }
        /** The pan range of the current camera along both axes. */
        fun panRanges(): Pair<ClosedFloatingPointRange<Float>, ClosedFloatingPointRange<Float>> {
            val base = current()
            val far = 1e7f
            val lowX = base.transform(slot, 1f, -far, 0f, width / 2f, height / 2f).offsetX
            val highX = base.transform(slot, 1f, far, 0f, width / 2f, height / 2f).offsetX
            val lowY = base.transform(slot, 1f, 0f, -far, width / 2f, height / 2f).offsetY
            val highY = base.transform(slot, 1f, 0f, far, width / 2f, height / 2f).offsetY
            return (minOf(lowX, highX)..maxOf(lowX, highX)) to (minOf(lowY, highY)..maxOf(lowY, highY))
        }
        /** The pan range of the current camera along the turning axis: how far a drag moves the page before it turns. */
        fun panRange(): ClosedFloatingPointRange<Float> = panRanges().let { (rx, ry) -> if (vertical) ry else rx }
        fun axisOffset(camera: PagedCameraTransform) = if (vertical) camera.offsetY else camera.offsetX

        /** Animates a turn to the neighbour [step] slots away (±1), then commits it; a boundary hands over to the controller. */
        // A lambda, not a local fun: a `::turn` reference compares equal across recompositions, so the tap
        // handler below could keep one holding an earlier layout or break state.
        val turn: (Boolean) -> Unit = turn@{ forward ->
            if (!enabled) return@turn
            if (breakOpen) { controller.turnPage(forward); return@turn }
            if (settings.panBeforePageTurn && !travel.isRunning) {
                val base = current()
                val startOffset = panTargetOffset ?: Offset(base.offsetX, base.offsetY)
                val (rx, ry) = panRanges()
                val step = org.skepsun.kototoro.reader.core.PagedPanStepResolver.resolveNextPanStep(
                    delta = if (forward) 1 else -1,
                    readingDirection = direction,
                    currentOffsetX = startOffset.x,
                    currentOffsetY = startOffset.y,
                    panRangeX = rx,
                    panRangeY = ry,
                    viewportWidth = width.toFloat(),
                    viewportHeight = height.toFloat(),
                )
                if (step != null) {
                    val target = Offset(step.offsetX, step.offsetY)
                    panAnimationJob?.cancel()
                    if (animated) {
                        panTargetOffset = target
                        val animStartX = base.offsetX
                        val animStartY = base.offsetY
                        var appliedX = animStartX
                        var appliedY = animStartY
                        panAnimationJob = scope.launch {
                            try {
                                animate(
                                    initialValue = 0f,
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                ) { fraction, _ ->
                                    val desiredX = animStartX + (target.x - animStartX) * fraction
                                    val desiredY = animStartY + (target.y - animStartY) * fraction
                                    val dx = desiredX - appliedX
                                    val dy = desiredY - appliedY
                                    appliedX = desiredX
                                    appliedY = desiredY
                                    motion = current().transform(slot, 1f, dx, dy, width / 2f, height / 2f)
                                    manipulated = true
                                }
                                val finalBase = current()
                                motion = finalBase.transform(
                                    slot,
                                    1f,
                                    target.x - finalBase.offsetX,
                                    target.y - finalBase.offsetY,
                                    width / 2f,
                                    height / 2f,
                                )
                                manipulated = true
                            } finally {
                                if (panTargetOffset == target) panTargetOffset = null
                            }
                        }
                    } else {
                        panTargetOffset = null
                        motion = base.transform(slot, 1f, target.x - base.offsetX, target.y - base.offsetY, width / 2f, height / 2f)
                        manipulated = true
                    }
                    return@turn
                }
            }
            panAnimationJob?.cancel()
            panTargetOffset = null
            val target = layout.turnIndex(forward)
            if (target == null || !animated) { controller.turnPage(forward); return@turn }
            scope.launch {
                travel.animateTo(if (forward) 1f else -1f, tween(TURN_MILLIS))
                committedByDrag = true
                controller.page(target)
            }
        }
        val currentOnRegisterTurnHandler = rememberUpdatedState(onRegisterTurnHandler)
        val currentTurn = rememberUpdatedState(turn)
        DisposableEffect(Unit) {
            val unregister = currentOnRegisterTurnHandler.value { forward -> currentTurn.value(forward) }
            onDispose {
                panAnimationJob?.cancel()
                panTargetOffset = null
                unregister()
            }
        }

        val tapHandlers = rememberTapGridHandlers(focus, autoScroll) { area, long ->
            if (enabled) performTapAction(TapGridConfig.action(settings.tapGrid, area, long), turn, controller,
                onToggleControls, onShowMenu)
        }

        // Android's auto scroll in paged mode: a page larger than the view scrolls a dp at a time; once it cannot move
        // (or fits), the page turns after the shared page-switch delay. Interactions pause it.
        LaunchedEffect(autoScroll.active, settings.autoScrollSpeed, slotIndex, enabled) {
            if (!autoScroll.active || !enabled) return@LaunchedEffect
            val step = with(density) { 1.dp.toPx() }
            val scrollDelay = org.skepsun.kototoro.reader.core.ReaderAutoScroll.scrollDelayMs(settings.autoScrollSpeed)
            val switchDelay = org.skepsun.kototoro.reader.core.ReaderAutoScroll.pageSwitchDelayMs(settings.autoScrollSpeed)
            var waited = 0L
            while (true) {
                kotlinx.coroutines.delay(scrollDelay)
                if (autoScroll.isPaused || dragging || travel.isRunning) continue
                val before = current()
                transform(pan = if (vertical) Offset(0f, -step) else Offset(0f, -step))
                val after = current()
                if (abs(after.offsetY - before.offsetY) >= .5f) continue
                waited += scrollDelay
                if (waited >= switchDelay) { waited = 0L; turn(true) }
            }
        }

        val curlState = rememberComposeReaderPageCurlState()
        Box {
            Box(Modifier.fillMaxWidth().height(canvasHeight).background(LocalDesktopReaderPageStyle.current.background)
                .clipToBounds().testTag("reader-viewport")
                .onPreviewKeyEvent { event ->
                    if (!event.isCtrlPressed || event.isAltPressed || event.isMetaPressed ||
                        event.type != KeyEventType.KeyDown) false else {
                        val command: (() -> Unit)? = when (event.key) {
                            Key.Equals, Key.Plus -> { { transform(1.25f) } }
                            Key.Minus -> { { transform(1f / 1.25f) } }
                            Key.Zero -> { { reset() } }
                            else -> null
                        }
                        if (enabled) command?.invoke()
                        command != null
                    }
                }.focusRequester(focus).focusable()
                .trackComposeReaderPageCurl(curlState, transition == ScenePageTransition.CURL)
                // Android's reader actions per tap-grid area; a long press or a right click runs the long-tap action.
                .readerTapGestures(tapHandlers.interaction, tapHandlers.tap, tapHandlers.longTap,
                    with(density) { 48.dp.toPx() }, tapHandlers.longTap,
                    smartZoom = enabled && state.readerSettings.smartZoom,
                    smartZoomModel = controller.session.smartZoomModel)
                .pointerInput(slot, enabled) {
                    detectTapGestures(onDoubleTap = { position ->
                        if (enabled) { if (current().scale > 1f) reset() else transform(2f, anchor = position) }
                    })
                }
                .pointerInput(slot, slotIndex, enabled, layout, breakOpen) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!enabled || breakOpen) return@awaitEachGesture
                        scope.launch { travel.stop() }
                        val dragState = PagedDragState(direction)
                        val velocity = VelocityTracker()
                        velocity.addPosition(down.uptimeMillis, down.position)
                        var turned = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size > 1) {
                                // Pinch: zoom around the centroid, never a turn.
                                transform(event.calculateZoom(), event.calculatePan(), event.calculateCentroid())
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            val change = pressed.first()
                            val delta = change.positionChange()
                            if (delta == Offset.Zero) continue
                            velocity.addPosition(change.uptimeMillis, change.position)
                            val axisDelta = if (vertical) delta.y else delta.x
                            val movement = dragState.dragBy(axisDelta, axisOffset(current()), panRange())
                            val axisPan = movement.contentOffset - axisOffset(current())
                            val pan = if (vertical) Offset(delta.x, axisPan) else Offset(axisPan, delta.y)
                            if (pan != Offset.Zero) transform(pan = pan)
                            if (movement.pageDelta != 0f) {
                                dragging = true; turned = true
                                scope.launch { travel.snapTo((travel.value + movement.pageDelta / extent).coerceIn(-1f, 1f)) }
                            }
                            change.consume()
                        }
                        dragging = false
                        if (!turned) return@awaitEachGesture
                        val released = velocity.calculateVelocity()
                        val forwardVelocity = if (vertical) -released.y else released.x * if (rightToLeft) 1f else -1f
                        val target = dragState.resolveTargetSlot(slotIndex, extent.toFloat(), forwardVelocity,
                            layout.scene.slotCount)
                        scope.launch {
                            if (target == slotIndex) {
                                val pull = travel.value
                                travel.animateTo(0f, tween(TURN_MILLIS / 2))
                                // Dragging past the chapter's first/last page continues into the adjacent chapter.
                                if (abs(pull) >= .2f && layout.turnIndex(pull > 0) == null) controller.turnPage(pull > 0)
                            } else {
                                travel.animateTo(if (target > slotIndex) 1f else -1f, tween(TURN_MILLIS / 2))
                                committedByDrag = true
                                layout.scene.allSlots[target].progressAnchorPageId
                                    ?.let(layout.scene::indexOf)?.let(controller::page)
                            }
                        }
                    }
                }
                .pointerInput(slot, enabled, layout) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (!enabled || event.type != PointerEventType.Scroll) continue
                            val change = event.changes.firstOrNull { !it.isConsumed } ?: continue
                            focus.requestFocus()
                            autoScroll.interacted()
                            if (event.keyboardModifiers.isCtrlPressed) {
                                transform(exp(-change.scrollDelta.y.coerceIn(-20f, 20f) * .12f), anchor = change.position)
                            } else {
                                // Scroll a page that overflows; at its edge (or when it fits) the wheel turns pages.
                                val before = current()
                                transform(pan = change.scrollDelta * -with(density) { 48.dp.toPx() })
                                val after = current()
                                // Sub-pixel differences between the resting and the clamped camera are no scroll.
                                val stationary = abs(after.offsetX - before.offsetX) < 1f && abs(after.offsetY - before.offsetY) < 1f
                                val sideways = !vertical && abs(change.scrollDelta.x) > abs(change.scrollDelta.y)
                                if (sideways) {
                                    // A touchpad's sideways swipe follows the fingers: the page moves with them, so a
                                    // leftward swipe (positive delta) reveals the page on the right, which is the next
                                    // one when reading left to right and the previous one when reading right to left.
                                    // One swipe turns once; its inertia tail keeps the gesture alive instead of turning again.
                                    if (change.uptimeMillis - swipeLastMillis > SWIPE_GAP_MILLIS) { swipeTurned = false; swipeTravel = 0f }
                                    swipeLastMillis = change.uptimeMillis
                                    if (stationary && !swipeTurned && !travel.isRunning) {
                                        swipeTravel += change.scrollDelta.x
                                        if (abs(swipeTravel) >= SWIPE_TURN_THRESHOLD) {
                                            swipeTurned = true
                                            turn((swipeTravel > 0f) != rightToLeft)
                                        }
                                    }
                                } else if (stationary && change.scrollDelta.y != 0f && !travel.isRunning) {
                                    turn(change.scrollDelta.y > 0)
                                }
                            }
                            change.consume()
                        }
                    }
                }) {
                // LaunchedEffect(slotIndex) snaps the turn back only after this frame is drawn: until then a key, tap
                // or button turn would show the new page in place for one frame and then jump back to slide in from
                // the old one, a flash on every page. Draw that starting offset here already.
                val pendingTurn = slotIndex - settledSlot
                // The reverse gap: an animated turn (keys, taps, wheel, drag release) commits after travel reached
                // ±1 of the old slot, and the effect resets it only after this frame. Read against the new slot,
                // that travel would put the slot after the next one in view, still undecoded, for a frame. Draw the
                // committed slot as settled instead.
                val committing = committedByDrag && pendingTurn != 0
                val shownSettled = if (committing) slotIndex else settledSlot
                val shownTravel = when {
                    committing -> travel.value - pendingTurn
                    animated && abs(pendingTurn) == 1 && !travel.isRunning && travel.value == 0f -> -pendingTurn.toFloat()
                    else -> travel.value
                }
                val snapshot = PagedMotionSnapshot(currentSlot = slotIndex, settledSlot = shownSettled,
                    targetSlot = slotIndex, offsetFraction = shownTravel,
                    isScrollInProgress = dragging || travel.isRunning)
                val travelFraction = slotIndex - shownSettled + shownTravel
                val inFlight = abs(travelFraction) > ScenePageTransitionRenderer.COVER_PROGRESS_EPSILON || snapshot.isScrollInProgress
                val neighbours = (-1..1).mapNotNull { step -> layout.scene.allSlots.getOrNull(slotIndex + step) }
                for (strip in neighbours) {
                    val input = PagedTransitionResolver.resolve(snapshot, strip.slotIndex, direction,
                        isCurlUnfolding = shownTravel < 0f)
                    val transform = ScenePageTransitionRenderer.transformFor(transition, input, vertical, rightToLeft)
                    // Base strip position: forward slots lie in the reading direction (below, in vertical mode).
                    val base = (strip.slotIndex - slotIndex - shownTravel) * extent * physicalSign
                    if (abs(base) >= extent * 1.5f && transition == ScenePageTransition.SLIDE) continue
                    val shift = when (transition) {
                        ScenePageTransition.SLIDE -> 0f
                        ScenePageTransition.CURL -> transform.translationFactor * extent * physicalSign
                        ScenePageTransition.COVER -> ScenePageTransitionRenderer.resolveSceneCoverPinShift(
                            strip.slotIndex, shownSettled, travelFraction, base, inFlight)
                    }
                    val legacy = ComposeReaderPageTransform(alpha = transform.alpha, zIndex = transform.zIndex,
                        foldProgress = transform.foldProgress, isCurlUnfolding = transform.isCurlUnfolding,
                        revealedPageShade = transform.revealedPageShade)
                    key(strip.slotIndex) {
                        Box(Modifier.fillMaxSize().zIndex(transform.zIndex)
                            .graphicsLayer {
                                if (vertical) translationY = base + shift else translationX = base + shift
                                alpha = transform.alpha
                            }
                            // Each slot clips its own pages (as Android clips slot rects): a page overflowing a
                            // neighbouring slot (wide pages, native size) must never draw over the current one.
                            .clipToBounds()
                            .background(LocalDesktopReaderPageStyle.current.background)
                            .composeReaderPageCurl(legacy, isVertical = vertical, isReadingReversed = rightToLeft, curlState)) {
                            DesktopReaderSlot(state, strip, if (strip.slotIndex == slotIndex) camera else
                                PagedCameraTransform.initial(strip, rightToLeft), width, height)
                            if (strip.slotIndex == slotIndex) DesktopTileLookahead {
                                strip.visibleContentNodes(camera.scale, camera.offsetX, camera.offsetY).flatMap { node ->
                                    state.readerImages[node.pageId.value]?.let { pageTileLookahead(it, node, camera.scale) }
                                        .orEmpty()
                                }
                            }
                            if (transform.revealedPageShade > 0f) ComposeReaderSimulationPageShadow(legacy)
                        }
                    }
                }
                if (breakOpen) {
                    val next = state.adjacentChapter(true)
                    Box(Modifier.fillMaxSize().zIndex(20f).background(LocalDesktopReaderPageStyle.current.background)
                        .testTag("reader-chapter-break"), contentAlignment = Alignment.Center) {
                        org.skepsun.kototoro.core.ui.chapters.ChapterBreakCard(state.chapter?.title,
                            next?.let { it.title?.takeIf(String::isNotBlank) ?: it.number.toString().removeSuffix(".0") })
                    }
                }
                // Android's page-number overlay.
                if (settings.pageNumbers && !breakOpen) {
                    val shown = layout.indices
                    val label = if (shown.size > 1) "${shown.first() + 1}–${shown.last() + 1} / ${state.pages.size}"
                        else "${state.pageIndex + 1} / ${state.pages.size}"
                    Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomCenter)
                        .zIndex(10f).padding(bottom = 8.dp)
                        .background(Color.Black.copy(alpha = .55f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp).testTag("reader-page-number"))
                }
            }
            // Android's zoom buttons; the current zoom between them resets the view.
            // These controls sit on the reader background rather than a themed surface.
            if (controlsVisible) CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides LocalDesktopReaderPageStyle.current.text,
            ) {
                ReaderZoomControls(
                    onZoomIn = { transform(1.25f); focus.requestFocus() },
                    onZoomOut = { transform(1f / 1.25f); focus.requestFocus() },
                    zoomInDescription = AndroidStrings["zoom_in"],
                    zoomOutDescription = AndroidStrings["zoom_out"],
                    zoomInEnabled = enabled && camera.scale < PagedCameraTransform.MAX_SCALE,
                    zoomOutEnabled = enabled && camera.scale > 1f,
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    androidx.compose.material3.Text("${(camera.scale * 100).roundToInt()}%",
                        style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                            .clickable(enabled = enabled) { reset(); focus.requestFocus() }
                            .padding(horizontal = 8.dp, vertical = 6.dp).testTag("reader-zoom"))
                }
            }
        }
    }
}

/** One slot's pages at their scene placements under [camera]; tiles only where the camera shows them. */
@Composable
private fun DesktopReaderSlot(state: DesktopAppState, slot: PagedSlot, camera: PagedCameraTransform, width: Int, height: Int) {
    Layout(modifier = Modifier.fillMaxSize().graphicsLayer {
        scaleX = camera.scale; scaleY = camera.scale
        translationX = camera.offsetX; translationY = camera.offsetY
    }.testTag("reader-canvas:${slot.slotIndex}"), content = {
        slot.placements.forEach { placement ->
            key(placement.pageId) {
                val index = state.pages.indexOfFirst { it.id == placement.pageId.value }
                val image = state.readerImages[placement.pageId.value]
                val pageModifier = Modifier.testTag("reader-page:${placement.pageId.value}")
                if (image?.tiled == true) DesktopTiledImage(image,
                    slot.visibleContentNodes(camera.scale, camera.offsetX, camera.offsetY)
                        .firstOrNull { it.pageId == placement.pageId }, camera.scale, pageModifier)
                else ReaderImage(image, index, pageModifier)
            }
        }
    }) { measurables, _ ->
        val placeables = measurables.mapIndexed { index, measurable ->
            val bounds = slot.placements[index].boundsInSlot
            measurable.measure(Constraints.fixed(bounds.width.roundToInt().coerceAtLeast(1),
                bounds.height.roundToInt().coerceAtLeast(1)))
        }
        // Child sizes may exceed the viewport; measuring them without coercion preserves Fit/native pixels.
        layout(width, height) {
            placeables.forEachIndexed { index, placeable ->
                val bounds = slot.placements[index].boundsInSlot
                placeable.place(bounds.left.roundToInt(), bounds.top.roundToInt())
            }
        }
    }
}

/** A touchpad swipe is one gesture until its events stop for this long; inertia tails stay inside it. */
private const val SWIPE_GAP_MILLIS = 160L
private const val SWIPE_TURN_THRESHOLD = 3f

/** Android's page-turn duration. */
private const val TURN_MILLIS = 280

internal fun fitTitle(mode: ZoomMode): String = when (mode) {
    ZoomMode.FIT_CENTER -> desktopText("reader.zoom.fitCenter")
    ZoomMode.FIT_WIDTH -> desktopText("reader.zoom.fitWidth")
    ZoomMode.FIT_HEIGHT -> desktopText("reader.zoom.fitHeight")
    ZoomMode.KEEP_START -> desktopText("reader.zoom.original")
}
