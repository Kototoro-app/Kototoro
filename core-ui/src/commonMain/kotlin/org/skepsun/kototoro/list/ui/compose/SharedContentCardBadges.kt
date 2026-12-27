package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.offset
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/*
 * The Android cover badge pill, reading-progress bar/ring and rim brush. Hosts decide which badges
 * a card shows and supply icons; the colours, sizes and draw rules live here for both platforms.
 */

@Immutable
data class ContentCardBadgeMetrics(
    val containerHorizontalPadding: Dp = 7.dp,
    val containerVerticalPadding: Dp = 4.dp,
    val itemSpacing: Dp = 4.dp,
    val iconSize: Dp = 14.dp,
    val textSize: TextUnit = 11.sp,
    val outerPadding: Dp = 7.dp,
    val badgeEdgePadding: Dp = 0.dp,
    val progressSize: Dp = 26.dp,
    val progressAnchorInset: Dp = 8.dp,
    val progressSpacing: Dp = 4.dp,
    val innerCornerRadius: Dp = 10.dp,
)

fun contentCardBadgeMetricsFor(coverWidth: Dp, coverHeight: Dp? = null): ContentCardBadgeMetrics {
    // Landscape covers can be wide but short; either dimension can limit the badge size.
    val widthScale = coverWidth.value / 112f
    val heightScale = coverHeight?.value?.div(136f) ?: widthScale
    val scale = minOf(widthScale, heightScale).coerceIn(0.66f, 1.15f)
    val isSmallCard = coverWidth < 80.dp
    val progressSize = if (isSmallCard) 24.dp else 26.dp
    return ContentCardBadgeMetrics(
        containerHorizontalPadding = 7.dp * scale,
        containerVerticalPadding = 4.dp * scale,
        itemSpacing = 4.dp * scale,
        iconSize = 14.dp * scale,
        textSize = 11.sp * scale,
        outerPadding = 7.dp * scale,
        badgeEdgePadding = 0.dp,
        progressSize = if (coverHeight == null) progressSize else progressSize * scale,
        progressAnchorInset = 8.dp * scale,
        progressSpacing = 4.dp * scale,
        innerCornerRadius = 10.dp * scale,
    )
}

/** A pill holding only the unread counter or only the NSFW mark gets its own accent; anything else is neutral. */
enum class ContentCardBadgeTone { NEUTRAL, COUNTER, NSFW }

@Immutable
data class ContentCardBadgeColors(
    val container: Color,
    val content: Color,
    val border: Color?,
)

/**
 * Badge colours. Every plate is opaque: a translucent dark plate turned grey and smudgy over light
 * covers and swallowed the tinted icons on it. The neutral plate is the theme's highest surface
 * with a hairline outline, so it stays a clean chip on a light cover and on a dark one alike.
 */
@Composable
fun contentCardBadgeColors(tone: ContentCardBadgeTone, isIosStyle: Boolean): ContentCardBadgeColors {
    val scheme = MaterialTheme.colorScheme
    val neutral = ContentCardBadgeColors(
        container = scheme.surfaceContainerHighest,
        content = scheme.onSurface,
        border = scheme.outlineVariant.copy(alpha = 0.6f),
    )
    return when (tone) {
        // The neutral plate with only the mark in the warning colour: in a library of adult works
        // a filled red pill on every cover drowns out the unread counter, the one alert that matters.
        // A vivid system red rather than the theme's error colour: the NSFW glyph is thin lettering,
        // and the darker error red turned it grey and muddy on the light plate.
        ContentCardBadgeTone.NSFW -> neutral.copy(
            content = if (scheme.surface.luminance() < 0.5f) Color(0xFFFF453A) else Color(0xFFFF3B30),
        )
        // New chapters are good news, not an alarm: the counter takes the theme's primary colour in
        // both styles, the same accent as the progress ring and the reading status, and red is left
        // to the NSFW mark alone.
        ContentCardBadgeTone.COUNTER -> ContentCardBadgeColors(scheme.primary, scheme.onPrimary, null)
        ContentCardBadgeTone.NEUTRAL -> neutral
    }
}

