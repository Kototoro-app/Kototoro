package org.skepsun.kototoro.settings.compose

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.TrackingSuggestionSourcePolicies
import org.skepsun.kototoro.core.prefs.TrackingSuggestionSourcePolicy
import org.skepsun.kototoro.details.ui.allowDetailsSuggestions
import org.skepsun.kototoro.parsers.model.ContentType

class TrackingSuggestionSourceSettingsTest {
    private val images = TrackingSuggestionSource("jar:art", "Studio", "JAR", ContentType.ARTIST_CG, "ja")
    private val manga = TrackingSuggestionSource("mihon:studio", "Studio", "Mihon", ContentType.MANGA, "ja")
    private val video = TrackingSuggestionSource("aniyomi:studio", "Studio", "Aniyomi", ContentType.VIDEO, "en-US")
    private val other = TrackingSuggestionSource("json:novel", "Another", "LNReader", ContentType.NOVEL, "")

    @Test fun dialogContainerIsOpaqueWithoutChangingTheThemeHue() {
        val darkSurface = Color(0xFF0A0A0E)
        val lightSurface = Color(0xFFFFFBFE)
        assertEquals(darkSurface, trackingSuggestionDialogContainerColor(darkSurface.copy(alpha = .45f)))
        assertEquals(lightSurface, trackingSuggestionDialogContainerColor(lightSurface.copy(alpha = .55f)))
        assertEquals(darkSurface, trackingSuggestionDialogContainerColor(darkSurface))
        assertEquals(lightSurface, trackingSuggestionDialogContainerColor(lightSurface))
        assertEquals(Color.Black, trackingSuggestionDialogContainerColor(Color.Black))
    }

    @Test fun filtersUseDeclaredTypeAndLanguageInsteadOfTitleAndIntersectSelection() {
        val all = listOf(images, manga, video, other)
        assertEquals(listOf(images), filterTrackingSuggestionSources(all, " StuDio ", ContentType.ARTIST_CG, "ja"))
        assertEquals(listOf(images, manga), filterTrackingSuggestionSources(all, "studio", null, "ja"))
        assertEquals(listOf(video), filterTrackingSuggestionSources(all, "", null, "en-US"))
        assertEquals(emptyList<TrackingSuggestionSource>(), filterTrackingSuggestionSources(all, "", null, "en-GB"))
        assertEquals(listOf(other), filterTrackingSuggestionSources(all, "", null, ""))
        assertEquals(emptyList<TrackingSuggestionSource>(), filterTrackingSuggestionSources(all, "Aniyomi", null, null))
        assertEquals(mapOf(images.key to images.label),
            selectedTrackingSuggestionSources(listOf(images, manga), setOf(images.key, video.key)))
    }

    @Test fun batchScopeNamesMatchVisibleTargetsInDisplayOrderAndDistinguishDuplicateTitles() {
        val visible = listOf(other, manga, images)
        assertEquals(
            listOf(other.title, manga.label, images.label),
            trackingSuggestionBatchSourceNames(visible, setOf(video.key, images.key, manga.key, other.key)),
        )
        assertEquals(
            listOf(manga.title),
            trackingSuggestionBatchSourceNames(visible, setOf(video.key, manga.key)),
        )
        assertEquals(emptyList<String>(), trackingSuggestionBatchSourceNames(visible, setOf(video.key)))
    }

    @Test fun batchUpdatesOnlyTargetedIdsAndClearsTheOppositeOverride() {
        val initial = TrackingSuggestionSourcePolicies(mapOf(images.key to images.label, other.key to other.label), setOf(video.key))
        val enabled = initial.withSources(mapOf(images.key to images.label, manga.key to manga.label), TrackingSuggestionSourcePolicy.ENABLED)
        assertEquals(mapOf(other.key to other.label), enabled.excluded)
        assertEquals(setOf(images.key, manga.key, video.key), enabled.included)
        val disabled = enabled.withSources(mapOf(video.key to video.label), TrackingSuggestionSourcePolicy.DISABLED)
        assertEquals(mapOf(other.key to other.label, video.key to video.label), disabled.excluded)
        assertEquals(setOf(images.key, manga.key), disabled.included)
        val reset = disabled.withSources(mapOf(images.key to images.label, video.key to video.label), TrackingSuggestionSourcePolicy.DEFAULT)
        assertEquals(mapOf(other.key to other.label), reset.excluded)
        assertEquals(setOf(manga.key), reset.included)
    }

    @Test fun imageOptInDoesNotOverrideGlobalOffOrSourceOffAndDoesNotApplyToOtherIds() {
        fun allowed(global: Boolean = true, excluded: Set<String> = emptySet(),
            key: String = images.key, included: Set<String> = setOf(images.key),
        ) = allowDetailsSuggestions(global, excluded, key, ContentType.ARTIST_CG, false, included)
        assertTrue(allowed())
        assertFalse(allowed(global = false))
        assertFalse(allowed(excluded = setOf(images.key)))
        assertFalse(allowed(key = "jar:another"))
        assertFalse(allowed(included = emptySet()))
    }
}
