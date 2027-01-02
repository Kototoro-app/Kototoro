package org.skepsun.kototoro.tracking.domain

data class TrackingChapter(
    val id: Long,
    val number: Float,
    val branch: String?,
    val title: String?,
    val url: String,
)

private val seasonPatterns = listOf(
    Regex("""\bS(?:eason)?\s*(\d+)\b""", RegexOption.IGNORE_CASE),
    Regex("""\bPart\s*(\d+)\b""", RegexOption.IGNORE_CASE),
    Regex("""/s(\d+)(?:[/-]|$)""", RegexOption.IGNORE_CASE),
    Regex("""[/-]s(\d+)(?:[/-]|$)""", RegexOption.IGNORE_CASE)
)

fun resolveAbsoluteChapterNumber(
    chapters: List<TrackingChapter>,
    targetChapter: TrackingChapter
): Int {
    val branchChapters = chapters.filter { it.branch == targetChapter.branch }
    if (branchChapters.isEmpty()) return 1

    // Detect chronology before accumulating season offsets.
    var ascendingCount = 0
    var descendingCount = 0
    var prevNumForDir: Float? = null
    for (ch in branchChapters) {
        val num = ch.number
        if (num > 0f) {
            if (prevNumForDir != null) {
                if (num > prevNumForDir) {
                    ascendingCount++
                } else if (num < prevNumForDir) {
                    descendingCount++
                }
            }
            prevNumForDir = num
        }
    }
    val isNewestFirst = descendingCount > ascendingCount
    val chronologicalChapters = if (isNewestFirst) branchChapters.reversed() else branchChapters

    // Numbering can restart at a season boundary.
    var seasonOffset = 0f
    var prevValidNumber = 0f
    var targetAbsoluteNumber = -1

    fun extractSeason(title: String?, url: String?): Int? {
        title?.let { t ->
            for (pattern in seasonPatterns) {
                pattern.find(t)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            }
        }
        url?.let { u ->
            for (pattern in seasonPatterns) {
                pattern.find(u)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    for (i in chronologicalChapters.indices) {
        val ch = chronologicalChapters[i]
        val chNum = if (ch.number > 0f) ch.number else (prevValidNumber + 1f)

        if (i > 0) {
            val prevCh = chronologicalChapters[i - 1]
            val prevChNum = if (prevCh.number > 0f) prevCh.number else prevValidNumber

            val prevSeason = if (chNum <= prevChNum) extractSeason(prevCh.title, prevCh.url) else null
            val currSeason = if (prevSeason != null) extractSeason(ch.title, ch.url) else null

            val hasExplicitSeasonChange = currSeason != null && prevSeason != null && currSeason > prevSeason
            val hasNumberReset = chNum < prevChNum && chNum <= 5f && (
                i == chronologicalChapters.size - 1 ||
                (i + 1 < chronologicalChapters.size &&
                    (chronologicalChapters[i + 1].number.takeIf { it > 0f } ?: (chNum + 1f)) <= prevChNum)
            )

            if (hasExplicitSeasonChange || hasNumberReset) {
                seasonOffset += prevChNum
            }
        }

        val absoluteNumber = chNum + seasonOffset
        prevValidNumber = if (ch.number > 0f) ch.number else chNum

        if (ch.id == targetChapter.id) {
            targetAbsoluteNumber = absoluteNumber.toInt()
            break
        }
    }

    return if (targetAbsoluteNumber > 0) {
        targetAbsoluteNumber
    } else {
        if (targetChapter.number > 0f) {
            targetChapter.number.toInt()
        } else {
            branchChapters.indexOf(targetChapter) + 1
        }
    }
}
