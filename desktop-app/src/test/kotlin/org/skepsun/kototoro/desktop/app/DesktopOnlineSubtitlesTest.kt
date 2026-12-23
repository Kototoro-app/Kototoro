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
        val asset = DesktopValidatedSubtitle.decode(SubtitleAsset("local.srt", srt))
        val otherTrack = DesktopValidatedSubtitle.decode(SubtitleAsset("local.srt",
            "1\n00:00:01,000 --> 00:00:02,000\nOther\n".toByteArray()))
        val url = "https://example.invalid/private?token=secret"
        fun key(contentId: Long? = 1L, source: String? = "source-a", chapterId: Long = 2L,
            stream: Long = 3L, streamSource: String = "source-a", index: Int = 0,
            file: DesktopValidatedSubtitle = asset, savesProgress: Boolean = true) =
            desktopSubtitleOffsetKey(contentId, source, chapterId, source, stream, streamSource, index, url,
                file, savesProgress)
        val store = DesktopSubtitleTimingStore(directory)
        store.save(key(), 500L)
        val reopened = DesktopSubtitleTimingStore(directory)
        assertEquals(500L, reopened.read(key()))
        assertEquals(0L, reopened.read(key(chapterId = 4L)))
        assertEquals(0L, reopened.read(key(stream = 7L)))
        assertEquals(0L, reopened.read(key(index = 1)))
        assertEquals(0L, reopened.read(key(file = otherTrack)))
        assertEquals(0L, reopened.read(key(source = "source-b")))
        assertEquals(0L, reopened.read(key(streamSource = "source-b")))
        assertNull(key(contentId = null))
        assertNull(key(contentId = 0L))
        assertNull(key(source = " "))
        assertNull(key(chapterId = 0L))
        assertNull(key(stream = 0L))
        assertNull(key(streamSource = ""))
        assertNull(key(index = -1))
        assertNull(key(savesProgress = false))
        val privateDirectory = Files.createDirectory(directory.resolve("incognito"))
        val privateStore = DesktopSubtitleTimingStore(privateDirectory)
        assertEquals(0L, privateStore.read(key(savesProgress = false)))
        privateStore.save(key(savesProgress = false), 500L)
        assertFalse(Files.exists(privateDirectory.resolve("subtitle-timing.properties")))
        val saved = Files.readString(directory.resolve("subtitle-timing.properties"))
        assertFalse(saved.contains(url))
        assertFalse(saved.contains("source-a"))
        reopened.save(key(), 0L)
        assertEquals(0L, store.read(key()))
        assertThrows(IllegalArgumentException::class.java) { store.save(key(), Long.MAX_VALUE) }
    }

    @Test
    fun legacyOriginalExportsAreByteExactAndAdjustedCopyRemainsUtf8() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\n\u6E2C\u8A66\u5B57\u5E55\n"
        for (encoding in listOf("GB18030", "Big5")) {
            val bytes = text.toByteArray(java.nio.charset.Charset.forName(encoding))
            val source = Files.write(directory.resolve("$encoding-legacy.srt"), bytes)
            val raw = readDesktopLocalSubtitleRaw(source)
            val asset = DesktopValidatedSubtitle.decode(raw, encoding)
            assertEquals(text, asset.normalized.bytes.decodeToString())
            // Source and raw caller bytes must not affect the already validated retained original.
            raw.bytes.fill(0)
            val shifted = shiftSubtitleAsset(asset.normalized, -500L)
            val originalCopy = directory.resolve("$encoding-original.srt")
            val adjustedCopy = directory.resolve(desktopAdjustedSubtitleName(asset.normalized, -500L))
            asset.exportOriginal(originalCopy)
            exportDesktopSubtitle(shifted, adjustedCopy)
            assertArrayEquals(bytes, Files.readAllBytes(source))
            assertArrayEquals(bytes, Files.readAllBytes(originalCopy))
            assertTrue(Files.readString(adjustedCopy).contains("00:00:00,500 --> 00:00:01,500"))
            assertThrows(FileAlreadyExistsException::class.java) { asset.exportOriginal(originalCopy) }
            assertThrows(FileAlreadyExistsException::class.java) { exportDesktopSubtitle(shifted, originalCopy) }
            assertThrows(IllegalArgumentException::class.java) { asset.exportOriginal(directory.resolve("unsafe.exe")) }
            assertFalse(Files.exists(directory.resolve("unsafe.exe")))
        }
    }

    @Test
    fun invalidNegativeOffsetIsNotRestoredOrAccepted() {
        val asset = DesktopValidatedSubtitle.decode(SubtitleAsset("local.srt", srt))
        assertEquals(-500L, asset.checkedRestoreOffset(-500L))
        assertEquals(0L, asset.checkedRestoreOffset(-2500L))
        assertThrows(org.skepsun.kototoro.core.net.subtitle.SubtitleProviderException::class.java) {
            asset.validateOffset(-2500L)
        }
        asset.validateOffset(0L)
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
