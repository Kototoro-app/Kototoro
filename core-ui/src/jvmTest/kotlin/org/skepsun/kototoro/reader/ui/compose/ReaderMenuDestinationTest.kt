package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderMenuDestinationTest {

    @Test
    fun `destinations include Navigate only when host supplies navigate content`() {
        assertEquals(
            listOf(
                ReaderMenuDestination.PAGE,
                ReaderMenuDestination.NAVIGATE,
                ReaderMenuDestination.SETTINGS,
            ),
            resolveReaderMenuDestinations(hasNavigate = true),
        )
        assertEquals(
            listOf(
                ReaderMenuDestination.PAGE,
                ReaderMenuDestination.SETTINGS,
            ),
            resolveReaderMenuDestinations(hasNavigate = false),
        )
    }

    @Test
    fun `initial destination falls back to Page when Navigate is unavailable`() {
        val withoutNavigate = resolveReaderMenuDestinations(hasNavigate = false)
        assertEquals(
            ReaderMenuDestination.PAGE,
            resolveInitialReaderMenuDestination(ReaderMenuDestination.NAVIGATE, withoutNavigate),
        )
        assertEquals(
            ReaderMenuDestination.SETTINGS,
            resolveInitialReaderMenuDestination(ReaderMenuDestination.SETTINGS, withoutNavigate),
        )
    }

    @Test
    fun `auto-expand applies to Navigate and Settings destinations only`() {
        assertFalse(shouldAutoExpandForDestination(ReaderMenuDestination.PAGE))
        assertTrue(shouldAutoExpandForDestination(ReaderMenuDestination.NAVIGATE))
        assertTrue(shouldAutoExpandForDestination(ReaderMenuDestination.SETTINGS))
    }
}
