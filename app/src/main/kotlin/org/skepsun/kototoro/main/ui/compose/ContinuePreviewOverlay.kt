package org.skepsun.kototoro.main.ui.compose

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toRect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.ResizingBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.HeroCoverSnapshotStore
import org.skepsun.kototoro.core.ui.compose.HeroTransitionPhase
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.OriginChromeVisibilityHost
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewBounds
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewInsets
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewMetrics
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewMotion
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewRect
import org.skepsun.kototoro.core.ui.continuebar.SharedContinuePreviewPanel
import org.skepsun.kototoro.core.ui.continuebar.SharedContinueReadingBarContent
import org.skepsun.kototoro.core.ui.continuebar.buildContinueReadingSubtitle
import org.skepsun.kototoro.core.ui.continuebar.continuePreviewGround
import org.skepsun.kototoro.core.ui.continuebar.continuePreviewPlacement
import org.skepsun.kototoro.core.ui.continuebar.resolveContinuePreviewDepartingAlpha
import org.skepsun.kototoro.core.ui.continuebar.shouldDismissContinuePreview
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.preview.TabletPreviewData
import org.skepsun.kototoro.core.ui.preview.TabletPreviewLabels
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.details.ui.compose.RevealGroup
import org.skepsun.kototoro.details.ui.compose.chapterPanelEffectInputScale
import org.skepsun.kototoro.history.data.ResumeHistoryMetadata
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.search.ui.compose.previewAuthors
import org.skepsun.kototoro.search.ui.compose.previewDescription
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

internal enum class ContinuePreviewOrigin { FLOATING_BAR, ROUND_BUTTON }

/** The control as it is right now; the panel starts and ends looking exactly like it. */
internal data class ContinuePreviewAnchor(
    val origin: ContinuePreviewOrigin,
    val rect: ContinuePreviewRect,
    val collapseProgress: Float,
)

/**
 * Links the Continue Reading control to its preview panel.
 *
 * The control reports where it is with [continuePreviewAnchor]. [request] is only read by the overlay and while
 * drawing the control, so opening and closing never recomposes the shell.
 */
@Stable
internal class ContinuePreviewState {
    var request: ContinuePreviewRequest? by mutableStateOf(null)
        private set

    /** The cover between the panel and the details page; it outlives the panel for the way back. */
    var handoff: ContinuePreviewHandoff? by mutableStateOf(null)

    // Deliberately not snapshot state: it is looked up when a motion starts, not followed.
    private var coordinates: LayoutCoordinates? = null
    private var origin = ContinuePreviewOrigin.ROUND_BUTTON
    private var collapseProgress: () -> Float = { 1f }

    internal val anchorFocus = FocusRequester()

    /** Gives the keyboard its place back. Without one the button cannot take the focus and nothing happens. */
    fun returnFocus() {
        runCatching { anchorFocus.requestFocus() }
    }

    fun open(
        content: Content,
        action: MainResumeAction,
        coverModel: Any?,
        metadata: ResumeHistoryMetadata? = null,
    ) {
        if (request != null) return
        val anchor = currentAnchor() ?: return
        handoff = null
        request = ContinuePreviewRequest(content, action, coverModel, metadata, anchor)
    }

    fun dismissImmediately() {
        request = null
    }

    fun placeAnchor(origin: ContinuePreviewOrigin, coordinates: LayoutCoordinates, collapseProgress: () -> Float) {
        this.origin = origin
        this.coordinates = coordinates
        this.collapseProgress = collapseProgress
    }

    fun currentAnchor(): ContinuePreviewAnchor? {
        val coordinates = coordinates?.takeIf { it.isAttached } ?: return null
        val position = coordinates.positionInRoot()
        val rect = ContinuePreviewRect(
            left = position.x,
            top = position.y,
            width = coordinates.size.width.toFloat(),
            height = coordinates.size.height.toFloat(),
        )
        if (rect.width <= 0f || rect.height <= 0f) return null
        return ContinuePreviewAnchor(origin, rect, collapseProgress().coerceIn(0f, 1f))
    }
}

