package org.skepsun.kototoro.reader.ui.compose

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.ZoomableState
import org.skepsun.kototoro.reader.translate.domain.NameReviewStatus
import org.skepsun.kototoro.reader.translate.domain.ReaderNameReview
import org.skepsun.kototoro.reader.translate.domain.ReviewFrame
import org.skepsun.kototoro.reader.translate.domain.renderStamp
import org.skepsun.kototoro.reader.translate.ui.NameReviewDialog
import org.skepsun.kototoro.reader.ui.ReaderViewModel

internal class ReviewDisplay(val viewModel: ReaderViewModel, private val focusedKey: () -> Long?) {
    @Volatile private var frameRef: ReviewFrame? = null
    @Volatile private var focusedKeyRef: Long? = null
    var frame by mutableStateOf<ReviewFrame?>(null)
        private set

    fun updateFrame(next: ReviewFrame?) {
        frameRef = next
        frame = next
    }

    fun clearFrameIf(expected: ReviewFrame) {
        if (frameRef === expected) {
            frameRef = null
            frame = null
        }
    }

    fun syncFocusedKey(): Long? = focusedKey().also { focusedKeyRef = it }

    fun isActiveFrame(expected: ReviewFrame): Boolean = frameRef === expected && focusedKeyRef == expected.pageKey
}

internal val LocalReviewDisplay = compositionLocalOf<ReviewDisplay?> { null }

/** Exclude clipped tiles, including those outside a long strip or on the other half of a split page. */
internal fun visiblePageFraction(clip: Rect, image: Rect, region: IntRect, full: IntSize): Rect? {
    if (image.isEmpty || clip.isEmpty || full.width <= 0 || full.height <= 0) return null
    val visible = image.intersect(clip)
    if (visible.isEmpty) return null
    fun x(value: Float) = (region.left + (value - image.left) / image.width * region.width) / full.width
    fun y(value: Float) = (region.top + (value - image.top) / image.height * region.height) / full.height
    return Rect(x(visible.left), y(visible.top), x(visible.right), y(visible.bottom))
}

@Composable
internal fun reviewPlacement(
    display: ReviewDisplay,
    key: Long,
    uri: Uri,
    full: IntSize,
    region: IntRect,
    zoom: ZoomableState,
): Modifier {
    if (uri.scheme != "file") return Modifier
    val stamp by produceState<String?>(null, uri, key) {
        value = withContext(Dispatchers.IO) { uri.toFile().renderStamp() }
    }
    var clip by remember(key, uri) { mutableStateOf(Rect.Zero) }
    val tx = zoom.contentTransformation
    if (tx.isSpecified && stamp != null) {
        val image = Rect(
            tx.offset.x, tx.offset.y,
            tx.offset.x + tx.contentSize.width * tx.scale.scaleX,
            tx.offset.y + tx.contentSize.height * tx.scale.scaleY,
        )
        val visible = visiblePageFraction(clip, image, region, full)
        if (visible != null) {
            DisposableEffect(display, key, uri, stamp, visible) {
                val frame = ReviewFrame(key, uri, checkNotNull(stamp), visible.left, visible.top, visible.right, visible.bottom)
                display.updateFrame(frame)
                onDispose { display.clearFrameIf(frame) }
            }
        }
    }
    return Modifier.onGloballyPositioned { coordinates ->
        val window = coordinates.boundsInWindow()
        clip = Rect(coordinates.windowToLocal(window.topLeft), coordinates.windowToLocal(window.bottomRight))
    }
}

@Composable
internal fun NameReviewEntry(display: ReviewDisplay, entry: @Composable (() -> Unit) -> Unit) {
    val viewModel = display.viewModel
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resumed = lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val isResumed = remember(lifecycle) { AtomicBoolean(lifecycle.currentState == Lifecycle.State.RESUMED) }
    DisposableEffect(lifecycle) {
        isResumed.set(lifecycle.currentState == Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, _ ->
            isResumed.set(lifecycle.currentState == Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose {
            isResumed.set(false)
            lifecycle.removeObserver(observer)
        }
    }
    val frame = display.frame?.takeIf { it.pageKey == display.syncFocusedKey() }
    val isOpen = remember(frame, resumed) { AtomicBoolean(false) }
    var open by remember(frame, resumed) { mutableStateOf(false) }
    DisposableEffect(isOpen) { onDispose { isOpen.set(false) } }
    SideEffect { isOpen.set(open) }
    entry {
        if (resumed) {
            isOpen.set(true)
            open = true
        }
    }
    if (!open) return
    val content by viewModel.content.collectAsState()
    val page = content.pages.firstOrNull { it.readerKey == frame?.pageKey }
    var session by remember { mutableStateOf<ReaderNameReview?>(null) }
    var status by remember { mutableStateOf<NameReviewStatus?>(null) }
    fun current() = isOpen.get() && frame != null && display.isActiveFrame(frame) && isResumed.get()
    LaunchedEffect(page) {
        if (session != null) {
            open = false
            return@LaunchedEffect
        }
        try {
            val loaded = if (frame != null && page != null) viewModel.openNameReview(frame, ::current) else null
            session = loaded
            status = loaded?.review?.status ?: NameReviewStatus.NOT_READY
            if (loaded != null) {
                loaded.awaitInvalidation()
                open = false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            session = null
            status = NameReviewStatus.ERROR
        }
    }
    val active = session
    NameReviewDialog(
        pageNumber = page?.index?.plus(1),
        review = active?.review,
        status = status,
        check = { index -> active?.check(index)?.takeIf { current() } },
        onClose = { open = false },
    )
}
