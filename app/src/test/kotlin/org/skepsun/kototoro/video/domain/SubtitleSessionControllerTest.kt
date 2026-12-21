package org.skepsun.kototoro.video.domain

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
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
        assertEquals(SubtitleSelectionResult.Selected, selection.await())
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
    fun `cancelled selection clears pending while preserving current selection`() = runTest {
        val allowSelection = CompletableDeferred<Unit>()
        val controller = DefaultSubtitleSessionController {
            allowSelection.await()
            SubtitleSelectionResult.Selected
        }
        val current = subtitle("current", SubtitleOrigin.EMBEDDED)
        val late = subtitle("late", SubtitleOrigin.CLOUDSTREAM_EXTERNAL)
        controller.updateEmbeddedTracks(listOf(current))
        controller.updateExternalTracks(listOf(late))
        controller.updateSelection(current.id)

        val selection = async { controller.select(late.id) }
        runCurrent()
        assertEquals(late.id, controller.state.value.pendingTrackId)

        selection.cancelAndJoin()

        assertNull(controller.state.value.pendingTrackId)
        assertEquals(current.id, controller.state.value.selectedTrackId)
    }

    @Test
    fun `failed selection clears pending and exposes error`() = runTest {
        val controller = DefaultSubtitleSessionController {
            SubtitleSelectionResult.Failed("reload failed")
        }
        val external = subtitle("failed", SubtitleOrigin.ANIYOMI_EXTERNAL)
        controller.updateExternalTracks(listOf(external))

        val result = controller.select(external.id)

        assertEquals(SubtitleSelectionResult.Failed("reload failed"), result)
        assertNull(controller.state.value.pendingTrackId)
        assertNull(controller.state.value.selectedTrackId)
        assertEquals("reload failed", controller.state.value.error)
    }

    @Test
    fun `missing track selection returns failure`() = runTest {
        val controller = DefaultSubtitleSessionController { SubtitleSelectionResult.Selected }

        val result = controller.select("missing")

        assertEquals(SubtitleSelectionResult.Failed("Subtitle track is no longer available"), result)
        assertNull(controller.state.value.pendingTrackId)
        assertEquals("Subtitle track is no longer available", controller.state.value.error)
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

    @Test
    fun `buildSubtitleDisplayNames prefers playback line names and trims redundant common suffix`() {
        val line1Sub = subtitle(
            "sub:1",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-a.example/sub/eng_3.ass"),
            label = "English (Full)",
            sourceLineKey = "https://line1.example/master.m3u8",
            sourceLineLabel = "FlixCloud HD 1 [DUB]",
        )
        val line2Sub = subtitle(
            "sub:2",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-b.example/sub/eng_3.ass"),
            label = "English (Full)",
            sourceLineKey = "https://line2.example/master.m3u8",
            sourceLineLabel = "FlixCloud HD 2 [DUB]",
        )
        val unique = subtitle(
            "sub:3",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-a.example/sub/dub.srt"),
            label = "English (Dubtitle)",
            sourceLineKey = "https://line1.example/master.m3u8",
            sourceLineLabel = "FlixCloud HD 1 [DUB]",
        )

        assertEquals(
            listOf(
                "English (Full) · FlixCloud HD 1 · External",
                "English (Full) · FlixCloud HD 2 · External",
                "English (Dubtitle) · External",
            ),
            buildSubtitleDisplayNames(listOf(line1Sub, line2Sub, unique), "Embedded", "External"),
        )
    }

    @Test
    fun `active playback line subtitles are ordered first and selection survives line switch`() = runTest {
        val controller = DefaultSubtitleSessionController { SubtitleSelectionResult.Selected }
        val embedded = subtitle("emb:1", SubtitleOrigin.EMBEDDED, label = "Japanese")
        val line1Sub = subtitle(
            "sub:1",
            SubtitleOrigin.ANIYOMI_EXTERNAL,
            uri = mockUri("https://line1.example/en.ass"),
            label = "English",
            sourceLineKey = "https://line1.example/video.m3u8",
            sourceLineLabel = "Server 1",
        )
        val line2Sub = subtitle(
            "sub:2",
            SubtitleOrigin.ANIYOMI_EXTERNAL,
            uri = mockUri("https://line2.example/en.ass"),
            label = "English",
            sourceLineKey = "https://line2.example/video.m3u8",
            sourceLineLabel = "Server 2",
        )
        controller.updateEmbeddedTracks(listOf(embedded))
        controller.updateExternalTracks(listOf(line1Sub, line2Sub))
        controller.setActivePlaybackLine("https://line1.example/video.m3u8")
        controller.select(line2Sub.id)

        assertEquals(listOf(embedded, line1Sub, line2Sub), controller.state.value.tracks)
        assertEquals(line2Sub.id, controller.state.value.selectedTrackId)

        controller.setActivePlaybackLine("https://line2.example/video.m3u8")

        assertEquals(listOf(embedded, line2Sub, line1Sub), controller.state.value.tracks)
        assertEquals(line2Sub.id, controller.state.value.selectedTrackId)
    }

    @Test
    fun `mergeLocalSubtitleTracks keeps local tracks across catalog updates and overrides duplicates`() {
        val remote = subtitle(
            "sub:1",
            SubtitleOrigin.ANIYOMI_EXTERNAL,
            uri = mockUri("https://cdn.example/en.vtt"),
            label = "English",
        )
        val local = subtitle(
            "local:1",
            SubtitleOrigin.LOCAL_FILE,
            uri = mockUri("content://picker/local.vtt"),
            label = "local",
            lang = null,
        )
        val duplicateLocal = subtitle(
            "local:2",
            SubtitleOrigin.LOCAL_FILE,
            uri = mockUri("content://picker/local.vtt"),
            label = "local duplicate",
            lang = null,
        )

        assertEquals(
            listOf(remote, local),
            mergeLocalSubtitleTracks(listOf(remote), listOf(local, duplicateLocal)),
        )
        assertEquals(listOf(remote), mergeLocalSubtitleTracks(listOf(remote), emptyList()))

        val sameUrlLocal = subtitle(
            "local:3",
            SubtitleOrigin.LOCAL_FILE,
            uri = mockUri("https://cdn.example/en.vtt"),
            label = "English local",
            lang = "en",
        )
        assertEquals(
            listOf(sameUrlLocal),
            mergeLocalSubtitleTracks(listOf(remote), listOf(sameUrlLocal)),
        )

        val discoveredLocal = subtitle(
            "local:discovered",
            SubtitleOrigin.LOCAL_FILE,
            uri = mockUri("content://picker/episode-en.vtt"),
            label = "Episode English",
            lang = "en",
        )
        assertEquals(
            listOf(remote, discoveredLocal, local),
            mergeLocalSubtitleTracks(listOf(remote, discoveredLocal), listOf(local)),
        )
    }

    @Test
    fun `buildSubtitleDisplayNames labels local files with local origin`() {
        val embedded = subtitle("emb:1", SubtitleOrigin.EMBEDDED, label = "Japanese", lang = "ja")
        val external = subtitle(
            "sub:1",
            SubtitleOrigin.ANIYOMI_EXTERNAL,
            uri = mockUri("https://cdn.example/en.vtt"),
            label = "English",
        )
        val local = subtitle(
            "local:1",
            SubtitleOrigin.LOCAL_FILE,
            uri = mockUri("content://picker/local.vtt"),
            label = "local",
            lang = null,
        )

        assertEquals(
            listOf("Japanese · Embedded", "English · External", "local · Local file"),
            buildSubtitleDisplayNames(
                listOf(embedded, external, local),
                embeddedOriginLabel = "Embedded",
                externalOriginLabel = "External",
                localOriginLabel = "Local file",
            ),
        )
    }

    @Test
    fun `resolveSubtitleLineByUniqueHost binds only deterministic host matches and does not guess`() {
        val sameHostSub = subtitle(
            "sub:1",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://server1.example/subs/en.vtt"),
            label = "English",
        )
        val unrelatedCdnSub = subtitle(
            "sub:2",
            SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
            uri = mockUri("https://cdn-only.example/subs/en.ass"),
            label = "English",
        )
        val lines = listOf(
            "https://server1.example/stream/master.m3u8" to "Server 1",
            "https://server2.example/stream/master.m3u8" to "Server 2",
        )

        val resolved = resolveSubtitleLineByUniqueHost(listOf(sameHostSub, unrelatedCdnSub), lines)

        assertEquals("Server 1", resolved[0].sourceLineLabel)
        assertEquals("https://server1.example/stream/master.m3u8", resolved[0].sourceLineKey)
        assertNull(resolved[1].sourceLineLabel)
        assertNull(resolved[1].sourceLineKey)
    }

    private fun mockUri(value: String): Uri = mockk {
        every { this@mockk.toString() } returns value
    }

    private fun subtitle(
        id: String,
        origin: SubtitleOrigin,
        uri: Uri? = null,
        label: String = id,
        lang: String? = "en",
        sourceLineKey: String? = null,
        sourceLineLabel: String? = null,
    ) = PlaybackSubtitle(
        id = id,
        uri = uri,
        label = label,
        languageTag = lang,
        origin = origin,
        mimeType = null,
        headers = emptyMap(),
        sourceLineKey = sourceLineKey,
        sourceLineLabel = sourceLineLabel,
    )
}
