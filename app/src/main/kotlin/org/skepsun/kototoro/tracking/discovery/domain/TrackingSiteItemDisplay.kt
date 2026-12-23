package org.skepsun.kototoro.tracking.discovery.domain

import org.skepsun.kototoro.parsers.model.ContentType
import java.util.Locale
import kotlin.math.roundToInt

private val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
private val REDUNDANT_FORMAT_TOKENS = setOf(
    "MANGA",
    "NOVEL",
    "LIGHT NOVEL",
    "ONE SHOT",
    "ONESHOT",
    "MANHWA",
    "MANHUA",
    "DOUJIN",
    "DOUJINSHI",
    "OEL",
    "ANIME",
    "TV",
    "TV SHORT",
    "TV SPECIAL",
    "MOVIE",
    "OVA",
    "ONA",
    "SPECIAL",
    "MUSIC",
    "PV",
    "CM",
    "RELEASE",
    "BOOK",
    "REAL",
)

fun TrackingSiteItem.displayTitle(): String {
    return AndroidTrackerTitles.display(title.ifBlank { primaryTitle.orEmpty() }, titleVariants)
}

fun TrackingSiteItem.displaySecondaryTitle(): String? {
    return sequenceOf(
        secondaryTitle,
        altTitle,
    ).filterNotNull().firstOrNull { candidate ->
        candidate.isNotBlank() &&
            !candidate.equals(displayTitle(), ignoreCase = true) &&
            !candidate.equals(primaryTitle, ignoreCase = true) &&
            !candidate.equals(title, ignoreCase = true)
    }
}

fun TrackingSiteItem.displaySupportingText(): String? {
    return listOfNotNull(
        progressText?.takeIf { it.isNotBlank() },
        updatedAtText?.takeIf { it.isNotBlank() },
        subtitle?.takeIf { it.isNotBlank() },
    ).joinToString(separator = " · ").ifBlank { null }
}

/**
 * Clean card metadata line below the title: shows only `Status · Start Year` (e.g. `Releasing · 2020`),
 * stripping cramped chapter counts, update timestamps, and redundant media-type labels (the media
 * type is displayed visually in the thumbnail's bottom-right corner triangle badge).
 */
fun TrackingSiteItem.displayCardMetaText(): String? {
    val resolvedStatus = status?.takeIf { it.isNotBlank() }
        ?: subtitle?.extractStatusFallback()
    val resolvedYear = startYear?.takeIf { it in 1900..2100 }?.toString()
        ?: subtitle?.let { YEAR_REGEX.find(it)?.value }
    return listOfNotNull(resolvedStatus, resolvedYear)
        .joinToString(separator = " · ")
        .ifBlank { null }
}

/**
 * Resolves the coarse media category (`MANGA`, `NOVEL`, or `VIDEO`) used for the poster's
 * bottom-right corner triangle icon badge.
 */
fun TrackingSiteItem.resolveCardContentType(): ContentType? {
    val token = (mediaType ?: subtitle).orEmpty().uppercase(Locale.US)
    return when {
        token.contains("NOVEL") || token.contains("RANOBE") || token.contains("小说") -> ContentType.NOVEL
        token.contains("MANGA") || token.contains("MANHWA") || token.contains("MANHUA") ||
            token.contains("ONE SHOT") || token.contains("ONESHOT") || token.contains("DOUJIN") ||
            token.contains("OEL") || token.contains("漫画") -> ContentType.MANGA
        token.contains("ANIME") || token.contains("MOVIE") || token.contains("OVA") ||
            token.contains("ONA") || token.contains("SPECIAL") || token.contains("TV") ||
            token.contains("MUSIC") || token.contains("动画") || token.contains("剧场版") ||
            token.contains("WEB") -> ContentType.VIDEO
        url?.contains("/anime/", ignoreCase = true) == true ||
            url?.contains("/animes/", ignoreCase = true) == true ||
            url?.contains("/movie/", ignoreCase = true) == true ||
            url?.contains("/tv/", ignoreCase = true) == true -> ContentType.VIDEO
        url?.contains("/ranobe/", ignoreCase = true) == true -> ContentType.NOVEL
        url?.contains("/manga/", ignoreCase = true) == true ||
            url?.contains("/mangas/", ignoreCase = true) == true -> ContentType.MANGA
        else -> null
    }
}

private fun String.extractStatusFallback(): String? {
    val parts = split("·").map { it.trim() }.filter { it.isNotEmpty() }
    return parts.firstOrNull { part ->
        val upper = part.uppercase(Locale.US)
        upper !in REDUNDANT_FORMAT_TOKENS &&
            !YEAR_REGEX.containsMatchIn(part) &&
            !part.startsWith("CH ", ignoreCase = true) &&
            !part.startsWith("EP ", ignoreCase = true)
    }
}

fun TrackingSiteItem.displaySubtitle(): String? {
    return listOfNotNull(
        displaySecondaryTitle(),
        displaySupportingText(),
    ).joinToString(separator = " · ").ifBlank { null }
}

fun TrackingSiteItem.displayScoreText(): String? {
    val value = score?.takeIf { it > 0f } ?: return null
    val normalizedValue = ((value / resolveScoreScale(value)) * 10f)
        .coerceIn(0f, 10f)
    return normalizedValue.formatScoreNumber()
}

private fun TrackingSiteItem.resolveScoreScale(value: Float): Float {
    val explicitMax = scoreMax?.takeIf { it > 0f }
    if (explicitMax != null) {
        return explicitMax
    }
    return if (value > 10f) 100f else 10f
}

private fun Float.formatScoreNumber(): String {
    val tenths = (this * 10f).roundToInt()
    return if (tenths % 10 == 0) {
        (tenths / 10).toString()
    } else {
        String.format(Locale.US, "%.1f", tenths / 10f)
    }
}
