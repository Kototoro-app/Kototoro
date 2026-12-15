package org.skepsun.kototoro.video.ui

internal fun canShowPortraitEpisodes(
    isPortrait: Boolean,
    isTv: Boolean,
    inPip: Boolean,
    screenLocked: Boolean,
    hasEpisodes: Boolean,
): Boolean = isPortrait && !isTv && !inPip && !screenLocked && hasEpisodes
