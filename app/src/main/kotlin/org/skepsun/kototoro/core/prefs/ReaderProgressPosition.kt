package org.skepsun.kototoro.core.prefs

import androidx.annotation.Keep

@Keep
enum class ReaderProgressPosition {
    LEFT,
    RIGHT,
}


data class ReaderSideProgressSettings(
    val modes: Set<ReaderMode> = defaultModes,
    val heightPercent: Int = DEFAULT_HEIGHT_PERCENT,
    val position: ReaderProgressPosition = ReaderProgressPosition.RIGHT,
) {
    companion object {
        val defaultModes = setOf(ReaderMode.VERTICAL, ReaderMode.WEBTOON)
        val heightRange = 25..90
        const val DEFAULT_HEIGHT_PERCENT = 60

        fun modesFromLegacyPosition(position: String?): Set<ReaderMode> = when (position) {
            "BOTTOM" -> emptySet()
            "LEFT", "RIGHT" -> ReaderMode.entries.toSet()
            else -> defaultModes
        }
    }
}
