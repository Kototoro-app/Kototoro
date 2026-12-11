package org.skepsun.kototoro.core.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DetailsStyleSelectionTest {

    @Test
    fun `automatic ignores custom assignments and preserves the legacy policy`() {
        val selection = DetailsStyleSelection(
            manga = DetailsMediaStyle.VIDEO,
            novel = DetailsMediaStyle.MANGA,
            video = DetailsMediaStyle.NOVEL,
        )
        for (type in listOf(null, "MANGA", "NOVEL", "VIDEO", "HENTAI_NOVEL", "HENTAI_VIDEO")) {
            assertEquals(detailsMediaStylePolicy(type), detailsMediaStylePolicy(type, selection))
        }
    }

    @Test
    fun `every family can pick every appearance without changing its media capabilities`() {
        for (family in DetailsMediaStyle.entries) {
            for (appearance in DetailsMediaStyle.entries) {
                val selection = DetailsStyleSelection(
                    custom = true,
                    manga = if (family == DetailsMediaStyle.MANGA) appearance else DetailsMediaStyle.MANGA,
                    novel = if (family == DetailsMediaStyle.NOVEL) appearance else DetailsMediaStyle.NOVEL,
                    video = if (family == DetailsMediaStyle.VIDEO) appearance else DetailsMediaStyle.VIDEO,
                )
                for (type in listOf("MANGA", "NOVEL", "VIDEO", "HENTAI_NOVEL", "HENTAI_VIDEO")) {
                    val actualFamily = resolveMediaFamily(type)
                    val expectedStyle = if (actualFamily == family) appearance else actualFamily
                    val actual = detailsMediaStylePolicy(type, selection)
                    val media = detailsMediaStylePolicy(type)
                    val visual = detailsMediaStylePolicy(expectedStyle)
                    assertEquals(expectedStyle, actual.style)
                    assertEquals(media.showPagesTab, actual.showPagesTab)
                    assertEquals(media.showBookmarksTab, actual.showBookmarksTab)
                    assertEquals(media.useInlineEpisodePreview, actual.useInlineEpisodePreview)
                    assertEquals(visual.useVideoHeroBackdrop, actual.useVideoHeroBackdrop)
                    assertEquals(visual.useCenteredHeroHeader, actual.useCenteredHeroHeader)
                    assertEquals(expectedStyle == DetailsMediaStyle.VIDEO, actual.centerCoverWithoutPanorama)
                }
            }
        }
    }
}
