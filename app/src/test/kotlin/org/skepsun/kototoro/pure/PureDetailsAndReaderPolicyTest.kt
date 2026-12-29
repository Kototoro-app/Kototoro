package org.skepsun.kototoro.pure

import androidx.compose.ui.graphics.Color
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderProgressPosition
import org.skepsun.kototoro.core.ui.theme.PureSeedPalette
import org.skepsun.kototoro.core.ui.theme.buildMaterialKolorScheme
import org.skepsun.kototoro.details.ui.ReadingSearchSectionUiState
import org.skepsun.kototoro.details.ui.compose.isUnboundTrackingWork
import org.skepsun.kototoro.details.ui.compose.lerpColorScheme
import org.skepsun.kototoro.details.ui.compose.normalizeTrackingMatchTitle
import org.skepsun.kototoro.details.ui.compose.rankPureTrackingSourceMatches
import org.skepsun.kototoro.details.ui.compose.resolveDetailsCoverColorScheme
import org.skepsun.kototoro.details.ui.compose.resolveDetailsPageBackgroundColor
import org.skepsun.kototoro.details.ui.model.DetailsSourceOption
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.ui.compose.PureReaderModeChoice
import org.skepsun.kototoro.reader.ui.compose.ReaderTopChrome
import org.skepsun.kototoro.reader.ui.compose.design.ReaderRulerInset
import org.skepsun.kototoro.reader.ui.compose.isPureDoublePageEnabled
import org.skepsun.kototoro.reader.ui.compose.isPureDoublePageSwitchEnabled
import org.skepsun.kototoro.reader.ui.compose.pureAutoModeSubtitleRes
import org.skepsun.kototoro.reader.ui.compose.resolvePureReaderModeChoice
import org.skepsun.kototoro.reader.ui.compose.resolveReaderFloatingPlacement
import org.skepsun.kototoro.reader.ui.compose.resolveReaderTopChrome

class PureDetailsAndReaderPolicyTest {

    private val terracottaLight = buildMaterialKolorScheme(
        seedColor = PureSeedPalette.WARM_TERRACOTTA.resolvedSeedColor(),
        darkTheme = false,
        isAmoled = false,
        expressive = true,
    )
    private val terracottaDark = buildMaterialKolorScheme(
        seedColor = PureSeedPalette.WARM_TERRACOTTA.resolvedSeedColor(),
        darkTheme = true,
        isAmoled = false,
        expressive = true,
    )
    private val cobaltCover = Color(0xFF1F63EB)

    @Test
    fun `Pure Details cover Monet generates full cover-tinted scheme in Light, Dark, and AMOLED`() {
        val lightCover = resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaLight,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = false,
            isAmoledTheme = false,
        )
        val expectedLight = buildMaterialKolorScheme(
            seedColor = cobaltCover,
            darkTheme = false,
            isAmoled = false,
            expressive = true,
        )
        lightCover.primary shouldBe expectedLight.primary
        lightCover.onPrimary shouldBe expectedLight.onPrimary
        lightCover.primaryContainer shouldBe expectedLight.primaryContainer
        lightCover.onPrimaryContainer shouldBe expectedLight.onPrimaryContainer
        lightCover.secondary shouldBe expectedLight.secondary
        lightCover.tertiary shouldBe expectedLight.tertiary
        lightCover.surface shouldBe expectedLight.surface
        lightCover.surfaceContainer shouldBe expectedLight.surfaceContainer
        lightCover.surfaceContainerHigh shouldBe expectedLight.surfaceContainerHigh
        lightCover.primary shouldNotBe terracottaLight.primary
        lightCover.primaryContainer shouldNotBe terracottaLight.primaryContainer

