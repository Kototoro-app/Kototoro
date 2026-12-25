package org.skepsun.kototoro.core.ui.continuebar

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.preview.TabletPreviewAboutBlock
import org.skepsun.kototoro.core.ui.preview.TabletPreviewData
import org.skepsun.kototoro.core.ui.preview.TabletPreviewLabels
import org.skepsun.kototoro.core.ui.preview.TabletPreviewStatStrip
import org.skepsun.kototoro.core.ui.preview.TabletPreviewTonalPill
import kotlin.math.roundToInt

object ContinuePreviewMetrics {
    /** The floating navigation bar's own side margin, so the panel covers that bar completely. */
    val PanelMargin: Dp = 8.dp
    val PanelMaxWidth: Dp = 440.dp
    val PanelCornerRadius: Dp = 32.dp
    val PosterCornerRadius: Dp = 9.dp

    /** The same as on the details page, so that the cover flies there without changing its shape. */
    const val PosterAspectRatio: Float = 13f / 18f
    internal val GlassBlur: Dp = 28.dp
    internal val ContentPadding: Dp = 20.dp
    internal val PosterTop: Dp = 26.dp
    internal val PosterTextGap: Dp = 16.dp

    /** Keeps the text beside the cover clear of the close button above it. */
    internal val TextTop: Dp = 14.dp
    internal val CloseButtonSize: Dp = 30.dp
    internal val ActionMinHeight: Dp = 42.dp
}

@Immutable
data class ContinuePreviewBounds(
    val containerWidth: Float,
    val containerHeight: Float,
    val insets: ContinuePreviewInsets,
    val maxPanelWidth: Float,
    val cornerRadius: Float,
    val density: Float,
)

/**
 * Everything that moves while the Continue Reading button turns into its preview panel.
 *
 * [progress] and [dragOffset] are meant to be read in layout and draw only: a frame of the motion re-lays out one
 * node and updates a few layers, without recomposing the panel.
 */
@Stable
class ContinuePreviewMotion(
    internal val isRtl: Boolean,
    private val bounds: () -> ContinuePreviewBounds,
) {
    /** `0f` = the button, `1f` = the opened panel; a spring may overshoot a little above. */
    var progress by mutableFloatStateOf(0f)

    /** How far the finger has pulled the opened panel down. */
    var dragOffset by mutableFloatStateOf(0f)

    /** The button the panel grows from and shrinks back into. */
    var anchor by mutableStateOf(ContinuePreviewRect(0f, 0f, 1f, 1f))

    /** The button's own shape at that moment, see [resolveContinueBarContentTransform]. */
    var anchorCollapseProgress by mutableFloatStateOf(0f)

    /** Whether the page the card opens has taken the cover over, so that the card no longer draws it. */
    var isCoverTaken by mutableStateOf(false)

    /** Where the cover is on screen right now, in root coordinates. Null when the card has scrolled it partly away. */
    val posterBounds: ContinuePreviewRect?
        get() = posterCoordinates?.takeIf { it.isAttached }?.let { poster ->
            val root = poster.findRootCoordinates()
            fun bounds(clipped: Boolean) = root.localBoundingBoxOf(poster, clipBounds = clipped)
                .let { ContinuePreviewRect(it.left, it.top, it.width, it.height) }
            bounds(clipped = false).takeIf { isContinuePreviewCoverWhole(it, visible = bounds(clipped = true)) }
        }

    // Looked up when the card departs, not followed.
    internal var posterCoordinates: LayoutCoordinates? = null

    /** Opacity of everything in the card but its cover. */
    val bodyAlpha: Float
        get() = resolveContinuePreviewBodyAlpha(progress)

    internal var contentHeight by mutableFloatStateOf(0f)

    internal val panelWidth: Float
        get() = with(bounds()) { resolveContinuePreviewWidth(containerWidth, insets, maxPanelWidth) }

    internal val maxPanelHeight: Float
        get() = with(bounds()) { resolveContinuePreviewMaxHeight(containerHeight, insets) }

    private val target: ContinuePreviewRect
        get() = with(bounds()) {
            resolveContinuePreviewTarget(
                containerWidth = containerWidth,
                containerHeight = containerHeight,
                insets = insets,
                maxPanelWidth = maxPanelWidth,
                contentHeight = contentHeight,
                anchorCenterX = anchor.centerX,
            )
        }

    /** The opened panel's size, which the panel never goes beyond by more than a spring's overshoot. */
    val openedSize: Size
        get() = target.let { Size(it.width, it.height) }

    val rect: ContinuePreviewRect
        get() = resolveContinuePreviewRect(anchor, target, progress, dragOffset)

    /** The button keeps the user's crisp glass; the panel needs enough blur to carry text over any page. */
    val glassBlurRadius: Dp
        get() = ContinuePreviewMetrics.GlassBlur * resolveContinuePreviewPlateAlpha(progress)

    /**
     * One shape for the whole motion: it follows the height it is drawn at. The glass asks for it once more at the
     * reduced resolution of its effects, with a size and a density that are both smaller by the same factor.
     */
    val shape: Shape = RoundedCornerShape(
        object : CornerSize {
            override fun toPx(shapeSize: Size, density: Density): Float {
                val scale = density.density / bounds().density
                return scale * resolveContinuePreviewCornerRadius(
                    height = shapeSize.height / scale,
                    anchorHeight = anchor.height,
                    targetHeight = target.height,
                    targetRadius = bounds().cornerRadius,
                )
            }
        },
    )
}

