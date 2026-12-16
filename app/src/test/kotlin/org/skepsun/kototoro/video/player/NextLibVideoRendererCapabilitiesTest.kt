package org.skepsun.kototoro.video.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

@UnstableApi
class NextLibVideoRendererCapabilitiesTest {

    @Test
    fun `unknown sample mime does not abort track mapping`() {
        val format = Format.Builder().build()
        val oldRenderer = FfmpegVideoRenderer(0, null, null, 0)
        assertThrows(NullPointerException::class.java) { oldRenderer.capabilities.supportsFormat(format) }
        val protectedRenderer = NullMimeSafeVideoRenderer(oldRenderer)
        assertEquals(
            C.FORMAT_UNSUPPORTED_TYPE,
            RendererCapabilities.getFormatSupport(protectedRenderer.capabilities.supportsFormat(format)),
        )
    }

    @Test
    fun `present mime types and other capabilities are delegated unchanged`() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()
        val unsupported = Format.Builder().setSampleMimeType("video/unsupported").build()
        val handled = RendererCapabilities.create(
            C.FORMAT_HANDLED,
            RendererCapabilities.ADAPTIVE_SEAMLESS,
            RendererCapabilities.TUNNELING_NOT_SUPPORTED,
        )
        val source = mockk<RendererCapabilities>()
        val renderer = mockk<Renderer>()
        every { renderer.capabilities } returns source
        every { source.supportsFormat(format) } returns handled
        every { source.supportsFormat(unsupported) } returns C.FORMAT_UNSUPPORTED_SUBTYPE
        every { source.supportsMixedMimeTypeAdaptation() } returns RendererCapabilities.ADAPTIVE_NOT_SEAMLESS
        val wrapped = NullMimeSafeVideoRenderer(renderer).capabilities
        assertEquals(handled, wrapped.supportsFormat(format))
        assertEquals(C.FORMAT_UNSUPPORTED_SUBTYPE, wrapped.supportsFormat(unsupported))
        assertEquals(RendererCapabilities.ADAPTIVE_NOT_SEAMLESS, wrapped.supportsMixedMimeTypeAdaptation())
        verify(exactly = 1) { source.supportsFormat(format) }
    }
}
