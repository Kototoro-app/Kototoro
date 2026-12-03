package org.skepsun.kototoro.reader.ui.compose

import android.view.ViewConfiguration
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.DynamicZoomSpec
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableState

internal val ReaderTelephotoZoomSpec = DynamicZoomSpec { inputs ->
    ZoomSpec(
        maxZoomFactor = calculateReaderTelephotoMaxZoomFactor(
            unscaledContentSize = inputs.unscaledContentSize,
            scaledContentSize = inputs.scaledContentBounds.size,
        ),
    )
}

internal val ReaderTelephotoDoubleClickListener = DoubleClickToZoomListener { state, centroid ->
    state.toggleReaderZoom(centroid)
}

private suspend fun ZoomableState.toggleReaderZoom(centroid: Offset) {
    if ((zoomFraction ?: 0f) > READER_ZOOM_EPSILON) {
        resetZoom()
    } else {
        zoomBy(READER_DOUBLE_TAP_ZOOM_SCALE, centroid)
    }
}

@Composable
internal fun Modifier.reverseTelephotoDoubleTapDrag(
    state: ZoomableState,
    enabled: Boolean,
): Modifier {
    if (!enabled || !LocalReverseReaderDoubleTapDrag.current) return this
    val context = LocalContext.current
    val doubleTapSlop = remember(context) { ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat() }
    // Telephoto handles the default direction. Claim the second press before its gesture detector
    // only when the reader's reversed direction is selected.
    return pointerInput(state, doubleTapSlop) {
        coroutineScope {
            var zoomJob: Job? = null
            var previousPosition: Offset? = null
            var previousTapAt = 0L
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val isDoubleTap = isTapGridDoubleTapCandidate(
                    previousPosition = previousPosition,
                    previousTapAt = previousTapAt,
                    position = down.position,
                    now = down.uptimeMillis,
                    minTimeMillis = viewConfiguration.doubleTapMinTimeMillis,
                    timeoutMillis = viewConfiguration.doubleTapTimeoutMillis,
                    doubleTapSlop = doubleTapSlop,
                )
                previousPosition = null
                val transform = state.contentTransformation
                if (isDoubleTap && transform.isSpecified) {
                    zoomJob?.cancel()
                    val scaleMetadata = transform.scaleMetadata
                    val fittedScale = scaleMetadata.initialScale.scaleX
                    val tapped = awaitReaderDoubleTapDrag(
                        down = down,
                        viewportHeight = size.height.toFloat(),
                        startingScale = scaleMetadata.userZoom,
                        scaleRange = 1f..READER_MAX_ZOOM_SCALE,
                        reverseDirection = true,
                        onScale = { userZoom ->
                            zoomJob?.cancel()
                            zoomJob = launch(start = CoroutineStart.UNDISPATCHED) {
                                state.zoomTo(fittedScale * userZoom, down.position, animationSpec = snap())
                            }
                        },
                    )
                    if (tapped) {
                        zoomJob = launch { state.toggleReaderZoom(down.position) }
                    }
                } else {
                    awaitReaderTapRelease(down)?.let { tapUpAt ->
                        previousPosition = down.position
                        previousTapAt = tapUpAt
                    }
                }
            }
        }
    }
}

internal fun calculateReaderTelephotoMaxZoomFactor(
    unscaledContentSize: Size,
    scaledContentSize: Size,
): Float {
    val scaleX = scaledContentSize.width / unscaledContentSize.width
    val scaleY = scaledContentSize.height / unscaledContentSize.height
    val fittedScale = maxOf(scaleX, scaleY).takeIf { it.isFinite() && it > 0f } ?: 1f
    return fittedScale * READER_MAX_ZOOM_SCALE
}
