package org.skepsun.kototoro.tracking.discovery.domain

import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.looksLikeLocalNovelContent
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

internal fun Content.trackingFamily(): ContentTypeFamily = when {
    looksLikeLocalVideoContent() -> ContentTypeFamily.VIDEO
    looksLikeLocalNovelContent() -> ContentTypeFamily.NOVEL
    else -> source.getContentType().contentFamily()
}

internal fun ScrobblerService.supportsBinding(type: ContentType?): Boolean =
    type == null || type == ContentType.OTHER || publicSite.supports(type.contentFamily().name)

/** A novel may have a /manga/ URL. Do not infer a mismatch from a URL, title, or missing subtype. */
internal fun TrackingSiteItem.matchesBindingType(type: ContentType?): Boolean {
    if (!service.supportsBinding(type)) return false
    val family = type?.contentFamily() ?: return true
    if (family == ContentTypeFamily.OTHER || mediaType.isNullOrBlank()) return true
    return when (mediaType.trim().lowercase()) {
        "light_novel", "light novel", "novel", "web novel", "ranobe", "小说", "小說" ->
            family == ContentTypeFamily.NOVEL
        "manga", "manhwa", "manhua", "one_shot", "one shot", "doujinshi", "漫画", "漫畫" ->
            family == ContentTypeFamily.MANGA
        "anime", "tv", "movie", "ova", "ona", "动画", "動畫" -> family == ContentTypeFamily.VIDEO
        else -> true
    }
}

/** A mixed selection is never narrowed globally. Counts describe types, not successful matches. */
internal fun eligibleBindingCounts(families: List<ContentTypeFamily>): Map<ScrobblerService, Int> {
    val counts = families.groupingBy { it }.eachCount()
    return ScrobblerService.entries.associateWith { service ->
        counts.entries.sumOf { (family, count) -> if (service.publicSite.supports(family.name)) count else 0 }
    }.filterValues { it > 0 }
}
