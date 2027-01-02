package org.skepsun.kototoro.favourites.domain.library

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode
import org.skepsun.kototoro.details.data.DetailsCoverChoice
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.list.ui.compose.hasVisibleCardBadges
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus

/**
 * Pure card mapping of the favourites library snapshot
 * (favourites-komikku-alignment Phase 5, `buildFavouriteCardModel`).
 *
 * Pins the card contract the aggregate chain used to provide — entity-id item identity,
 * membership-scoped pin, tracking counter, history progress, download badge,
 * count, per-mode subtitles and the manual override chain — without a device, a database
 * or a `Content` content.
 */
class FavouritesCardMapperTest {

    private fun row(
        entityId: Long = 1L,
        displayMangaId: Long? = 100L + entityId,
        title: String = "Alpha Work",
        altTitle: String? = "Alpha Alt",
        coverUrl: String? = "https://cover/$entityId",
        author: String? = "Author A",
        sourceName: String = "TEST",
        contentType: ContentType? = ContentType.MANGA,
        publicationState: ContentState? = ContentState.ONGOING,
        isNsfw: Boolean = false,
        newChapters: Int = 0,
        progressPercent: Float? = null,
        progressTotalChapters: Int? = null,
        displayTags: List<FavouriteCardTag> = listOf(FavouriteCardTag(11L, "Action"), FavouriteCardTag(12L, "Comedy")),
        isDownloaded: Boolean = false,
        overrideTitle: String? = null,
        overrideCoverUrl: String? = null,
        metadataTrackingService: Int? = null,
        metadataTrackingTitle: String? = null,
        metadataTrackingCoverUrl: String? = null,
    ) = FavouriteCardRow(
        entityId = entityId,
        displayMangaId = displayMangaId,
        localMangaIds = setOfNotNull(displayMangaId),
        title = title,
        altTitle = altTitle,
        coverUrl = coverUrl,
        author = author,
        sourceName = sourceName,
        sourceGroupFlags = 0,
        sourceOriginFlags = 0,
        contentType = contentType,
        publicationState = publicationState,
        isNsfw = isNsfw,
        rating = -1f,
        readingStatus = ScrobblingStatus.PLANNED.name,
        newChapters = newChapters,
        lastChapterDate = 0L,
        progressPercent = progressPercent,
        progressTotalChapters = progressTotalChapters,
        lastReadAt = null,
        tagIds = displayTags.mapTo(LinkedHashSet()) { it.tagId },
        displayTags = displayTags,
        isDownloaded = isDownloaded,
        overrideTitle = overrideTitle,
        overrideCoverUrl = overrideCoverUrl,
        metadataTrackingService = metadataTrackingService,
        metadataTrackingTitle = metadataTrackingTitle,
        metadataTrackingCoverUrl = metadataTrackingCoverUrl,
        isPinned = false,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun request(
        source: FavouriteCardRow = row(),
        mode: ListMode = ListMode.GRID,
        isPinned: Boolean = false,
        sourceLabel: String? = "Test",
        progressMode: ProgressIndicatorMode = ProgressIndicatorMode.PERCENT_READ,
        brokenTitle: String = "Untitled",
        tagTint: (String) -> Int = { 0 },
    ) = FavouriteCardModelRequest(
        row = source,
        mode = mode,
        progressMode = progressMode,
        isPinned = isPinned,
        sourceLabel = sourceLabel,
        brokenTitle = brokenTitle,
        tagTint = tagTint,
    )

    @Test
    fun `item identity is the entity id in every card mode`() {
        for (mode in ListMode.entries) {
            val model = buildFavouriteCardModel(request(mode = mode))
            assertEquals(1L, model.id, "id of $mode")
        }
        // Cover / title changes never move a card.
        val before = buildFavouriteCardModel(request()) as ContentGridModel
        val after = buildFavouriteCardModel(
            request(source = row(coverUrl = "https://other", title = "Renamed", displayMangaId = 999L)),
        ) as ContentGridModel
        assertEquals(before.id, after.id)
    }
    @Test
    fun `grid modes never read the group suffix`() {
        // The batch mapper skips building the suffix for these modes because it is not part
        // of the model. This is that assumption: if a grid card ever starts showing the
        // source label, mapping a whole library has to format it again.
        for (mode in ListMode.entries.filter { it.isGrid }) {
            val withSuffix = buildFavouriteCardModel(request(mode = mode, sourceLabel = "Current: Test"))
            val withoutSuffix = buildFavouriteCardModel(request(mode = mode, sourceLabel = null))
            assertEquals(withSuffix, withoutSuffix, "$mode must not depend on sourceLabel")
        }
        // The list modes do show it, so the skip is limited to the grid.
        for (mode in listOf(ListMode.LIST, ListMode.DETAILED_LIST)) {
            val withSuffix = buildFavouriteCardModel(request(mode = mode, sourceLabel = "Current: Test"))
            val withoutSuffix = buildFavouriteCardModel(request(mode = mode, sourceLabel = null))
            assertNotEquals(withSuffix, withoutSuffix, "$mode must keep the source label")
        }
    }


    @Test
    fun `grid card carries counter progress pin and download badges`() {
        val model = buildFavouriteCardModel(
            request(
                source = row(newChapters = 4, progressPercent = 0.5f, progressTotalChapters = 20, isDownloaded = true),
                isPinned = true,
            ),
        ) as ContentGridModel
        assertEquals(4, model.counter)
        assertTrue(model.isPinned)
        assertTrue(model.isSaved)
        assertFalse(model.isFavorite, "the favourites page never shows the redundant heart badge")
        assertEquals(0.5f, model.progress?.percent)
        assertEquals("Alpha Alt", model.subtitle, "grid subtitle is the alt title, no source label")
        assertEquals("Alpha Work", model.title)
        assertEquals("https://cover/1", model.coverUrl)
        assertEquals("Author A", model.manga.authors.joinToString())
    }

    @Test
    fun `favourites page cards never show the heart badge even when it is enabled`() {
        for (mode in listOf(ListMode.GRID, ListMode.COMPACT_GRID, ListMode.DETAILED_LIST)) {
            val model = buildFavouriteCardModel(request(mode = mode))
            assertFalse(hasVisibleCardBadges(setOf("favorite"), model), "heart badge in $mode")
        }
    }

    @Test
    fun `tracking metadata authority supplies title cover and badge`() {
        val authority = ScrobblerService.entries.last()
        val model = buildFavouriteCardModel(
            request(
                source = row(
                    title = "Source Title",
                    coverUrl = "https://cover/1",
                    metadataTrackingService = authority.id,
                    metadataTrackingTitle = "Cached Site Title",
                    metadataTrackingCoverUrl = "https://site/cover",
                ),
            ),
        ) as ContentGridModel
        assertEquals("Cached Site Title", model.title)
        assertEquals("https://site/cover", model.coverUrl)
        assertEquals(authority, model.metadataTrackingService)
    }

    @Test
    fun `manual override wins over the authority field by field`() {
        val model = buildFavouriteCardModel(
            request(
                source = row(
                    overrideTitle = "Manual Title",
                    metadataTrackingService = ScrobblerService.entries.first().id,
                    metadataTrackingTitle = "Cached Site Title",
                    metadataTrackingCoverUrl = "https://site/cover",
                ),
            ),
        ) as ContentGridModel
        assertEquals("Manual Title", model.title, "the manual override keeps the title")
        assertEquals("https://site/cover", model.coverUrl, "the authority still fills the free field")
        assertEquals(
            ScrobblerService.entries.first().id,
            model.metadataTrackingService?.id,
            "the badge follows the authority regardless of the manual override",
        )
    }

    @Test
    fun `card title matches the shared sort title for every display mode`() {
        val tracker = ScrobblerService.entries.first()
        val tracked = row(title = "Source Title", metadataTrackingService = tracker.id, metadataTrackingTitle = "Tracker Title")
        val cases = listOf(
            tracked to "Tracker Title",
            tracked.copy(overrideTitle = "Manual Title") to "Manual Title",
            tracked.copy(overrideTitle = " ") to "Tracker Title",
            tracked.copy(metadataTrackingTitle = " ") to "Source Title",
            tracked.copy(metadataTrackingTitle = null) to "Source Title",
        )
        for ((source, expected) in cases) {
            assertEquals(expected, source.resolvedTitle)
            for (mode in ListMode.entries) {
                assertEquals(expected, buildFavouriteCardModel(request(mode = mode, source = source)).title)
            }
        }
    }

    @Test
    fun `explicit choices replace only the card cover in every display mode`() {
        val tracker = ScrobblerService.entries.first()
        val work = row(
            overrideTitle = "Edited Title",
            overrideCoverUrl = "https://manual/cover",
            metadataTrackingService = tracker.id,
            metadataTrackingCoverUrl = "https://tracker/cover",
        ).copy(largeCoverUrl = "https://source/large")
        for (mode in ListMode.entries) {
            for ((choice, url) in listOf(
                DetailsCoverChoice.READING_SOURCE to "https://source/large",
                DetailsCoverChoice.METADATA_PROVIDER to "https://tracker/cover",
                DetailsCoverChoice.AUTOMATIC to "https://manual/cover",
            )) {
                val model = buildFavouriteCardModel(
                    request(source = work, mode = mode).copy(chosenCoverUrl = work.chosenCoverUrl(mapOf("101" to choice.name))),
                )
                assertEquals(url, model.coverUrl, "$mode / $choice")
                assertEquals(work.entityId, model.id)
                assertEquals("Edited Title", model.title)
                assertEquals(tracker, model.metadataTrackingService)
            }
        }
    }

    @Test
    fun `missing chosen cover falls back without changing the automatic order`() {
        val work = row(coverUrl = "  ", metadataTrackingCoverUrl = "https://tracker/cover")
        val sourceChoice = work.chosenCoverUrl(mapOf("101" to DetailsCoverChoice.READING_SOURCE.name))
        assertNull(sourceChoice)
        assertEquals(
            "https://tracker/cover",
            buildFavouriteCardModel(request(source = work).copy(chosenCoverUrl = sourceChoice)).coverUrl,
        )

        val source = row().copy(largeCoverUrl = "missing")
        val regular = source.chosenCoverUrl(mapOf("101" to DetailsCoverChoice.READING_SOURCE.name)) {
            it.takeUnless { it == "missing" }
        }
        assertEquals(source.coverUrl, regular)
        assertNull(source.chosenCoverUrl(mapOf("101" to DetailsCoverChoice.METADATA_PROVIDER.name)))
        assertNull(source.chosenCoverUrl(mapOf("1" to DetailsCoverChoice.READING_SOURCE.name)))
        assertNull(source.chosenCoverUrl(mapOf("101" to "UNKNOWN")))
    }

    @Test
    fun `without an authority there is no badge and the manga display stays`() {
        val model = buildFavouriteCardModel(request()) as ContentGridModel
        assertNull(model.metadataTrackingService)
        assertEquals("Alpha Work", model.title)
        assertEquals("https://cover/1", model.coverUrl)
    }

    @Test
    fun `completed reading zeroes the new-chapter counter`() {
        val model = buildFavouriteCardModel(
            request(source = row(newChapters = 7, progressPercent = 0.99999f, progressTotalChapters = 10)),
        ) as ContentGridModel
        assertEquals(0, model.counter, "a finished work shows no new-chapter badge")
        assertEquals(ReadingProgress.PROGRESS_COMPLETED, model.progress?.percent)

        val almost = buildFavouriteCardModel(
            request(source = row(newChapters = 7, progressPercent = 0.99f, progressTotalChapters = 10)),
        ) as ContentGridModel
        assertEquals(7, almost.counter, "below the completion threshold the counter stays")
    }

    @Test
    fun `without history there is no progress badge and the counter stays`() {
        val model = buildFavouriteCardModel(request(source = row(newChapters = 2))) as ContentGridModel
        assertNull(model.progress)
        assertEquals(2, model.counter)
    }

    @Test
    fun `progress mode without chapter counts is dropped as invalid`() {
        val model = buildFavouriteCardModel(
            request(
                source = row(progressPercent = 0.4f, progressTotalChapters = 0),
                progressMode = ProgressIndicatorMode.CHAPTERS_READ,
            ),
        ) as ContentGridModel
        assertNull(model.progress)
    }

    @Test
    fun `list card subtitle joins the tag line with the source label`() {
        val model = buildFavouriteCardModel(request(mode = ListMode.LIST)) as ContentCompactListModel
        assertEquals("Action, Comedy · Test", model.subtitle)

        val withoutTags = buildFavouriteCardModel(
            request(mode = ListMode.LIST, source = row(displayTags = emptyList())),
        ) as ContentCompactListModel
        assertEquals("Test", withoutTags.subtitle)

        val withoutSuffix = buildFavouriteCardModel(
            request(mode = ListMode.LIST, sourceLabel = null),
        ) as ContentCompactListModel
        assertEquals("Action, Comedy", withoutSuffix.subtitle)
    }

    @Test
    fun `detailed card subtitle is the alt title plus the suffix and chips come from the row tags`() {
        val model = buildFavouriteCardModel(
            request(mode = ListMode.DETAILED_LIST, tagTint = { if (it == "Comedy") 7 else 0 }),
        ) as ContentDetailedListModel
        assertEquals("Alpha Alt · Test", model.subtitle)
        assertEquals(listOf<CharSequence>("Action", "Comedy"), model.tags.map { it.title })
        assertEquals(listOf(0, 7), model.tags.map { it.tint })
        assertFalse(model.isSaved)
    }

    @Test
    fun `manual overrides win and are dropped when the row carries none`() {
        val overridden = buildFavouriteCardModel(
            request(source = row(overrideTitle = "Chosen", overrideCoverUrl = "https://chosen")),
        )
        assertEquals("Chosen", overridden.title)
        assertEquals("https://chosen", overridden.coverUrl)
        assertEquals("Alpha Work", overridden.manga.title, "the stub keeps the raw manga title")
        assertNull(buildFavouriteCardModel(request()).override)
    }

    @Test
    fun `blank titles fall back to a placeholder title`() {
        val model = buildFavouriteCardModel(request(source = row(displayMangaId = null, title = "", coverUrl = null)))
        assertEquals("Untitled", model.title)
        assertEquals(1L, model.id, "the entity id still identifies the broken row")
        assertEquals(1L, model.manga.id, "a broken stub falls back to the entity id")
    }

    @Test
    fun `the nsfw badge follows the persisted row flag`() {
        val adult = buildFavouriteCardModel(request(source = row(isNsfw = true)))
        assertEquals(ContentRating.ADULT, adult.manga.contentRating)
        assertTrue(adult.manga.isNsfw())

        val safe = buildFavouriteCardModel(request(source = row(isNsfw = false)))
        assertEquals(ContentRating.SAFE, safe.manga.contentRating)
        assertFalse(safe.manga.isNsfw())
    }

    @Test
    fun `the stub content stays narrow`() {
        val model = buildFavouriteCardModel(request())
        assertNull(model.manga.description)
        assertNull(model.manga.sourceData)
        assertNull(model.manga.chapters)
        assertEquals("", model.manga.url)
        assertEquals("", model.manga.publicUrl)
        assertEquals("TEST", model.manga.source.name)
        assertEquals(ContentState.ONGOING, model.manga.state)
    }
}
