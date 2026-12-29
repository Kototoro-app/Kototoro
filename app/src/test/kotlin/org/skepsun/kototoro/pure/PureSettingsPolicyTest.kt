package org.skepsun.kototoro.pure

import android.content.Context
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.reader.ui.compose.PureReaderModeChoice
import org.skepsun.kototoro.reader.ui.compose.ReaderTopChrome
import org.skepsun.kototoro.reader.ui.compose.resolvePureReaderModeChoice
import org.skepsun.kototoro.reader.ui.compose.resolveReaderTopChrome
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUserStats
import org.skepsun.kototoro.settings.PureSettingsPolicy
import org.skepsun.kototoro.settings.SettingsDestination
import org.skepsun.kototoro.settings.formatStatsSummary
import org.skepsun.kototoro.settings.search.SettingsItem
import org.skepsun.kototoro.settings.search.SettingsSearchHelper
import org.skepsun.kototoro.settings.sources.unified.UnifiedSourceKind

class PureSettingsPolicyTest {

    private val allowedInstances: List<SettingsDestination> = listOf(
        SettingsDestination.Root,
        SettingsDestination.UnifiedSources(),
        SettingsDestination.UnifiedSources(UnifiedSourceKind.MIHON, "https://example.com/repo.json"),
        SettingsDestination.SourceSettings("MANGA_TEST_SOURCE"),
        SettingsDestination.DownloadsSettings,
        SettingsDestination.BackupsSettings,
        SettingsDestination.SyncSettings,
        SettingsDestination.UsersSettings,
        SettingsDestination.DataCleanupSettings,
        SettingsDestination.AboutSettings,
        SettingsDestination.ChangelogSettings,
        SettingsDestination.ExtensionSettings,
        SettingsDestination.ProxySettings,
    )

    private val blockedInstances: List<SettingsDestination> = listOf(
        SettingsDestination.AppearanceSettings,
        SettingsDestination.AppearanceListSettings,
        SettingsDestination.AppearanceDetailsSettings,
        SettingsDestination.AppearanceHomeSettings,
        SettingsDestination.AppearanceInterfaceSettings,
        SettingsDestination.AppearanceGlassSettings,
        SettingsDestination.AppearanceImmersiveSettings,
        SettingsDestination.AppearanceBadgesSettings,
        SettingsDestination.AppearanceSearchFiltersSettings,
        SettingsDestination.AppearanceNavigationSettings,
        SettingsDestination.PanoramaSettings,
        SettingsDestination.SpacesSettings,
        SettingsDestination.AISettings,
        SettingsDestination.OcrModelsSettings,
        SettingsDestination.AiImageEnhancementSettings,
        SettingsDestination.AiVideoEnhancementSettings,
        SettingsDestination.TtsSettings,
        SettingsDestination.PlaybackSettings,
        SettingsDestination.ReaderSettings,
        SettingsDestination.ReplaceRulesSettings,
        SettingsDestination.SourcesSettings,
        SettingsDestination.SuggestionsSettings,
        SettingsDestination.TranslationSettings,
        SettingsDestination.TranslationApiSettings,
        SettingsDestination.StorageAndNetworkSettings,
        SettingsDestination.CacheLimitsSettings,
        SettingsDestination.TrackerSettings,
        SettingsDestination.NotificationSettings,
        SettingsDestination.ServicesSettings,
        SettingsDestination.DiscordSettings,
        SettingsDestination.NavConfigSettings,
    )

    @Test
    fun `pure edition passes through every allowed destination`() {
        allowedInstances.forEach { destination ->
            PureSettingsPolicy.isDestinationAllowed(destination, isPure = true) shouldBe true
            PureSettingsPolicy.resolveDestination(destination, isPure = true) shouldBe destination
        }
    }

    @Test
    fun `pure edition redirects every blocked destination to Root`() {
        blockedInstances.forEach { destination ->
            PureSettingsPolicy.isDestinationAllowed(destination, isPure = true) shouldBe false
            PureSettingsPolicy.resolveDestination(destination, isPure = true) shouldBe SettingsDestination.Root
        }
    }

    @Test
    fun `standard edition allows every destination without redirection`() {
        (allowedInstances + blockedInstances).forEach { destination ->
            PureSettingsPolicy.isDestinationAllowed(destination, isPure = false) shouldBe true
            PureSettingsPolicy.resolveDestination(destination, isPure = false) shouldBe destination
        }
    }

