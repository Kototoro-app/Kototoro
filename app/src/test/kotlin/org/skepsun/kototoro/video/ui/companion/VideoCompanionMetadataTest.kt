package org.skepsun.kototoro.video.ui.companion

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VideoCompanionMetadataTest {
    @Test
    fun snapshotsReuseImmutableCatalogUntilEveryRelevantInputChanges() {
        val chapters = listOf("one", "two")
        val fallback = listOf("fallback")
        val catalog = Any()
        val cache = CompanionMetadataCache()
        var builds = 0
        fun resolve(
            rows: Any = chapters,
            fallbackRows: Any? = fallback,
            streams: Any = catalog,
            generation: Long = 1L,
            episodeId: Long? = 1L,
            streamIndex: Int = 0,
            contentTitle: String? = "Work",
            intentTitle: String? = "Intent title",
            config: Int = 1,
            locator: String? = null,
            sourceLocator: String? = null,
        ) = cache.resolve(
            CompanionMetadataInputs(rows, fallbackRows, streams, generation, episodeId, streamIndex, contentTitle, intentTitle, config, locator, sourceLocator),
        ) { revision ->
            builds++
            CompanionMetadata(revision, "Title", "Episode", listOf(CompanionEpisode(1, "One")), listOf("720p"))
        }
        val initial = resolve()
        repeat(500) {
            val cached = resolve()
            assertSame(initial, cached)
            assertSame(initial.episodes, cached.episodes)
            assertSame(initial.streams, cached.streams)
        }
        assertEquals(1, builds)
        // Same labels but an independently replaced source list must invalidate stale selection.
        val newChapters = chapters.toList()
        assertNotSame(chapters, newChapters)
        assertNotEquals(initial.revision, resolve(rows = newChapters).revision)
        assertEquals(2, builds)
        assertNotEquals(initial.revision, resolve(fallbackRows = ArrayList(fallback)).revision)
        assertNotEquals(initial.revision, resolve(streams = Any()).revision)
        assertNotEquals(initial.revision, resolve(generation = 2L).revision)
        assertNotEquals(initial.revision, resolve(episodeId = 2L).revision)
        assertNotEquals(initial.revision, resolve(streamIndex = 1).revision)
        assertNotEquals(initial.revision, resolve(contentTitle = "Changed").revision)
        assertNotEquals(initial.revision, resolve(intentTitle = "Changed").revision)
        assertNotEquals(initial.revision, resolve(config = 2).revision)
        assertNotEquals(initial.revision, resolve(locator = "private/relative/media").revision)
        assertNotEquals(initial.revision, resolve(sourceLocator = "other/path").revision)
        val latest = resolve()
        assertSame(latest, resolve())
        cache.clear()
        assertNotEquals(latest.revision, resolve().revision)
    }

    @Test
    fun displayLabelsRejectSensitiveUrlsPathsAndExplicitLocatorsWithoutDiscardingNormalNames() {
        listOf(
            "https://api.invalid/video?token=secret",
            "Mirror - http://cdn.invalid/signed.mp4",
            "content://internal/private",
            "file:/private/cache/media",
            "/storage/emulated/0/private.mp4",
            "C:\\Users\\me\\video.mp4",
            "\\\\server\\private.mp4",
            "//host.invalid/video?auth=secret",
            "magnet:?xt=urn:private",
            "blob:private",
            "https:%zz",
        ).forEach { assertNull(safeCompanionMetadataLabel(it), it) }
        assertNull(safeCompanionMetadataLabel("private/relative/media", "private/relative/media"))
        assertNull(safeCompanionMetadataLabel("  "))
        assertNull(safeCompanionMetadataLabel(null))
        assertEquals("A/B", safeCompanionMetadataLabel("A/B"))
        assertEquals("Episode 254 – 夜明け", safeCompanionMetadataLabel("Episode 254 – 夜明け"))
        assertEquals("720p", safeCompanionMetadataLabel("720p", ""))
        assertEquals("Episode 1", safeCompanionMetadataLabel("Episode 1", "1"))
        assertEquals("The show", safeCompanionMetadataLabel(" The show ", "https://api.invalid"))
    }
}
