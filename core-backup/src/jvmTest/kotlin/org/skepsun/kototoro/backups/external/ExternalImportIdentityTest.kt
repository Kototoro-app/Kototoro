package org.skepsun.kototoro.backups.external

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentType

/**
 * #789: an imported work must land on the row the library already has for the same remote identity, instead of
 * creating a second one with the importer's own hash.
 */
class ExternalImportIdentityTest {

    private fun record(
        sourceName: String = "MIHON_123",
        url: String = "https://example.com/manga/one-piece",
        publicUrl: String = url,
    ) = ExternalBackupContentRecord(
        app = ExternalBackupApp.MIHON,
        sourceName = sourceName,
        contentType = ContentType.MANGA,
        url = url,
        title = "One Piece",
        authors = null,
        description = null,
        tags = emptyList(),
        coverUrl = null,
        publicUrl = publicUrl,
        state = null,
        isFavorite = true,
        favoriteTimestamp = 1_700_000_000_000L,
        favoriteCategoryOrders = emptyList(),
        chaptersCount = 0,
        readEntriesCount = 0,
        progressPercent = null,
        historyChapterUrl = null,
        historyTimestamp = null,
    )

    @Test
    fun `a work already in the library keeps its row`() {
        val imported = record()
        // The id the installed source gives the very same work (MihonModelRules.contentId, 64-bit seeded hash).
        val storedId = 4937961477870594848L
        val index = ExternalImportIdentity.Index.of(
            listOf(ExternalImportIdentity.StoredWork(storedId, "MIHON_123", imported.url, imported.publicUrl)),
        )

        assertEquals(storedId, ExternalImportIdentity.resolveId(imported, index))
        // Without the index the record keeps Android's original formula, so old backups still resolve to their rows.
        assertEquals(
            ExternalLibraryImport.generateContentId(imported),
            ExternalImportIdentity.resolveId(imported, ExternalImportIdentity.Index.EMPTY),
        )
    }

    @Test
    fun `the importer hash and the id from the source disagree, which is what the reconciliation repairs`() {
        val imported = record()
        assertEquals(283276069L, ExternalLibraryImport.generateContentId(imported))
        assertNotEquals(283276069L, 4937961477870594848L)
    }

    @Test
    fun `an installed source is matched on its public url too`() {
        val imported = record(url = "/manga/abc", publicUrl = "https://example.com/manga/abc")
        val storedId = 42L
        val index = ExternalImportIdentity.Index.of(
            listOf(ExternalImportIdentity.StoredWork(storedId, "MIHON_123", url = null, publicUrl = imported.publicUrl)),
        )

        assertEquals(storedId, ExternalImportIdentity.resolveId(imported, index))
    }

    @Test
    fun `exact url wins over another work's public url`() {
        val imported = record()
        val index = ExternalImportIdentity.Index.of(
            listOf(
                ExternalImportIdentity.StoredWork(900L, imported.sourceName, imported.url, imported.publicUrl),
                ExternalImportIdentity.StoredWork(300L, imported.sourceName, "/another-work", imported.url),
            ),
        )

        assertEquals(900L, ExternalImportIdentity.resolveId(imported, index))
    }

    @Test
    fun `a different source with the same url is not the same work`() {
        val imported = record()
        val index = ExternalImportIdentity.Index.of(
            listOf(ExternalImportIdentity.StoredWork(7L, "MIHON_999", imported.url, imported.publicUrl)),
        )

        assertEquals(ExternalLibraryImport.generateContentId(imported), ExternalImportIdentity.resolveId(imported, index))
    }

    @Test
    fun `the lowest id wins when the library already holds two rows for one identity`() {
        val imported = record()
        val index = ExternalImportIdentity.Index.of(
            listOf(
                ExternalImportIdentity.StoredWork(900L, "MIHON_123", imported.url, imported.publicUrl),
                ExternalImportIdentity.StoredWork(300L, "MIHON_123", imported.url, imported.publicUrl),
            ),
        )

        // Stable regardless of query order, so the same backup always lands on the same row.
        assertEquals(300L, ExternalImportIdentity.resolveId(imported, index))
    }

    @Test
    fun `an empty url never matches, so unrelated blank-url works stay apart`() {
        val a = record(url = "", publicUrl = "")
        val b = record(url = "", publicUrl = "")
        val index = ExternalImportIdentity.Index.of(listOf(ExternalImportIdentity.StoredWork(5L, "MIHON_123", "", "")))

        assertEquals(ExternalLibraryImport.generateContentId(a), ExternalImportIdentity.resolveId(a, index))
        assertEquals(ExternalImportIdentity.resolveId(a, index), ExternalImportIdentity.resolveId(b, index))
        assertNull(index.find("MIHON_123", ""))
    }

    @Test
    fun `Mihon chapter identities are collision-resistant across Crockford Base32 TSIDs`() {
        val series = record(sourceName = "MIHON_777", url = "https://komga.example/api/v1/series/0S5MR89VZZ4XE")
        val ch17 = ExternalLibraryImport.generateChapterId(series, "https://komga.example/api/v1/books/0S5MR89VZZ00P")
        val ch28 = ExternalLibraryImport.generateChapterId(series, "https://komga.example/api/v1/books/0S5MR89VZZ011")
        assertNotEquals(ch17, ch28)
        assertEquals(
            ch17,
            ExternalLibraryImport.generateChapterId(series, "https://komga.example/api/v1/books/0S5MR89VZZ00P"),
        )
    }

    @Test
    fun `video works diverge today as well and this reconciliation covers them`() {
        // Correction to what #789 first stated: an Aniyomi *episode* matches, but the works do not. The importer
        // hashes 32 bits; AniyomiModelAdapter.kt:25 goes through MihonModelRules.contentId, 64 bits with a seed.
        val anime = record(sourceName = "ANIYOMI_4242", url = "https://anime.example.com/series/9")
            .copy(contentType = ContentType.VIDEO, publicUrl = "https://anime.example.com/series/9")
        assertEquals(1241910515L, ExternalLibraryImport.generateContentId(anime))
        assertNotEquals(9193522613448585774L, ExternalLibraryImport.generateContentId(anime))
        // The reconciliation repairs it the same way as manga: by remote identity.
        val storedId = 9193522613448585774L
        val index = ExternalImportIdentity.Index.of(
            listOf(ExternalImportIdentity.StoredWork(storedId, "ANIYOMI_4242", anime.url, anime.publicUrl)),
        )
        assertEquals(storedId, ExternalImportIdentity.resolveId(anime, index))
    }
}
