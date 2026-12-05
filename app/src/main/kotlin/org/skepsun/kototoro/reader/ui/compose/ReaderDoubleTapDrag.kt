package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import kotlin.math.abs
import kotlin.math.exp

internal val LocalReverseReaderDoubleTapDrag = compositionLocalOf { false }

/** Returns true when the second tap is released without turning into a zoom drag. */
internal suspend fun AwaitPointerEventScope.awaitReaderDoubleTapDrag(
    down: PointerInputChange,
    viewportHeight: Float,
    startingScale: Float,
    scaleRange: ClosedFloatingPointRange<Float>,
    reverseDirection: Boolean = false,
    onScale: (Float) -> Unit,
): Boolean {
    down.consume()
    var dragOriginY: Float? = null
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val pointer = event.changes.firstOrNull { it.id == down.id } ?: return false
        if (event.changes.any { it.id != down.id && it.pressed }) return false
        pointer.consume()
        val slop = viewConfiguration.touchSlop
        if (!pointer.pressed) {
            return dragOriginY == null &&
                pointer.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
                (pointer.position - down.position).getDistance() <= slop
        }
        val y = pointer.position.y
        val distance = y - down.position.y
        if (dragOriginY == null && abs(distance) > slop) {
            dragOriginY = down.position.y + if (distance > 0f) slop else -slop
        }
        dragOriginY?.let { originY ->
            val drag = (y - originY) / viewportHeight.coerceAtLeast(1f)
            val scale = resolveReaderDragZoomScale(startingScale, drag, reverseDirection)
            onScale(scale.coerceIn(scaleRange))
        }
    }
}

internal fun resolveReaderDragZoomScale(startingScale: Float, dragFraction: Float, reverseDirection: Boolean): Float {
    val signedDrag = if (reverseDirection) -dragFraction else dragFraction
    return startingScale * exp(signedDrag * 4f)
}

internal suspend fun AwaitPointerEventScope.awaitReaderTapRelease(down: PointerInputChange): Long? {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val pointer = event.changes.firstOrNull { it.id == down.id } ?: return null
        if (event.changes.any { it.id != down.id && it.pressed } ||
            (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop
        ) return null
        if (!pointer.pressed) {
            return pointer.uptimeMillis.takeIf {
                it - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
            }
        }
    }
}
