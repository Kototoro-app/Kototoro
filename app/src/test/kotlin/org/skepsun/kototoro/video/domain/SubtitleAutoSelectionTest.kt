package org.skepsun.kototoro.video.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtitleAutoSelectionTest {
    private val spanish = subtitle("es", "Spanish")
    private val english = subtitle("en", "English")
    private val english2 = subtitle("en2", "English")

    @Test
    fun `subtitle arriving after the video is chosen by system language`() {
        assertEquals(english, late(listOf(spanish, english)))
    }

    @Test
    fun `nothing is loaded without a matching language`() {
        assertNull(late(listOf(spanish)))
    }

    @Test
    fun `current or pending selection is never replaced`() {
        assertNull(late(listOf(spanish, english), selectedId = spanish.id))
        assertNull(late(listOf(spanish, english), pendingId = spanish.id))
    }

    @Test
    fun `preferred subtitle already loaded with the media needs no reload`() {
        assertNull(late(listOf(english, english2), loadedIds = setOf(english.id)))
        assertNull(late(listOf(english.copy(origin = SubtitleOrigin.EMBEDDED), english2)))
    }

    @Test
    fun `failed subtitle is skipped in favour of a late one`() {
        assertEquals(
            english2,
            late(listOf(english, english2), loadedIds = setOf(english.id), failedIds = setOf(english.id)),
        )
        assertNull(late(listOf(english), failedIds = setOf(english.id)))
    }

    @Test
    fun `manual choice survives a stream switch by id then by language or title`() {
        val tracks = listOf(english, english2, spanish)

        assertEquals(english2, preferred(tracks, SubtitleTraits(english2.id, "English", "English")))
        assertEquals(spanish, preferred(tracks, SubtitleTraits("gone", "spanish", null)))
        assertEquals(spanish, preferred(tracks, SubtitleTraits("gone", null, "SPANISH")))
    }

    @Test
    fun `missing manual choice falls back to system language`() {
        assertEquals(english, preferred(listOf(spanish, english), SubtitleTraits("gone", "French", "French")))
        assertEquals(english, preferred(listOf(spanish, english), null))
        // Tracks without language or title must not match an equally empty choice.
        val unnamed = subtitle("none", "").copy(languageTag = null)
        assertNull(preferred(listOf(unnamed), SubtitleTraits("gone", null, null)))
    }

    @Test
    fun `reloaded subtitle is kept over the automatic choice`() {
        assertTrue(keepsReloaded(manualId = null))
        assertTrue(keepsReloaded(manualId = "reloaded"))
        assertTrue(keepsReloaded(manualId = "from another episode"))
    }

    @Test
    fun `reloaded subtitle gives way to a newer manual choice`() {
        assertFalse(keepsReloaded(manualId = null, turnedOff = true))
        assertFalse(keepsReloaded(manualId = "other"))
    }

    @Test
    fun `without a reloaded subtitle the automatic choice runs`() {
        assertFalse(keepsReloaded(manualId = null, reloadedId = null))
        assertFalse(keepsReloaded(manualId = "gone", reloadedId = null))
    }

    private fun keepsReloaded(manualId: String?, turnedOff: Boolean = false, reloadedId: String? = "reloaded") =
        keepsReloadedSubtitle(reloadedId, turnedOff, manualId, availableIds = setOf("reloaded", "other"))

    private fun late(
        tracks: List<PlaybackSubtitle>,
        loadedIds: Set<String> = emptySet(),
        failedIds: Set<String> = emptySet(),
        selectedId: String? = null,
        pendingId: String? = null,
    ) = findLateSubtitle(
        state = SubtitleSessionState(tracks, selectedTrackId = selectedId, pendingTrackId = pendingId),
        loadedIds = loadedIds,
        failedIds = failedIds,
        preferred = null,
        systemLanguage = "en",
    )

    private fun preferred(tracks: List<PlaybackSubtitle>, choice: SubtitleTraits?) =
        tracks.findPreferredSubtitle(choice, "en") { SubtitleTraits(it.id, it.languageTag, it.label) }

    private fun subtitle(id: String, label: String) = PlaybackSubtitle(
        id = id,
        uri = null,
        label = label,
        languageTag = label,
        origin = SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
        mimeType = null,
        headers = emptyMap(),
    )
}
