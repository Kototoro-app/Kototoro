package org.skepsun.kototoro.history.domain

/** A local calendar date as the platform resolved it. */
data class HistoryCalendarDate(val epochDay: Long, val year: Int, val month: Int)

/**
 * The collapsible period a recently read row belongs to. The periods are mutually exclusive and follow the date
 * monotonically, so a list sorted by reading time never leaves a period and comes back to it. [id] stays the same
 * across rebuilds, which is what a stored collapsed state refers to.
 */
sealed interface HistoryPeriodGroup {
    val id: String

    /** Today and the six days before it, plus anything dated in the future by a skewed clock. */
    data object LastSevenDays : HistoryPeriodGroup {
        override val id = "recent"
    }

    /** The rest of the current month. */
    data class ThisMonth(val year: Int, val month: Int) : HistoryPeriodGroup {
        override val id = "this_month:$year-$month"
    }

    /** An earlier month of the current year. */
    data class Month(val year: Int, val month: Int) : HistoryPeriodGroup {
        override val id = "month:$year-$month"
    }

    data class Year(val year: Int) : HistoryPeriodGroup {
        override val id = "year:$year"
    }

    /** No usable reading time. */
    data object Unknown : HistoryPeriodGroup {
        override val id = "unknown"
    }
}

/** [date] is null for a row without a usable reading time. */
fun historyPeriodGroup(date: HistoryCalendarDate?, today: HistoryCalendarDate): HistoryPeriodGroup = when {
    date == null -> HistoryPeriodGroup.Unknown
    date.epochDay >= today.epochDay - 6 -> HistoryPeriodGroup.LastSevenDays
    date.year != today.year -> HistoryPeriodGroup.Year(date.year)
    date.month != today.month -> HistoryPeriodGroup.Month(date.year, date.month)
    else -> HistoryPeriodGroup.ThisMonth(date.year, date.month)
}
