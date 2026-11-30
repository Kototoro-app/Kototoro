package org.skepsun.kototoro.video.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.bytedance.danmaku.render.engine.DanmakuView
import org.skepsun.kototoro.video.player.EnhancedVideoSurfaceView

/** The only Android View interoperability boundary in the Compose video player root. */
@Composable
internal fun VideoPlayerRenderLayer(
    onPlayerViewCreated: (PlayerView) -> Unit,
    onEnhancementViewCreated: (EnhancedVideoSurfaceView) -> Unit,
    onDanmakuViewCreated: (DanmakuView) -> Unit,
    onAssSubtitleViewCreated: (SubtitleView) -> Unit,
    assVideoGeometry: AssVideoGeometry,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    setKeepContentOnPlayerReset(true)
                }.also(onPlayerViewCreated)
            },
            modifier = Modifier.fillMaxSize(),
        )
        AndroidView(
            factory = { context ->
                EnhancedVideoSurfaceView(context).apply {
                    // SurfaceView 必须保持 VISIBLE 才会创建解码 Surface；直出时用 SurfaceControl alpha 隐藏。
                    visibility = android.view.View.VISIBLE
                    alpha = 0f
                }
                    .also(onEnhancementViewCreated)
            },
            modifier = Modifier.fillMaxSize(),
        )
        AndroidView(
            factory = { context ->
                DanmakuView(context).also(onDanmakuViewCreated)
            },
            modifier = Modifier.fillMaxSize(),
        )
        // libass overlay host. libass lays subtitles out against its frame size, so the view must have the
        // video's own aspect ratio and mirror the video surface's fit and zoom, not the whole screen.
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val containerWidth = constraints.maxWidth.toFloat()
            val containerHeight = constraints.maxHeight.toFloat()
            val size = assVideoGeometry.displaySize(containerWidth, containerHeight)
            val density = LocalDensity.current
            AndroidView(
                factory = { context -> SubtitleView(context).also(onAssSubtitleViewCreated) },
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(with(density) { size.first.toDp() }, with(density) { size.second.toDp() })
                    .graphicsLayer {
                        scaleX = assVideoGeometry.scale
                        scaleY = assVideoGeometry.scale
                        translationX = assVideoGeometry.translationX
                        translationY = assVideoGeometry.translationY
                    },
            )
        }
    }
}

/** What the libass overlay needs to mirror where the video is drawn. */
internal data class AssVideoGeometry(
    /** Displayed width/height of the video; 0 while unknown. */
    val aspect: Float = 0f,
    /** Index into the player's aspect-ratio options: 1 = fill (crop), 4 = stretch, others fit. */
    val aspectMode: Int = 0,
    val scale: Float = 1f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
) {
    fun displaySize(containerWidth: Float, containerHeight: Float): Pair<Float, Float> {
        if (aspect <= 0f || containerWidth <= 0f || containerHeight <= 0f || aspectMode == STRETCH) {
            return containerWidth to containerHeight
        }
        val fitsByWidth = containerWidth / containerHeight < aspect
        val fillsHeight = if (aspectMode == FILL) fitsByWidth else !fitsByWidth
        return if (fillsHeight) {
            containerHeight * aspect to containerHeight
        } else {
            containerWidth to containerWidth / aspect
        }
    }

    private companion object {
        const val FILL = 1
        const val STRETCH = 4
    }
}