@Composable
fun ContentCardBadgePill(
    tone: ContentCardBadgeTone,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.(ContentCardBadgeColors) -> Unit,
) {
    val colors = contentCardBadgeColors(tone, isIosStyle)
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier
            .heightIn(min = contentCardBadgeHeight(metrics))
            .background(colors.container, shape)
            .then(colors.border?.let { Modifier.border(0.5.dp, it, shape) } ?: Modifier)
            .padding(horizontal = metrics.containerHorizontalPadding, vertical = metrics.containerVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.itemSpacing),
    ) {
        content(colors)
    }
}

/** The badge label's style; [contentCardBadgeHeight] measures with it, so both agree on the line height. */
@Composable
private fun contentCardBadgeTextStyle(metrics: ContentCardBadgeMetrics): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontSize = metrics.textSize,
        lineHeight = metrics.textSize,
        fontWeight = FontWeight.Bold,
    )

@Composable
fun ContentCardBadgeText(text: String, color: Color, metrics: ContentCardBadgeMetrics) {
    Text(
        text = text,
        color = color,
        maxLines = 1,
        softWrap = false,
        style = contentCardBadgeTextStyle(metrics),
    )
}

/** The counter's label: the count, capped at "99+" so a long backlog does not stretch the capsule. */
fun contentCardCounterLabel(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

/**
 * The counter's digits: SemiBold (Bold strokes clog at this size), tabular figures so "1" and "8"
 * take one width, and the line trimmed to the glyphs so the digits sit in the optical centre.
 */
@Composable
private fun ContentCardCounterText(text: String, color: Color, metrics: ContentCardBadgeMetrics) {
    Text(
        text = text,
        color = color,
        maxLines = 1,
        softWrap = false,
        style = contentCardBadgeTextStyle(metrics).copy(
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
        ),
    )
}

/**
 * Side padding of a badge cell. A cell is square ([contentCardBadgeHeight] on each side); only
 * content wider than that (two-digit counts, a score, a long language code) widens it, by this much.
 */
private fun contentCardCellPadding(metrics: ContentCardBadgeMetrics): Dp = metrics.containerVerticalPadding

/**
 * One cell of a badge capsule: a square of the capsule's height with [content] in its centre. Every
 * item of a capsule sits in one, so its segments share a width instead of each being sized by its
 * own content plus a mix of paddings and gaps.
 */
@Composable
fun ContentCardBadgeCell(
    metrics: ContentCardBadgeMetrics,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val side = contentCardBadgeHeight(metrics)
    Box(
        modifier = modifier
            .height(side)
            .widthIn(min = side)
            .padding(horizontal = contentCardCellPadding(metrics)),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * Share of the badge text size the NSFW label uses. At full size the three-character "18+" was the
 * widest and boldest item on the cover and outweighed the unread counter it sits beside; the capsule
 * keeps its height ([contentCardBadgeHeight]), only the label shrinks.
 */
private const val ContentCardNsfwLabelScale = 0.82f

/** The NSFW label inside a capsule: smaller than the other badge text, in the warning colour. */
@Composable
fun ContentCardNsfwText(label: String, isIosStyle: Boolean, metrics: ContentCardBadgeMetrics) {
    val size = metrics.textSize * ContentCardNsfwLabelScale
    Text(
        text = label,
        color = contentCardNsfwLabelColor(isIosStyle),
        style = contentCardBadgeTextStyle(metrics).copy(fontSize = size, lineHeight = size),
    )
}

/**
 * All badges of one top corner as a single capsule, after komikku's badge group: one clip, one
 * plate, no gaps. [counter] is a solid accent segment at the leading end, everything in [neutral]
 * shares the neutral plate (an NSFW label inside it keeps its warning colour through
 * [contentCardNsfwLabelColor]). A capsule holding only the counter is the accent pill of old.
 * Pass null for a part that has nothing to show; with both null nothing is drawn. Items passed in
 * [leading] and [neutral] each go in a [ContentCardBadgeCell] (bare icons are already cell-sized).
 */
/**
 * Computes closed-loop polygon vertices for a scalloped / cookie badge shape inside `[0, width] x [0, height]`.
 */
internal fun scallopedBadgeVertices(
    width: Float,
    height: Float,
    lobes: Int = 8,
    scallopDepth: Float = 0.085f,
): List<Offset> {
    if (width <= 0f || height <= 0f) return emptyList()
    val cx = width / 2f
    val cy = height / 2f
    val clampedDepth = scallopDepth.coerceIn(0f, 0.35f)
    val rx = (width / 2f) * (1f - clampedDepth)
    val ry = (height / 2f) * (1f - clampedDepth)
    val effectiveLobes = lobes.coerceAtLeast(4)
    val steps = effectiveLobes * 12
    return List(steps) { i ->
        val theta = (2.0 * PI * i) / steps
        val modulation = 1.0 + clampedDepth * cos(effectiveLobes * theta)
        Offset(
            x = cx + (rx * modulation * cos(theta)).toFloat(),
            y = cy + (ry * modulation * sin(theta)).toFloat(),
        )
    }
}

/**
 * Expressive scalloped / cookie [Shape] in pure Compose Multiplatform, inspired by Material 3
 * Expressive `MaterialShapes.Cookie9Sided`. Works identically on Android and Desktop CMP.
 */
class PureScallopedBadgeShape(
    private val lobes: Int = 8,
    private val scallopDepth: Float = 0.09f,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val vertices = scallopedBadgeVertices(
            width = size.width,
            height = size.height,
            lobes = lobes,
            scallopDepth = scallopDepth,
        )
        if (vertices.isEmpty()) {
            return Outline.Rectangle(androidx.compose.ui.geometry.Rect.Zero)
        }
        val path = Path()
        vertices.forEachIndexed { index, point ->
            if (index == 0) {
                path.moveTo(point.x, point.y)
            } else {
                path.lineTo(point.x, point.y)
            }
        }
        path.close()
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean =
        other is PureScallopedBadgeShape && lobes == other.lobes && scallopDepth == other.scallopDepth

    override fun hashCode(): Int = 31 * lobes + scallopDepth.hashCode()
}

private val DefaultPureScallopedBadgeShape = PureScallopedBadgeShape(lobes = 8, scallopDepth = 0.085f)

@Composable
fun ContentCardBadgeGroup(
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics,
    modifier: Modifier = Modifier,
    counter: String? = null,
    counterModifier: Modifier = Modifier,
    leading: (@Composable RowScope.() -> Unit)? = null,
    neutral: (@Composable RowScope.(contentColor: Color) -> Unit)? = null,
) {
    if (counter == null && neutral == null) return
    val useExpressiveShapes = LocalUiEditionPolicy.current.useExpressiveMaterialShapes
    val neutralColors = contentCardBadgeColors(ContentCardBadgeTone.NEUTRAL, isIosStyle)
    val accentColors = contentCardBadgeColors(ContentCardBadgeTone.COUNTER, isIosStyle)
    val isStandaloneExpressiveCounter = useExpressiveShapes && counter != null && leading == null && neutral == null
    if (isStandaloneExpressiveCounter) {
        val side = contentCardBadgeHeight(metrics) + 4.dp
        Box(
            modifier = modifier
                .then(counterModifier)
                .height(side)
                .widthIn(min = side)
                .clip(DefaultPureScallopedBadgeShape)
                .background(accentColors.container, DefaultPureScallopedBadgeShape)
                .padding(horizontal = contentCardCellPadding(metrics) + 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            ContentCardCounterText(counter, accentColors.content, metrics)
        }
        return
    }
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier
            // Every capsule is one badge line tall, so a smaller item (the NSFW label) or an icon
            // never makes its capsule shorter than the counter or the bare icons beside it.
            .heightIn(min = contentCardBadgeHeight(metrics))
            .height(IntrinsicSize.Min)
            .clip(shape)
            .then(if (neutral != null) Modifier.background(neutralColors.container) else Modifier)
            .then(neutralColors.border?.takeIf { neutral != null }?.let { Modifier.border(0.5.dp, it, shape) }
                ?: Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Every segment is a cell (ContentCardBadgeCell): a square of the capsule's height, wider only
        // when its content needs it. No paddings or gaps between them, so the capsule reads as a row
        // of equal cells; a one-digit counter at the rounded leading end is a dot.
        if (leading != null) {
            // Bare icons fill their cell; the capsule's rounded end clips the first one.
            Row(modifier = Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                leading()
            }
        }
        if (counter != null) {
            val counterBackground = if (useExpressiveShapes) {
                counterModifier.background(accentColors.container, DefaultPureScallopedBadgeShape)
            } else {
                counterModifier.background(accentColors.container)
            }
            ContentCardBadgeCell(metrics, counterBackground) {
                ContentCardCounterText(counter, accentColors.content, metrics)
            }
        }
        if (neutral != null) {
            Row(modifier = Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                neutral(neutralColors.content)
            }
        }
    }
}

/**
 * Card badge keys whose place is the top-start group: where the work comes from. Every other key
 * describes the work's state and sits in the top-end group. The user only picks which badges show;
 * like komikku, the place follows from the kind, so a badge is always found in the same spot.
 */
val ContentCardStartGroupBadges: Set<String> = setOf("source", "language", "tracker")

/**
 * Badges drawn bare, without the capsule's plate: source and tracker icons are app icons with
 * their own background, so a plate behind them only adds a grey frame (komikku draws them bare).
 * They stand in front of their group's capsule at the capsule's height.
 */
val ContentCardBareBadges: Set<String> = setOf("source", "tracker")

/**
 * Height of a badge capsule, which a bare icon matches: one line of badge text plus its padding.
 * The line is measured rather than taken as the font size, because the laid-out line is taller
 * than the font size (font padding and the line-height rules), which left the source icon visibly
 * shorter than the capsule beside it.
 */
@Composable
fun contentCardBadgeHeight(metrics: ContentCardBadgeMetrics): Dp {
    val style = contentCardBadgeTextStyle(metrics)
    val density = LocalDensity.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val lineHeight = remember(style, density, fontFamilyResolver) {
        contentCardBadgeLineHeight(BadgeLineHeightKey(style, density, fontFamilyResolver))
    }
    return lineHeight + metrics.containerVerticalPadding * 2
}

/** Everything the laid-out height of a badge line depends on. */
private data class BadgeLineHeightKey(
    val style: TextStyle,
    val density: Density,
    val fontFamilyResolver: FontFamily.Resolver,
)

private const val BadgeLineHeightCacheSize = 16

/**
 * Line heights already measured. Every card of a grid asks for the same one several times, and laying
 * text out for each of them was a sizeable part of composing a card while scrolling. Replaced as a whole on every
 * write, so a racing composition can at worst measure once more.
 */
@Volatile
private var badgeLineHeights: Map<BadgeLineHeightKey, Dp> = emptyMap()

private fun contentCardBadgeLineHeight(key: BadgeLineHeightKey): Dp {
    badgeLineHeights[key]?.let { return it }
    val measurer = TextMeasurer(key.fontFamilyResolver, key.density, LayoutDirection.Ltr, cacheSize = 0)
    val height = with(key.density) { measurer.measure("0", key.style).size.height.toDp() }
    // A changed grid size, theme font or font scale leaves old entries behind; start over when full.
    val current = badgeLineHeights
    badgeLineHeights = (if (current.size < BadgeLineHeightCacheSize) current else emptyMap()) + (key to height)
    return height
}

/** Order of the items inside a group; the unread counter is the end group's own leading segment. */
val ContentCardBadgeOrder: List<String> =
    listOf("source", "language", "tracker", "folder", "reading_status", "favorite", "saved", "pin", "score", "nsfw")

/** The keys of [badges] that go in the top-start group, in [ContentCardBadgeOrder]. */
fun contentCardStartBadges(badges: Set<String>): List<String> =
    ContentCardBadgeOrder.filter { it in badges && it in ContentCardStartGroupBadges }

/** The keys of [badges] that go in the top-end group, in [ContentCardBadgeOrder]. */
fun contentCardEndBadges(badges: Set<String>): List<String> =
    ContentCardBadgeOrder.filter { it in badges && it !in ContentCardStartGroupBadges }

/**
 * A cover's badges: [shown] (keys that have something to draw for this work) split into the
 * top-start and top-end capsules, [counter] leading the end one. Nothing goes to the bottom
 * corners, which belong to the title and the progress bar; [endFooter] stacks under the end
 * capsule (the circular progress ring when the title is on the cover). [item] draws one key.
 */
@Composable
fun BoxScope.ContentCardBadgeGroups(
    shown: Set<String>,
    counter: String?,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics,
    edgePadding: Dp,
    startModifier: Modifier = Modifier,
    endModifier: Modifier = Modifier,
    counterModifier: Modifier = Modifier,
    endFooter: (@Composable () -> Unit)? = null,
    item: @Composable RowScope.(key: String, contentColor: Color) -> Unit,
) {
    val start = contentCardStartBadges(shown)
    val end = contentCardEndBadges(shown)
    // Only a group with both icons and plated items has something to drop on a narrow cover.
    val isStartCollapsible = start.any { it in ContentCardBareBadges } && start.any { it !in ContentCardBareBadges }
    Layout(
        modifier = Modifier.matchParentSize(),
        content = {
            if (start.isNotEmpty()) {
                Box(startModifier) {
                    if (isStartCollapsible) {
                        ContentCardCollapsibleStartGroup(start, isIosStyle, metrics, item)
                    } else {
                        ContentCardBadgeRow(start, null, Modifier, isIosStyle, metrics, item)
                    }
                }
            }
            Column(
                modifier = endModifier,
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(metrics.itemSpacing),
            ) {
                ContentCardBadgeRow(end, counter, counterModifier, isIosStyle, metrics, item)
                endFooter?.invoke()
            }
        },
    ) { measurables, constraints ->
        // The two groups share the top edge, so on a narrow cover they would overlap. The end
        // group describes the work's state and keeps its place; the start group takes what is
        // left: the full group, else its icons alone, else nothing.
        val edge = edgePadding.roundToPx()
        val gap = metrics.itemSpacing.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0).offset(horizontal = -2 * edge, vertical = -edge)
        val endPlaceable = measurables.last().measure(loose)
        val available = (loose.maxWidth - if (endPlaceable.width > 0) endPlaceable.width + gap else 0).coerceAtLeast(0)
        val startPlaceable = if (start.isEmpty()) {
            null
        } else {
            // A collapsible group picks its own form for the width it is given.
            measurables.first()
                .measure(if (isStartCollapsible) loose.copy(maxWidth = available) else loose)
                .takeIf { it.width <= available }
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            startPlaceable?.placeRelative(edge, edge)
            endPlaceable.placeRelative(constraints.maxWidth - edge - endPlaceable.width, edge)
        }
    }
}

/** What a start group of icons and plated items shows in the width left for it. */
internal enum class ContentCardStartGroupForm { FULL, ICONS, HIDDEN }

internal fun contentCardStartGroupForm(fullWidth: Int, iconsWidth: Int, available: Int): ContentCardStartGroupForm = when {
    fullWidth <= available -> ContentCardStartGroupForm.FULL
    iconsWidth <= available -> ContentCardStartGroupForm.ICONS
    else -> ContentCardStartGroupForm.HIDDEN
}

/**
 * The start group when it holds both bare icons and plated items: one capsule, or on a narrow cover
 * the icons alone without a plate. Every item is composed once and the form is chosen while
 * measuring: the source icon runs an image request, and a dense grid, where the group rarely fits,
 * is where composing a second copy of it for the narrow form costs the most.
 */
@Composable
private fun ContentCardCollapsibleStartGroup(
    keys: List<String>,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics,
    item: @Composable RowScope.(key: String, contentColor: Color) -> Unit,
) {
    val bare = keys.filter { it in ContentCardBareBadges }
    val plated = keys.filter { it !in ContentCardBareBadges }
    val colors = contentCardBadgeColors(ContentCardBadgeTone.NEUTRAL, isIosStyle)
    val height = contentCardBadgeHeight(metrics)
    // Written while measuring and read only by the layer and draw blocks, which run after it.
    val hasPlate = remember { mutableStateOf(true) }
    Layout(
        modifier = Modifier
            .graphicsLayer {
                shape = ContentCardCapsuleShape
                clip = hasPlate.value
            }
            .drawWithContent {
                if (hasPlate.value) drawRect(colors.container)
                drawContent()
                if (hasPlate.value) colors.border?.let { drawCapsuleBorder(it) }
            },
        content = {
            bare.forEach { key ->
                Row(Modifier.height(height), verticalAlignment = Alignment.CenterVertically) {
                    item(key, Color.Unspecified)
                }
            }
            plated.forEach { key -> ContentCardBadgeCell(metrics) { Row { item(key, colors.content) } } }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val gap = metrics.itemSpacing.roundToPx()
        val icons = placeables.take(bare.size)
        val form = contentCardStartGroupForm(
            fullWidth = placeables.sumOf { it.width },
            iconsWidth = icons.sumOf { it.width } + gap * (icons.size - 1),
            available = constraints.maxWidth,
        )
        hasPlate.value = form == ContentCardStartGroupForm.FULL
        val placed = when (form) {
            ContentCardStartGroupForm.FULL -> placeables
            ContentCardStartGroupForm.ICONS -> icons
            ContentCardStartGroupForm.HIDDEN -> emptyList()
        }
        val spacing = if (form == ContentCardStartGroupForm.ICONS) gap else 0
        val width = placed.sumOf { it.width } + spacing * (placed.size - 1).coerceAtLeast(0)
        layout(width, placed.maxOfOrNull { it.height } ?: 0) {
            var x = 0
            placed.forEach {
                it.placeRelative(x, 0)
                x += it.width + spacing
            }
        }
    }
}

private val ContentCardCapsuleShape = RoundedCornerShape(percent = 50)

/** The hairline `Modifier.border(0.5.dp, ...)` draws around a capsule. */
private fun DrawScope.drawCapsuleBorder(color: Color) {
    val stroke = ceil(0.5.dp.toPx())
    drawRoundRect(
        color = color,
        topLeft = Offset(stroke / 2, stroke / 2),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius((size.minDimension - stroke) / 2),
        style = Stroke(stroke),
    )
}

/**
 * Badges a capsule gives up when the cover is too narrow for all of them, first to go first. A heart says little in
 * a library of favourites, while the score is the one badge that cannot be read off anything else on the card.
 */
private val ContentCardBadgeDropOrder: List<String> =
    listOf("favorite", "saved", "pin", "reading_status", "folder", "nsfw", "language", "score")

/** The indices of [keys] to show so that their [widths] add up to at most [available]. */
internal fun contentCardFittingBadges(keys: List<String>, widths: List<Int>, available: Int): List<Int> {
    val kept = keys.indices.toMutableList()
    val dropped = keys.indices.sortedBy { ContentCardBadgeDropOrder.indexOf(keys[it]) }.iterator()
    while (kept.sumOf { widths[it] } > available && dropped.hasNext()) kept.remove(dropped.next())
    return kept
}

/** The plated cells of a capsule at their own width; those that do not fit are left out whole instead of squeezed. */
@Composable
private fun ContentCardFittingCells(
    keys: List<String>,
    metrics: ContentCardBadgeMetrics,
    item: @Composable RowScope.(key: String) -> Unit,
) {
    Layout(
        content = { keys.forEach { key -> ContentCardBadgeCell(metrics) { Row { item(key) } } } },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val placed = contentCardFittingBadges(keys, placeables.map { it.width }, constraints.maxWidth)
            .map { placeables[it] }
        layout(placed.sumOf { it.width }, placed.maxOfOrNull { it.height } ?: 0) {
            var x = 0
            placed.forEach {
                it.placeRelative(x, 0)
                x += it.width
            }
        }
    }
}

/** One group: its bare icons first, then the capsule holding the counter and the plated items. */
@Composable
private fun ContentCardBadgeRow(
    keys: List<String>,
    counter: String?,
    counterModifier: Modifier,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics,
    item: @Composable RowScope.(key: String, contentColor: Color) -> Unit,
) {
    val bare = keys.filter { it in ContentCardBareBadges }
    val plated = keys.filter { it !in ContentCardBareBadges }
    val height = contentCardBadgeHeight(metrics)
    val hasCapsule = counter != null || plated.isNotEmpty()
    if (hasCapsule) {
        // With a capsule in the same group (the language beside the source icon), the icons lead
        // that capsule instead of standing in front of it, so the group reads as one badge.
        ContentCardBadgeGroup(
            isIosStyle = isIosStyle,
            metrics = metrics,
            counter = counter,
            counterModifier = counterModifier,
            leading = if (bare.isEmpty()) null else { { bare.forEach { item(it, Color.Unspecified) } } },
            neutral = if (plated.isEmpty()) null else { color ->
                ContentCardFittingCells(plated, metrics) { key -> item(key, color) }
            },
        )
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.itemSpacing),
        ) {
            bare.forEach { key ->
                // A lone icon fills the slot; nothing is drawn behind it.
                Row(Modifier.height(height), verticalAlignment = Alignment.CenterVertically) {
                    item(key, Color.Unspecified)
                }
            }
        }
    }
}

/** The colour of the NSFW label, also when it sits on a shared neutral plate. */
@Composable
fun contentCardNsfwLabelColor(isIosStyle: Boolean): Color =
    contentCardBadgeColors(ContentCardBadgeTone.NSFW, isIosStyle).content

/** The standalone NSFW pill, styled like an NSFW-only corner pill. */
@Composable
fun ContentCardNsfwBadge(
    label: String,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    modifier: Modifier = Modifier,
) = ContentCardBadgePill(
    tone = ContentCardBadgeTone.NSFW,
    isIosStyle = isIosStyle,
    metrics = metrics,
    modifier = modifier,
) {
    ContentCardNsfwText(label, isIosStyle, metrics)
}

/**
 * A corner badge for the work's reading status (reading / re-reading / on hold / dropped /
 * finished). The host resolves the icon and the accessible name; the tint follows the other
 * accent badges.
 */
@Composable
fun ContentCardReadingStatusBadge(
    icon: Painter,
    contentDescription: String?,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
) {
    Icon(
        painter = icon,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(metrics.iconSize),
    )
}

/** Height of [ContentCardBottomProgressBar]; a title drawn on the cover keeps this much clear of it. */
val ContentCardBottomProgressBarHeight: Dp = 4.dp

/**
 * The 4dp bar along the cover's bottom edge uses green when [completed] is true and the theme
 * primary colour while reading is in progress.
 */
@Composable
fun ContentCardBottomProgressBar(
    percent: Float,
    modifier: Modifier = Modifier,
    completed: Boolean = false,
) {
    if (percent !in 0f..1f || percent <= 0f) return
    // A read-through work keeps the green that has always marked it as done.
    val strokeColor = if (completed) Color(0xFF34C759) else MaterialTheme.colorScheme.primary
    val displayPercent = percent.coerceIn(0.04f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ContentCardBottomProgressBarHeight)
            // A light track: under a barely started work it is nearly the whole bar.
            .background(Color.Black.copy(alpha = 0.22f)),
    ) {
        val fillShape = if (displayPercent < 0.98f) {
            RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)
        } else {
            RectangleShape
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(displayPercent)
                .fillMaxHeight()
                .background(strokeColor, fillShape),
        )
    }
}

