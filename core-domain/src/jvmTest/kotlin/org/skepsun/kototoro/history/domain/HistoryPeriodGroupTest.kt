package org.skepsun.kototoro.history.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

class HistoryPeriodGroupTest {

    private fun date(text: String) = LocalDate.parse(text).let {
        HistoryCalendarDate(it.toEpochDay(), it.year, it.monthValue)
    }

    private fun group(item: String, today: String) = historyPeriodGroup(date(item), date(today))

    @Test
    fun `the last seven days include today and end before the seventh day back`() {
        val today = "2026-12-20"
        assertEquals(HistoryPeriodGroup.LastSevenDays, group("2026-12-20", today))
        assertEquals(HistoryPeriodGroup.LastSevenDays, group("2026-12-14", today))
        assertEquals(HistoryPeriodGroup.ThisMonth(2026, 12), group("2026-12-13", today))
        assertEquals(HistoryPeriodGroup.ThisMonth(2026, 12), group("2026-12-01", today))
        assertEquals(HistoryPeriodGroup.Month(2026, 11), group("2026-11-30", today))
        assertEquals(HistoryPeriodGroup.Month(2026, 1), group("2026-01-01", today))
        assertEquals(HistoryPeriodGroup.Year(2025), group("2025-12-31", today))
    }

    @Test
    fun `the last seven days reach across a month and a year boundary`() {
        assertEquals(HistoryPeriodGroup.LastSevenDays, group("2026-11-27", "2026-12-03"))
        assertEquals(HistoryPeriodGroup.Month(2026, 11), group("2026-11-26", "2026-12-03"))
        assertEquals(HistoryPeriodGroup.LastSevenDays, group("2025-12-28", "2026-01-03"))
        assertEquals(HistoryPeriodGroup.Year(2025), group("2025-12-27", "2026-01-03"))
    }

    @Test
    fun `future and missing dates have a group of their own place`() {
        assertEquals(HistoryPeriodGroup.LastSevenDays, group("2027-03-01", "2026-12-20"))
        assertEquals(HistoryPeriodGroup.Unknown, historyPeriodGroup(null, date("2026-12-20")))
    }

    @Test
    fun `ids are stable and distinct`() {
        assertEquals("recent", HistoryPeriodGroup.LastSevenDays.id)
        assertEquals("this_month:2026-12", HistoryPeriodGroup.ThisMonth(2026, 12).id)
        assertEquals("month:2026-11", HistoryPeriodGroup.Month(2026, 11).id)
        assertEquals("year:2025", HistoryPeriodGroup.Year(2025).id)
        assertEquals("unknown", HistoryPeriodGroup.Unknown.id)
    }
}