@Stable
internal class ContinuePreviewRequest(
    val content: Content,
    val action: MainResumeAction,
    val coverModel: Any?,
    val metadata: ResumeHistoryMetadata?,
    val anchor: ContinuePreviewAnchor,
)

/** Reports the control's place and leaves its drawing to the overlay for as long as the panel exists. */
internal fun Modifier.continuePreviewAnchor(
    state: ContinuePreviewState,
    origin: ContinuePreviewOrigin,
    collapseProgress: () -> Float = { 1f },
): Modifier = this
    .focusRequester(state.anchorFocus)
    .onGloballyPositioned { state.placeAnchor(origin, it, collapseProgress) }
    .drawWithContent {
        if (state.request == null) drawContent()
    }

/**
 * The preview panel itself. Mount it above the page and the navigation chrome, outside the shell's nested scroll
 * connections, so scrolling the panel cannot move the bars underneath.
 */
@Composable
internal fun ContinuePreviewOverlay(
    state: ContinuePreviewState,
    contentId: Long?,
    isAvailable: Boolean,
    reducedMotion: Boolean,
    reducedVisualEffects: Boolean,
    detailsMotion: GlassDetailsMotion?,
    onContinue: () -> Job?,
    onOpenDetails: (content: Content, sharedElementKey: String?) -> Unit,
) {
    LaunchedEffect(contentId) {
        // Another title is on the button now, so the cover cannot fly back into it.
        if (state.handoff?.contentId != contentId) state.handoff = null
    }
    val request = state.request ?: return
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val bounds by rememberUpdatedState(rememberContinuePreviewBounds())
    val motion = remember(request, isRtl) {
        ContinuePreviewMotion(isRtl) { bounds }
    }
    val scope = rememberCoroutineScope()
    val controller = remember(motion, scope, density) {
        ContinuePreviewController(
            motion = motion,
            scope = scope,
            density = density,
            initialAnchor = request.anchor,
            currentAnchor = state::currentAnchor,
            onClosed = {
                state.returnFocus()
                state.dismissImmediately()
            },
        )
    }
    controller.reducedMotion = reducedMotion
    // Another title, page or space took over; there is no button left to shrink back into.
    val isStale = (!isAvailable || contentId != request.content.id) && !controller.isLeaving
    LaunchedEffect(isStale) {
        if (isStale) state.dismissImmediately()
    }
    if (isStale) return
    LaunchedEffect(controller) { controller.open() }
    LaunchedEffect(controller) {
        snapshotFlow { bounds }.collect {
            // Rotating or folding can swap the wide bar for the round button; wait for the new one to be placed.
            withFrameNanos { }
            controller.followAnchor()
        }
    }
    if (!controller.isLeaving) ContinuePreviewBackHandler(controller)
    val currentOnOpenDetails by rememberUpdatedState(onOpenDetails)
    val windowSize = LocalWindowInfo.current.containerSize

    // The leaving card is one still picture: live glass would blur the page anew for every frame it fades over.
    val stillLayer = rememberGraphicsLayer()
    val posterLayer = rememberGraphicsLayer()
    val leavingCard = remember(controller) { LeavingCard() }

    // The leaving card has no cover of its own but a gap, for the one below it that flies to the page.
    fun coverGap(): Rect? {
        val handoff = state.handoff?.takeIf { motion.isCoverTaken } ?: return null
        if (detailsMotion == null) return null
        // The clock comes first: a flight can start without telling, and every tick of the clock asks again.
        val hasClock = detailsMotion.revealMillis?.value != null
        val flight = detailsMotion.overlay.takeIf { hasClock && it.key == handoff.key }?.flight
        return flight?.bounds ?: handoff.poster
    }

    fun openDetails() {
        val poster = motion.posterBounds?.let { Rect(it.left, it.top, it.left + it.width, it.top + it.height) }
        val button = (state.currentAnchor() ?: request.anchor).coverPlace(density, isRtl)
        val key = continuePreviewCoverKey(request.content.id)
        // Without a loaded picture there is nothing to hand over; the page then brings its cover in by itself.
        val handoff = if (poster != null && HeroCoverSnapshotStore.get(key) != null) {
            ContinuePreviewHandoff(
                contentId = request.content.id,
                poster = poster,
                button = button.first,
                buttonCornerRadius = button.second,
                windowSize = windowSize,
            )
        } else {
            null
        }
        state.handoff = handoff
        motion.isCoverTaken = handoff != null && detailsMotion != null
        controller.leave(
            freeze = {
                leavingCard.freeze(stillLayer)
                handoff?.isShown = motion.isCoverTaken
            },
            openPage = { currentOnOpenDetails(request.content, handoff?.key) },
            pageMillis = detailsMotion?.let { page ->
                { page.revealMillis?.value.takeIf { page.phase != HeroTransitionPhase.ReturningFromDetails } }
            },
        )
    }

    val currentOnContinue by rememberUpdatedState(onContinue)
    var isResuming by remember(request) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun resume() {
        isResuming = true
        scope.launch {
            try {
                // Stay up until the reader covers the screen, so the button does not flash back in between.
                if (awaitReaderCover(currentOnContinue(), lifecycle.currentStateFlow)) state.dismissImmediately()
            } finally {
                isResuming = false
            }
        }
    }

    val page = LocalLiquidGlassBackdrop.current
    val glassSource = remember(page, motion) {
        page?.let {
            object : Backdrop by it, ResizingBackdrop {
                override val prefersAutoCompositing: Boolean get() = true
                override val effectInputScale: Float get() = chapterPanelEffectInputScale(BackdropQuality.inputScale)
                override val largestSize: Size get() = motion.openedSize
            }
        }
    }
    val closeLabel = stringResource(R.string.close)
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = if (MaterialTheme.colorScheme.isDarkTheme()) 0.46f else 0.28f)
    // Once dissolved it is not placed at all, so that the page below gets every touch.
    OriginChromeVisibilityHost(isVisible = { controller.departure < 1f }) {
        // Fading glass would clip its shadow to the fading layer, but this one covers the whole window.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = resolveContinuePreviewDepartingAlpha(controller.departure) }
                .drawWithContent {
                    if (!controller.isLeaving) {
                        drawContent()
                        return@drawWithContent
                    }
                    val picture = leavingCard.picture
                    val area = leavingCard.place(motion.rect.stillArea(size, margin = StillMargin.toPx()))
                    if (picture == null) {
                        // A layer draws past its size unless it clips, and the scrim around the card is drawn below.
                        stillLayer.clip = true
                        stillLayer.record(area.size) {
                            translate(-area.left.toFloat(), -area.top.toFloat()) { this@drawWithContent.drawContent() }
                        }
                    }
                    val gap = coverGap()
                    val shape = Path()
                    if (gap != null) {
                        shape.addRoundRect(RoundRect(gap, CornerRadius(ContinuePreviewMetrics.PosterCornerRadius.toPx())))
                    }
                    clipPath(shape, ClipOp.Difference) {
                        val at = area.toRect()
                        clipRect(at.left, at.top, at.right, at.bottom, ClipOp.Difference) {
                            drawRect(scrim, alpha = motion.progress.coerceIn(0f, 1f))
                        }
                        translate(at.left, at.top) {
                            if (picture != null) drawImage(picture) else drawLayer(stillLayer)
                        }
                    }
                    // The cover below shows only once the still is taken, or the glass in it would pick that cover up.
                    if (gap != null && state.handoff?.isShown == false) {
                        clipPath(shape) { translate(gap.left, gap.top) { drawLayer(posterLayer) } }
                    }
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(scrim, alpha = motion.progress.coerceIn(0f, 1f)) }
                    .pointerInput(controller) { detectTapGestures { controller.close() } }
                    // As on Material's own scrims: a labelled node over the whole window also takes the page
                    // behind it out of reach of a screen reader. Read after the card itself.
                    .semantics {
                        contentDescription = closeLabel
                        traversalIndex = 1f
                        onClick {
                            controller.close()
                            true
                        }
                    },
            )
            GlassSurface(
                modifier = Modifier
                    .continuePreviewFocus(controller)
                    .continuePreviewPlacement(motion)
                    .semantics {
                        paneTitle = request.content.title
                        isTraversalGroup = true
                        dismiss(closeLabel) {
                            controller.close()
                            true
                        }
                    }
                    .continuePreviewPointerKind(controller)
                    .nestedScroll(controller)
                    // Taps between the panel's controls must not reach the scrim or the page.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .continuePreviewGround(motion, MaterialTheme.colorScheme.surface.copy(alpha = 1f)),
                shape = motion.shape,
                style = continueReadingGlassStyle(),
                componentRole = GlassComponentRole.BottomBar,
                pressFeedbackEnabled = false,
                backdropOverride = glassSource,
                minBlurRadius = { motion.glassBlurRadius },
            ) {
                ContinuePreviewPanelContent(
                    request = request,
                    origin = controller.origin,
                    motion = motion,
                    posterLayer = posterLayer,
                    reducedVisualEffects = reducedVisualEffects,
                    closeLabel = closeLabel,
                    onContinue = {
                        if (!isResuming && controller.takesActions) resume()
                    },
                    onOpenDetails = {
                        if (!isResuming && controller.takesActions) openDetails()
                    },
                    onClose = controller::close,
                )
            }
        }
    }
}