/** Sizes and places the glass that hosts [SharedContinuePreviewPanel]. */
fun Modifier.continuePreviewPlacement(motion: ContinuePreviewMotion): Modifier = layout { measurable, constraints ->
    val rect = motion.rect
    val placeable = measurable.measure(
        Constraints.fixed(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1)),
    )
    layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
    }
}

/**
 * Solid ground under the glass. The recorded page is partly transparent, so without this the sharp page would show
 * through the blurred copy of it. Place it after [continuePreviewPlacement] and before the glass itself.
 */
fun Modifier.continuePreviewGround(motion: ContinuePreviewMotion, color: Color): Modifier = drawBehind {
    val strength = resolveContinuePreviewPlateAlpha(motion.progress)
    if (strength > 0f) {
        drawOutline(motion.shape.createOutline(size, layoutDirection, this), color, alpha = strength)
    }
}

/**
 * Interior of the glass while it grows from the Continue Reading button into an Apple Books-like book card.
 *
 * The cover is one node for the whole motion: it starts exactly on the button's thumbnail and flies to the poster's
 * place. [bar] is the button's own title and icon, which fade out at the start; the rest of the card fades in later.
 */
@Composable
fun SharedContinuePreviewPanel(
    motion: ContinuePreviewMotion,
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    chapterLabel: String?,
    progressLabel: String?,
    progressFraction: Float,
    isBook: Boolean,
    coverColor: Color?,
    isDarkTheme: Boolean,
    enabled: Boolean,
    actionIcon: Painter,
    closeIcon: Painter,
    onContinue: () -> Unit,
    onOpenDetails: () -> Unit,
    onClose: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
    bar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val posterWidth = with(LocalDensity.current) {
        resolveContinuePreviewPosterWidth(motion.panelWidth.toDp().value, motion.maxPanelHeight.toDp().value).dp
    }
    val surface = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    val plateTop = if (coverColor == null) surface else lerp(surface, coverColor, if (isDarkTheme) 0.42f else 0.30f)
    val plateBottom = if (coverColor == null) surface else lerp(surface, coverColor, if (isDarkTheme) 0.16f else 0.10f)
    Layout(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val strength = resolveContinuePreviewPlateAlpha(motion.progress)
                if (strength > 0f) {
                    drawRect(
                        Brush.verticalGradient(
                            0f to plateTop.copy(alpha = 0.52f * strength),
                            0.5f to plateBottom.copy(alpha = 0.62f * strength),
                            1f to plateBottom.copy(alpha = 0.72f * strength),
                        ),
                    )
                }
            },
        content = {
            ContinuePreviewBody(
                motion = motion,
                data = data,
                labels = labels,
                chapterLabel = chapterLabel,
                progressLabel = progressLabel,
                progressFraction = progressFraction,
                posterWidth = posterWidth,
                isBook = isBook,
                enabled = enabled,
                actionIcon = actionIcon,
                closeIcon = closeIcon,
                onContinue = onContinue,
                onOpenDetails = onOpenDetails,
                onClose = onClose,
                cover = cover,
            )
            Box(
                Modifier.graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = resolveContinuePreviewBarAlpha(motion.progress)
                }.clearAndSetSemantics { },
            ) { bar() }
        },
    ) { measurables, constraints ->
        val panelWidth = motion.panelWidth.roundToInt()
        // The card is always laid out at its final width, so text never re-wraps while the glass grows.
        val body = measurables[0].measure(
            Constraints(
                minWidth = panelWidth,
                maxWidth = panelWidth,
                minHeight = 0,
                maxHeight = motion.maxPanelHeight.roundToInt(),
            ),
        )
        motion.contentHeight = body.height.toFloat()
        val barContent = measurables[1].measure(
            Constraints.fixed(motion.anchor.width.roundToInt(), motion.anchor.height.roundToInt()),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            body.place((constraints.maxWidth - body.width) / 2, 0)
            if (resolveContinuePreviewBarAlpha(motion.progress) > 0f) {
                barContent.place((constraints.maxWidth - barContent.width) / 2, 0)
            }
        }
    }
}

