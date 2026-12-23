package org.skepsun.kototoro.video.domain

/** What identifies a subtitle track when a choice has to survive a reload, a stream switch or a new episode. */
internal data class SubtitleTraits(
    val id: String?,
    val language: String?,
    val title: String?,
)

/**
 * Finds the track for the viewer's manual choice ([preferred]: same ID first, then language or title), falling back
 * to [systemLanguage] when there is no such choice or this media does not offer it.
 */
internal fun <T> List<T>.findPreferredSubtitle(
    preferred: SubtitleTraits?,
    systemLanguage: String,
    traits: (T) -> SubtitleTraits,
): T? {
    val manual = preferred?.let { choice ->
        choice.id?.let { savedId -> find { traits(it).id == savedId } } ?: find { track ->
            val candidate = traits(track)
            (!choice.language.isNullOrBlank() && candidate.language.equals(choice.language, ignoreCase = true)) ||
                (!choice.title.isNullOrBlank() && candidate.title.equals(choice.title, ignoreCase = true))
        }
    }
    return manual ?: find { traits(it).language?.startsWith(systemLanguage, ignoreCase = true) == true }
}

/**
 * Cloudstream reports subtitles while the video already plays, so the preferred one may be listed without being part
 * of the loaded media. Returns that track, or null when nothing has to be loaded: a subtitle is already chosen, or the
 * preferred one is embedded, was loaded with the media ([loadedIds]) or cannot be loaded ([failedIds]).
 */
internal fun findLateSubtitle(
    state: SubtitleSessionState,
    loadedIds: Set<String>,
    failedIds: Set<String>,
    preferred: SubtitleTraits?,
    systemLanguage: String,
): PlaybackSubtitle? {
    if (state.selectedTrackId != null || state.pendingTrackId != null) return null
    return state.tracks
        .filter { it.id !in failedIds }
        .findPreferredSubtitle(preferred, systemLanguage) { SubtitleTraits(it.id, it.languageTag, it.label) }
        ?.takeIf { it.origin != SubtitleOrigin.EMBEDDED && it.id !in loadedIds }
}

/**
 * Whether the subtitle a reload just applied stays selected. It gives way when the viewer turned subtitles off or
 * picked another track of this media ([manualId]) while the reload was running.
 */
internal fun keepsReloadedSubtitle(
    reloadedId: String?,
    turnedOff: Boolean,
    manualId: String?,
    availableIds: Set<String>,
): Boolean = reloadedId != null && !turnedOff && (manualId == reloadedId || manualId !in availableIds)
