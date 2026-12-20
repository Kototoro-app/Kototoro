package org.skepsun.kototoro.list.ui.compose

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

fun selectionStackAngle(index: Int): Float = when (index) {
    1 -> -12f
    2 -> 12f
    else -> 0f
}

private val flightEasing = CubicBezierEasing(.31f, .12f, .18f, 1f)

/** The same timeline runs backwards on collapse. Cap the stagger even for a large, scrolled selection. */
internal fun selectionFlightProgress(progress: Float, index: Int): Float {
    val delay = index.coerceIn(0, 9) * .025f
    return flightEasing.transform(((progress - delay) / .775f).coerceIn(0f, 1f))
}

/**
 * The viewport includes the dock. Using content padding instead of an inset grid keeps the
 * flight path inside the lazy layout's clip. Coordinates are physical, including in RTL.
 */
@Composable
fun <T> SelectionReviewGrid(
    books: List<T>,
    keyOf: (T) -> Long,
    titleOf: (T) -> String,
    removeLabel: @Composable (T) -> String,
    onRemove: (Long) -> Unit,
    stackCenter: Offset,
    progress: State<Float>,
    reducedMotion: Boolean,
    contentPadding: PaddingValues,
    cover: @Composable BoxScope.(T) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = maxHeight - contentPadding.calculateTopPadding() - contentPadding.calculateBottomPadding()
        val gap = 14.dp
        val width = (maxWidth - 36.dp).coerceAtLeast(1.dp)
        val columns = when {
            books.size <= 1 || width < 190.dp -> 1
            books.size <= 4 && available >= width * 1.45f -> 2
            else -> ((width + gap) / 110.dp).toInt().coerceIn(2, books.size)
        }
        val maxCover = if (columns == 1) 246.dp else 178.dp
        val cell = minOf(
            (width - gap * (columns - 1)) / columns,
            maxCover,
            ((available - 52.dp) * .7f).coerceAtLeast(94.dp),
        )
        val margin = (maxWidth - cell * columns - gap * (columns - 1)) / 2
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = margin, end = margin,
                top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            itemsIndexed(books, key = { _, book -> keyOf(book) }) { index, book ->
                val label = removeLabel(book)
                val shape = RoundedCornerShape(12.dp)
                val placement = if (reducedMotion) Modifier else Modifier.animateItem(
                    fadeInSpec = null, placementSpec = tween(240), fadeOutSpec = tween(130),
                )
                val detail = Modifier.graphicsLayer {
                    alpha = ((progress.value - .55f) / .4f).coerceIn(0f, 1f)
                }
                Column(placement.zIndex(-index.toFloat()).clickable(role = Role.Button) { onRemove(keyOf(book)) }
                    .clearAndSetSemantics { contentDescription = label }) {
                    var target by remember { mutableStateOf(Offset.Unspecified) }
                    Box(Modifier.fillMaxWidth().aspectRatio(.7f)
                        .onGloballyPositioned {
                            target = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                        }
                        .graphicsLayer {
                            val t = selectionFlightProgress(progress.value, index)
                            val remaining = 1f - t
                            val angle = selectionStackAngle(index)
                            val start = stackCenter + Offset(angle / 12f * 10.dp.toPx(), 0f)
                            if (target != Offset.Unspecified) {
                                translationX = (start.x - target.x) * remaining
                                translationY = (start.y - target.y) * remaining - 144.dp.toPx() * t * remaining
                            }
                            scaleX = t + remaining * 28.dp.toPx() / size.width.coerceAtLeast(1f)
                            scaleY = scaleX
                            rotationZ = remaining * angle
                            alpha = if (index < 3) 1f else (t * 3f).coerceAtMost(1f)
                            shadowElevation = 8.dp.toPx() * t
                            this.shape = shape
                            clip = true
                        }.background(MaterialTheme.colorScheme.secondaryContainer)
                        .border(1.dp, Color.White.copy(alpha = .23f), shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        cover(book)
                        Box(Modifier.align(Alignment.TopEnd).padding(7.dp).then(detail).size(24.dp)
                            .background(Color.Black.copy(alpha = .65f), CircleShape)
                            .border(1.dp, Color.White.copy(alpha = .86f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Box(Modifier.size(11.dp, 2.dp).background(Color.White, CircleShape))
                        }
                    }
                    Text(titleOf(book), modifier = detail.padding(top = 7.dp), maxLines = 2, minLines = 2,
                        overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 13.sp,
                        fontWeight = FontWeight.Medium, lineHeight = 17.sp, letterSpacing = 0.sp)
                }
            }
        }
    }
}
