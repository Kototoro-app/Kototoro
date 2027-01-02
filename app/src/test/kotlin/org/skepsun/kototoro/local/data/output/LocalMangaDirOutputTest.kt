package org.skepsun.kototoro.local.data.output

import android.net.Uri
import com.hippo.unifile.UniFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.local.data.ContentIndex
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrIdentity
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrStore
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrOriginalDeletion
import java.io.File

class LocalMangaDirOutputTest {

	@TempDir
	lateinit var root: File

	@BeforeEach
	fun setUp() {
		mockkStatic(Uri::class)
		every { Uri.fromFile(any()) } answers {
			val uriText = firstArg<File>().toURI().toString()
			mockk<Uri> {
				every { scheme } returns "file"
				every { toString() } returns uriText
			}
		}
	}

	@AfterEach
	fun tearDown() {
		unmockkStatic(Uri::class)
	}

	@Test
	fun `deleting one chapter preserves other downloaded chapters`() = runTest {
		val chapters = listOf(chapter(1L), chapter(2L))
		val manga = content(chapters)
		val firstFile = File(root, "chapter_1.cbz").apply { writeText("first") }
		val secondFile = File(root, "chapter_2.cbz").apply { writeText("second") }
		val index = ContentIndex(null).apply {
			setContentInfo(manga)
			addChapter(chapters[0].withIndex(0), firstFile.name)
			addChapter(chapters[1].withIndex(1), secondFile.name)
		}
		File(root, LocalContentOutput.ENTRY_NAME_INDEX).writeText(index.toString())

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), manga, root).use { output ->
			output.deleteChapters(setOf(chapters[0].id))
			output.finish()
		}

		assertFalse(firstFile.exists())
		assertTrue(secondFile.isFile)
		val updatedIndex = ContentIndex(File(root, LocalContentOutput.ENTRY_NAME_INDEX).readText())
		assertTrue(updatedIndex.getChapterFileName(chapters[0].id) == null)
		assertTrue(updatedIndex.getChapterFileName(chapters[1].id) == secondFile.name)
	}

	@Test
	fun `opening output with resolved chapters preserves remote URLs during deletion`() = runTest {
		val chapters = listOf(chapter(1L), chapter(2L))
		val manga = content(chapters)
		writeIndex(manga, chapters.associateWith { "${it.id}.cbz" })
		chapters.forEach { File(root, "${it.id}.cbz").writeText("chapter") }
		val resolved = manga.copy(chapters = chapters.map { it.copy(url = "file:///manga/${it.id}.cbz") })

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), resolved, root).use { output ->
			output.deleteChapters(setOf(1L))
			output.finish()
		}

		val index = readIndex()
		assertEquals(chapters.map { it.url }, index.getContentInfo()?.chapters?.map { it.url })
		assertNull(index.getChapterFileName(1L))
		assertEquals("2.cbz", index.getChapterFileName(2L))
	}

	@Test
	fun `deleting incomplete chapter with remote id url does not require file uri`() = runTest {
		val incompleteChapter = chapter(7009L).copy(url = "7009")
		val manga = content(listOf(incompleteChapter))
		val index = ContentIndex(null).apply {
			setContentInfo(manga)
		}
		File(root, LocalContentOutput.ENTRY_NAME_INDEX).writeText(index.toString())

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), manga, root).use { output ->
			output.deleteChapters(setOf(incompleteChapter.id))
			output.finish()
		}

		assertTrue(File(root, LocalContentOutput.ENTRY_NAME_INDEX).isFile)
	}

	@Test
	fun `deleting one epub chapter preserves file until its final chapter is deleted`() = runTest {
		val chapters = listOf(chapter(11L), chapter(12L))
		val manga = content(chapters)
		val epub = File(root, "volume.epub").apply { writeText("epub") }
		writeIndex(manga, chapters.associateWith { epub.name })

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), manga, root).use { output ->
			output.deleteChapters(setOf(chapters[0].id))
			output.finish()
		}

		assertTrue(epub.isFile)
		val afterFirstDelete = readIndex()
		assertNull(afterFirstDelete.getChapterFileName(chapters[0].id))
		assertTrue(afterFirstDelete.getChapterFileName(chapters[1].id) == epub.name)

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), manga, root).use { output ->
			output.deleteChapters(setOf(chapters[1].id))
			output.finish()
		}

		assertFalse(epub.exists())
		assertNull(readIndex().getChapterFileName(chapters[1].id))
	}

	@Test
	fun `deleting nested chapter removes its directory`() = runTest {
		val selected = chapter(21L)
		val manga = content(listOf(selected))
		val chapterDirectory = File(root, "volume/chapter_1").apply { mkdirs() }
		File(chapterDirectory, "page.jpg").writeText("page")
		writeIndex(manga, mapOf(selected to "volume/chapter_1"))

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), manga, root).use { output ->
			output.deleteChapters(setOf(selected.id))
			output.finish()
		}

		assertFalse(chapterDirectory.exists())
	}

	@Test
	fun `deleting root image chapter removes only root images`() = runTest {
		val selected = chapter(31L)
		val manga = content(listOf(selected))
		val firstPage = File(root, "001.jpg").apply { writeText("first") }
		val secondPage = File(root, "002.png").apply { writeText("second") }
		val unrelated = File(root, "notes.txt").apply { writeText("keep") }
		writeIndex(manga, mapOf(selected to ""))
		assertEquals("", readIndex().getChapterFileName(selected.id))

		LocalContentDirOutput(checkNotNull(UniFile.fromFile(root)), manga, root).use { output ->
			output.deleteChapters(setOf(selected.id))
			output.finish()
		}

		assertFalse(firstPage.exists())
		assertFalse(secondPage.exists())
		assertTrue(unrelated.isFile)
	}

	@Test
	fun `bulk delete tolerates missing files and stale chapter ids`() = runTest {
		val chapters = listOf(chapter(41L), chapter(42L), chapter(43L))
		val manga = content(chapters)
		val first = File(root, "41.cbz").apply { writeText("first") }
		val third = File(root, "43.cbz").apply { writeText("third") }
		// 42.cbz was already removed outside the app; 999 is no longer in the index at all.
		writeIndex(manga, chapters.associateWith { "${it.id}.cbz" })

		LocalContentUtil(manga, checkNotNull(UniFile.fromFile(root)), root)
			.deleteChapters(chapters.mapTo(HashSet()) { it.id } + 999L)

		assertFalse(first.exists())
		assertFalse(third.exists())
		val updated = readIndex()
		chapters.forEach { assertNull(updated.getChapterFileName(it.id), "chapter ${it.id} still indexed") }
	}

	@Test
    fun `only physically deleted archive releases its original owner after local ID changes`() = runTest {
        val chapters = listOf(chapter(51), chapter(52), chapter(53))
        val manga = content(chapters)
        val files = chapters.map { File(root, "${it.id}.cbz") }
        // The mockable Android SDK has no Uri implementation. Stub concrete values outside
        // MockK's Uri.fromFile answer to avoid nested recordings returning relaxed empty strings.
        for (file in files) {
            val fileUri = mockk<Uri>()
            every { fileUri.scheme } returns "file"
            every { fileUri.path } returns file.absolutePath
            every { fileUri.toString() } returns file.toURI().toString()
            every { Uri.fromFile(file) } returns fileUri
        }
        files[0].writeText("original one")
        files[2].writeText("original three")
        writeIndex(manga, chapters.zip(files.map { it.name }).toMap())
        val store = PreparedSrStore(File(root, "derived"), { 32_768L }, 0)
        val page = "a".repeat(64)
        val keys = files.mapIndexed { i, file ->
            val owner = PreparedSrIdentity.owner("original source", 77, 100L + i)
            val key = PreparedSrStore.ChapterKey(owner, page, page)
            val locator = PreparedSrStore.ArchiveLocator(
                PreparedSrIdentity.descriptorHash("file:" + file.canonicalPath), listOf("p"),
            )
            store.begin(key, listOf(page), 4096, locator).use { tx ->
                tx.writePage(page, PreparedSrStore.Format.JPEG) { it.write(1) }
                tx.commit()
            }
            key
        }
        LocalContentUtil(manga, checkNotNull(UniFile.fromFile(root)), root)
            .deleteChapters(setOf(51L, 52L, 999L)) { PreparedSrOriginalDeletion.capture(store, it, tree = false) }
        assertFalse(files[0].exists())
        assertNull(store.open(keys[0]))
        store.open(keys[1])!!.close() // already absent before the app tried; not proof of deletion
        store.open(keys[2])!!.close()
        assertEquals("original three", files[2].readText())
    }

	private fun writeIndex(manga: Content, chapters: Map<ContentChapter, String>) {
		val index = ContentIndex(null).apply {
			setContentInfo(manga.copy(chapters = null))
			chapters.entries.forEachIndexed { position, (chapter, fileName) ->
				addChapter(chapter.withIndex(position), fileName)
			}
		}
		File(root, LocalContentOutput.ENTRY_NAME_INDEX).writeText(index.toString())
	}

	private fun readIndex(): ContentIndex =
		ContentIndex(File(root, LocalContentOutput.ENTRY_NAME_INDEX).readText())

	private fun chapter(id: Long) = ContentChapter(
		id = id,
		title = "Chapter $id",
		number = id.toFloat(),
		volume = 0,
		url = "/chapter/$id",
		scanlator = null,
		uploadDate = 0L,
		branch = null,
		source = TestSource,
	)

	private fun content(chapters: List<ContentChapter>) = Content(
		id = 42L,
		title = "Test manga",
		altTitles = emptySet(),
		url = "/manga/42",
		publicUrl = "https://example.com/manga/42",
		rating = 0f,
		contentRating = null,
		coverUrl = null,
		tags = emptySet(),
		state = null,
		authors = emptySet(),
		chapters = chapters,
		source = TestSource,
	)

	private fun <T> T.withIndex(index: Int) = IndexedValue(index, this)

	private data object TestSource : ContentSource {
		override val name = "TEST"
		override val locale = "en"
		override val contentType = ContentType.MANGA
	}
}
