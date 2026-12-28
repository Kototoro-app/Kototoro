package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.skepsun.kototoro.reader.domain.TapGridArea
import kotlin.math.abs
import kotlin.math.hypot

fun resolveTapGridArea(position: Offset, size: IntSize): TapGridArea? {
    if (size.width <= 0 || size.height <= 0) return null
    val column = (position.x / (size.width / 3f)).toInt().coerceIn(0, 2)
    val row = (position.y / (size.height / 3f)).toInt().coerceIn(0, 2)
    return TapGridArea.entries[row * 3 + column]
}

fun didTapMovePastSlop(
    start: Offset,
    current: Offset,
    touchSlop: Float,
): Boolean = abs(current.x - start.x) > touchSlop || abs(current.y - start.y) > touchSlop

fun isTapGridDoubleTapCandidate(
    previousPosition: Offset?,
    previousTapAt: Long,
    position: Offset,
    now: Long,
    minTimeMillis: Long = 0L,
    timeoutMillis: Long,
    doubleTapSlop: Float,
): Boolean = previousPosition != null &&
    now - previousTapAt in minTimeMillis..timeoutMillis &&
    hypot(position.x - previousPosition.x, position.y - previousPosition.y) < doubleTapSlop

/**
 * Tap-grid gestures. With [onSecondaryTap], a secondary-button (right) click reports its area instead of going
 * through tap and long-tap detection; mouse platforms use it as the long tap.
 */
fun Modifier.readerTapGestures(
    onInteraction: () -> Unit,
    onTap: (TapGridArea) -> Unit,
    onLongTap: (TapGridArea, Offset, IntSize) -> Unit,
    doubleTapSlop: Float,
    onSecondaryTap: ((TapGridArea, Offset, IntSize) -> Unit)? = null,
): Modifier = pointerInput(onInteraction, onTap, onLongTap, doubleTapSlop, onSecondaryTap) {
    coroutineScope {
        var secondaryDown: Offset? = null
        var downPosition: Offset? = null
        var moved = false
        var longPressDispatched = false
        var doubleTapInProgress = false
        var longPressJob: Job? = null
        var pendingTapJob: Job? = null
        var lastTapPosition: Offset? = null
        var lastTapAt = 0L

        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                if (onSecondaryTap != null) {
                    if (change.changedToDownIgnoreConsumed() && event.buttons.isSecondaryPressed) {
                        secondaryDown = change.position
                        onInteraction()
                        continue
                    }
                    val start = secondaryDown
                    if (start != null) {
                        if (change.changedToUpIgnoreConsumed()) {
                            secondaryDown = null
                            if (!didTapMovePastSlop(start, change.position, viewConfiguration.touchSlop)) {
                                resolveTapGridArea(start, size)?.let { onSecondaryTap(it, start, size) }
                            }
                        }
                        continue
                    }
                }
                val hasMultiplePointers = event.changes.count { it.pressed } > 1
                if (hasMultiplePointers) {
                    moved = true
                    longPressJob?.cancel()
                }
                when {
                    change.changedToDownIgnoreConsumed() -> {
                        downPosition = change.position
                        moved = hasMultiplePointers
                        longPressDispatched = false
                        doubleTapInProgress = isTapGridDoubleTapCandidate(
                            previousPosition = lastTapPosition,
                            previousTapAt = lastTapAt,
                            position = change.position,
                            now = change.uptimeMillis,
                            minTimeMillis = viewConfiguration.doubleTapMinTimeMillis,
                            timeoutMillis = viewConfiguration.doubleTapTimeoutMillis,
                            doubleTapSlop = doubleTapSlop,
                        )
                        if (doubleTapInProgress) {
                            pendingTapJob?.cancel()
                            pendingTapJob = null
                            lastTapPosition = null
                            lastTapAt = 0L
                        }
                        onInteraction()
                        longPressJob?.cancel()
                        // The second press can be held for single-finger zoom.
                        if (!moved && !doubleTapInProgress) {
                            longPressJob = launch {
                                delay(viewConfiguration.longPressTimeoutMillis)
                                val position = downPosition
                                if (!moved && position != null) {
                                    resolveTapGridArea(position, size)?.let { area ->
                                        longPressDispatched = true
                                        pendingTapJob?.cancel()
                                        pendingTapJob = null
                                        lastTapPosition = null
                                        lastTapAt = 0L
                                        onLongTap(area, position, size)
                                    }
                                }
                            }
                        }
                    }
                    downPosition != null && change.pressed -> {
                        val start = downPosition ?: continue
                        if (didTapMovePastSlop(start, change.position, viewConfiguration.touchSlop)) {
                            moved = true
                            longPressJob?.cancel()
                        }
                    }
                    change.changedToUpIgnoreConsumed() -> {
                        longPressJob?.cancel()
                        val position = downPosition
                        // A single-frame fast swipe can jump past touchSlop directly in ACTION_UP
                        // without an intermediate pressed move; verify slop on lift as well.
                        val movedOnUp = position != null &&
                            didTapMovePastSlop(position, change.position, viewConfiguration.touchSlop)
                        if (!moved && !movedOnUp && !longPressDispatched && position != null && !doubleTapInProgress) {
                            lastTapPosition = position
                            lastTapAt = change.uptimeMillis
                            pendingTapJob = launch {
                                delay(viewConfiguration.doubleTapTimeoutMillis)
                                resolveTapGridArea(position, size)?.let(onTap)
                                if (lastTapPosition == position) lastTapPosition = null
                            }
                        } else if (longPressDispatched) {
                            lastTapPosition = null
                            lastTapAt = 0L
                        }
                        downPosition = null
                        doubleTapInProgress = false
                    }
                }
            }
        }
    }
}
