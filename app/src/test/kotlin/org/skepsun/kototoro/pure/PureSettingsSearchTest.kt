package org.skepsun.kototoro.pure

import android.content.Context
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.settings.SettingsSearchTarget
import org.skepsun.kototoro.settings.PureSettingsPolicy
import org.skepsun.kototoro.settings.PureSettingsRow
import org.skepsun.kototoro.settings.SettingsDestination
import org.skepsun.kototoro.settings.search.SettingsSearchHelper
import org.skepsun.kototoro.settings.search.searchSettings

/** The settings search finds every row of the Pure settings page. */
class PureSettingsSearchTest {

    private val context = mockk<Context> {
        every { getString(any()) } answers { "string-${firstArg<Int>()}" }
    }

    @Test
    fun `every row of the page is found by its title`() {
        assumeTrue(EditionProfile.isPure, "The Pure settings page exists in Pure only")
        val index = SettingsSearchHelper(context).inflatePreferences()

        index.map { it.key }.shouldBeUnique()
        PureSettingsRow.entries.forEach { row ->
            val hit = index.searchSettings("string-${row.titleRes}").first { it.key == row.key }
            hit.title shouldBe "string-${row.titleRes}"
            hit.breadcrumbs shouldBe listOf("string-${row.group.titleRes}")
            hit.destination shouldBe row.destination
        }
    }

    @Test
    fun `continue button opens the editable pure appearance row`() {
        assumeTrue(EditionProfile.isPure, "The Pure settings page exists in Pure only")
        val index = SettingsSearchHelper(context).inflatePreferences()
        val item = index.single { it.key == AppSettings.KEY_MAIN_FAB }
        item.title shouldBe "string-${R.string.main_screen_fab}"
        item.breadcrumbs shouldBe listOf("string-${R.string.pure_settings_group_appearance}")
        item.destination shouldBe SettingsDestination.Root
        item.searchTarget(requestId = 7) shouldBe SettingsSearchTarget(
            AppSettings.KEY_MAIN_FAB, 7, "string-${R.string.main_screen_fab}",
        )
    }

    @Test
    fun `reading options open the settings page and not the reader settings`() {
        assumeTrue(EditionProfile.isPure, "The Pure settings page exists in Pure only")
        val index = SettingsSearchHelper(context).inflatePreferences()

        listOf(
            AppSettings.KEY_READER_MODE to R.string.pure_settings_reading_mode_title,
            AppSettings.KEY_READER_SMART_ZOOM to R.string.reader_smart_zoom,
            AppSettings.KEY_READER_SCREEN_ON to R.string.keep_screen_on,
            AppSettings.KEY_READER_VOLUME_BUTTONS to R.string.switch_pages_volume_buttons,
        ).forEach { (key, titleRes) ->
            val item = index.single { it.key == key }
            item.title shouldBe "string-$titleRes"
            item.destination shouldBe SettingsDestination.Root
        }
        index.none { it.destination == SettingsDestination.ReaderSettings } shouldBe true
        PureSettingsPolicy.isDestinationAllowed(SettingsDestination.ReaderSettings, isPure = true) shouldBe false
    }

    @Test
    fun `rows edited on the page are located and rows of other pages only open them`() {
        val opensPage = setOf(
            PureSettingsRow.EXTENSIONS,
            PureSettingsRow.DOWNLOADS,
            PureSettingsRow.LOCAL_BACKUP,
            PureSettingsRow.CLOUD_SYNC,
            PureSettingsRow.TRACKING_ACCOUNTS,
            PureSettingsRow.CLEAR_CACHE,
            PureSettingsRow.ABOUT,
        )
        val items = PureSettingsRow.searchItems(context).associateBy { it.key }

        items.size shouldBe PureSettingsRow.entries.size
        PureSettingsRow.entries.forEach { row ->
            withClue(row) {
                val item = items.getValue(row.key)
                (item.destination != SettingsDestination.Root) shouldBe (row in opensPage)
                item.searchTarget(requestId = 7) shouldBe if (row in opensPage) {
                    null
                } else {
                    SettingsSearchTarget(row.key, 7, "string-${row.titleRes}")
                }
            }
        }
    }

    @Test
    fun `settings inside other pages are still located`() {
        val pageRows = PureSettingsRow.entries.filter { it.destination != SettingsDestination.Root }.map { it.key }
        val items = SettingsSearchHelper(context).inflatePreferences().filter { it.key !in pageRows }

        items.map { it.key } shouldContain "local_content_directories"
        items.forEach { it.searchTarget(requestId = 7) shouldBe SettingsSearchTarget(it.key, 7, it.title.toString()) }
    }

    @Test
    fun `rows lead to pages pure has, in the order of the page`() {
        PureSettingsRow.entries.size shouldBe 23
        PureSettingsRow.entries.forEach {
            PureSettingsPolicy.isDestinationAllowed(it.destination, isPure = true) shouldBe true
        }
        PureSettingsRow.entries.map { it.group.ordinal }.let { it shouldBe it.sorted() }
    }

    @Test
    fun `standard search has none of the pure rows`() {
        assumeTrue(!EditionProfile.isPure, "Standard index")
        val index = SettingsSearchHelper(context).inflatePreferences()

        index.none { it.destination == SettingsDestination.Root } shouldBe true
        index.none { it.key.startsWith("pure_") } shouldBe true
        index.single { it.key == AppSettings.KEY_READER_MODE }.destination shouldBe SettingsDestination.ReaderSettings
    }
}
