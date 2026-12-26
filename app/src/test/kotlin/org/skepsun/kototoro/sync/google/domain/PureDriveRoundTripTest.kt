package org.skepsun.kototoro.sync.google.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.library.CategoryReconciliation
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.core.edition.PureWorkClassifier
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncConfig
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.sync.google.data.model.SyncFavouriteCategory
import org.skepsun.kototoro.sync.google.data.model.SyncFeedState
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.google.data.model.SyncJsonSource
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
import org.skepsun.kototoro.sync.google.data.model.SyncStats
import org.skepsun.kototoro.sync.google.data.model.SyncTrack

/**
 * The full app and Pure taking turns on one Drive file. A device is reduced to the snapshot its database would yield;
 * merging, splitting and rebuilding the upload are the real steps of `GoogleDriveSyncRepository`.
 */
class PureDriveRoundTripTest {

    private val classifier = PureWorkClassifier(emptyMap()) { null }
    private var drive: GoogleDriveSyncSnapshot? = null

    private inner class Device(private val isPure: Boolean, var library: GoogleDriveSyncSnapshot) {
        fun sync() {
            val merged = GoogleDriveSyncMerger.mergeSnapshots(library, drive)
            val partition = if (isPure) PureDriveSnapshotPartition.of(merged, classifier, drive) else null
            library = partition?.supported ?: merged
            val upload = GoogleDriveSyncMerger.buildUploadSnapshot(library, merged)
            drive = partition?.restoreInto(upload) ?: upload
        }

        fun favourite(id: Long) = library.favourites.single { it.mangaId == id }
        fun category(id: Long) = library.categories.single { it.id == id }
    }

    private val full = Device(isPure = false, fullLibrary())
    private val pure = Device(isPure = true, GoogleDriveSyncSnapshot())

    private fun startLinked() {
        full.sync()
        pure.sync()
        full.sync()
    }

    @Test
    fun `nothing the full app owns is lost and Pure sees only manga`() {
        startLinked()

        assertEquals(listOf(MANGA), pure.library.content.map { it.id })
        assertEquals(listOf(MANGA), pure.library.favourites.map { it.mangaId })
        assertTrue(pure.library.jsonSources.isEmpty())

        val library = full.library
        for (id in listOf(MANGA, ANIME, NOVEL)) {
            assertEquals(0L, full.favourite(id).deletedAt)
            assertTrue(library.history.any { it.mangaId == id && it.deletedAt == 0L })
            assertTrue(library.stats.any { it.mangaId == id })
            assertTrue(library.feed.tracks.any { it.mangaId == id })
        }
        assertEquals(listOf("JSON_1"), library.jsonSources.map { it.id })
        assertEquals(setOf("MIHON_1", "ANIYOMI_1", "JSON_1"), library.sourceStates.map { it.source }.toSet())
        assertEquals(setOf("mihon", "aniyomi"), library.extensions.map { it.kind }.toSet())
    }

    @Test
    fun `the full app's source settings pass through Pure untouched`() {
        val own = GoogleDriveSyncSnapshot(
            sourceStates = listOf(
                SyncSourceState("MIHON_1", isEnabled = false, isPinned = true, sortKey = 7, usedAt = 8, modifiedAt = 9),
            ),
            repositories = listOf(
                SyncExtensionRepo(ExternalExtensionType.MIHON, "https://example.org", "r", "s", "w", "f", 1, 2, 3, "e", "v"),
            ),
            jsonSources = fullLibrary().jsonSources,
            extensions = listOf(
                SyncExtensionPackage(packageId = "a", name = "A", kind = "mihon", versionCode = 3, installedAt = 5,
                    isPayloadIncluded = true, payloadBase64 = "AAAA"),
                SyncExtensionPackage.tombstone("mihon", "b", 50),
            ),
            config = SyncConfig(revision = 4, settings = mapOf("k" to "v")),
        )
        drive = fullLibrary().withSourcePartsOf(own)
        // Even if Pure's database had newer ones, they are not Drive's business.
        pure.library = GoogleDriveSyncSnapshot(
            sourceStates = listOf(SyncSourceState("MIHON_1", isEnabled = true, modifiedAt = 999)),
            extensions = listOf(SyncExtensionPackage.tombstone("mihon", "a", 999)),
        )

        repeat(3) {
            pure.sync()
            assertEquals(sourceParts(own), sourceParts(drive!!))
            assertTrue(pure.library.sourceStates.isEmpty() && pure.library.extensions.isEmpty())
            assertTrue(pure.library.repositories.isEmpty() && pure.library.config == null)
        }
    }

