package org.skepsun.kototoro.core.ui.compose

import androidx.compose.runtime.Immutable

/** The existing compact, editorial and centered cinema presentations, respectively. */
enum class DetailsMediaStyle {
    MANGA,
    NOVEL,
    VIDEO,
}

/** Resolves the media family, and with it the details presentation, for the given content type name. */
fun resolveMediaFamily(contentTypeName: String?): DetailsMediaStyle = when (contentTypeName) {
    "VIDEO", "HENTAI_VIDEO" -> DetailsMediaStyle.VIDEO
    "NOVEL", "HENTAI_NOVEL" -> DetailsMediaStyle.NOVEL
    else -> DetailsMediaStyle.MANGA
}

/** Shared layout & visual weighting policy derived from [DetailsMediaStyle]. */
@Immutable
data class DetailsMediaStylePolicy(
    val style: DetailsMediaStyle,
    val showPagesTab: Boolean,
    val showBookmarksTab: Boolean,
    val useVideoHeroBackdrop: Boolean,
    val useCenteredHeroHeader: Boolean,
    val useInlineEpisodePreview: Boolean,
    val dominantBackgroundStrength: Float,
    val synopsisCollapsedMaxLines: Int,
    val synopsisLineHeightScale: Float,
    val centerCoverWithoutPanorama: Boolean = false,
)

/** Automatic presentation; callers without a custom selection retain the original behavior. */
fun detailsMediaStylePolicy(contentTypeName: String?): DetailsMediaStylePolicy =
    detailsMediaStylePolicy(resolveMediaFamily(contentTypeName))

/** Visual preference only. Media capabilities continue following the real content family. */
@Immutable
data class DetailsStyleSelection(
    val custom: Boolean = false,
    val manga: DetailsMediaStyle = DetailsMediaStyle.MANGA,
    val novel: DetailsMediaStyle = DetailsMediaStyle.NOVEL,
    val video: DetailsMediaStyle = DetailsMediaStyle.VIDEO,
) {
    fun styleFor(family: DetailsMediaStyle): DetailsMediaStyle = when (family) {
        DetailsMediaStyle.MANGA -> manga
        DetailsMediaStyle.NOVEL -> novel
        DetailsMediaStyle.VIDEO -> video
    }
}

fun detailsMediaStylePolicy(contentTypeName: String?, selection: DetailsStyleSelection): DetailsMediaStylePolicy {
    val family = resolveMediaFamily(contentTypeName)
    val media = detailsMediaStylePolicy(family)
    if (!selection.custom || contentTypeName == null) return media
    val visual = detailsMediaStylePolicy(selection.styleFor(family))
    return visual.copy(
        showPagesTab = media.showPagesTab,
        showBookmarksTab = media.showBookmarksTab,
        useInlineEpisodePreview = media.useInlineEpisodePreview,
        centerCoverWithoutPanorama = visual.style == DetailsMediaStyle.VIDEO,
    )
}

fun detailsMediaStylePolicy(style: DetailsMediaStyle): DetailsMediaStylePolicy = when (style) {
    DetailsMediaStyle.VIDEO -> DetailsMediaStylePolicy(
        style = style,
        showPagesTab = false,
        showBookmarksTab = true,
        useVideoHeroBackdrop = true,
        useCenteredHeroHeader = true,
        useInlineEpisodePreview = true,
        dominantBackgroundStrength = 1.0f,
        synopsisCollapsedMaxLines = 3,
        synopsisLineHeightScale = 1.35f,
    )
    DetailsMediaStyle.NOVEL -> DetailsMediaStylePolicy(
        style = style,
        showPagesTab = false,
        showBookmarksTab = true,
        useVideoHeroBackdrop = false,
        useCenteredHeroHeader = false,
        useInlineEpisodePreview = false,
        dominantBackgroundStrength = 0.60f,
        synopsisCollapsedMaxLines = 4,
        synopsisLineHeightScale = 1.48f,
    )
    DetailsMediaStyle.MANGA -> DetailsMediaStylePolicy(
        style = style,
        showPagesTab = true,
        showBookmarksTab = true,
        useVideoHeroBackdrop = false,
        useCenteredHeroHeader = false,
        useInlineEpisodePreview = false,
        dominantBackgroundStrength = 0.85f,
        synopsisCollapsedMaxLines = 3,
        synopsisLineHeightScale = 1.35f,
    )
}
