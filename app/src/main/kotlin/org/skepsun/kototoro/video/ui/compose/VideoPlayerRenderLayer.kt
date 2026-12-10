package org.skepsun.kototoro.video.ui.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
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
    /** Draw the video on a texture instead of a separate surface, so glass controls can sample it. */
    textureSurface: Boolean = false,
) {
    BoxWithConstraints(modifier = modifier) {
        AndroidView(
            factory = { context ->
                if (textureSurface) {
                    (android.view.LayoutInflater.from(context)
                        .inflate(org.skepsun.kototoro.R.layout.video_player_view_texture, null) as PlayerView).apply {
                        setKeepContentOnPlayerReset(true)
                    }
                } else {
                    PlayerView(context).apply {
                        useController = false
                        setKeepContentOnPlayerReset(true)
                    }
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
        // Keep the subtitle host alongside the video views so AndroidView can share touch hits with them.
        val (subtitleWidth, subtitleHeight) = assVideoGeometry.displaySize(
            constraints.maxWidth.toFloat(),
            constraints.maxHeight.toFloat(),
        )
        val density = LocalDensity.current
        AndroidView(
            factory = { context -> SubtitleView(context).also(onAssSubtitleViewCreated) },
            modifier = Modifier
                .align(Alignment.Center)
                .size(with(density) { subtitleWidth.toDp() }, with(density) { subtitleHeight.toDp() })
                .graphicsLayer {
                    scaleX = assVideoGeometry.scale
                    scaleY = assVideoGeometry.scale
                    translationX = assVideoGeometry.translationX
                    translationY = assVideoGeometry.translationY
                },
        )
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