    @Test
    fun `Pure alone on Drive uploads no source settings and the full app then adds its own`() {
        pure.library = GoogleDriveSyncSnapshot(
            content = listOf(content(8, "MIHON_9")),
            categories = listOf(category(77, "Pure")),
            favourites = listOf(SyncFavourite(mangaId = 8, categoryId = 77, createdAt = 1, updatedAt = 1)),
            sourceStates = listOf(SyncSourceState("MIHON_9", isEnabled = false, modifiedAt = 999)),
        )
        pure.sync()
        assertEquals(sourceParts(GoogleDriveSyncSnapshot()), sourceParts(drive!!))

        val before = sourceParts(full.library)
        full.sync()
        assertEquals(before, sourceParts(full.library))
        assertEquals(before, sourceParts(drive!!))
        // A manga of a source that is installed nowhere is still a favourite on both sides.
        assertEquals(0L, full.favourite(8).deletedAt)
    }

    @Test
    fun `a category deleted before it was ever shared leaves no trace on Drive`() {
        startLinked()
        pure.library = pure.library.copyWith(
            categories = pure.library.categories + category(500, "Gone", deletedAt = 60),
            favourites = pure.library.favourites +
                SyncFavourite(mangaId = MANGA, categoryId = 500, createdAt = 1, updatedAt = 60, deletedAt = 60),
        )
        pure.sync()
        assertTrue(drive!!.categories.none { it.id == 500L })
        assertTrue(drive!!.favourites.none { it.categoryId == 500L })
    }

    @Test
    fun `a renamed shared category is not taken for another one`() {
        startLinked()
        val plan = CategoryReconciliation(
            drive!!.copyWith(categories = drive!!.categories.map { if (it.id == MIXED) category(MIXED, "New name") else it }),
        ).plan(pure.library.categories.map { it.toEntity() })
        assertTrue(plan.isEmpty())
    }

    private fun sourceParts(snapshot: GoogleDriveSyncSnapshot): String = Json { encodeDefaults = true }.encodeToString(
        GoogleDriveSyncSnapshot.serializer(), GoogleDriveSyncSnapshot().withSourcePartsOf(snapshot),
    )

    @Test
    fun `removing a manga from favourites travels both ways`() {
        startLinked()
        pure.library = pure.library.copyWith(favourites = pure.library.favourites.map { it.deleted(at = 100) })
        pure.sync(); full.sync()
        assertEquals(100L, full.favourite(MANGA).deletedAt)
        assertEquals(0L, full.favourite(ANIME).deletedAt)

        val again = SyncFavourite(mangaId = MANGA, categoryId = MIXED, createdAt = 200, updatedAt = 200)
        full.library = full.library.copyWith(favourites = full.library.favourites.filter { it.mangaId != MANGA } + again)
        full.sync(); pure.sync()
        assertEquals(0L, pure.favourite(MANGA).deletedAt)

        full.library = full.library.copyWith(
            favourites = full.library.favourites.map { if (it.mangaId == MANGA) it.deleted(at = 300) else it },
        )
        full.sync(); pure.sync()
        assertEquals(300L, pure.favourite(MANGA).deletedAt)
    }

    @Test
    fun `a mixed category deleted in Pure stays deleted there and alive in the full app`() {
        startLinked()
        pure.deleteCategory(MIXED, at = 100)
        repeat(3) {
            pure.sync(); full.sync()
            assertEquals(100L, pure.category(MIXED).deletedAt)
            assertEquals(0L, full.category(MIXED).deletedAt)
            assertEquals("Mixed", full.category(MIXED).title)
            assertEquals(0L, full.favourite(ANIME).deletedAt)
            assertEquals(100L, full.favourite(MANGA).deletedAt)
        }

        // A manga put there later keeps the category too, even without the works Pure cannot show.
        full.library = full.library.copyWith(
            content = full.library.content + content(9, "MIHON_1"),
            favourites = full.library.favourites.map { it.deleted(at = 150) } +
                SyncFavourite(mangaId = 9, categoryId = MIXED, createdAt = 160, updatedAt = 160),
        )
        full.sync(); pure.sync(); full.sync()
        assertEquals(0L, full.category(MIXED).deletedAt)
        assertEquals(0L, full.favourite(9).deletedAt)
    }

