package org.skepsun.kototoro.core.library

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason
import kotlin.test.*

class AniListProgressSyncTest {
    @Test fun localAdvanceWritesOnlyProgressToExistingEntry() = fixture { f ->
        assertEquals(AniListSyncResult.InSync(3), f.sync())
        f.store.local = LocalTrackingProgress(6, "new")
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_TRACKER, 6), f.sync())
        assertEquals(listOf("SaveMediaListEntry(id: 81, progress: 6)"), f.mutations)
        assertEquals(6, f.store.baseline)
        assertEquals(0, f.store.imports)
    }

    @Test fun trackerAdvanceAppliesLocalCompletionWithoutEcho() = fixture { f ->
        assertEquals(AniListSyncResult.InSync(3), f.sync())
        f.remote = 8
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_LOCAL, 8), f.sync())
        assertEquals(8, f.store.local?.count)
        assertEquals(1, f.store.imports)
        assertEquals(AniListSyncResult.InSync(8), f.sync())
        assertTrue(f.mutations.isEmpty())
    }

    @Test fun previewRequiresConfirmationEvenWithAnEstablishedBaseline() = fixture { f ->
        assertEquals(AniListSyncResult.InSync(3), f.sync())
        f.store.local = LocalTrackingProgress(6, "new")
        val report = assertIs<AniListSyncResult.Held>(f.preview())
        assertEquals(TrackingProgressHoldReason.CONFIRMATION_REQUIRED, report.reason)
        assertEquals(6, report.observed.local)
        assertEquals(3, report.observed.remote)
        assertEquals(3, f.store.baseline)
        assertTrue(f.mutations.isEmpty())
        val proposal = assertNotNull(report.proposal)
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_TRACKER, 6), f.confirm(proposal))
        assertEquals(listOf("SaveMediaListEntry(id: 81, progress: 6)"), f.mutations)
    }

    @Test fun finishedSeriesRequiresEqualEpisodeCountsAndExplicitConsentInBothDirections() = fixture { f ->
        f.episodes = 12
        f.store.local = LocalTrackingProgress(3, "initial", 12)
        assertEquals(AniListSyncResult.InSync(3), f.sync())
        f.remote = 5
        val pull = assertIs<AniListSyncResult.Held>(f.sync())
        assertEquals(TrackingProgressHoldReason.CONFIRMATION_REQUIRED, pull.reason)
        assertEquals(0, f.store.imports)
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_LOCAL, 5), f.confirm(assertNotNull(pull.proposal)))
        f.store.local = LocalTrackingProgress(6, "advanced", 12)
        val push = assertIs<AniListSyncResult.Held>(f.sync())
        assertEquals(TrackingProgressHoldReason.CONFIRMATION_REQUIRED, push.reason)
        assertTrue(f.mutations.isEmpty())
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_TRACKER, 6), f.confirm(assertNotNull(push.proposal)))
        assertEquals(listOf("SaveMediaListEntry(id: 81, progress: 6)"), f.mutations)
    }

    @Test fun unmappedMoviesAiringAnimeAndMismatchedEpisodeCountsNeverWrite() = fixture { f ->
        f.store.local = LocalTrackingProgress(3, "initial", 12)
        f.remote = 8
        f.episodes = 13
        assertEquals(TrackingProgressHoldReason.UNVERIFIED_MAPPING, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        f.episodes = 12
        f.mediaFormat = "MOVIE"
        assertNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        f.mediaFormat = "TV"
        f.mediaStatus = "RELEASING"
        assertNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        f.mediaStatus = "FINISHED"
        f.remote = 13
        assertNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertTrue(f.mutations.isEmpty())
        assertEquals(0, f.store.imports)
        assertNull(f.store.baseline)
    }

    @Test fun changingEpisodeCountAfterPreviewRejectsStaleWrite() = fixture { f ->
        f.episodes = 12
        f.store.local = LocalTrackingProgress(6, "initial", 12)
        val proposal = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        f.episodes = 13
        assertEquals(AniListSyncResult.Stale, f.confirm(proposal))
        assertTrue(f.mutations.isEmpty())
    }

    @Test fun firstPullNeedsExplicitConfirmationAndCannotBeReplayed() = fixture { f ->
        f.remote = 8
        val choice = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertEquals(0, f.store.imports)
        assertEquals(8, choice.target)
        assertEquals(TrackingProgressDirection.TO_LOCAL, choice.direction)
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_LOCAL, 8), f.confirm(choice))
        assertEquals(AniListSyncResult.Stale, f.confirm(choice))
        assertTrue(f.mutations.isEmpty())
    }

    @Test fun staleFirstUploadConfirmationDoesNotOverwriteRemote() = fixture { f ->
        f.store.local = LocalTrackingProgress(9, "new")
        val choice = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertEquals(TrackingProgressDirection.TO_TRACKER, choice.direction)
        f.remote = 4
        assertEquals(AniListSyncResult.Stale, f.confirm(choice))
        assertTrue(f.mutations.isEmpty())
    }

    @Test fun firstMismatchAndConcurrentChangesAreHeld() = fixture { f ->
        f.remote = 5
        assertEquals(TrackingProgressHoldReason.FIRST_SYNC_MISMATCH, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        f.remote = 3
        f.sync()
        f.remote = 5
        f.store.local = LocalTrackingProgress(4, "changed")
        assertEquals(TrackingProgressHoldReason.CHANGED_ON_BOTH_SIDES, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        assertTrue(f.mutations.isEmpty())
        assertEquals(0, f.store.imports)
    }

    @Test fun missingOrMalformedRemoteNeverCreatesEntryOrClearsLocal() = fixture { f ->
        f.sync()
        f.remote = null
        assertEquals(TrackingProgressHoldReason.UNKNOWN_PROGRESS, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        f.remote = 5
        f.malformed = true
        assertEquals(TrackingProgressHoldReason.UNKNOWN_PROGRESS, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        assertEquals(3, f.store.local?.count)
        assertTrue(f.mutations.isEmpty())
    }

    @Test fun signedInViewerMustMatchTheBoundAccount() = fixture { f ->
        f.viewer = 17
        assertEquals(TrackingProgressHoldReason.UNKNOWN_PROGRESS, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        assertTrue(f.mutations.isEmpty())
        assertNull(f.store.baseline)
    }

    @Test fun recheckStopsWriteWhenRemoteChangedOrWasReplaced() = fixture { f ->
        f.sync()
        f.store.local = LocalTrackingProgress(9, "new")
        f.replaceOnRead = f.reads + 2
        assertEquals(AniListSyncResult.Stale, f.sync())
        assertTrue(f.mutations.isEmpty())
        assertEquals(3, f.store.baseline)
    }

    @Test fun preflightStopsUploadIfBindingIsDisabledWhileCheckingRemote() = fixture { f ->
        f.sync()
        f.store.local = LocalTrackingProgress(9, "new")
        f.disableOnRead = f.reads + 2
        assertEquals(AniListSyncResult.Stale, f.sync())
        assertTrue(f.mutations.isEmpty())
        assertEquals(3, f.store.baseline)
    }

    @Test fun ambiguousMappingAndInvalidLocalBindingCannotImport() = fixture { f ->
        f.sync()
        f.remote = 8
        f.store.mappable = false
        assertEquals(TrackingProgressHoldReason.UNVERIFIED_MAPPING, assertIs<AniListSyncResult.Held>(f.sync()).reason)
        val reads = f.reads
        f.store.local = null
        assertIs<AniListSyncResult.Held>(f.sync())
        assertEquals(reads, f.reads)
        assertEquals(0, f.store.imports)
    }

    @Test fun malUsesTheSameConflictRulesButAlwaysAsksBeforeWriting() = malFixture { f ->
        assertEquals(AniListSyncResult.InSync(3), f.sync())
        f.remote = 5
        val pull = assertIs<AniListSyncResult.Held>(f.sync())
        assertEquals(TrackingProgressHoldReason.CONFIRMATION_REQUIRED, pull.reason)
        assertEquals(0, f.store.imports)
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_LOCAL, 5), f.confirm(assertNotNull(pull.proposal)))
        assertTrue(f.writes.isEmpty())
        f.store.local = LocalTrackingProgress(6, "local")
        val push = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertTrue(f.writes.isEmpty())
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_TRACKER, 6), f.confirm(push))
        assertEquals(listOf("num_chapters_read=6"), f.writes)
    }

    @Test fun malBlocksRemovedListEntriesAndWrongAccountsAndNeverCrossesProviders() = malFixture { f ->
        f.store.local = LocalTrackingProgress(6, "local")
        val push = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertEquals(AniListSyncResult.Stale, f.confirm(push, service = 2))
        f.viewer = 8
        assertEquals(AniListSyncResult.Stale, f.confirm(push))
        f.viewer = 7
        f.remote = null
        assertEquals(AniListSyncResult.Stale, f.confirm(push))
        assertNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun malSeparatesMangaAndNovelAndRejectsUnknownCountsAndRevisions() = malFixture { f ->
        f.mediaType = "novel"
        assertNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        assertEquals(AniListSyncResult.InSync(3), f.sync("NOVEL"))
        f.revision = ""
        assertNull(assertIs<AniListSyncResult.Held>(f.sync("NOVEL")).proposal)
        f.revision = "2026-12-17T15:00:00+00:00"
        f.invalidCount = true
        assertNull(assertIs<AniListSyncResult.Held>(f.sync("NOVEL")).proposal)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun malRequiresSameFinishedTvEpisodeCount() = malFixture { f ->
        f.mediaType = "tv"
        f.store.local = LocalTrackingProgress(3, "initial", 12)
        f.seriesEpisodes = 13
        assertEquals(TrackingProgressHoldReason.UNVERIFIED_MAPPING, assertIs<AniListSyncResult.Held>(f.sync("VIDEO")).reason)
        f.seriesEpisodes = 12
        f.mediaStatus = "currently_airing"
        assertNull(assertIs<AniListSyncResult.Held>(f.sync("VIDEO")).proposal)
        f.mediaStatus = "finished_airing"
        assertEquals(AniListSyncResult.InSync(3), f.sync("VIDEO"))
        f.store.local = LocalTrackingProgress(4, "local", 12)
        val push = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync("VIDEO")).proposal)
        assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_TRACKER, 4), f.confirm(push))
        assertEquals(listOf("num_watched_episodes=4"), f.writes)
    }

    @Test fun malProgressChangeAfterPreviewInvalidatesConsent() = malFixture { f ->
        f.store.local = LocalTrackingProgress(8, "local")
        val proposal = assertNotNull(assertIs<AniListSyncResult.Held>(f.sync()).proposal)
        f.revision = "2026-12-17T15:01:00+00:00"
        assertEquals(AniListSyncResult.Stale, f.confirm(proposal))
        assertTrue(f.writes.isEmpty())
    }

    @Test fun malLegacyReaderDoesNotLowerRemoteProgressAndStillHandlesAiringAnime() = malFixture { f ->
        f.mediaType = "tv"
        f.mediaStatus = "currently_airing"
        f.remote = 12
        assertFalse(f.report(8))
        assertFalse(f.report(12))
        assertTrue(f.writes.isEmpty())
        assertTrue(f.report(13))
        assertEquals(listOf("num_watched_episodes=13"), f.writes)
    }

    @Test fun kitsuPullsFinishedTvCountOnlyAfterConfirmation() = runBlocking {
        val store = Store().apply { local = LocalTrackingProgress(3, "resume-at-3", 12) }
        val client = HttpClient(MockEngine { req ->
            assertEquals(HttpMethod.Get, req.method)
            val data = when (req.url.encodedPath) {
                "/api/edge/users" -> """{"data":[{"type":"users","id":"7"}]}"""
                "/api/edge/library-entries" -> """{"data":[{
                    "type":"libraryEntries","id":"9","attributes":{"status":"completed","progress":12,"updatedAt":"revision"},
                    "relationships":{"user":{"data":{"type":"users","id":"7"}},"media":{"data":{"type":"anime","id":"42"}}}
                }]}"""
                "/api/edge/anime/42" -> """{"data":{"id":"42","type":"anime","attributes":{
                    "subtype":"TV","status":"finished","episodeCount":12
                }}}"""
                else -> error("unexpected request")
            }
            respond(data, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val sync = AniListProgressSync(TrackingAccountApi(client, emptyMap()), store)
            val session = TrackingSession(4, "kitsu-test", userId = "7")
            val binding = AniListProgressBinding(18, 7, 42, "tracker:4:video", 4, "VIDEO")
            val preview = assertIs<AniListSyncResult.Held>(sync.sync(binding, session))
            assertEquals(3, store.local?.count)
            val proposal = assertNotNull(preview.proposal)
            assertEquals(TrackingProgressDirection.TO_LOCAL, proposal.direction)
            assertEquals(AniListSyncResult.Advanced(TrackingProgressDirection.TO_LOCAL, 12),
                sync.confirmAdvance(proposal, session))
        } finally {
            client.close()
        }
    }

    private fun malFixture(block: suspend (MalFixture) -> Unit) = runBlocking {
        MalFixture().use { block(it) }
    }

    private class MalFixture : AutoCloseable {
        var remote: Int? = 3
        var viewer = 7
        var mediaType = "manga"
        var mediaStatus = "finished_airing"
        var seriesEpisodes = 12
        var invalidCount = false
        var revision = "2026-12-17T15:00:00+00:00"
        val store = Store()
        val writes = mutableListOf<String>()
        private val client = HttpClient(MockEngine { req ->
            assertEquals("api.myanimelist.net", req.url.host)
            assertEquals("Bearer mal-test-token", req.headers[HttpHeaders.Authorization])
            val path = req.url.encodedPath
            val isAnime = "/anime/" in path
            val countField = if (isAnime) "num_episodes_watched" else "num_chapters_read"
            val writeField = if (isAnime) "num_watched_episodes" else "num_chapters_read"
            val data = when {
                path.endsWith("/users/@me") -> """{"id":$viewer}"""
                req.method == HttpMethod.Put -> {
                    assertTrue(path.endsWith("/42/my_list_status"))
                    val body = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    writes += body
                    assertTrue(body.startsWith("$writeField="))
                    remote = body.substringAfter('=').toInt()
                    """{"$countField":$remote}"""
                }
                else -> {
                    assertTrue(path.endsWith("/42"))
                    val value = if (invalidCount) "null" else remote.toString()
                    val row = if (remote != null)
                        """{"status":"reading","$countField":$value,"updated_at":"$revision"}""" else "null"
                    """{"id":42,"media_type":"$mediaType","status":"$mediaStatus","num_episodes":$seriesEpisodes,"my_list_status":$row}"""
                }
            }
            respond(data, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        private val api = TrackingAccountApi(client, emptyMap())
        private val bridge = AniListProgressSync(api, store)
        private val session = TrackingSession(3, "mal-test-token", userId = "7")
        suspend fun sync(kind: String = "MANGA") =
            bridge.sync(AniListProgressBinding(18, 7, 42, "tracker:3:$kind", 3, kind), session)
        suspend fun report(target: Int) = api.reportMalReaderProgress(session, 42, video = true, progress = target) { true }
        suspend fun confirm(proposal: AniListAdvanceProposal, service: Int = 3) =
            bridge.confirmAdvance(proposal, session.copy(service = service))
        override fun close() = client.close()
    }

    private fun fixture(block: suspend (Fixture) -> Unit) = runBlocking {
        Fixture().use { block(it) }
    }

    private class Fixture : AutoCloseable {
        var remote: Int? = 3
        var malformed = false
        var viewer = 7
        var episodes: Int? = null
        var mediaFormat = "TV"
        var mediaStatus = "FINISHED"
        var reads = 0
        var replaceOnRead: Int? = null
        var disableOnRead: Int? = null
        var entry = 81
        val mutations = mutableListOf<String>()
        val store = Store()
        private val client = HttpClient(MockEngine { req ->
            assertEquals("Bearer test-token", req.headers[HttpHeaders.Authorization])
            val query = Json.parseToJsonElement((req.body as TextContent).text).jsonObject.getValue("query").jsonPrimitive.content
            val mutation = query.startsWith("mutation")
            val field = if (mutation) {
                mutations += query.substringAfter("{ ").substringBefore(" {")
                remote = query.substringAfter("progress: ").substringBefore(")").toInt()
                "SaveMediaListEntry"
            } else {
                reads++
                if (reads == replaceOnRead) entry++
                if (reads == disableOnRead) store.local = null
                assertTrue(query.contains("MediaList(userId: 7, mediaId: 42)"))
                "MediaList"
            }
            val row = remote?.let { count ->
                val progress = if (malformed) "null" else count.toString()
                """{"id":$entry,"userId":7,"mediaId":42,"progress":$progress,"updatedAt":100}"""
            } ?: "null"
            val viewerField = if (mutation) "" else """"Viewer":{"id":$viewer},"""
            val media = if (query.contains("Media(id: 42, type: ANIME)")) {
                ""","Media":{"id":42,"type":"ANIME","format":"$mediaFormat","status":"$mediaStatus","episodes":$episodes}"""
            } else ""
            respond("""{"data":{$viewerField"$field":$row$media}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        private val bridge = AniListProgressSync(TrackingAccountApi(client, emptyMap()), store)
        private val session = TrackingSession(2, "test-token", userId = "7")
        suspend fun sync() = bridge.sync(AniListProgressBinding(18, 7, 42, "main"), session)
        suspend fun preview() = bridge.preview(AniListProgressBinding(18, 7, 42, "main"), session)
        suspend fun confirm(choice: AniListAdvanceProposal) = bridge.confirmAdvance(choice, session)
        override fun close() = client.close()
    }

    private class Store : AniListLocalProgressStore {
        var local: LocalTrackingProgress? = LocalTrackingProgress(3, "initial")
        var mappable = true
        var imports = 0
        private val baselines = mutableMapOf<AniListProgressBaselineKey, Int>()
        val baseline get() = baselines.values.singleOrNull()
        override suspend fun observe(binding: AniListProgressBinding) = local
        override suspend fun canImport(binding: AniListProgressBinding, target: Int) = mappable
        override suspend fun importCompletion(binding: AniListProgressBinding, expected: LocalTrackingProgress, target: Int): Boolean {
            if (local != expected) return false
            imports++
            local = LocalTrackingProgress(target, "imported", expected.episodeCount)
            return true
        }
        override suspend fun readBaseline(key: AniListProgressBaselineKey) = baselines[key]
        override suspend fun saveBaseline(key: AniListProgressBaselineKey, progress: Int) {
            baselines[key] = progress
        }
    }
}
