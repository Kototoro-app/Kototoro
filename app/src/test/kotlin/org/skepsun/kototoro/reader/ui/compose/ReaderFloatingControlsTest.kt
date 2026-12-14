package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.reader.ui.croppedPageExportName

class ReaderFloatingControlsTest {

	@Test
	fun `crop and save is opt in and not used by the novel reader`() {
		val crop = ReaderControl.CROP_SAVE
		assertEquals(emptyList<ReaderControl>(), resolveReaderFloatingControls(
			ReaderControl.FLOATING_DEFAULT, translationAvailable = false, translationContextualVisible = false,
		))
		assertEquals(listOf(crop), resolveReaderFloatingControls(
			setOf(crop), translationAvailable = false, translationContextualVisible = false,
		))
		assertEquals(setOf(crop), ReaderControl.limitFloatingControls(setOf(crop)))
		assertEquals(emptySet<ReaderControl>(), ReaderControl.limitNovelFloatingControls(setOf(crop)))
	}

	@Test
	fun `dedicated crop export uses a different basename from an original save`() {
		assertEquals("Title-12-crop.png", croppedPageExportName("Title-12", "png", asSeparateCopy = true))
		assertEquals("Title-12.png", croppedPageExportName("Title-12", "png", asSeparateCopy = false))
	}

	@Test
	fun `stored floating controls are normalized to four supported entries`() {
		val controls = ReaderControl.limitFloatingControls(ReaderControl.entries.toSet())

		assertEquals(ReaderControl.FLOATING.take(4).toSet(), controls)
	}

	@Test
	fun `configured floating controls are limited to four`() {
		val controls = resolveReaderFloatingControls(
			configured = ReaderControl.FLOATING,
			translationAvailable = true,
			translationContextualVisible = false,
		)

		assertEquals(ReaderControl.FLOATING.take(4), controls)
	}

	@Test
	fun `contextual translation is appended when space is available`() {
		val controls = resolveReaderFloatingControls(
			configured = setOf(ReaderControl.SCREEN_ROTATION, ReaderControl.BOOKMARK),
			translationAvailable = true,
			translationContextualVisible = true,
		)

		assertEquals(
			listOf(ReaderControl.SCREEN_ROTATION, ReaderControl.BOOKMARK, ReaderControl.TRANSLATE),
			controls,
		)
	}

	@Test
	fun `contextual translation keeps total at four`() {
		val controls = resolveReaderFloatingControls(
			configured = setOf(
				ReaderControl.SCREEN_ROTATION,
				ReaderControl.SAVE_PAGE,
				ReaderControl.TIMER,
				ReaderControl.BOOKMARK,
			),
			translationAvailable = true,
			translationContextualVisible = true,
		)

		assertEquals(
			listOf(
				ReaderControl.SCREEN_ROTATION,
				ReaderControl.SAVE_PAGE,
				ReaderControl.TIMER,
				ReaderControl.TRANSLATE,
			),
			controls,
		)
	}

	@Test
	fun `translation control is hidden when translation is unavailable`() {
		val controls = resolveReaderFloatingControls(
			configured = setOf(ReaderControl.SCREEN_ROTATION, ReaderControl.TRANSLATE),
			translationAvailable = false,
			translationContextualVisible = true,
		)

		assertEquals(listOf(ReaderControl.SCREEN_ROTATION), controls)
	}

	@Test
	fun `chapters and pages is never exposed as a floating control`() {
		val controls = ReaderControl.limitFloatingControls(setOf(ReaderControl.PAGES_SHEET, ReaderControl.TRANSLATE))

		assertEquals(setOf(ReaderControl.TRANSLATE), controls)
	}

	@Test
	fun `novel floating controls only keep implemented actions`() {
		val controls = ReaderControl.limitNovelFloatingControls(ReaderControl.entries.toSet())

		assertEquals(
			setOf(ReaderControl.TIMER, ReaderControl.BOOKMARK, ReaderControl.TRANSLATE, ReaderControl.TTS),
			controls,
		)
	}

	@Test
	fun `read aloud is a novel-only floating control`() {
		val controls = ReaderControl.limitFloatingControls(setOf(ReaderControl.TTS, ReaderControl.BOOKMARK))

		assertEquals(setOf(ReaderControl.BOOKMARK), controls)
	}
}
