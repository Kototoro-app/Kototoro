package org.skepsun.kototoro.core.ui.preview

enum class TabletPreviewCardStyle {
    CLASSIC,
    APPLE_BOOKS,
    APPLE_TV,
    APPLE_MUSIC,
}

/** Resolved display values; localization, HTML, source models and image loading belong to the host. */
data class TabletPreviewData(
    val id: Long,
    val title: String,
    val authors: String,
    val sourceTitle: String,
    val description: String,
    val tags: List<String>,
    val ratingText: String?,
    val chapterCountText: String?,
    val statusLabel: String?,
    val chapterSections: List<TabletPreviewSection>,
    /** More than one shows Android's branch switch above the chapters (see [tabletPreviewBranches]). */
    val branches: List<String> = emptyList(),
    val selectedBranch: String? = null,
    val altTitle: String? = null,
    val contentRatingLabel: String? = null,
    val chapterCountValue: String? = null,
    val updatedText: String? = null,
)

data class TabletPreviewSection(
    val title: String,
    val chapters: List<TabletPreviewChapter>,
    val countText: String? = null,
)

data class TabletPreviewChapter(
    val id: Long,
    val title: String,
    val metadata: String,
    val numberBadge: String? = null,
)

data class TabletPreviewLabels(
    val close: String,
    val read: String,
    val details: String,
    val addToFavorites: String,
    val unavailable: String,
    val retry: String,
    /** Android's incognito entry: hosts that offer the session-only read pass a label, the others leave it null. */
    val incognito: String? = null,
    val about: String = "Description",
    val showMore: String = "Show More",
    val showLess: String = "Show Less",
    val chaptersCaption: String = "Chapters",
    val statusCaption: String = "Status",
    val updatedCaption: String = "Updated",
    val ratingCaption: String = "Rating",
    val share: String = "Share",
)

enum class TabletPreviewIcon { CLOSE, PLAY, FAVOURITE, RATING }
