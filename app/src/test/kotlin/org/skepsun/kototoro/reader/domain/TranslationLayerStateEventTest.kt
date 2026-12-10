package org.skepsun.kototoro.reader.domain

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TranslationLayerStateEventTest {

	@Test
	fun `a newly produced translated image reloads the page`() {
		assertTrue(TranslationLayerStateEvent(1L, TranslationLayerState.READY, producedNewImage = true).needsPageReload())
	}

	@Test
	fun `a ready report about an already cached translation does not reload the page`() {
		assertFalse(TranslationLayerStateEvent(1L, TranslationLayerState.READY).needsPageReload())
	}

	@Test
	fun `states other than ready never reload the page`() {
		for (state in listOf(TranslationLayerState.IDLE, TranslationLayerState.GENERATING, TranslationLayerState.FAILED)) {
			assertFalse(TranslationLayerStateEvent(1L, state, producedNewImage = true).needsPageReload())
		}
	}
}
