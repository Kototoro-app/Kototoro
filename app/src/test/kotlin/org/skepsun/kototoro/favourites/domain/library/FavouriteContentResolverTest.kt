package org.skepsun.kototoro.favourites.domain.library

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.dao.MangaDao
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaWithTags
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.nav.ContentIntent

class FavouriteContentResolverTest {

    @Test
    fun `resolves signed content ids and skips absent rows in selection order`() = runTest {
        val mangaDao = mockk<MangaDao>()
        val database = mockk<MangaDatabase> {
            every { getMangaDao() } returns mangaDao
        }
        coEvery { mangaDao.findWithTagsByIds(listOf(-42L, -99L, 17L)) } returns listOf(
            work(id = 17L),
            work(id = -42L),
        )

        val contents = FavouriteContentResolver(database)
            .resolveByDisplayMangaIds(listOf(-42L, ContentIntent.ID_NONE, -99L, 17L, -42L))

        assertEquals(listOf(-42L, 17L, -42L), contents.map { it.id })
    }

    private fun work(id: Long) = MangaWithTags(
        manga = MangaEntity(
            id = id,
            title = "Test video",
            altTitles = null,
            url = "file:///video/$id",
            publicUrl = "file:///video/$id",
            rating = -1f,
            isNsfw = false,
            contentRating = null,
            coverUrl = "",
            largeCoverUrl = null,
            state = null,
            authors = null,
            source = LocalVideoSource.name,
            description = null,
            contentType = "VIDEO",
            sourceData = null,
        ),
        tags = emptyList(),
    )
}