/**
 * Waits until the reader that [job] opens covers this screen. False when nothing opened: resuming failed, the error
 * shows on top, and Continue can be tapped again.
 */
internal suspend fun awaitReaderCover(job: Job?, states: Flow<Lifecycle.State>): Boolean {
    // Finding the chapter may take any time, for example offline on a slow storage.
    job?.join()
    if (job?.isCancelled == true) return false
    withTimeoutOrNull(ReaderStartTimeoutMillis) { states.first { it != Lifecycle.State.RESUMED } } ?: return false
    return states.first { it != Lifecycle.State.STARTED } != Lifecycle.State.RESUMED
}

/** Tells [controller] what scrolls. Seen in the initial pass, so before the card's content dispatches its scroll. */
private fun Modifier.continuePreviewPointerKind(controller: ContinuePreviewController): Modifier =
    pointerInput(controller) {
        awaitPointerEventScope {
            while (true) {
                when (awaitPointerEvent(PointerEventPass.Initial).type) {
                    PointerEventType.Scroll -> controller.noteScrollInput()
                    PointerEventType.Press -> controller.notePressedInput()
                    else -> Unit
                }
            }
        }
    }

/** Takes the keyboard into the panel and keeps it there, so that Tab does not walk through the page behind it. */
@Composable
private fun Modifier.continuePreviewFocus(controller: ContinuePreviewController): Modifier {
    val focus = remember(controller) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(controller) {
        withFrameNanos { }
        // The panel itself can be focused while touching the screen; its buttons only with a keyboard in use.
        val hasFocus = runCatching { focus.requestFocus() }.getOrDefault(false)
        if (hasFocus && inputMode.inputMode == InputMode.Keyboard) focusManager.moveFocus(FocusDirection.Next)
    }
    return onPreviewKeyEvent { event ->
        // With the focus on one of the buttons, these would first only move it up to the panel.
        val isBack = event.key == Key.Escape || event.key == Key.Back
        if (isBack && event.type == KeyEventType.KeyUp) controller.close()
        isBack
    }
        .focusRequester(focus)
        .focusProperties { onExit = { if (!controller.isClosing) cancelFocusChange() } }
        .focusTarget()
}

