package org.skepsun.kototoro.core.parser

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.dao.PreferencesDao
import org.skepsun.kototoro.core.db.entity.MangaPrefsEntity
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderModeOrigin
import org.skepsun.kototoro.core.prefs.ReaderModeSelection
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.domain.ReaderColorFilter

class ReaderModeStorageTest {

    private var row: MangaPrefsEntity? = null
    private val dao = mockk<PreferencesDao> {
        coEvery { find(ID) } answers { row }
        coEvery { upsert(any()) } answers { row = firstArg() }
    }
    private val database = mockk<MangaDatabase> { every { getPreferencesDao() } returns dao }
    private val manga = Content(
        id = ID,
        title = "Work",
        altTitles = emptySet(),
        url = "/work",
        publicUrl = "https://example.org/work",
        rating = -1f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = mockk(),
    )
    private val repository = spyk(
        ContentDataRepository(
            db = database,
            resolverProvider = mockk(),
            appShortcutManagerProvider = mockk(),
            downloadSchedulerProvider = mockk(),
            storedContentIdentityResolver = mockk(),
            settings = mockk(relaxed = true),
            videoDownloadIndex = mockk(relaxed = true),
        ),
    )

    @BeforeEach
    fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery { repository.storeContentAndReturn(manga, any()) } returns manga
    }

    @AfterEach
    fun tearDown() = unmockkStatic("androidx.room.RoomDatabaseKt")

    @Test
    fun `a row created for a colour filter does not count as a chosen mode`() = runTest {
        repository.saveColorFilter(manga, ReaderColorFilter(0.5f, 0f, isInverted = false, isGrayscale = false, isBookBackground = false))
        assertNull(repository.getReaderMode(ID))

        repository.saveReaderMode(manga, ReaderMode.WEBTOON, ReaderModeOrigin.AUTO)
        assertEquals(ReaderModeSelection(ReaderMode.WEBTOON, ReaderModeOrigin.AUTO), repository.getReaderMode(ID))
        assertEquals(0.5f, row?.cfBrightness)

        repository.saveColorFilter(manga, null)
        assertEquals(ReaderModeSelection(ReaderMode.WEBTOON, ReaderModeOrigin.AUTO), repository.getReaderMode(ID))
        repository.saveReaderMode(manga, ReaderMode.STANDARD, ReaderModeOrigin.MANUAL)
        assertEquals(ReaderModeSelection(ReaderMode.STANDARD, ReaderModeOrigin.MANUAL), repository.getReaderMode(ID))
    }

    @Test
    fun `clearing the mode keeps the rest of the row`() = runTest {
        repository.clearReaderMode(ID)
        assertNull(row)

        repository.saveColorFilter(manga, ReaderColorFilter(0.5f, 0f, isInverted = false, isGrayscale = false, isBookBackground = false))
        val before = row
        repository.saveReaderMode(manga, ReaderMode.WEBTOON, ReaderModeOrigin.MANUAL)
        repository.clearReaderMode(ID)
        assertNull(repository.getReaderMode(ID))
        assertEquals(before, row)
    }

    @Test
    fun `missing and unrecognised origins are unknown`() = runTest {
        repository.saveReaderMode(manga, ReaderMode.REVERSED, ReaderModeOrigin.AUTO)
        for (origin in listOf(null, 0, 99)) {
            row = row?.copy(modeOrigin = origin)
            assertEquals(ReaderModeSelection(ReaderMode.REVERSED, origin = null), repository.getReaderMode(ID))
        }
        // The entity migration removed in v84 created rows with mode 0.
        row = row?.copy(mode = 0)
        assertNull(repository.getReaderMode(ID))
    }

    private companion object {
        const val ID = 7L
    }
}