/** The circular badge variant: an arc with the host-formatted label, or [completedIcon] once read through. */
@Composable
fun ContentCardReadingProgressRing(
    percent: Float,
    completed: Boolean,
    label: String,
    completedIcon: Painter,
    modifier: Modifier = Modifier,
    diameter: Dp = Dp.Unspecified,
) {
    val fraction = percent.coerceIn(0f, 1f)
    val strokeColor = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    val contentColor = if (completed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    if (diameter != Dp.Unspecified) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            ContentCardReadingProgressRingBody(
                diameter = diameter,
                fraction = fraction,
                completed = completed,
                label = label,
                completedIcon = completedIcon,
                strokeColor = strokeColor,
                backgroundColor = backgroundColor,
                contentColor = contentColor,
            )
        }
    } else {
        BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
            ContentCardReadingProgressRingBody(
                diameter = minOf(maxWidth, maxHeight),
                fraction = fraction,
                completed = completed,
                label = label,
                completedIcon = completedIcon,
                strokeColor = strokeColor,
                backgroundColor = backgroundColor,
                contentColor = contentColor,
            )
        }
    }
}

@Composable
private fun ContentCardReadingProgressRingBody(
    diameter: Dp,
    fraction: Float,
    completed: Boolean,
    label: String,
    completedIcon: Painter,
    strokeColor: Color,
    backgroundColor: Color,
    contentColor: Color,
) {
    // The label is sized from the ring, not the font scale: small grids shrink the ring to
    // ~17dp and a fixed 9-10sp "99%" no longer fit inside it (#771).
    val labelSize = with(LocalDensity.current) {
        (diameter * progressRingLabelFraction(label.length)).toSp()
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val strokeWidth = size.minDimension * 0.075f
        val arcDiameter = size.minDimension - strokeWidth
        drawCircle(color = backgroundColor, radius = size.minDimension / 2f)
        if (fraction > 0f && !completed) drawArc(
            color = strokeColor,
            startAngle = -90f,
            sweepAngle = 360f * fraction,
            useCenter = false,
            topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
            size = Size(arcDiameter, arcDiameter),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
    }
    if (completed) {
        Icon(
            painter = completedIcon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.fillMaxSize(0.55f),
        )
    } else {
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = labelSize,
                lineHeight = labelSize,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.sp,
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Label height as a share of the ring diameter; at the default 26dp ring this is 10.4/9.4/7.8sp. */
private fun progressRingLabelFraction(length: Int): Float = when {
    length <= 2 -> 0.40f
    length == 3 -> 0.36f
    else -> 0.30f
}

/**
 * Top rim-light bevel border brush for cover cards: a crisp highlight on the top edge fading to a
 * delicate ambient tone at the bottom. Hosts with their own light/dark preference pass [isDark].
 */
@Composable
fun rememberCoverRimBorderBrush(isIosStyle: Boolean, isDark: Boolean = isSystemInDarkTheme()): Brush {
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    return remember(isIosStyle, isDark, outlineVariant) {
        val topColor = if (isIosStyle) {
            if (isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.14f)
        } else {
            if (isDark) Color.White.copy(alpha = 0.22f) else outlineVariant.copy(alpha = 0.45f)
        }
        val midColor = if (isIosStyle) {
            if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.07f)
        } else {
            if (isDark) Color.White.copy(alpha = 0.08f) else outlineVariant.copy(alpha = 0.22f)
        }
        val bottomColor = if (isDark) Color.White.copy(alpha = 0.04f) else if (isIosStyle) {
            Color.Black.copy(alpha = 0.04f)
        } else {
            outlineVariant.copy(alpha = 0.10f)
        }
        Brush.verticalGradient(0.0f to topColor, 0.4f to midColor, 1.0f to bottomColor)
    }
}