@Composable
private fun ContinuePreviewPanelContent(
    request: ContinuePreviewRequest,
    origin: ContinuePreviewOrigin,
    motion: ContinuePreviewMotion,
    posterLayer: GraphicsLayer,
    reducedVisualEffects: Boolean,
    closeLabel: String,
    onContinue: () -> Unit,
    onOpenDetails: () -> Unit,
    onClose: () -> Unit,
) {
    val content = request.content
    val isVideo = request.action == MainResumeAction.PLAY
    val metadata = rememberResumeMetadata(content, request.metadata)
    val labels = rememberContinueReadingLabels(content, metadata, isVideo)
    val chapterCount = metadata?.chaptersCount?.takeIf { it > 0 }?.toString()
    val coverColor = rememberContinueReadingCoverColor(content, reducedVisualEffects)
    val data = TabletPreviewData(
        id = content.id,
        title = labels.title,
        authors = content.previewAuthors(),
        sourceTitle = "",
        description = remember(content.description) { content.previewDescription() },
        tags = emptyList(),
        ratingText = if (content.hasRating) {
            String.format(Locale.getDefault(), "%.1f", content.rating * 10f)
        } else {
            null
        },
        chapterCountText = null,
        statusLabel = content.state?.let { stringResource(it.titleResId) },
        chapterSections = emptyList(),
        chapterCountValue = chapterCount,
    )
    SharedContinuePreviewPanel(
        motion = motion,
        data = data,
        labels = TabletPreviewLabels(
            close = closeLabel,
            read = stringResource(request.action.contentDescriptionRes),
            details = stringResource(R.string.details),
            addToFavorites = "",
            unavailable = "",
            retry = "",
            about = stringResource(R.string.description),
            showMore = stringResource(R.string.show_more),
            showLess = stringResource(R.string.show_less),
            chaptersCaption = stringResource(R.string.chapters),
            statusCaption = stringResource(R.string.status),
            ratingCaption = stringResource(R.string.rating),
        ),
        chapterLabel = labels.chapterLabel,
        progressLabel = labels.progressLabel,
        progressFraction = metadata?.progressPercent ?: 0f,
        isBook = !isVideo,
        coverColor = coverColor,
        isDarkTheme = MaterialTheme.colorScheme.isDarkTheme(),
        enabled = true,
        actionIcon = painterResource(request.action.iconRes),
        closeIcon = rememberVectorPainter(Icons.Default.Close),
        onContinue = onContinue,
        onOpenDetails = onOpenDetails,
        onClose = onClose,
        cover = { modifier ->
            ContinuePreviewCover(
                request = request,
                modifier = modifier.drawWithContent {
                    posterLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(posterLayer)
                },
                // A button without a cover has none to show at the start, so this one comes in with the text.
                placeholderAlpha = { motion.bodyAlpha },
            )
        },
        bar = { ContinuePreviewOriginContent(request, origin, motion, labels, coverColor) },
    )
}

