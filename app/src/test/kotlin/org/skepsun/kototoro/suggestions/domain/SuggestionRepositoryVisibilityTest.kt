package org.skepsun.kototoro.suggestions.domain

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TagEntity
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.search.domain.ContentSearchRepository
import org.skepsun.kototoro.suggestions.data.SuggestionDao
import org.skepsun.kototoro.suggestions.data.SuggestionEntity
import org.skepsun.kototoro.suggestions.data.SuggestionWithContent

class SuggestionRepositoryVisibilityTest {
    @Test
    fun `video source exclusions and adult filters apply to cached recommendations and search hints`() = runBlocking {
        val changes = MutableSharedFlow<String>()
        var excludedSources = emptySet<String>()
        var hideAdult = false
        val settings = mockk<AppSettings> {
            every { observeChanges() } returns changes
            every { suggestionsTagsBlacklist } returns emptySet()
            every { globalTagBlacklist } returns emptySet()
            every { suggestionsLanguage } returns SuggestionLanguage.ALL
            every { suggestionsLanguageOnly } returns false
            every { suggestionsExcludedSources } answers { excludedSources }
            every { isSuggestionsExcludeNsfw } answers { hideAdult }
            every { isNsfwContentDisabled } returns false
            every { isCommunityEnabled } returns true
        }
        fun row(id: Long, title: String, source: String, type: String, rating: String) = SuggestionWithContent(
            SuggestionEntity(id, 1f, 1, direction = SuggestionDirection.COMMUNITY.name),
            MangaEntity(id = id, title = title, altTitles = null, url = "/$id", publicUrl = "https://fixture.invalid/$id",
                rating = -1f, isNsfw = rating == "ADULT", contentRating = rating, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = source, contentType = type),
            emptyList(),
        )
        val rows = listOf(
            row(1, "Series from excluded video source", "fixture_videos", "VIDEO", "SAFE"),
            row(2, "Series from adult video source", "fixture_adult_videos", "HENTAI_VIDEO", "SAFE"),
            row(3, "Series rated adult", "fixture_books", "MANGA", "ADULT"),
            row(4, "Series allowed", "fixture_books", "MANGA", "SAFE"),
            row(5, "Series from another video source", "fixture_other_videos", "VIDEO", "SAFE"),
        )
        val dao = mockk<SuggestionDao> {
            every { observeAll() } returns flowOf(rows)
            every { observeAll(any(), any(), any(), any()) } returns flowOf(rows)
        }
        val database = mockk<MangaDatabase> { every { getSuggestionDao() } returns dao }
        val repository = SuggestionRepository(database, settings)
        val search = ContentSearchRepository(database, mockk(), mockk(), mockk(), settings, mockk(), repository)
        val channel = repository.observeAll().produceIn(this)
        try {
            withTimeout(5000) {
                assertEquals(listOf(1L, 2L, 3L, 4L, 5L), channel.receive().map { it.id })
                changes.subscriptionCount.first { it > 0 }
                excludedSources = setOf("fixture_videos")
                changes.emit(AppSettings.KEY_SUGGESTIONS_EXCLUDED_SOURCES)
                assertEquals(listOf(2L, 3L, 4L, 5L), channel.receive().map { it.id })
                hideAdult = true
                changes.emit(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW)
                assertEquals(listOf(4L, 5L), channel.receive().map { it.id })
                assertEquals(4L, repository.observeAll(1, emptySet()).first().single().id)
                assertEquals(setOf(4L, 5L), repository.getRandomList(10).map { it.id }.toSet())
                assertEquals(listOf(4L, 5L), search.getContentSuggestion("", 10, null).map { it.representative.id })
                assertEquals(listOf("Series allowed", "Series from another video source"),
                    search.getQueryHintSuggestion("series", 10))
            }
        } finally {
            channel.cancel()
        }
    }

    @Test
    fun `cached recommendations retain tags and react to preference changes without a refresh`() = runBlocking {
        val changes = MutableSharedFlow<String>()
        var excluded = emptySet<String>()
        var global = emptySet<String>()
        val settings = mockk<AppSettings> {
            every { observeChanges() } returns changes
            every { suggestionsTagsBlacklist } answers { excluded }
            every { globalTagBlacklist } answers { global }
            every { suggestionsLanguage } returns SuggestionLanguage.ALL
            every { suggestionsLanguageOnly } returns false
            every { suggestionsExcludedSources } returns emptySet()
            every { isSuggestionsExcludeNsfw } returns false
            every { isNsfwContentDisabled } returns false
            every { isCommunityEnabled } returns false
        }
        val row = SuggestionWithContent(
            SuggestionEntity(1, 1f, 1),
            MangaEntity(id = 1, title = "Cached work", altTitles = null, url = "/1", publicUrl = "https://fixture.invalid/1",
                rating = -1f, isNsfw = false, contentRating = "SAFE", coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = "fixture", contentType = "MANGA"),
            listOf(TagEntity(1, "恋爱", "romance", "fixture", false)),
        )
        val dao = mockk<SuggestionDao> { every { observeAll() } returns flowOf(listOf(row)) }
        val database = mockk<MangaDatabase> { every { getSuggestionDao() } returns dao }
        val channel = SuggestionRepository(database, settings).observeAll().produceIn(this)
        try {
            withTimeout(5000) {
                assertEquals(setOf("恋爱"), channel.receive().single().tags.map { it.title }.toSet())
                changes.subscriptionCount.first { it > 0 }
                excluded = setOf("Romance")
                changes.emit(AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS)
                assertTrue(channel.receive().isEmpty())
                excluded = emptySet()
                global = setOf("genre.romance")
                changes.emit(AppSettings.KEY_GLOBAL_TAG_BLACKLIST)
                assertTrue(channel.receive().isEmpty())
                global = emptySet()
                changes.emit(AppSettings.KEY_GLOBAL_TAG_BLACKLIST)
                assertEquals(1, channel.receive().size)
                val other = row.copy(suggestion = SuggestionEntity(2, .5f, 1), manga = row.manga.copy(id = 2),
                    tags = listOf(TagEntity(2, "恐怖", "horror", "fixture", false)))
                every { dao.observeAll(any(), any(), any(), any()) } answers {
                    flowOf(listOf(row, other).take(firstArg()))
                }
                excluded = setOf("Romance")
                assertEquals(2L, SuggestionRepository(database, settings).observeAll(1, emptySet()).first().single().id,
                    "apply visibility before the home rail limit so allowed cached rows are not lost")
                val community = other.copy(
                    suggestion = SuggestionEntity(2, .5f, 1, direction = SuggestionDirection.COMMUNITY.name),
                    manga = other.manga.copy(id = 3),
                )
                every { dao.observeAll(any(), any(), any(), any()) } answers {
                    flowOf(listOf(community).take(firstArg()))
                }
                assertTrue(SuggestionRepository(database, settings).observeAll(1, emptySet()).first().isEmpty(),
                    "community rows stay hidden while community suggestions are off")
                every { settings.isCommunityEnabled } returns true
                assertEquals(3L, SuggestionRepository(database, settings).observeAll(1, emptySet()).first().single().id,
                    "community rows show once community suggestions are on")
            }
        } finally { channel.cancel() }
    }
}
