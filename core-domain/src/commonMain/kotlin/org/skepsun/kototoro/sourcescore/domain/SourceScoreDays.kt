package org.skepsun.kototoro.sourcescore.domain

/** UTC day numbers as the service uses them (`YYYY-MM-DD`), shared by the upload protocol. */
object SourceScoreDays {

    const val MILLIS_PER_DAY = 86_400_000L

    fun today(nowMillis: Long): Long = nowMillis.floorDiv(MILLIS_PER_DAY)

    /** Milliseconds since the epoch at which [epochDay] starts (UTC midnight). */
    fun startMillis(epochDay: Long): Long = epochDay * MILLIS_PER_DAY

    /** Milliseconds since the epoch at which the UTC day after [nowMillis] starts. */
    fun nextStartMillis(nowMillis: Long): Long = startMillis(today(nowMillis) + 1)

    /** Epoch day number to `YYYY-MM-DD` (Howard Hinnant's `civil_from_days`). */
    fun format(epochDay: Long): String {
        val z = epochDay + 719_468
        val era = z.floorDiv(146_097)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = if (mp < 10) mp + 3 else mp - 9
        val year = yoe + era * 400 + if (month <= 2) 1 else 0
        return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    }

    /** Strict `YYYY-MM-DD` to an epoch day; null for anything else, including impossible dates. */
    fun parse(text: String): Long? {
        if (text.length != 10 || text[4] != '-' || text[7] != '-') return null
        for (index in 0 until 10) {
            if (index != 4 && index != 7 && text[index] !in '0'..'9') return null
        }
        val year = text.substring(0, 4).toIntOrNull()?.toLong() ?: return null
        val month = text.substring(5, 7).toIntOrNull()?.toLong() ?: return null
        val day = text.substring(8, 10).toIntOrNull()?.toLong() ?: return null
        val y2 = if (month <= 2) year - 1 else year
        val era = y2.floorDiv(400)
        val yoe = y2 - era * 400
        val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val epochDay = era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
        return epochDay.takeIf { format(it) == text }
    }
}