    @Test
    fun `search filter keeps only pure-allowed destinations in pure mode and all in standard mode`() {
        val sampleItems = listOf(
            SettingsItem("glass_effect", "Glass", listOf("Appearance"), SettingsDestination.AppearanceGlassSettings),
            SettingsItem("spaces", "Spaces", listOf("Users"), SettingsDestination.SpacesSettings),
            SettingsItem("ai_translation", "AI Translation", emptyList(), SettingsDestination.AISettings),
            SettingsItem("proxy", "Proxy", listOf("Network"), SettingsDestination.ProxySettings),
            SettingsItem("discord_rpc", "Discord", listOf("Services"), SettingsDestination.DiscordSettings),
            SettingsItem("video_decoder", "Video", listOf("Playback"), SettingsDestination.PlaybackSettings),
            SettingsItem("extensions_manage", "Repos", listOf("Extensions"), SettingsDestination.UnifiedSources()),
            SettingsItem("backup", "Backup", listOf("Data"), SettingsDestination.BackupsSettings),
            SettingsItem("sync_settings", "Sync", listOf("Data"), SettingsDestination.SyncSettings),
            SettingsItem("downloads_dir", "Downloads", listOf("Downloads"), SettingsDestination.DownloadsSettings),
            SettingsItem("clear_cache", "Cleanup", listOf("Storage"), SettingsDestination.DataCleanupSettings),
            SettingsItem("app_version", "About", emptyList(), SettingsDestination.AboutSettings),
        )

        // A reachable page whose row is hidden in Pure.
        val hiddenRow = SettingsItem(
            "downloads_video_quality", "Video quality", listOf("Downloads"), SettingsDestination.DownloadsSettings,
        )
        PureSettingsPolicy.filterSearchItems(listOf(hiddenRow), isPure = true) shouldBe emptyList()
        PureSettingsPolicy.filterSearchItems(listOf(hiddenRow), isPure = false) shouldBe listOf(hiddenRow)

        val deadPureRows = listOf(
            SettingsItem("sync_server_address", "Server", listOf("Sync"), SettingsDestination.SyncSettings),
            SettingsItem("about_app_translation", "Weblate", emptyList(), SettingsDestination.AboutSettings),
        )
        PureSettingsPolicy.filterSearchItems(deadPureRows, isPure = true) shouldBe emptyList()
        PureSettingsPolicy.filterSearchItems(deadPureRows, isPure = false) shouldBe deadPureRows

        val pureFiltered = PureSettingsPolicy.filterSearchItems(sampleItems, isPure = true)
        pureFiltered.map { it.key } shouldContainExactlyInAnyOrder listOf(
            "proxy",
            "extensions_manage",
            "backup",
            "sync_settings",
            "downloads_dir",
            "clear_cache",
            "app_version",
        )

        val standardFiltered = PureSettingsPolicy.filterSearchItems(sampleItems, isPure = false)
        standardFiltered shouldBe sampleItems
    }

    @Test
    fun `allowlist covers every SettingsDestination subclass exhaustively`() {
        val allSealedClasses = SettingsDestination::class.sealedSubclasses.toSet()
        val testedClasses = (allowedInstances + blockedInstances).map { it::class }.toSet()
        testedClasses shouldBe allSealedClasses
        PureSettingsPolicy.allowedDestinations shouldBe allowedInstances.map { it::class }.toSet()
    }

    @Test
    fun `SettingsSearchHelper inflates only Pure-allowed destinations on Pure flavor`() {
        assumeTrue(EditionProfile.isPure)
        val context = mockk<Context> {
            every { getString(any()) } answers { "string-${firstArg<Int>()}" }
        }
        val items = SettingsSearchHelper(context).inflatePreferences()
        items.shouldNotBeEmpty()
        items.all { PureSettingsPolicy.isDestinationAllowed(it.destination, isPure = true) } shouldBe true
        items.none { it.destination == SettingsDestination.AppearanceGlassSettings } shouldBe true
        items.none { it.destination == SettingsDestination.SpacesSettings } shouldBe true
        items.none { it.destination == SettingsDestination.AISettings } shouldBe true
        items.none { it.destination == SettingsDestination.PlaybackSettings } shouldBe true
        items.none { it.destination == SettingsDestination.SourcesSettings } shouldBe true
        items.none { it.key in PureSettingsPolicy.hiddenSearchKeys } shouldBe true
        val keys = items.map { it.key }
        keys shouldContainAll listOf("jar_priority_order", "extension_install_behavior", "proxy_address")
        items.none { it.destination == SettingsDestination.DiscordSettings } shouldBe true
    }

