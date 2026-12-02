package org.skepsun.kototoro.reader.ui.compose

/**
 * Top-level destinations in the manga reader bottom sheet.
 * Dragging the sheet handle resizes the sheet without switching destinations; tapping a destination
 * switches directly and expands the sheet when the destination needs room.
 */
enum class ReaderMenuDestination {
    PAGE,
    NAVIGATE,
    SETTINGS,
}

/** Sub-tabs within [ReaderMenuDestination.SETTINGS]. */
enum class ReaderSettingsTab {
    LAYOUT,
    DISPLAY,
    TRANSLATION,
}

/**
 * Whether selecting [destination] from a compact half/peek sheet should automatically expand the
 * sheet to three-quarter height so lists or previews have comfortable room.
 */
fun shouldAutoExpandForDestination(destination: ReaderMenuDestination): Boolean =
    destination == ReaderMenuDestination.NAVIGATE || destination == ReaderMenuDestination.SETTINGS

/** Resolves the ordered destination tabs offered by a host (omitting [ReaderMenuDestination.NAVIGATE] when absent). */
fun resolveReaderMenuDestinations(hasNavigate: Boolean): List<ReaderMenuDestination> = buildList {
    add(ReaderMenuDestination.PAGE)
    if (hasNavigate) {
        add(ReaderMenuDestination.NAVIGATE)
    }
    add(ReaderMenuDestination.SETTINGS)
}

/** Clamps a requested [initial] destination to one present in [available], falling back to [ReaderMenuDestination.PAGE]. */
fun resolveInitialReaderMenuDestination(
    initial: ReaderMenuDestination,
    available: List<ReaderMenuDestination>,
): ReaderMenuDestination = if (initial in available) initial else ReaderMenuDestination.PAGE
