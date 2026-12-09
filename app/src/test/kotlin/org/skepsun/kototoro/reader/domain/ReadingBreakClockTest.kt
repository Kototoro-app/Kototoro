package org.skepsun.kototoro.reader.domain

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReadingBreakClockTest {

    private val clock = ReadingBreakClock(intervalMillis = 100, resetAfterMillis = 50)

    @Test
    fun `reading time adds up across short interruptions and fires once per interval`() {
        clock.resume(0)
        clock.pause(60)
        clock.resume(80)
        assertFalse(clock.takeIfDue(119))
        assertTrue(clock.takeIfDue(120))
        assertFalse(clock.takeIfDue(121))
        assertTrue(clock.takeIfDue(220))
    }

    @Test
    fun `a long absence starts the count over`() {
        clock.resume(0)
        clock.pause(90)
        clock.resume(140)
        assertFalse(clock.takeIfDue(200))
        assertTrue(clock.takeIfDue(240))
    }
}