    @Test
    fun `hidden search keys name rows the search really lists`() {
        assumeTrue(!EditionProfile.isPure)
        val context = mockk<Context> {
            every { getString(any()) } answers { "string-${firstArg<Int>()}" }
        }
        val keys = SettingsSearchHelper(context).inflatePreferences().map { it.key }
        keys shouldContainAll PureSettingsPolicy.hiddenSearchKeys
    }

    @Test
    fun `only extension settings in pure return to the page that opened them`() {
        (allowedInstances + blockedInstances).forEach { destination ->
            PureSettingsPolicy.returnsToCaller(destination, isPure = true) shouldBe
                (destination == SettingsDestination.ExtensionSettings)
            PureSettingsPolicy.returnsToCaller(destination, isPure = false) shouldBe false
        }
    }

    @Test
    fun `Pure reader top chrome hides when panel is open and maps 4 reading mode choices`() {
        resolveReaderTopChrome(
            controlsVisible = true,
            keepBackInThisWindow = false,
            expandedPanelVisible = true,
            isTv = false,
            simplifiedFourControlReader = true,
        ) shouldBe ReaderTopChrome.Hidden
        resolveReaderTopChrome(
            controlsVisible = true,
            keepBackInThisWindow = false,
            expandedPanelVisible = false,
            isTv = false,
            simplifiedFourControlReader = true,
        ) shouldBe ReaderTopChrome.Full

        resolvePureReaderModeChoice(ReaderMode.STANDARD, isAutoModeSelected = true) shouldBe PureReaderModeChoice.AUTO
        resolvePureReaderModeChoice(ReaderMode.WEBTOON, isAutoModeSelected = false) shouldBe PureReaderModeChoice.WEBTOON
        resolvePureReaderModeChoice(ReaderMode.REVERSED, isAutoModeSelected = false) shouldBe PureReaderModeChoice.RTL
        resolvePureReaderModeChoice(ReaderMode.STANDARD, isAutoModeSelected = false) shouldBe PureReaderModeChoice.LTR
    }

    @Test
    fun `tracking account stats summary hides anime fields in Pure`() {
        fun firstFormatArg(call: io.mockk.MockKAnswerScope<*, *>): Any? {
            val raw = call.args[1]
            return if (raw is Array<*>) raw.firstOrNull() else raw
        }
        val context = mockk<Context> {
            every { getString(R.string.manga_count_short, any()) } answers { "manga:${firstFormatArg(this)}" }
            every { getString(R.string.chapters_read_short, any()) } answers { "chapters:${firstFormatArg(this)}" }
            every { getString(R.string.mean_score_short, any()) } answers { "score:${firstFormatArg(this)}" }
            every { getString(R.string.anime_count_short, any()) } answers { "anime:${firstFormatArg(this)}" }
            every { getString(R.string.episodes_watched_short, any()) } answers { "episodes:${firstFormatArg(this)}" }
            every { getString(R.string.statistics_pending_short) } returns "pending"
        }
        val stats = ScrobblerUserStats(
            animeCount = 42,
            mangaCount = 18,
            episodesWatched = 500,
            chaptersRead = 1200,
            animeMeanScore = 8.0,
            mangaMeanScore = 8.5,
        )

        formatStatsSummary(context, ScrobblerService.MAL, stats, isPure = true) shouldBe
            "manga:18 · chapters:1200 · score:8.5"
        formatStatsSummary(context, ScrobblerService.ANILIST, stats, isPure = true) shouldBe
            "manga:18 · chapters:1200 · score:8.5"
        formatStatsSummary(context, ScrobblerService.MAL, stats, isPure = false) shouldBe
            "anime:42 · episodes:500 · score:8\nmanga:18 · chapters:1200 · score:8.5"
    }
}