@Composable
private fun ContinuePreviewBody(
    motion: ContinuePreviewMotion,
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    chapterLabel: String?,
    progressLabel: String?,
    progressFraction: Float,
    posterWidth: Dp,
    isBook: Boolean,
    enabled: Boolean,
    actionIcon: Painter,
    closeIcon: Painter,
    onContinue: () -> Unit,
    onOpenDetails: () -> Unit,
    onClose: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
) {
    val scrollState = rememberScrollState()
    val reveal = Modifier.continuePreviewReveal(motion)
    Box(Modifier.testTag("continue-preview")) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = ContinuePreviewMetrics.ContentPadding)
                .padding(top = ContinuePreviewMetrics.PosterTop, bottom = 16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(ContinuePreviewMetrics.PosterTextGap)) {
                ContinuePreviewPoster(
                    motion = motion,
                    width = posterWidth,
                    restingTopPx = { ContinuePreviewMetrics.PosterTop.toPx() - scrollState.value },
                    restingCenterOffsetPx = {
                        val fromStart = (ContinuePreviewMetrics.ContentPadding + posterWidth / 2).toPx()
                        (fromStart - motion.panelWidth / 2f) * if (motion.isRtl) -1f else 1f
                    },
                    isBook = isBook,
                    enabled = enabled,
                    onClick = onOpenDetails,
                    cover = cover,
                )
                // The title hangs from the top of the cover and the progress bar stands on its bottom edge.
                Column(
                    modifier = reveal
                        .weight(1f)
                        .heightIn(min = posterWidth / ContinuePreviewMetrics.PosterAspectRatio)
                        .padding(top = ContinuePreviewMetrics.TextTop),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    ContinuePreviewHeading(data)
                    ContinuePreviewProgress(
                        motion = motion,
                        chapterLabel = chapterLabel,
                        progressLabel = progressLabel,
                        fraction = progressFraction,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            ContinuePreviewActions(
                labels = labels,
                actionIcon = actionIcon,
                enabled = enabled,
                onContinue = onContinue,
                onOpenDetails = onOpenDetails,
                modifier = reveal.padding(top = 14.dp),
            )
            Column(
                modifier = reveal.fillMaxWidth().padding(top = 12.dp).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TabletPreviewStatStrip(data, labels, enabled, onOpenDetails, tonalContainer = false)
                TabletPreviewAboutBlock(
                    id = data.id,
                    description = data.description,
                    aboutLabel = labels.about,
                    showMoreLabel = labels.showMore,
                    showLessLabel = labels.showLess,
                    tonalPlate = false,
                )
            }
        }
        Box(
            reveal
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .size(width = 32.dp, height = 4.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f), CircleShape),
        )
        TabletPreviewTonalPill(
            onClick = onClose,
            enabled = enabled,
            modifier = reveal
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .size(ContinuePreviewMetrics.CloseButtonSize)
                .testTag("continue-preview-close"),
        ) {
            Icon(closeIcon, contentDescription = labels.close, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ContinuePreviewHeading(data: TabletPreviewData) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = data.title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                lineHeight = 23.sp,
                letterSpacing = 0.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        val byline = data.authors.ifBlank { data.sourceTitle }
        if (byline.isNotBlank()) {
            Text(
                text = byline,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ContinuePreviewActions(
    labels: TabletPreviewLabels,
    actionIcon: Painter,
    enabled: Boolean,
    onContinue: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onContinue,
            enabled = enabled,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.onSurface,
            contentColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
            modifier = Modifier
                .weight(1.5f)
                .heightIn(min = ContinuePreviewMetrics.ActionMinHeight)
                .testTag("continue-preview-read"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(actionIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                ContinuePreviewActionLabel(labels.read)
            }
        }
        TabletPreviewTonalPill(
            onClick = onOpenDetails,
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = ContinuePreviewMetrics.ActionMinHeight)
                .testTag("continue-preview-details"),
        ) {
            ContinuePreviewActionLabel(labels.details, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun ContinuePreviewActionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** Fades and lifts a part of the card in once the glass is large enough to hold it. */
private fun Modifier.continuePreviewReveal(motion: ContinuePreviewMotion): Modifier = graphicsLayer {
    val visible = motion.bodyAlpha
    // Nothing in here overlaps in a way that needs an offscreen buffer for every frame of the fade.
    compositingStrategy = CompositingStrategy.ModulateAlpha
    alpha = visible
    translationY = (1f - resolveContinuePreviewBodyAlpha(motion.progress)) * 22.dp.toPx()
}

@Composable
private fun ContinuePreviewPoster(
    motion: ContinuePreviewMotion,
    width: Dp,
    restingTopPx: Density.() -> Float,
    restingCenterOffsetPx: Density.() -> Float,
    isBook: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
) {
    Box(
        Modifier
            .size(width, width / ContinuePreviewMetrics.PosterAspectRatio)
            .graphicsLayer {
                val fraction = resolveContinuePreviewCoverFraction(motion.progress)
                val source = resolveContinuePreviewCoverSource(
                    anchorWidth = motion.anchor.width,
                    anchorHeight = motion.anchor.height,
                    collapseProgress = motion.anchorCollapseProgress,
                    thumbnailWidth = FloatingContinueBarMetrics.CoverWidth.toPx(),
                    thumbnailHeight = FloatingContinueBarMetrics.CoverHeight.toPx(),
                    thumbnailStartPadding = FloatingContinueBarMetrics.CoverStartPadding.toPx(),
                    posterAspectRatio = ContinuePreviewMetrics.PosterAspectRatio,
                    isRtl = motion.isRtl,
                )
                val restingTop = restingTopPx()
                val sourceScale = source.width / size.width
                val scale = lerpFloat(sourceScale, 1f, fraction)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
                // Measured from the middle of the glass, so a cover that starts centred stays centred while it widens.
                val sourceCenterOffset = source.centerX - motion.anchor.width / 2f
                translationX = (sourceCenterOffset - restingCenterOffsetPx()) * (1f - fraction) +
                    size.width * (1f - scale) / 2f
                translationY = (source.top - restingTop) * (1f - fraction)
                shadowElevation = 18.dp.toPx() * fraction
                this.shape = RoundedCornerShape(
                    lerpFloat(
                        FloatingContinueBarMetrics.CoverCornerRadius.toPx() / sourceScale,
                        ContinuePreviewMetrics.PosterCornerRadius.toPx(),
                        fraction,
                    ),
                )
                clip = true
                alpha = if (motion.isCoverTaken) 0f else 1f
            }
            .onGloballyPositioned { motion.posterCoordinates = it }
            // A larger target for the finger only: the Details button next to it says what it does.
            .semantics { hideFromAccessibility() }
            .focusProperties { canFocus = false }
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("continue-preview-cover"),
    ) {
        cover(Modifier.fillMaxSize())
        ContinuePreviewCoverFinish(isBook, Modifier.graphicsLayer { alpha = motion.bodyAlpha })
    }
}

/** What makes the flat artwork look like a printed book: its spine and a thin edge. */
@Composable
private fun ContinuePreviewCoverFinish(isBook: Boolean, modifier: Modifier) {
    val edgeColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val shape = remember { RoundedCornerShape(ContinuePreviewMetrics.PosterCornerRadius) }
    Box(modifier.fillMaxSize().drawBehind { if (isBook) drawBookSpine() }.border(1.dp, edgeColor, shape))
}

/** The soft fold along a printed book's spine. */
private fun DrawScope.drawBookSpine() {
    val spine = size.width * 0.075f
    val isRtl = layoutDirection == LayoutDirection.Rtl
    drawRect(
        brush = Brush.horizontalGradient(
            0f to Color.White.copy(alpha = 0.10f),
            0.30f to Color.White.copy(alpha = 0.26f),
            0.55f to Color.Black.copy(alpha = 0.20f),
            1f to Color.Transparent,
            startX = if (isRtl) size.width else 0f,
            endX = if (isRtl) size.width - spine else spine,
        ),
        topLeft = Offset(if (isRtl) size.width - spine else 0f, 0f),
        size = Size(spine, size.height),
    )
}

@Composable
private fun ContinuePreviewProgress(
    motion: ContinuePreviewMotion,
    chapterLabel: String?,
    progressLabel: String?,
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    val color = MaterialTheme.colorScheme.onSurface
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Always laid out, so a position that is still loading cannot move anything around it.
        Text(
            text = chapterLabel.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f) }
                    .drawBehind {
                        drawRect(color.copy(alpha = 0.16f))
                        val filled = size.width * fraction.coerceIn(0f, 1f) *
                            resolveContinuePreviewBodyAlpha(motion.progress)
                        drawRoundRect(
                            color = color.copy(alpha = 0.88f),
                            topLeft = Offset(
                                if (layoutDirection == LayoutDirection.Rtl) size.width - filled else 0f,
                                0f,
                            ),
                            size = Size(filled, size.height),
                            cornerRadius = CornerRadius(size.height / 2f),
                        )
                    },
            )
            Text(
                text = progressLabel.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction
