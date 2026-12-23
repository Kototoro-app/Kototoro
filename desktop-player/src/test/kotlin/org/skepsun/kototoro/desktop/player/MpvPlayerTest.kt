package org.skepsun.kototoro.desktop.player

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Real libmpv without any window (opt-in: `-PlibmpvDirectory=<dir with libmpv>`). Media is written on the spot, so
 * nothing binary is committed, no network is used and no FFmpeg encoder is needed. Playback is paced by audio
 * (a video-only file has no clock without a window) and the Anime4K case needs a display for mpv's gpu filter.
 */
class MpvPlayerTest {
    @TempDir lateinit var directory: Path

    private fun library(): Path {
        val found = MpvLocator.find()
        assumeTrue(found != null, "no libmpv configured")
        return found!!
    }

    private fun waitFor(timeoutMillis: Long = 15_000, message: () -> String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError(message())
            Thread.sleep(50)
        }
    }

    /**
     * A short 440 Hz WAV written here rather than by libmpv, whose bundled macOS build has no encoders. The player has
     * no window and no sound device, so a video-only file has no clock to pace against and mpv sits at 0:00 — audio
     * (played into a null device) is what keeps playback moving.
     */
    private fun audioClip(seconds: Int): Path {
        val rate = 8000
        val samples = rate * seconds
        val buffer = java.nio.ByteBuffer.allocate(44 + samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(samples * 2)
        repeat(samples) { buffer.putShort((Math.sin(2 * Math.PI * 440 * it / rate) * 8000).toInt().toShort()) }
        return Files.write(directory.resolve("clip.wav"), buffer.array())
    }

    @Test
    fun localSubtitlePreservesPlaybackAndRejectsStaleToken() {
        val clip = audioClip(30)
        val subtitle = Files.writeString(directory.resolve("local.srt"),
            "1\n00:00:01,000 --> 00:00:29,000\nTest subtitle\n")
        MpvPlayer(library()).use { player ->
            player.load(MpvStream(clip.toString()), token = 123L)
            waitFor(message = { "not loaded" }) { player.state.value.loaded && !player.state.value.loading }
            player.setSpeed(1.5)
            waitFor(message = { "speed ignored" }) { player.state.value.speed == 1.5 }
            player.setPaused(true)
            waitFor(message = { "pause ignored" }) { player.state.value.paused }
            player.seek(5.0)
            waitFor(message = { "seek ignored: " + player.state.value }) {
                player.state.value.position in 4.0..6.0
            }
            // Seeking and changing speed can reposition the audio device clock by one buffer.
            // Let it settle before measuring subtitle attachment itself.
            Thread.sleep(600)
            val before = player.state.value.position
            val entry = player.property("playlist/0/id")
            assertTrue(player.addLocalSubtitle(subtitle, 123L, "Online EN", "en"))
            waitFor(message = { "subtitle absent: " + player.state.value }) {
                player.state.value.subtitles.any { it.label.contains("Online EN") }
            }
            assertTrue(player.state.value.paused)
            assertEquals(before, player.state.value.position, .25)
            assertEquals(entry, player.property("playlist/0/id"))
            assertEquals(1.5, player.state.value.speed)
            player.load(MpvStream(clip.toString()), token = 124L)
            assertFalse(player.addLocalSubtitle(subtitle, 123L, "Stale"))
            waitFor(message = { "replacement not loaded" }) { player.state.value.loaded && !player.state.value.loading }
            assertFalse(player.addLocalSubtitle(subtitle, 123L, "Stale"))
            assertFalse(player.state.value.subtitles.any { it.label.contains("Stale") })
        }
    }

    @Test
    fun subtitleTimingUpdatesActualCueTimeAndIsIsolatedByTrackAndMedia() {
        // A seekable synthetic Y4M video provides an actual subtitle clock without ffmpeg or a display.
        val clip = directory.resolve("timing.y4m")
        Files.newOutputStream(clip).use { output ->
            output.write("YUV4MPEG2 W96 H64 F10:1 Ip A1:1 C420jpeg\n".toByteArray())
            val frame = ByteArray(96 * 64 + 96 * 64 / 2) { 128.toByte() }
            repeat(100) { output.write("FRAME\n".toByteArray()); output.write(frame) }
        }
        val first = Files.writeString(directory.resolve("first.srt"),
            "1\n00:00:01,000 --> 00:00:02,000\nTimed cue\n")
        val second = Files.writeString(directory.resolve("second.ass"), """
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 96
            PlayResY: 64
            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,12,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,1,0,2,10,10,10,1
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,ASS cue
        """.trimIndent())
        MpvPlayer(library(), options = mapOf("pause" to "yes", "keep-open" to "yes")).use { player ->
            player.load(MpvStream(clip.toString()), token = 51L)
            waitFor(message = { "initial load failed: " + player.state.value }) { player.state.value.loaded && !player.state.value.loading }
            player.setSpeed(1.5)
            player.setPaused(true)
            waitFor(message = { "pause/speed not set" }) { player.state.value.paused && player.state.value.speed == 1.5 }
            val firstId = requireNotNull(player.addLocalSubtitleTrack(first, 51L, "First"))
            fun seekCue(time: Double, expected: String?) {
                player.command("seek", time.toString(), "absolute+exact")
                waitFor(message = { "seek failed " + player.state.value }) { kotlin.math.abs(player.state.value.position - time) <= .15 }
                waitFor(4_000, message = { "cue at $time: " + player.property("sub-text") }) {
                    val actual = player.property("sub-text").orEmpty()
                    if (expected == null) actual.isBlank() else expected in actual
                }
            }
            seekCue(1.5, "Timed cue")
            val entry = player.property("playlist/0/id")
            val held = player.state.value.position
            assertEquals(500L, player.adjustSubtitleDelay(51L, firstId, 500L))
            assertEquals(1000L, player.adjustSubtitleDelay(51L, firstId, 500L))
            assertEquals(1.0, player.property("sub-delay")!!.toDouble(), .01)
            assertEquals(entry, player.property("playlist/0/id"))
            assertTrue(player.state.value.paused)
            assertEquals(held, player.state.value.position, .15)
            assertEquals(1.5, player.state.value.speed)
            seekCue(1.5, null)
            seekCue(2.5, "Timed cue")
            assertEquals(0L, player.adjustSubtitleDelay(51L, firstId, null))
            assertEquals(-500L, player.adjustSubtitleDelay(51L, firstId, -500L))
            // The app validates the shifted timeline under the native lock. Rejection changes nothing.
            assertThrows(IllegalArgumentException::class.java) {
                player.adjustSubtitleDelay(51L, firstId, -2000L) { target ->
                    assertEquals(-2500L, target)
                    throw IllegalArgumentException("all cues removed")
                }
            }
            assertEquals(-.5, player.property("sub-delay")!!.toDouble(), .01)
            assertEquals(entry, player.property("playlist/0/id"))
            seekCue(.7, "Timed cue")
            seekCue(1.7, null)
            val secondId = requireNotNull(player.addLocalSubtitleTrack(second, 51L, "Second"))
            assertTrue(secondId != firstId)
            assertEquals(0.0, player.property("sub-delay")!!.toDouble(), .01)
            seekCue(1.5, "ASS cue")
            assertEquals(100L, player.adjustSubtitleDelay(51L, secondId, 100L))
            assertTrue(player.selectSubtitle(firstId, 51L))
            assertEquals(-.5, player.property("sub-delay")!!.toDouble(), .01)
            assertEquals(null, player.adjustSubtitleDelay(51L, secondId, 500L))
            assertTrue(player.selectSubtitle(null, 51L))
            assertEquals(0.0, player.property("sub-delay")!!.toDouble(), .01)
            assertTrue(player.selectSubtitle(secondId, 51L))
            assertEquals(.1, player.property("sub-delay")!!.toDouble(), .01)
            player.load(MpvStream(clip.toString()), token = 52L)
            assertEquals(null, player.adjustSubtitleDelay(51L, secondId, 500L))
            waitFor(message = { "replacement load failed" }) { player.state.value.loaded && !player.state.value.loading }
            assertEquals(0.0, player.property("sub-delay")!!.toDouble(), .01)
            assertFalse(player.selectSubtitle(secondId, 51L))
            assertEquals(null, player.adjustSubtitleDelay(52L, secondId, 500L))
        }
    }

    @Test
    fun `a generated stream loads plays pauses and seeks`() {
        val library = library()
        // Played from a file, not a live lavfi source: that is not seekable, and libmpv 0.37 answers a seek on it by
        // restarting the demuxer, which lands at the end of the stream.
        val clip = audioClip(30)
        MpvPlayer(library).use { player ->
            player.load(MpvStream(clip.toString(), title = "测试"))
            waitFor(message = { "not loaded: ${player.state.value}" }) { player.state.value.loaded }
            waitFor(message = { "no duration: ${player.state.value}" }) { player.state.value.duration > 29 }
            waitFor(message = { "not playing: ${player.state.value}" }) { player.state.value.position > 0.3 }
            player.setPaused(true)
            waitFor(message = { "not paused" }) { player.state.value.paused }
            val held = player.state.value.position
            Thread.sleep(400)
            assertEquals(held, player.state.value.position, .05, "paused playback kept moving")
            player.seek(20.0)
            waitFor(message = { "seek ignored: ${player.state.value}" }) { player.state.value.position in 19.5..21.0 }
            player.setSpeed(1.5)
            player.setVolume(40)
            waitFor(message = { "controls ignored: ${player.state.value}" }) {
                player.state.value.speed == 1.5 && player.state.value.volume == 40
            }
            assertEquals("测试", player.property("media-title"))
        }
    }

    @Test
    fun `headers reach the server and a start position is honoured`() {
        val library = library()
        val clip = Files.readAllBytes(audioClip(6))
        val seen = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/clip.wav") { exchange ->
                seen += "${exchange.requestHeaders.getFirst("Referer")}|${exchange.requestHeaders.getFirst("User-Agent")}"
                if (exchange.requestHeaders.getFirst("Referer") != "https://site.invalid/") {
                    exchange.sendResponseHeaders(403, -1); exchange.close(); return@createContext
                }
                // Range requests are answered with the whole body; mpv copes.
                exchange.responseHeaders.add("Content-Type", "audio/wav")
                exchange.sendResponseHeaders(200, clip.size.toLong())
                exchange.responseBody.use { it.write(clip) }
            }
            start()
        }
        try {
            MpvPlayer(library).use { player ->
                val url = "http://127.0.0.1:${server.address.port}/clip.wav"
                player.load(MpvStream(url, mapOf("Referer" to "https://site.invalid/", "User-Agent" to "KototoroTest/1"),
                    startSeconds = 3.0))
                waitFor(message = { "not loaded: ${player.state.value} $seen" }) { player.state.value.loaded }
                waitFor(message = { "start ignored: ${player.state.value}" }) { player.state.value.position >= 2.5 }
                assertTrue(seen.all { it == "https://site.invalid/|KototoroTest/1" }, seen.toString())
                // Without the header the site refuses and the player reports it instead of hanging.
                player.load(MpvStream(url))
                waitFor(message = { "no error: ${player.state.value}" }) { player.state.value.error != null }
                assertNotNull(player.state.value.error)
            }
        } finally {
            server.stop(0)
        }
    }
    @Test
    fun `enhancement presets unpack the bundled shaders and reach mpv's shader list`() {
        val shaders = MpvShaderLibrary(directory.resolve("shaders"))
        for (mode in MpvEnhancementMode.entries) {
            val files = shaders.files(MpvEnhancement(mode))
            assertEquals(mode.shaders.size, files.size)
            files.forEach { assertTrue(Files.size(it) > 500, it.toString()) }
        }
        // FSR's sharpness follows Android's slider: 2 × (1 − value) stops.
        val sharp = shaders.files(MpvEnhancement(MpvEnhancementMode.FSR, 1f)).single()
        val soft = shaders.files(MpvEnhancement(MpvEnhancementMode.FSR, 0.5f)).single()
        assertTrue(Files.readString(sharp).contains("#define SHARPNESS 0.00"))
        assertTrue(Files.readString(soft).contains("#define SHARPNESS 1.00"))
        MpvPlayer(library()).use { player ->
            val quality = shaders.files(MpvEnhancement(MpvEnhancementMode.ANIME4K_QUALITY))
            player.setShaders(quality)
            // A path list is written with the platform separator and read back comma separated.
            val readBack = player.property("glsl-shaders").orEmpty()
                .split(",", java.io.File.pathSeparator).filter(String::isNotEmpty)
            assertEquals(quality.map { it.toAbsolutePath().toString() }, readBack)
            player.setShaders(emptyList())
            assertEquals("", player.property("glsl-shaders"))
        }
    }
    @Test
    fun `Anime4K image presets render offscreen at their scale and change the picture`() {
        // The preset encodes through mpv's gpu filter, which creates a real GL/Vulkan context: a display is required
        // (Xvfb is enough), and without one mpv writes no frame at all.
        assumeFalse(java.awt.GraphicsEnvironment.isHeadless(), "no display for mpv's gpu filter")
        val library = library()
        val input = directory.resolve("page.png")
        val source = java.awt.image.BufferedImage(120, 180, java.awt.image.BufferedImage.TYPE_INT_RGB)
        source.createGraphics().apply {
            color = java.awt.Color.WHITE; fillRect(0, 0, 120, 180)
            color = java.awt.Color.BLACK; drawOval(10, 10, 100, 150); drawLine(0, 0, 119, 179); dispose()
        }
        javax.imageio.ImageIO.write(source, "png", input.toFile())
        val enhancer = MpvImageEnhancer(library, MpvShaderLibrary(directory.resolve("shaders")))
        val plain = directory.resolve("plain.png")
        // Reference: the same offscreen path without shaders (bilinear-ish scaling only).
        enhancer.enhance(input, plain, 240, 360, emptyList())
        val reference = javax.imageio.ImageIO.read(plain.toFile())
        // The white page itself, not an empty frame read back before the picture reached the output.
        assertTrue((reference.getRGB(120, 40) and 0xFF) > 200, "reference ${describe(reference)}")
        for (preset in Anime4KImagePreset.entries) {
            val output = directory.resolve("${preset.name}.png")
            val started = System.nanoTime()
            enhancer.enhance(input, output, 120, 180, preset)
            val image = javax.imageio.ImageIO.read(output.toFile())
            println("${preset.name} ${describe(image)}")
            assertEquals(120 * preset.scale, image.width, preset.name)
            assertEquals(180 * preset.scale, image.height, preset.name)
            assertTrue((image.getRGB(image.width / 2, image.height / 9) and 0xFF) > 200,
                "${preset.name} ${describe(image)}")
            if (preset.scale == 2) {
                var different = 0
                for (x in 0 until 240 step 3) for (y in 0 until 360 step 3) if (image.getRGB(x, y) != reference.getRGB(x, y)) different++
                assertTrue(different > 100, "${preset.name} looks like plain scaling ($different)")
            }
            println("${preset.name} ${(System.nanoTime() - started) / 1_000_000} ms")
        }
    }

    /** Enough to tell an empty, upside-down or misplaced frame apart from the white page with its black strokes. */
    private fun describe(image: java.awt.image.BufferedImage): String {
        var sum = 0L
        for (x in 0 until image.width) for (y in 0 until image.height) sum += image.getRGB(x, y) and 0xFF
        val mean = sum / (image.width.toLong() * image.height)
        val x = image.width / 2
        val top = image.height / 9
        return "${image.width}x${image.height} type=${image.type} mean=$mean " +
            "top=${Integer.toHexString(image.getRGB(x, top))} mirrored=${Integer.toHexString(image.getRGB(x, image.height - 1 - top))}"
    }
}
