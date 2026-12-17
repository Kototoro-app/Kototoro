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

/**
 * Per-video "hardware first, software on failure" switch for [VideoDecoderMode.HARDWARE_PREFERRED].
 * It starts hardware-first; after the first video decode failure of a video the engine calls [switchToSoftware]
 * once and re-prepares, and the platform video renderer then steps aside for formats FFmpeg can decode.
 * A new video starts on the hardware decoders again ([reset]).
 */
internal class VideoDecoderFallback {
    @Volatile
    var softwareFirst: Boolean = false
        private set

    fun reset() {
        softwareFirst = false
    }

    /** True when this call switched (the first failure of this video); false if already switched. */
    fun switchToSoftware(): Boolean {
        if (softwareFirst) return false
        softwareFirst = true
        return true
    }
}

/** Keeps Media3's text renderer while adding Nextlib's FFmpeg audio/video decoders. */
@UnstableApi
internal class CloudStreamCompatibleRenderersFactory(
    context: Context,
    private val decoderFallback: VideoDecoderFallback? = null,
) : NextRenderersFactory(context) {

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
        val fallback = decoderFallback ?: return
        val ffmpeg = (firstAddedIndex until out.size).map { out[it] }.firstOrNull { it is FfmpegVideoRenderer }
            ?: (firstAddedIndex until out.size).map { out[it] }.firstOrNull { it is NullMimeSafeVideoRenderer }
            ?: return
        val platformIndex = (firstAddedIndex until out.size).firstOrNull {
            out[it] !== ffmpeg && out[it].trackType == C.TRACK_TYPE_VIDEO
        } ?: return
        out[platformIndex] = StepAsideAfterDecoderFailure(out[platformIndex], ffmpeg, fallback)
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

/**
 * The platform video renderer, which reports a format as unsupported once [fallback] switched to software
 * and FFmpeg can decode that format, so the retry after a decode failure lands on the FFmpeg renderer.
 */
@UnstableApi
internal class StepAsideAfterDecoderFailure(
    renderer: Renderer,
    private val software: Renderer,
    private val fallback: VideoDecoderFallback,
) : Renderer by renderer {
    private val capabilities = object : RendererCapabilities by renderer.capabilities {
        override fun supportsFormat(format: Format): Int {
            if (fallback.softwareFirst &&
                RendererCapabilities.getFormatSupport(software.capabilities.supportsFormat(format)) == C.FORMAT_HANDLED
            ) {
                return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
            }
            return renderer.capabilities.supportsFormat(format)
        }
    }

    override fun getCapabilities(): RendererCapabilities = capabilities
}