    @Test
    fun `a category holding only manga is deleted on both sides`() {
        startLinked()
        pure.deleteCategory(MANGA_ONLY, at = 100)
        pure.sync(); full.sync()
        assertEquals(100L, full.category(MANGA_ONLY).deletedAt)

        full.deleteCategory(MIXED, at = 200)
        full.sync(); pure.sync()
        assertEquals(200L, pure.category(MIXED).deletedAt)
    }

    @Test
    fun `repeated syncs change nothing`() {
        startLinked()
        val before = summary(drive!!)
        repeat(2) { pure.sync(); pure.sync(); full.sync(); full.sync() }
        assertEquals(before, summary(drive!!))
    }

    private fun Device.deleteCategory(id: Long, at: Long) {
        library = library.copyWith(
            favourites = library.favourites.map { if (it.categoryId == id) it.deleted(at) else it },
            categories = library.categories.map { if (it.id == id) category(id, it.title, deletedAt = at) else it },
        )
    }

    private fun summary(snapshot: GoogleDriveSyncSnapshot) = listOf(
        snapshot.content.map { it.id to it.source },
        snapshot.categories.map { Triple(it.id, it.title, it.deletedAt) },
        snapshot.favourites.map { listOf(it.mangaId, it.categoryId, it.updatedAt, it.deletedAt) }.toSet(),
        snapshot.history.map { it.mangaId to it.updatedAt }.toSet(),
        snapshot.stats.map { it.mangaId to it.duration }.toSet(),
        snapshot.feed.tracks.map { it.mangaId }.toSet(),
        snapshot.jsonSources.map { it.id },
        snapshot.sourceStates.map { it.source to it.isEnabled }.toSet(),
        snapshot.extensions.map { it.packageId }.toSet(),
    )

    private fun SyncFavourite.deleted(at: Long) =
        SyncFavourite(mangaId = mangaId, categoryId = categoryId, createdAt = createdAt, updatedAt = at, deletedAt = at)

    private fun category(id: Long, title: String, deletedAt: Long = 0) = SyncFavouriteCategory(
        id = id, title = title, createdAt = 1, sortKey = id.toInt(), order = "NEWEST", track = true,
        isVisibleInLibrary = true, deletedAt = deletedAt,
    )

    private fun fullLibrary() = GoogleDriveSyncSnapshot(
        content = listOf(content(MANGA, "MIHON_1"), content(ANIME, "ANIYOMI_1"), content(NOVEL, "JSON_1")),
        categories = listOf(category(MIXED, "Mixed"), category(MANGA_ONLY, "Manga")),
        history = ALL.map { SyncHistory(mangaId = it, createdAt = 1, updatedAt = 20) },
        favourites = ALL.map { SyncFavourite(mangaId = it, categoryId = MIXED, createdAt = 10, updatedAt = 20) },
        stats = ALL.map { SyncStats(mangaId = it, startedAt = 5, duration = 6, pages = 7) },
        feed = SyncFeedState(tracks = ALL.map { SyncTrack(mangaId = it) }),
        sourceStates = listOf("MIHON_1", "ANIYOMI_1", "JSON_1").map {
            SyncSourceState(source = it, isEnabled = true, isPinned = false, sortKey = 0, usedAt = 0)
        },
        jsonSources = listOf(SyncJsonSource(id = "JSON_1", name = "Novels", type = JsonSourceType.LEGADO, config = "{}")),
        extensions = listOf("mihon", "aniyomi").map { SyncExtensionPackage(packageId = "pkg.$it", name = it, kind = it) },
    )

    private fun GoogleDriveSyncSnapshot.copyWith(
        content: List<SyncContent> = this.content,
        favourites: List<SyncFavourite> = this.favourites,
        categories: List<SyncFavouriteCategory> = this.categories,
    ) = GoogleDriveSyncSnapshot(
        content = content, categories = categories, history = history, favourites = favourites, stats = stats,
        feed = feed, trackingBindings = trackingBindings, repositories = repositories, sourceStates = sourceStates,
        jsonSources = jsonSources, extensions = extensions,
    )

    private fun content(id: Long, source: String) = SyncContent(
        id = id, title = "t$id", url = "/$id", publicUrl = "https://example.org/$source/$id", rating = 0f,
        isNsfw = false, coverUrl = "", source = source,
    )

    private companion object {
        const val MANGA = 1L
        const val ANIME = 2L
        const val NOVEL = 3L
        const val MIXED = 1L
        const val MANGA_ONLY = 2L
        val ALL = listOf(MANGA, ANIME, NOVEL)
    }
}
