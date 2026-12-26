package org.skepsun.kototoro.reader.ui.compose

internal enum class ReaderTopChrome { Hidden, Full, BackOnly }

internal fun shouldKeepReaderBack(
    enabled: Boolean,
    smallestScreenWidthDp: Int,
    windowWidthDp: Float,
    isTv: Boolean,
): Boolean = enabled && !isTv && smallestScreenWidthDp >= 600 && windowWidthDp >= 600f

internal fun resolveReaderTopChrome(
    controlsVisible: Boolean,
    keepBackInThisWindow: Boolean,
    expandedPanelVisible: Boolean,
    isTv: Boolean,
    simplifiedFourControlReader: Boolean = false,
): ReaderTopChrome = when {
    expandedPanelVisible && (isTv || keepBackInThisWindow || simplifiedFourControlReader) -> ReaderTopChrome.Hidden
    controlsVisible -> ReaderTopChrome.Full
    keepBackInThisWindow -> ReaderTopChrome.BackOnly
    else -> ReaderTopChrome.Hidden
}
