package org.skepsun.kototoro.video.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory

/** Keeps Media3's text renderer while adding Nextlib's FFmpeg audio/video decoders. */
@UnstableApi
internal class CloudStreamCompatibleRenderersFactory(context: Context) : NextRenderersFactory(context) {

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val firstAddedIndex = out.size
        super.buildVideoRenderers(
            context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out,
        )
        for (index in firstAddedIndex until out.size) {
            val renderer = out[index]
            if (renderer is FfmpegVideoRenderer) out[index] = NullMimeSafeVideoRenderer(renderer)
        }
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        out.add(TextRenderer(output, outputLooper))
    }
}

/**
 * NextLib 1.9.3-0.12.0 asserts on a null sample MIME even when probing a track it cannot use.
 * Media3 allows such formats. Backport the capability check from NextLib #208 without
 * changing decoder selection, renderer order, or the pinned Media3 version.
 */
@UnstableApi
internal class NullMimeSafeVideoRenderer(renderer: Renderer) : Renderer by renderer {
    private val capabilities = object : RendererCapabilities by renderer.capabilities {
        override fun supportsFormat(format: Format): Int =
            if (format.sampleMimeType == null) {
                RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
            } else {
                renderer.capabilities.supportsFormat(format)
            }
    }

    override fun getCapabilities(): RendererCapabilities = capabilities
}
