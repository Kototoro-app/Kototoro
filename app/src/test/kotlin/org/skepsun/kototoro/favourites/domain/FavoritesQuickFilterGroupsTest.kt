package org.skepsun.kototoro.favourites.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.toChipModel
import org.skepsun.kototoro.core.ui.widgets.ChipModel
import org.skepsun.kototoro.favourites.domain.library.FavouriteCardRow
import org.skepsun.kototoro.favourites.domain.library.FavouriteLibraryAllCategoryId
import org.skepsun.kototoro.favourites.domain.library.FavouriteMembership
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus

class FavoritesQuickFilterGroupsTest {

	@Test
	fun `fixed meta filters and facets are grouped while independent filters stay independent`() {
		val tagOption = ListFilterOption.Tag(
			ContentTag(
				title = "Action",
				key = "action",
				source = testSource,
			),
		)
		val sourceOption = ListFilterOption.Source(testSource)
		val options = listOf(
			ListFilterOption.Downloaded,
			ListFilterOption.Macro.NEW_CHAPTERS,
			*ScrobblingStatus.entries.map { ListFilterOption.ReadingStatus(it) }.toTypedArray(),
			ListFilterOption.PublicationState(ContentState.ONGOING),
			ListFilterOption.PublicationState(ContentState.FINISHED),
			ListFilterOption.SFW,
			ListFilterOption.Macro.NSFW,
			tagOption,
			sourceOption,
		)

		val filter = buildFavoritesQuickFilter(
			options.map { option ->
				if (option === sourceOption) {
					ChipModel(icon = option.iconResId, data = option)
				} else {
					option.toChipModel(isChecked = false)
				}
			},
		)

		assertEquals(
			listOf(
				"READING_STATUS",
				"PUBLICATION_STATUS",
				"CONTENT_RATING",
				"TAGS",
				"SOURCES",
			),
			filter.groups.map { it.key },
		)
		assertEquals(listOf(6, 2, 2, 1, 1), filter.groups.map { it.items.size })
		assertEquals(2, filter.items.size)
		assertSame(ListFilterOption.Downloaded, filter.items.first().data)
	}

	@Test
	fun `video pages title the reading status group as watching`() {
		val filter = buildFavoritesQuickFilter(
			listOf(
				ListFilterOption.ReadingStatus(ScrobblingStatus.READING),
				ListFilterOption.PublicationState(ContentState.ONGOING),
			).map { it.toChipModel(isChecked = false) },
		)

		assertEquals(
			listOf(R.string.filter_group_watching_status, R.string.filter_group_publication_status),
			filter.forVideoContent(isVideo = true).groups.map { it.titleResId },
		)
		assertSame(filter, filter.forVideoContent(isVideo = false))
	}

	@Test
	fun `only categories made of videos alone count as video`() {
		val rows = mapOf(
			1L to row(1L, ContentType.VIDEO),
			2L to row(2L, ContentType.HENTAI_VIDEO),
			3L to row(3L, ContentType.MANGA),
		)
		val memberships = mapOf(
			10L to listOf(membership(1L, 10L), membership(2L, 10L)),
			11L to listOf(membership(1L, 11L), membership(3L, 11L)),
		)
		fun isVideoOnly(categoryId: Long, allIds: List<Long> = listOf(1L, 2L, 3L)) =
			isVideoOnlyCategory(categoryId, memberships, allIds, rows)

		assertTrue(isVideoOnly(10L))
		assertFalse(isVideoOnly(11L))
		assertFalse(isVideoOnly(12L))
		assertFalse(isVideoOnly(FavouriteLibraryAllCategoryId))
		assertTrue(isVideoOnly(FavouriteLibraryAllCategoryId, allIds = listOf(1L, 2L)))
	}

	private fun membership(entityId: Long, categoryId: Long) = FavouriteMembership(
		entityId = entityId,
		categoryId = categoryId,
		isPinned = false,
		sortKey = 0,
		createdAt = 0L,
		updatedAt = 0L,
	)

	private fun row(entityId: Long, type: ContentType) = FavouriteCardRow(
		entityId = entityId,
		displayMangaId = null,
		localMangaIds = emptySet(),
		title = "Work $entityId",
		altTitle = null,
		coverUrl = null,
		author = null,
		sourceName = "",
		sourceGroupFlags = 0,
		sourceOriginFlags = 0,
		contentType = type,
		publicationState = null,
		isNsfw = false,
		rating = -1f,
		readingStatus = ScrobblingStatus.PLANNED.name,
		newChapters = 0,
		lastChapterDate = 0L,
		progressPercent = null,
		progressTotalChapters = null,
		lastReadAt = null,
		tagIds = emptySet(),
		displayTags = emptyList(),
		isDownloaded = false,
		overrideTitle = null,
		overrideCoverUrl = null,
		metadataTrackingService = null,
		metadataTrackingTitle = null,
		metadataTrackingCoverUrl = null,
		isPinned = false,
		createdAt = 0L,
		updatedAt = 0L,
	)

	private val testSource = object : ContentSource {
		override val name = "TEST"
		override val locale = ""
		override val contentType = ContentType.MANGA
	}
}
