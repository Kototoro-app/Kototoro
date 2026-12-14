package org.skepsun.kototoro.download.ui.worker

import android.net.Uri
import androidx.work.Data
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownloadTaskDataTest {

	@Test
	fun `content destination uri survives WorkManager serialization`() {
		val destination = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AComics")
		val task = DownloadTask.createExecutionTask(
			executionMangaId = 1L,
			isPaused = false,
			isSilent = false,
			executionChapterIds = null,
			destination = destination,
			format = null,
			allowMeteredNetwork = true,
		)

		assertEquals(destination, DownloadTask(task.toData()).destination)
	}

	@Test
	fun `large chapter selection stays within WorkManager data limit`() {
		val chapterIds = LongArray(193) { it.toLong() + 1L }
		val chapterRefs = chapterIds.map { id ->
			ExecutionChapterRef(
				id = id,
				url = "https://example.com/chapter/$id/" + "abcdefghijklmnopqrstuvwxyz".repeat(4),
				title = "Chapter $id",
				number = id.toFloat(),
				volume = 1,
				branch = null,
			)
		}
		val task = DownloadTask.createExecutionTask(
			executionMangaId = 1L,
			isPaused = false,
			isSilent = false,
			executionChapterIds = chapterIds,
			executionChapterRefs = chapterRefs,
			destination = null,
			format = null,
			allowMeteredNetwork = true,
		)

		val data = task.toData()
		val restored = DownloadTask(data)

		assertTrue(data.toByteArray().size <= Data.MAX_DATA_BYTES)
		assertTrue(restored.executionChapterIds contentEquals chapterIds)
		assertEquals(chapterRefs, restored.executionChapterRefs)
	}

	@Test
	fun `oversized chapter refs fall back to chapter ids`() {
		val chapterIds = LongArray(193) { it.toLong() + 1L }
		val chapterRefs = chapterIds.map { id ->
			ExecutionChapterRef(
				id = id,
				url = buildString {
					append("https://example.com/chapter/")
					append(id)
					var value = id * -7046029254386353131L
					repeat(256) {
						value = value xor (value shl 13)
						value = value xor (value ushr 7)
						value = value xor (value shl 17)
						append(value.toString(36))
					}
				},
				title = "Chapter $id",
				number = id.toFloat(),
				volume = 1,
				branch = null,
			)
		}
		val task = DownloadTask.createExecutionTask(
			executionMangaId = 1L,
			isPaused = false,
			isSilent = false,
			executionChapterIds = chapterIds,
			executionChapterRefs = chapterRefs,
			destination = null,
			format = null,
			allowMeteredNetwork = true,
		)

		val data = task.toData()
		val restored = DownloadTask(data)

		assertTrue(data.toByteArray().size <= Data.MAX_DATA_BYTES)
		assertTrue(restored.executionChapterIds contentEquals chapterIds)
		assertEquals(null, restored.executionChapterRefs)
	}

	@Test
	fun `translate task keeps its kind through WorkManager serialization`() {
		val task = DownloadTask.createExecutionTask(
			executionMangaId = 1L,
			isPaused = false,
			isSilent = true,
			executionChapterIds = longArrayOf(7L),
			destination = null,
			format = null,
			allowMeteredNetwork = true,
			kind = DownloadTaskKind.TRANSLATE,
		)

		val restored = DownloadTask(task.toData())

		// A task that silently degrades to DOWNLOAD would download the chapter and never translate it.
		assertEquals(DownloadTaskKind.TRANSLATE, restored.kind)
		assertTrue(restored.executionChapterIds!!.toList() == listOf(7L))
		// Without the flag the job must reuse existing renders instead of overwriting them.
		assertFalse(restored.isRetranslation)
	}

	@Test
	fun `re-translation task keeps its flag through WorkManager serialization`() {
		val task = DownloadTask.createExecutionTask(
			executionMangaId = 1L,
			isPaused = false,
			isSilent = true,
			executionChapterIds = longArrayOf(7L),
			destination = null,
			format = null,
			allowMeteredNetwork = true,
			kind = DownloadTaskKind.TRANSLATE,
			isRetranslation = true,
		)

		val restored = DownloadTask(task.toData())

		assertEquals(DownloadTaskKind.TRANSLATE, restored.kind)
		assertTrue(restored.isRetranslation)
	}

	@Test
	fun `batch keeps the stream preference and external subtitle language on restore`() {
		val ids = longArrayOf(12L, 15L, 28L)
		val task = DownloadTask.createExecutionTask(
			executionMangaId = 7L,
			isPaused = false,
			isSilent = false,
			executionChapterIds = ids,
			destination = null,
			format = null,
			allowMeteredNetwork = false,
			preferredQuality = "Server B 720p",
			videoSubtitleSelection = "language:en",
		)

		val restored = DownloadTask(task.toData())
		assertTrue(restored.executionChapterIds contentEquals ids)
		assertEquals("Server B 720p", restored.preferredQuality)
		assertEquals("language:en", restored.videoSubtitleSelection)
		assertTrue(task.hasSameRequestAs(restored))
	}

	@Test
	fun `download subtitle selection persists and participates in deduplication`() {
		fun task(selection: String?) = DownloadTask.createExecutionTask(
			executionMangaId = 1L,
			isPaused = false,
			isSilent = false,
			executionChapterIds = longArrayOf(7L),
			destination = null,
			format = null,
			allowMeteredNetwork = true,
			videoSubtitleSelection = selection,
		)

		val english = task("language:en")
		val restored = DownloadTask(english.toData())

		assertEquals("language:en", restored.videoSubtitleSelection)
		assertEquals(english, restored)
		assertTrue(english.hasSameRequestAs(restored))
		assertFalse(english.hasSameRequestAs(task(VideoDownloadSubtitleSelection.NONE)))
		assertEquals(null, DownloadTask(task(null).toData()).videoSubtitleSelection)
		assertEquals(null, DownloadTask(Data.Builder().build()).videoSubtitleSelection)
	}
}
