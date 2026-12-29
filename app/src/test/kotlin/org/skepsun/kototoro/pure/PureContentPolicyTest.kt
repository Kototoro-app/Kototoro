package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.backups.external.ExternalBackupApp
import org.skepsun.kototoro.backups.external.ExternalBackupContentRecord
import org.skepsun.kototoro.backups.external.ExternalBackupFavoriteCategoryRecord
import org.skepsun.kototoro.backups.external.ExternalBackupPayload
import org.skepsun.kototoro.backups.external.onlySupportedBy
import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.core.edition.PureWorkClassifier
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite

class PureContentPolicyTest {

    @Test
    fun `ecosystems Pure cannot run are rejected by key, whatever type is stored`() {
        for (source in listOf(
            "ANIYOMI_1", "CLOUDSTREAM_a", "IREADER_1", "TSUNDOKU_1", "JSON_LEGADO_1", "JSON_LEGADO_M_1",
            "JSON_TVBOX_1", "JSON_LNREADER_1", "JSON_JS_1", "LOCAL_NOVEL", "LOCAL_VIDEO", "TRACKING_TMDB_1",
        )) {
            for (type in listOf(null, "MANGA", "VIDEO")) {
                assertFalse(PureContentPolicy.isSupported(source, type), "$source/$type")
            }
        }
    }

    @Test
    fun `Mihon and local manga are always kept`() {
        assertTrue(PureContentPolicy.isSupported("LOCAL"))
        assertTrue(PureContentPolicy.isSupported("MIHON_1"))
        assertTrue(PureContentPolicy.isSupported("MIHON_1", "OTHER"))
    }

    @Test
    fun `uninstalled parser sources are judged by a known type and kept without one`() {
        for (type in listOf(null, "OTHER", "SOMETHING_NEW", "MANGA", "HENTAI_MANGA", "COMICS", "IMAGE_SET")) {
            assertTrue(PureContentPolicy.isSupported("SOME_PARSER", type), "$type")
        }
        for (type in listOf("NOVEL", "HENTAI_NOVEL", "VIDEO", "HENTAI_VIDEO")) {
            assertFalse(PureContentPolicy.isSupported("SOME_PARSER", type), type)
            assertFalse(PureContentPolicy.isSupported("SOME_PARSER", null, recordedType = type), type)
        }
    }

    @Test
    fun `an installed parser source wins over stored types`() {
        val installed = mapOf("NOVELS" to ContentType.NOVEL, "COMICS" to ContentType.MANGA)
        val classifier = PureWorkClassifier(mapOf("GONE" to "VIDEO"), installed::get)
        assertFalse(classifier.isSupported("NOVELS"))
        assertTrue(classifier.isSupported("COMICS", "NOVEL"))
        assertFalse(classifier.isSupported("GONE"))
        assertTrue(classifier.isSupported("GONE", "MANGA"))
        assertTrue(classifier.isSupported("UNKNOWN_PARSER"))
    }

    @Test
    fun `another app's backup keeps only manga records and categories`() {
        val payload = ExternalBackupPayload(
            records = listOf(record("ANIYOMI_1", ContentType.VIDEO), record("MIHON_1", ContentType.MANGA)),
            favoriteCategories = listOf(
                ExternalBackupFavoriteCategoryRecord("Anime", 0, 1, isAnime = true),
                ExternalBackupFavoriteCategoryRecord("Manga", 0, 2),
            ),
        )
        val result = payload.onlySupportedBy(PureWorkClassifier { null })
        assertEquals(listOf("MIHON_1"), result.records.map { it.sourceName })
        assertEquals(listOf("Manga"), result.favoriteCategories.map { it.name })
    }

    @Test
    fun `scrobbler allowlist keeps manga trackers and rejects video-only trackers`() {
        assertFalse(PureContentPolicy.isSupportedScrobbler(PublicTrackingSite.TMDB.id))
        assertFalse(PureContentPolicy.isSupportedScrobbler(PublicTrackingSite.SIMKL.id))
        for (site in PublicTrackingSite.entries) {
            assertEquals(site.supports("MANGA"), PureContentPolicy.isSupportedScrobbler(site.id), site.name)
        }
        assertTrue(PureContentPolicy.isSupportedScrobbler(999))
    }

    private fun PureWorkClassifier(installed: (String) -> ContentType?) = PureWorkClassifier(emptyMap(), installed)

    private fun record(source: String, type: ContentType) = ExternalBackupContentRecord(
        app = ExternalBackupApp.entries.first(), sourceName = source, contentType = type, url = "/1", title = "t",
        authors = null, description = null, tags = emptyList(), coverUrl = null, publicUrl = "", state = null,
        isFavorite = true, favoriteTimestamp = 1, favoriteCategoryOrders = emptyList(), chaptersCount = 0,
        readEntriesCount = 0, progressPercent = null, historyChapterUrl = null, historyTimestamp = null,
    )
}
