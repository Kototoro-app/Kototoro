package org.skepsun.kototoro.list.ui.compose

val ContentCardStartGroupBadges: Set<String> = setOf("source", "language", "tracker", "content_type")

/** The optional type icon is last so it does not crowd the established badges. */
val ContentCardBadgeOrder: List<String> =
    listOf("source", "language", "tracker", "folder", "reading_status", "favorite", "saved", "pin", "score", "nsfw", "content_type")

enum class ContentCardBadgePosition(val value: String) {
    AUTO("auto"),
    TOP_START("start"),
    TOP_END("end"),
}

fun configuredCardBadgePosition(badge: String, positions: Set<String>): ContentCardBadgePosition {
    val start = "$badge:start" in positions
    val end = "$badge:end" in positions
    return when {
        start && !end -> ContentCardBadgePosition.TOP_START
        end && !start -> ContentCardBadgePosition.TOP_END
        else -> ContentCardBadgePosition.AUTO
    }
}

fun withCardBadgePosition(
    positions: Set<String>,
    badge: String,
    position: ContentCardBadgePosition,
): Set<String> = buildSet {
    addAll(positions.filterNot { it.substringBefore(':') == badge })
    if (position != ContentCardBadgePosition.AUTO) add("$badge:${position.value}")
}

private fun isTopStart(badge: String, positions: Set<String>): Boolean = when (configuredCardBadgePosition(badge, positions)) {
    ContentCardBadgePosition.AUTO -> badge in ContentCardStartGroupBadges
    ContentCardBadgePosition.TOP_START -> true
    ContentCardBadgePosition.TOP_END -> false
}

fun contentCardStartBadges(badges: Set<String>, positions: Set<String> = emptySet()): List<String> =
    ContentCardBadgeOrder.filter { it in badges && isTopStart(it, positions) }

fun contentCardEndBadges(badges: Set<String>, positions: Set<String> = emptySet()): List<String> =
    ContentCardBadgeOrder.filter { it in badges && !isTopStart(it, positions) }

/** A community mean replaces, never duplicates, the source or tracker score badge. */
fun selectContentCardScore(preferCommunity: Boolean, communityScore: String?, sourceScore: String?): String? =
    communityScore?.takeIf { preferCommunity && it.isNotBlank() } ?: sourceScore

/** The optional end type cannot consume the opposite group or the full cover width. */
fun keepEndContentType(startWidth: Int, endWidth: Int, usableWidth: Int, gap: Int): Boolean =
    endWidth < usableWidth && startWidth + endWidth + gap <= usableWidth