        val darkCover = resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaDark,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = true,
            isAmoledTheme = false,
        )
        val expectedDark = buildMaterialKolorScheme(
            seedColor = cobaltCover,
            darkTheme = true,
            isAmoled = false,
            expressive = true,
        )
        darkCover.primary shouldBe expectedDark.primary
        darkCover.primaryContainer shouldBe expectedDark.primaryContainer
        darkCover.surface shouldBe expectedDark.surface
        darkCover.surfaceContainer shouldBe expectedDark.surfaceContainer

        val amoledCover = resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaDark,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = true,
            isAmoledTheme = true,
        )
        amoledCover.background shouldBe Color.Black
        amoledCover.surface shouldBe Color.Black
        amoledCover.primary shouldBe darkCover.primary
        amoledCover.primaryContainer shouldBe darkCover.primaryContainer
    }

    @Test
    fun `Pure Details falls back to base scheme when cover adaptive tint is disabled or cover is null`() {
        resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaDark,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = false,
            isDarkTheme = true,
            isAmoledTheme = false,
        ) shouldBe terracottaDark

        resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaLight,
            dominantCoverColor = null,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = false,
            isAmoledTheme = false,
        ) shouldBe terracottaLight
    }

    @Test
    fun `Standard Details preserves legacy dark white text override and light passthrough`() {
        val standardDark = resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaDark,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = false,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = true,
            isAmoledTheme = false,
        )
        standardDark.primary shouldBe terracottaDark.primary
        standardDark.onBackground shouldBe Color.White
        standardDark.onSurface shouldBe Color.White
        standardDark.onSurfaceVariant shouldBe Color.White

        resolveDetailsCoverColorScheme(
            baseColorScheme = terracottaLight,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = false,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = false,
            isAmoledTheme = false,
        ) shouldBe terracottaLight
    }

    @Test
    fun `Pure Details page background keeps AMOLED black and disables tint when cover tint is off`() {
        resolveDetailsPageBackgroundColor(
            baseSurfaceColor = Color.Black,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = true,
            isAmoledTheme = true,
            reducedVisualEffects = false,
            dominantBackgroundStrength = 1f,
        ) shouldBe Color.Black

        resolveDetailsPageBackgroundColor(
            baseSurfaceColor = terracottaLight.surface,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = false,
            isDarkTheme = false,
            isAmoledTheme = false,
            reducedVisualEffects = false,
            dominantBackgroundStrength = 1f,
        ) shouldBe terracottaLight.surface

        val blended = resolveDetailsPageBackgroundColor(
            baseSurfaceColor = terracottaLight.surface,
            dominantCoverColor = cobaltCover,
            useCoverAdaptiveAccent = true,
            isCoverAdaptiveTintEnabled = true,
            isDarkTheme = false,
            isAmoledTheme = false,
            reducedVisualEffects = false,
            dominantBackgroundStrength = 1f,
        )
        blended shouldNotBe terracottaLight.surface
    }

    @Test
    fun `lerpColorScheme matches endpoints and blends midpoints smoothly`() {
        val target = buildMaterialKolorScheme(cobaltCover, darkTheme = false, expressive = true)
        lerpColorScheme(terracottaLight, target, 0f).primary shouldBe terracottaLight.primary
        lerpColorScheme(terracottaLight, target, 1f).primary shouldBe target.primary
        val mid = lerpColorScheme(terracottaLight, target, 0.5f)
        mid.primary shouldNotBe terracottaLight.primary
        mid.primary shouldNotBe target.primary
    }

    @Test
    fun `unbound tracking work detection and iOS-aligned match ranking work accurately`() {
        isUnboundTrackingWork(
            isWorkDetails = true,
            isTemporaryReadOnly = false,
            contentSourceName = "TRACKING_BANGUMI",
            readingSourceOptions = emptyList(),
        ).shouldBeTrue()

        isUnboundTrackingWork(
            isWorkDetails = true,
            isTemporaryReadOnly = false,
            contentSourceName = "MANGADEX",
            readingSourceOptions = emptyList(),
        ).shouldBeFalse()

        isUnboundTrackingWork(
            isWorkDetails = true,
            isTemporaryReadOnly = true,
            contentSourceName = "TRACKING_BANGUMI",
            readingSourceOptions = emptyList(),
        ).shouldBeFalse()

        isUnboundTrackingWork(
            isWorkDetails = false,
            isTemporaryReadOnly = false,
            contentSourceName = "TRACKING_BANGUMI",
            readingSourceOptions = emptyList(),
        ).shouldBeFalse()

        isUnboundTrackingWork(
            isWorkDetails = true,
            isTemporaryReadOnly = false,
            contentSourceName = "TRACKING_BANGUMI",
            readingSourceOptions = listOf(DetailsSourceOption(key = "src", isSelected = true)),
        ).shouldBeFalse()

        normalizeTrackingMatchTitle("Frieren: Beyond Journey's End! ") shouldBe "frierenbeyondjourneysend"

        val sourceA = stubSource("SOURCE_A")
        val sourceB = stubSource("SOURCE_B")
        val partialItem = stubContent(1L, "Frieren: Beyond Journey's End (Colored)", sourceA)
        val unrelatedItem = stubContent(2L, "Other Manga", sourceA)
        val exactItem = stubContent(3L, "Frieren: Beyond Journey's End", sourceB)
        val duplicateExact = stubContent(3L, "Frieren: Beyond Journey's End", sourceB)

        val sections = listOf(
            ReadingSearchSectionUiState(
                source = ContentSourceInfo(sourceA, isEnabled = true, isPinned = true),
                items = listOf(unrelatedItem, partialItem),
            ),
            ReadingSearchSectionUiState(
                source = ContentSourceInfo(sourceB, isEnabled = true, isPinned = false),
                items = listOf(exactItem, duplicateExact),
            ),
        )
        val ranked = rankPureTrackingSourceMatches(
            sections = sections,
            targetTitles = listOf("Frieren: Beyond Journey's End", "葬送的芙莉莲"),
            resolveSourceTitle = { it.mangaSource.name },
        )
        ranked.map { it.content.id } shouldContainExactly listOf(3L, 1L, 2L)
        ranked[0].isExactTitleMatch.shouldBeTrue()
        ranked[1].isExactTitleMatch.shouldBeFalse()
        ranked[1].isPartialTitleMatch.shouldBeTrue()
        ranked[2].isPartialTitleMatch.shouldBeFalse()
    }

    @Test
    fun `Pure double-page policy preserves landscape and foldable toggle across paged modes`() {
        isPureDoublePageEnabled(landscapeEnabled = false, foldableEnabled = false).shouldBeFalse()
        isPureDoublePageEnabled(landscapeEnabled = true, foldableEnabled = false).shouldBeTrue()
        isPureDoublePageEnabled(landscapeEnabled = false, foldableEnabled = true).shouldBeTrue()
        isPureDoublePageEnabled(landscapeEnabled = true, foldableEnabled = true).shouldBeTrue()

        isPureDoublePageSwitchEnabled(ReaderMode.STANDARD).shouldBeTrue()
        isPureDoublePageSwitchEnabled(ReaderMode.REVERSED).shouldBeTrue()
        isPureDoublePageSwitchEnabled(ReaderMode.WEBTOON).shouldBeFalse()
        isPureDoublePageSwitchEnabled(ReaderMode.VERTICAL).shouldBeFalse()
        isPureDoublePageSwitchEnabled(ReaderMode.CONTINUOUS_HORIZONTAL).shouldBeFalse()
    }

    @Test
    fun `Auto tells that it does not detect while webtoon is the default`() {
        pureAutoModeSubtitleRes(ReaderMode.WEBTOON) shouldBe R.string.pure_reader_mode_auto_webtoon_subtitle
        (ReaderMode.entries - ReaderMode.WEBTOON).forEach {
            pureAutoModeSubtitleRes(it) shouldBe R.string.pure_reader_mode_auto_subtitle
        }
    }

    @Test
    fun `Pure reader mode resolution and unified MD3E chrome placement stay consistent`() {
        resolvePureReaderModeChoice(ReaderMode.STANDARD, isAutoModeSelected = true) shouldBe PureReaderModeChoice.AUTO
        resolvePureReaderModeChoice(ReaderMode.WEBTOON, isAutoModeSelected = false) shouldBe PureReaderModeChoice.WEBTOON
        resolvePureReaderModeChoice(ReaderMode.REVERSED, isAutoModeSelected = false) shouldBe PureReaderModeChoice.RTL
        resolvePureReaderModeChoice(ReaderMode.STANDARD, isAutoModeSelected = false) shouldBe PureReaderModeChoice.LTR

        resolveReaderTopChrome(
            controlsVisible = true,
            keepBackInThisWindow = false,
            expandedPanelVisible = true,
            isTv = false,
            simplifiedFourControlReader = true,
        ) shouldBe ReaderTopChrome.Hidden

        val placement = resolveReaderFloatingPlacement(
            sideProgressActive = false,
            sideProgressPosition = ReaderProgressPosition.RIGHT,
            horizontalProgressVisible = true,
        )
        placement.onStart.shouldBeFalse()
        placement.controlsBottomInset shouldBe ReaderRulerInset
    }

    private fun stubSource(name: String): ContentSource = object : ContentSource {
        override val name: String = name
        override val locale: String = "en"
        override val contentType: ContentType = ContentType.MANGA
    }

    private fun stubContent(id: Long, title: String, source: ContentSource): Content = Content(
        id = id,
        title = title,
        altTitles = emptySet(),
        url = "/manga/$id",
        publicUrl = "https://example.com/manga/$id",
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = source,
    )
}
