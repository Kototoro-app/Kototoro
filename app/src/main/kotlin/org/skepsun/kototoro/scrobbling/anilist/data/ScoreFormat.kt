package org.skepsun.kototoro.scrobbling.anilist.data

/** Explicit scale for MediaList results, independent of the user's AniList display preference. */
internal const val ANILIST_SCORE_100_SELECTION = "score(format: POINT_100)"

internal fun normalizeAniListScore100(score: Double): Float = (score / 100.0).coerceIn(0.0, 1.0).toFloat()
