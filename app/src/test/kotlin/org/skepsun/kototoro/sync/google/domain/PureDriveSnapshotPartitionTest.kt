package org.skepsun.kototoro.sync.google.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.PureWorkClassifier
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.sync.google.data.model.SyncFeedState
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
import org.skepsun.kototoro.sync.google.data.model.SyncStats
import org.skepsun.kototoro.sync.google.data.model.SyncTrack

class PureDriveSnapshotPartitionTest {

    private val classifier = PureWorkClassifier(emptyMap()) { null }

    @Test
    fun `only manga reaches Pure and the rest survives the upload`() {
        val partition = PureDriveSnapshotPartition.of(fullAppSnapshot(), classifier, fullAppSnapshot())

        val supported = partition.supported
        assertEquals(listOf(1L), supported.content.map { it.id })
        assertEquals(listOf(1L), supported.favourites.map { it.mangaId })
        assertEquals(listOf(1L), supported.history.map { it.mangaId })
        assertEquals(listOf(1L), supported.stats.map { it.mangaId })
        assertEquals(listOf(1L), supported.feed.tracks.map { it.mangaId })
        assertEquals(listOf("MIHON_1"), supported.sourceStates.map { it.source })
        assertEquals(listOf(ExternalExtensionType.MIHON), supported.repositories.map { it.type })
        assertEquals(listOf("mihon"), supported.extensions.map { it.kind })

        // What Pure's own database yields after applying the supported part.
        val uploaded = partition.restoreInto(supported)
        assertEquals(setOf(1L, 2L), uploaded.content.map { it.id }.toSet())
        val anime = uploaded.favourites.single { it.mangaId == 2L }
        assertEquals(0L, anime.deletedAt)
        assertEquals(20L, anime.updatedAt)
        assertTrue(uploaded.history.any { it.mangaId == 2L && it.deletedAt == 0L })
        assertTrue(uploaded.stats.any { it.mangaId == 2L })
        assertTrue(uploaded.feed.tracks.any { it.mangaId == 2L })
        assertEquals(setOf("MIHON_1", "ANIYOMI_1"), uploaded.sourceStates.map { it.source }.toSet())
        assertEquals(2, uploaded.repositories.size)
        assertEquals(setOf("mihon", "aniyomi"), uploaded.extensions.map { it.kind }.toSet())
    }

    @Test
    fun `a retained work never takes over a local work with the same id`() {
        val partition = PureDriveSnapshotPartition.of(fullAppSnapshot(), classifier, fullAppSnapshot())
        val local = GoogleDriveSyncSnapshot(
            content = listOf(content(2, "MIHON_7")),
            favourites = listOf(SyncFavourite(mangaId = 2, categoryId = 5, createdAt = 1, updatedAt = 1)),
        )

        val uploaded = partition.restoreInto(local)

        assertEquals("MIHON_7", uploaded.content.single { it.id == 2L }.source)
        val anime = uploaded.content.single { it.source == "ANIYOMI_1" }
        assertTrue(anime.id < 0)
        assertEquals(1L, uploaded.favourites.single { it.mangaId == anime.id }.categoryId)
        assertEquals(5L, uploaded.favourites.single { it.mangaId == 2L }.categoryId)
        assertTrue(uploaded.history.any { it.mangaId == anime.id })
    }

    private fun fullAppSnapshot() = GoogleDriveSyncSnapshot(
        content = listOf(content(1, "MIHON_1"), content(2, "ANIYOMI_1")),
        history = listOf(1L, 2L).map { SyncHistory(mangaId = it, createdAt = 1, updatedAt = 20) },
        favourites = listOf(1L, 2L).map {
            SyncFavourite(mangaId = it, categoryId = 1, createdAt = 10, updatedAt = 20)
        },
        stats = listOf(1L, 2L).map { SyncStats(mangaId = it, startedAt = 5, duration = 6, pages = 7) },
        feed = SyncFeedState(tracks = listOf(1L, 2L).map { SyncTrack(mangaId = it) }),
        repositories = listOf(ExternalExtensionType.MIHON, ExternalExtensionType.ANIYOMI).map(::repo),
        sourceStates = listOf("MIHON_1", "ANIYOMI_1").map {
            SyncSourceState(source = it, isEnabled = true, isPinned = false, sortKey = 0, usedAt = 0)
        },
        extensions = listOf("mihon", "aniyomi").map { SyncExtensionPackage(packageId = "pkg.$it", name = it, kind = it) },
    )

    private fun repo(type: ExternalExtensionType) = SyncExtensionRepo(
        type = type, baseUrl = "https://example.org/$type", name = "$type", website = "", signingKeyFingerprint = "",
        createdAt = 0, updatedAt = 0,
    )

    private fun content(id: Long, source: String) = SyncContent(
        id = id, title = "t$id", url = "/$id", publicUrl = "https://example.org/$source/$id", rating = 0f,
        isNsfw = false, coverUrl = "", source = source,
    )
}
