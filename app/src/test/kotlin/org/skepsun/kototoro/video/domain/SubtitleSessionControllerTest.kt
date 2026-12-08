package org.skepsun.kototoro.video.domain

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SubtitleSessionControllerTest {
    @Test
    fun `embedded and external tracks remain distinct`() {
        val controller = DefaultSubtitleSessionController { SubtitleSelectionResult.Selected }
        val embedded = subtitle("embedded", SubtitleOrigin.EMBEDDED)
        val external = subtitle("external", SubtitleOrigin.CLOUDSTREAM_EXTERNAL)

        controller.updateEmbeddedTracks(listOf(embedded))
        controller.updateExternalTracks(listOf(external, external))

        assertEquals(listOf(embedded, external), controller.state.value.tracks)
        assertEquals(SubtitleOrigin.EMBEDDED, controller.state.value.tracks.first().origin)
    }

    @Test
    fun `selection publishes pending state before playback finishes`() = runTest {
        val allowSelection = CompletableDeferred<Unit>()
        val controller = DefaultSubtitleSessionController {
            allowSelection.await()
            SubtitleSelectionResult.Selected
        }
        val external = subtitle("late", SubtitleOrigin.CLOUDSTREAM_EXTERNAL)
        controller.updateExternalTracks(listOf(external))

        val selection = async { controller.select(external.id) }
        runCurrent()

        assertEquals(external.id, controller.state.value.pendingTrackId)
        assertNull(controller.state.value.selectedTrackId)
        allowSelection.complete(Unit)
        selection.await()
        assertEquals(external.id, controller.state.value.selectedTrackId)
        assertNull(controller.state.value.pendingTrackId)
    }

    @Test
    fun `late catalog update does not select or reload by itself`() {
        var selectionCount = 0
        val controller = DefaultSubtitleSessionController {
            selectionCount++
            SubtitleSelectionResult.Selected
        }

        controller.updateExternalTracks(listOf(subtitle("late", SubtitleOrigin.CLOUDSTREAM_EXTERNAL)))

        assertEquals(0, selectionCount)
        assertNull(controller.state.value.selectedTrackId)
    }

    @Test
    fun `player track refresh does not clear a different pending selection`() = runTest {
        val allowSelection = CompletableDeferred<Unit>()
        val controller = DefaultSubtitleSessionController {
            allowSelection.await()
            SubtitleSelectionResult.Selected
        }
        val current = subtitle("current", SubtitleOrigin.EMBEDDED)
        val late = subtitle("late", SubtitleOrigin.CLOUDSTREAM_EXTERNAL)
        controller.updateEmbeddedTracks(listOf(current))
        controller.updateExternalTracks(listOf(late))

        val selection = async { controller.select(late.id) }
        runCurrent()
        controller.updateSelection(current.id)

        assertEquals(late.id, controller.state.value.pendingTrackId)
        assertEquals(current.id, controller.state.value.selectedTrackId)
        allowSelection.complete(Unit)
        selection.await()
    }

    @Test
    fun `failed selection clears pending and exposes error`() = runTest {
        val controller = DefaultSubtitleSessionController {
            SubtitleSelectionResult.Failed("reload failed")
        }
        val external = subtitle("failed", SubtitleOrigin.ANIYOMI_EXTERNAL)
        controller.updateExternalTracks(listOf(external))

        controller.select(external.id)

        assertNull(controller.state.value.pendingTrackId)
        assertNull(controller.state.value.selectedTrackId)
        assertEquals("reload failed", controller.state.value.error)
    }

    @Test
    fun `external tracks are deduplicated by URL and language while distinct URLs are preserved`() {
        val controller = DefaultSubtitleSessionController { SubtitleSelectionResult.Selected }
        val urlA = mockUri("https://cdn-a.example/sub/track.ass")
        val urlB = mockUri("https://cdn-b.example/sub/track.ass")
        val first = subtitle("sub:1", SubtitleOrigin.CLOUDSTREAM_EXTERNAL, uri = urlA, label = "English", lang = "English")
        val duplicate = subtitle("sub:2", SubtitleOrigin.ANIYOMI_EXTERNAL, uri = urlA, label = "English", lang = "english")
        val mirror = subtitle("sub:3", SubtitleOrigin.CLOUDSTREAM_EXTERNAL, uri = urlB, label = "English", lang = "English")

        controller.updateExternalTracks(listOf(first, duplicate, mirror))

        assertEquals(listOf(first, mirror), controller.state.value.tracks)
    }

    @Test
    fun `buildSubtitleDisplayNames disambiguates distinct URLs sharing the same label`() {
        val mirrorA = subtitle(
            "sub:1",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-a.example/sub/eng_3.ass"),
            label = "English (Full)",
        )
        val mirrorB = subtitle(
            "sub:2",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-b.example/sub/eng_3.ass"),
            label = "English (Full)",
        )
        val unique = subtitle(
            "sub:3",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-a.example/sub/dub.srt"),
            label = "English (Dubtitle)",
        )

        assertEquals(
            listOf(
                "English (Full) · cdn-a.example · External",
                "English (Full) · cdn-b.example · External",
                "English (Dubtitle) · External",
            ),
            buildSubtitleDisplayNames(listOf(mirrorA, mirrorB, unique), "Embedded", "External"),
        )
    }

    private fun mockUri(value: String): Uri = mockk {
        every { this@mockk.toString() } returns value
    }

    private fun subtitle(
        id: String,
        origin: SubtitleOrigin,
        uri: Uri? = null,
        label: String = id,
        lang: String = "en",
    ) = PlaybackSubtitle(
        id = id,
        uri = uri,
        label = label,
        languageTag = lang,
        origin = origin,
        mimeType = null,
        headers = emptyMap(),
    )
}