/** The button's own title and icon, without its cover: that one is the panel's poster from the first frame. */
@Composable
private fun ContinuePreviewOriginContent(
    request: ContinuePreviewRequest,
    origin: ContinuePreviewOrigin,
    motion: ContinuePreviewMotion,
    labels: ContinueReadingLabels,
    coverColor: Color?,
) {
    val hasCover = request.coverModel != null
    val icon = painterResource(request.action.iconRes)
    if (origin == ContinuePreviewOrigin.FLOATING_BAR) {
        val actionLabel = stringResource(request.action.barLabelRes)
        SharedContinueReadingBarContent(
            title = labels.title,
            subtitle = remember(actionLabel, labels) {
                buildContinueReadingSubtitle(actionLabel, labels.chapterLabel, labels.progressLabel)
            },
            hasCover = hasCover,
            collapseProgressProvider = { motion.anchorCollapseProgress },
            expandedBarWidthPxProvider = { motion.anchor.width.toInt() },
            actionIconPainter = icon,
            expandedIconTint = MaterialTheme.colorScheme.onSurface,
            collapsedIconTint = if (hasCover) Color.White else MaterialTheme.colorScheme.onSurface,
            coverWashColor = coverColor,
            isDarkTheme = MaterialTheme.colorScheme.isDarkTheme(),
            coverContent = {},
        )
        return
    }
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val fill = when {
        hasCover -> Color.Black.copy(alpha = ContinueReadingCoverScrimAlpha)
        isIosStyle -> Color.Transparent
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    Box(Modifier.fillMaxSize().background(fill), contentAlignment = Alignment.Center) {
        Icon(
            painter = icon,
            contentDescription = null,
            tint = when {
                hasCover -> Color.White
                isIosStyle -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onPrimaryContainer
            },
        )
    }
}

@Composable
private fun ContinuePreviewCover(
    request: ContinuePreviewRequest,
    modifier: Modifier,
    placeholderAlpha: () -> Float,
) {
    if (request.coverModel == null) {
        Box(
            modifier
                .graphicsLayer { alpha = placeholderAlpha() }
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(request.action.iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val context = LocalContext.current
    val coverModel = request.coverModel
    val key = continuePreviewCoverKey(request.content.id)
    val posterModel = remember(coverModel, context) {
        // Same picture as the button's thumbnail, decoded large enough for the poster.
        (coverModel as? ImageRequest)?.newBuilder(context)?.size(PosterDecodeWidth, PosterDecodeHeight)?.build()
    }
    // The details page opens with the picture stored here until its own has loaded.
    val thumbnail = rememberAsyncImagePainter(
        model = coverModel,
        onState = { state ->
            if (state is AsyncImagePainter.State.Success && posterModel == null) {
                HeroCoverSnapshotStore.put(key, state.result.image)
            }
        },
    )
    val poster = posterModel?.let { model ->
        rememberAsyncImagePainter(
            model = model,
            onState = { state ->
                if (state is AsyncImagePainter.State.Success) HeroCoverSnapshotStore.put(key, state.result.image)
            },
        )
    }
    Box(modifier) {
        listOfNotNull(thumbnail, poster).forEach { painter ->
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun rememberContinuePreviewBounds(): ContinuePreviewBounds {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val container = LocalWindowInfo.current.containerSize
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return with(density) {
        val margin = ContinuePreviewMetrics.PanelMargin.toPx()
        ContinuePreviewBounds(
            containerWidth = container.width.toFloat(),
            containerHeight = container.height.toFloat(),
            insets = ContinuePreviewInsets(
                left = safe.getLeft(this, layoutDirection) + margin,
                top = safe.getTop(this) + margin,
                right = safe.getRight(this, layoutDirection) + margin,
                bottom = safe.getBottom(this) + margin,
            ),
            maxPanelWidth = ContinuePreviewMetrics.PanelMaxWidth.toPx(),
            cornerRadius = ContinuePreviewMetrics.PanelCornerRadius.toPx(),
            density = density.density,
        )
    }
}

@Composable
private fun ContinuePreviewBackHandler(controller: ContinuePreviewController) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        PredictiveBackHandler { events ->
            try {
                events.collect { controller.previewBack(it.progress) }
                controller.close()
            } catch (e: CancellationException) {
                controller.settle()
                throw e
            }
        }
    } else {
        BackHandler { controller.close() }
    }
}

/** Runs the panel's springs and turns pulls, Back and taps into them. */
@Stable
internal class ContinuePreviewController(
    private val motion: ContinuePreviewMotion,
    private val scope: CoroutineScope,
    density: Density,
    initialAnchor: ContinuePreviewAnchor,
    private val currentAnchor: () -> ContinuePreviewAnchor?,
    private val onClosed: () -> Unit,
) : NestedScrollConnection {
    var reducedMotion = false

    /** The panel no longer follows input: it is shrinking into the button or giving way to another page. */
    var isClosing = false
        private set

    /** Its buttons are there from the first frame, right under the finger that opened it, but not yet to be seen. */
    val takesActions: Boolean
        get() = !isClosing && motion.bodyAlpha >= 0.5f
    var origin by mutableStateOf(initialAnchor.origin)
        private set
    var isLeaving by mutableStateOf(false)
        private set

    /** How far the panel has given way to the page it opens. */
    val departure: Float
        get() = pageMillis()?.let { (it / DepartureMillis).coerceIn(0f, 1f) } ?: ownDeparture

    private var pageMillis: () -> Float? = { null }
    private var ownDeparture by mutableFloatStateOf(0f)

    private val dismissDistance = with(density) { 120.dp.toPx() }
    private val dismissVelocity = with(density) { 700.dp.toPx() }
    private var job: Job? = null
    private var velocity = 0f

    /** A mouse wheel scrolls without a press, and no fling follows that could settle a pull. */
    private var isWheelScroll = false

    init {
        moveAnchor(initialAnchor)
    }

    private fun moveAnchor(anchor: ContinuePreviewAnchor) {
        origin = anchor.origin
        motion.anchor = anchor.rect
        motion.anchorCollapseProgress = anchor.collapseProgress
    }

    /** Keeps an open panel on its button's side after the window changed. */
    fun followAnchor() {
        if (!isClosing) currentAnchor()?.let(::moveAnchor)
    }

    suspend fun open() {
        // Compose the panel at the button's size first, so that work is not part of the visible motion.
        withFrameNanos { }
        if (!isClosing && job == null) animateProgress(1f, OpenSpring)
    }

    fun close() {
        if (isClosing) return
        isClosing = true
        // The window may have been folded or rotated since the panel opened.
        currentAnchor()?.let(::moveAnchor)
        animateProgress(0f, CloseSpring, onClosed)
    }

    /**
     * Gives way to the page that [openPage] brings in. [pageMillis] is that page's own opening clock, which the
     * panel dissolves along with. A page without one gets a fade of its own. [freeze] runs once the panel has been
     * drawn the way it leaves.
     */
    fun leave(openPage: () -> Unit, pageMillis: (() -> Float?)? = null, freeze: suspend () -> Unit = { }) {
        if (isClosing) return
        isClosing = true
        if (reducedMotion) {
            openPage()
            onClosed()
            return
        }
        job?.cancel()
        isLeaving = true
        scope.launch {
            // The page takes its cover from the one below the panel, which needs a frame to get there.
            withFrameNanos { }
            withFrameNanos { }
            freeze()
            openPage()
            val hasClock = pageMillis != null && withTimeoutOrNull(PageTimeoutMillis) {
                snapshotFlow(pageMillis).first { it != null }
            } != null
            if (hasClock) {
                this@ContinuePreviewController.pageMillis = pageMillis
                ownDeparture = 1f
                // By now the panel is out of sight. Taking it apart costs a frame, so that waits for the page to settle.
                snapshotFlow(pageMillis).first { it == null || it >= PageSettledMillis }
            } else {
                val fade = tween<Float>(DepartureMillis.toInt(), easing = LinearEasing)
                AnimationState(initialValue = 0f).animateTo(1f, fade) { ownDeparture = value }
            }
            onClosed()
        }
    }

    /** Follows an unfinished Back swipe with a slight shrink; [settle] or [close] takes over from there. */
    fun previewBack(swipe: Float) {
        if (isClosing || reducedMotion) return
        job?.cancel()
        velocity = 0f
        motion.progress = 1f - BackPreviewAmount * swipe.coerceIn(0f, 1f)
    }

    fun settle() {
        if (!isClosing) animateProgress(1f, OpenSpring)
    }

    fun noteScrollInput() {
        isWheelScroll = true
    }

    fun notePressedInput() {
        isWheelScroll = false
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f || motion.dragOffset <= 0f) return Offset.Zero
        val used = available.y.coerceAtLeast(-motion.dragOffset)
        motion.dragOffset += used
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f || isClosing || isWheelScroll) {
            return Offset.Zero
        }
        if (motion.dragOffset == 0f && motion.progress < 0.9f) return Offset(0f, available.y)
        motion.dragOffset += available.y
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (motion.dragOffset <= 0f || isClosing) return Velocity.Zero
        if (shouldDismissContinuePreview(motion.dragOffset, available.y, dismissDistance, dismissVelocity)) {
            close()
        } else {
            settleDrag()
        }
        return available
    }

    private fun settleDrag() {
        if (reducedMotion) {
            motion.dragOffset = 0f
            return
        }
        scope.launch {
            var last = motion.dragOffset
            AnimationState(initialValue = last).animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 420f)) {
                // The finger took the panel again, or it is on its way out.
                if (isClosing || motion.dragOffset != last) {
                    cancelAnimation()
                } else {
                    motion.dragOffset = value.coerceAtLeast(0f)
                    last = motion.dragOffset
                }
            }
        }
    }

    private fun animateProgress(target: Float, spec: SpringSpec<Float>, onEnd: () -> Unit = {}) {
        job?.cancel()
        if (reducedMotion) {
            motion.progress = target
            velocity = 0f
            onEnd()
            return
        }
        job = scope.launch {
            AnimationState(initialValue = motion.progress, initialVelocity = velocity).animateTo(target, spec) {
                motion.progress = value
                this@ContinuePreviewController.velocity = velocity
            }
            motion.progress = target
            velocity = 0f
            onEnd()
        }
    }

    private companion object {
        val OpenSpring = spring(dampingRatio = 0.86f, stiffness = 170f, visibilityThreshold = 0.0005f)
        val CloseSpring = spring(dampingRatio = 1f, stiffness = 230f, visibilityThreshold = 0.001f)
        const val BackPreviewAmount = 0.08f

        // The page's background comes in over the same time.
        val DepartureMillis = RevealGroup.Artwork.end.toFloat()
        const val PageSettledMillis = GlassDetailsMotion.OpenMillis.toFloat()
        const val PageTimeoutMillis = 400L
    }
}

/**
 * The part of a window of [window] size that the still of the leaving card has to show: the card and its shadow. Only
 * the scrim is around it, and a picture of the whole window takes several times as long to make.
 */
internal fun ContinuePreviewRect.stillArea(window: Size, margin: Float): IntRect {
    val left = floor(left - margin).toInt().coerceAtLeast(0)
    val top = floor(top - margin).toInt().coerceAtLeast(0)
    return IntRect(
        left = left,
        top = top,
        right = ceil(this.left + width + margin).toInt().coerceAtMost(window.width.toInt()).coerceAtLeast(left + 1),
        bottom = ceil(this.top + height + margin).toInt().coerceAtMost(window.height.toInt()).coerceAtLeast(top + 1),
    )
}

/**
 * The still picture of the leaving card and the place it was taken at. The card itself can still change its size below
 * the picture, for example while its description unfolds.
 */
internal class LeavingCard {
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    private var area = IntRect.Zero

    /** Where to draw the card that is at [current] now. */
    fun place(current: IntRect): IntRect {
        if (picture == null) area = current
        return area
    }

    suspend fun freeze(layer: GraphicsLayer) = freeze { layer.runCatchingCancellable { toImageBitmap() }.getOrNull() }

    suspend fun freeze(takePicture: suspend () -> ImageBitmap?) {
        val takenAt = area
        val taken = takePicture() ?: return
        // The card is drawn on while the picture is being made.
        area = takenAt
        picture = taken
    }
}

/** Enough for the card's shadow. */
private val StillMargin = 48.dp

/** From the moment the reader was asked for. */
private const val ReaderStartTimeoutMillis = 2_000L

private const val PosterDecodeWidth = 640
private const val PosterDecodeHeight = 886
