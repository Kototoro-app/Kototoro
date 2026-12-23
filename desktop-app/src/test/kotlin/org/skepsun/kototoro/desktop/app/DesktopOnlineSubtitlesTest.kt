package org.skepsun.kototoro.desktop.app

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.SubtitleMediaKind
import org.skepsun.kototoro.core.net.subtitle.SubtitleProviderId
import org.skepsun.kototoro.core.net.subtitle.normalizeSubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.shiftSubtitleAsset
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceRef
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path

class DesktopOnlineSubtitlesTest {
    @TempDir lateinit var directory: Path

    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nTest\n".toByteArray()
    private fun chapter(title: String) = SourceChapter(1, title, 254f, 0, "/episode", null, 0,
        null, SourceRef("fixture", "en", "VIDEO"))

    @Test
    fun queryDoesNotGuessSeason() {
        val unknown = desktopSubtitleQuery(null, chapter("Episode 254"), language = "zh-CN")
        assertEquals(SubtitleMediaKind.SERIES, unknown.kind)
        assertNull(unknown.season)
        assertNull(unknown.episode)
        assertEquals(listOf("zh-Hans"), unknown.languages)
        val explicit = desktopSubtitleQuery(null, chapter("S02E07"), encodedTmdbId = 23, linkedYear = 2020, language = "en")
        assertEquals(2, explicit.season)
        assertEquals(7, explicit.episode)
        assertEquals(11L, explicit.tmdbId)
        assertEquals(2020, explicit.year)
        val movie = desktopSubtitleQuery(null, chapter("S02E07"), encodedTmdbId = 22, language = "en")
        assertEquals(SubtitleMediaKind.MOVIE, movie.kind)
        assertNull(movie.season)
        assertNull(movie.episode)
        assertEquals(11L, movie.tmdbId)
    }

    @Test
    fun cacheDeduplicatesAndCleansOnlyOwnedFiles() {
        val unrelated = Files.writeString(directory.resolve("keep.txt"), "keep")
        var saved: Path? = null
        DesktopSubtitleCache(directory).use { cache ->
            val asset = SubtitleAsset("sample.srt", srt)
            saved = cache.fileFor(asset)
            assertEquals(saved, cache.fileFor(asset))
            assertArrayEquals(srt, Files.readAllBytes(saved!!))
            assertTrue(saved!!.startsWith(directory.resolve("cache/online-subtitles")))
            assertThrows(Exception::class.java) { cache.fileFor(SubtitleAsset("bad.srt", "not a subtitle".toByteArray())) }
        }
        assertFalse(Files.exists(saved!!))
        assertTrue(Files.exists(unrelated))
    }

    @Test
    fun localImportValidatesAndExportDoesNotOverwrite() {
        val local = Files.write(directory.resolve("local.srt"), srt)
        val asset = readDesktopLocalSubtitle(local)
        val copy = directory.resolve("export.srt")
        exportDesktopSubtitle(asset, copy)
        assertArrayEquals(asset.bytes, Files.readAllBytes(copy))
        assertThrows(FileAlreadyExistsException::class.java) { exportDesktopSubtitle(asset, copy) }
        val bad = Files.writeString(directory.resolve("bad.srt"), "<html>no subtitle</html>")
        assertThrows(Exception::class.java) { readDesktopLocalSubtitle(bad) }
    }

    @Test
    fun timingPreferencesAreScopedAndSurviveStoreReopenWithoutRawUrls() {
        val asset = SubtitleAsset("local.srt", srt)
        val otherTrack = SubtitleAsset("local.srt", "1\n00:00:01,000 --> 00:00:02,000\nOther\n".toByteArray())
        val url = "https://example.invalid/private?token=secret"
        fun key(chapterId: Long = 2L, stream: Long = 3L, index: Int = 0, file: SubtitleAsset = asset) =
            desktopSubtitleOffsetKey(1L, chapterId, stream, index, url, file)
        val store = DesktopSubtitleTimingStore(directory)
        store.save(key(), 500L)
        val reopened = DesktopSubtitleTimingStore(directory)
        assertEquals(500L, reopened.read(key()))
        assertEquals(0L, reopened.read(key(chapterId = 4L)))
        assertEquals(0L, reopened.read(key(stream = 7L)))
        assertEquals(0L, reopened.read(key(index = 1)))
        assertEquals(0L, reopened.read(key(file = otherTrack)))
        assertFalse(Files.readString(directory.resolve("subtitle-timing.properties")).contains(url))
        reopened.save(key(), 0L)
        assertEquals(0L, store.read(key()))
        assertThrows(IllegalArgumentException::class.java) { store.save(key(), Long.MAX_VALUE) }
    }

    @Test
    fun legacyImportAndAdjustedExportPreserveTheOriginalFile() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\n\u6E2C\u8A66\u5B57\u5E55\n"
        val bytes = text.toByteArray(java.nio.charset.Charset.forName("Big5"))
        val source = Files.write(directory.resolve("legacy.srt"), bytes)
        val raw = readDesktopLocalSubtitleRaw(source)
        val original = normalizeSubtitleAsset(raw, "Big5")
        assertEquals(text, original.bytes.decodeToString())
        val shifted = shiftSubtitleAsset(original, -500L)
        val originalCopy = directory.resolve("original.srt")
        val adjustedCopy = directory.resolve(desktopAdjustedSubtitleName(original, -500L))
        exportDesktopSubtitle(original, originalCopy)
        exportDesktopSubtitle(shifted, adjustedCopy)
        assertArrayEquals(bytes, Files.readAllBytes(source))
        assertEquals(text, Files.readString(originalCopy))
        assertTrue(Files.readString(adjustedCopy).contains("00:00:00,500 --> 00:00:01,500"))
        assertThrows(FileAlreadyExistsException::class.java) { exportDesktopSubtitle(shifted, originalCopy) }
    }

    @Test
    fun credentialSlotsAreIndependent() {
        val values = mutableMapOf<SubtitleProviderId, String>()
        DesktopOnlineSubtitleSession(store = { provider ->
            object : DesktopDriveCredentialStore {
                override fun read() = values[provider]
                override fun write(value: String) { values[provider] = value }
                override fun clear() { values.remove(provider) }
            }
        }).use { session ->
            session.configure(SubtitleProviderId.ASSRT, "test-assrt")
            session.configure(SubtitleProviderId.SUBDL, "test-subdl")
            assertEquals(setOf(SubtitleProviderId.ASSRT, SubtitleProviderId.SUBDL), session.configured())
            assertThrows(IllegalArgumentException::class.java) { session.configure(SubtitleProviderId.ASSRT, "bad\nkey") }
            session.remove(SubtitleProviderId.ASSRT)
            assertEquals(setOf(SubtitleProviderId.SUBDL), session.configured())
        }
    }
}
