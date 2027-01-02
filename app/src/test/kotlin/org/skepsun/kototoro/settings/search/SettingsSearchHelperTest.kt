package org.skepsun.kototoro.settings.search

import android.content.Context
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.SettingsDestination
import org.skepsun.kototoro.settings.compose.readerSettingsPageForKey

class SettingsSearchHelperTest {
	private val context = mockk<Context> {
		every { getString(any()) } answers { "string-${firstArg<Int>()}" }
	}

	/** Rows of pages Pure does not have: listed in the full app, absent from the whole Pure index. */
	private fun <T> fullAppOnly(rows: List<T>): List<T> = if (EditionProfile.isPure) emptyList() else rows

	private fun Map<String, SettingsItem>.shouldOpenInFullAppOnly(key: String, destination: SettingsDestination) {
		if (EditionProfile.isPure) {
			this shouldNotContainKey key
		} else {
			getValue(key).destination shouldBe destination
		}
	}

    @Test
    fun `reader compatibility settings remain searchable when their group is collapsed`() {
        val settings = SettingsSearchHelper(context).inflatePreferences().associateBy { it.key }
        listOf("reader_threads", "avif_animation_memory_limit_mb", "avif_animation_downsampling",
            "reader_experimental_scene_engine", "reader_experimental_paged_scene_engine").forEach { key ->
            settings.shouldOpenInFullAppOnly(key, SettingsDestination.ReaderSettings)
        }
    }

    @Test
    fun `the names of the switches that became one choice still find it`() {
        val settings = SettingsSearchHelper(context).inflatePreferences()
        listOf(
            R.string.auto_sync_method, R.string.sync_settings, R.string.sync_webdav_enable,
            R.string.google_drive_sync, R.string.sync_google_drive_enable,
        ).forEach { name ->
            val hit = settings.searchSettings("string-$name").first { it.key == "auto_sync_method" }
            hit.destination shouldBe SettingsDestination.BackupsSettings
            hit.title shouldBe "string-${R.string.auto_sync_method}"
        }
    }

    @Test
    fun `reader settings folded as adjustable while reading remain searchable on their own tab`() {
        val settings = SettingsSearchHelper(context).inflatePreferences().associateBy { it.key }
        val manga = listOf("reader_background", "reader_fullscreen", "zoom_mode", "reader_crop", "reader_animation2",
            "reader_chapter_title_bottom", "reader_hide_menu_blur")
        val novel = listOf("novel_line_spacing", "novel_paragraph_spacing", "novel_margin_horizontal",
            "novel_margin_vertical", "novel_paragraph_indent", "novel_page_turn_animation", "novel_dual_page",
            "novel_fullscreen", "novel_show_reading_status", "novel_reading_status_transparent")
        (manga + novel).forEach { settings.shouldOpenInFullAppOnly(it, SettingsDestination.ReaderSettings) }
        manga.map(::readerSettingsPageForKey).distinct() shouldBe listOf(1)
        novel.map(::readerSettingsPageForKey).distinct() shouldBe listOf(2)
    }

	@Test
	fun `appearance search index matches visible settings`() {
		val expectedSettings = listOf(
			"interface_style" to R.string.interface_style,
			"color_theme" to R.string.color_theme,
			"theme" to R.string.appearance_mode,
			"background_style" to R.string.background_style,
			"amoled_theme" to R.string.black_dark_theme,
			"app_font_preset" to R.string.pref_app_font_preset,
			"app_locale" to R.string.language,
			"background_artwork_source" to R.string.background_artwork_source,
		)

		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceSettings }

		settings.map { it.key to it.title } shouldContainExactly fullAppOnly(
			expectedSettings.map { (key, titleRes) -> key to "string-$titleRes" },
		)
		settings.map { it.breadcrumbs }.distinct() shouldBe fullAppOnly(listOf(listOf("string-${R.string.appearance}")))
	}

	@Test
	fun `appearance search results open focused subpages`() {
		val settings = SettingsSearchHelper(context).inflatePreferences().associateBy { it.key }

		settings.shouldOpenInFullAppOnly("list_mode_2", SettingsDestination.AppearanceListSettings)
		settings.shouldOpenInFullAppOnly("description_collapse", SettingsDestination.AppearanceDetailsSettings)
		settings.shouldOpenInFullAppOnly("home_hero_mode", SettingsDestination.AppearanceHomeSettings)
		settings.shouldOpenInFullAppOnly("app_font_preset", SettingsDestination.AppearanceSettings)
        // Pure edits the language on its settings page.
        settings.getValue("app_locale").destination shouldBe
            if (EditionProfile.isPure) SettingsDestination.Root else SettingsDestination.AppearanceSettings
        listOf("background_artwork_opacity", "background_artwork_overlay_strength", "background_artwork_blur")
            .forEach { key ->
                settings.shouldOpenInFullAppOnly(key, SettingsDestination.AppearanceInterfaceSettings)
            }
		settings.shouldOpenInFullAppOnly(AppSettings.KEY_CARD_BADGES, SettingsDestination.AppearanceBadgesSettings)
		settings.shouldOpenInFullAppOnly("show_language_preset_filter", SettingsDestination.AppearanceSearchFiltersSettings)
	}

	@Test
	fun `glass appearance search index opens glass settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceGlassSettings }

		settings.map { it.key to it.title } shouldContainExactly fullAppOnly(listOf(
			"glass_tuner" to "string-${R.string.appearance_group_glass_tuner}",
			"glass_effect" to "string-${R.string.pref_glass_effect}",
			"reduce_visual_effects" to "string-${R.string.pref_reduce_visual_effects}",
		))
		settings.map { it.breadcrumbs }.distinct() shouldBe fullAppOnly(listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.appearance_group_glass_tuner}",
			),
		))
	}


	@Test
	fun `immersive appearance search index opens immersive settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceImmersiveSettings }

		settings.map { it.key to it.title } shouldContainExactly fullAppOnly(listOf(
			"appearance_immersive" to "string-${R.string.appearance_group_immersive}",
			"glass_immersive_top" to "string-${R.string.pref_glass_immersive_top}",
			"glass_immersive_bottom" to "string-${R.string.pref_glass_immersive_bottom}",
			"glass_immersive_strength" to "string-${R.string.pref_glass_immersive_strength}",
			"glass_edge_blur" to "string-${R.string.pref_glass_edge_blur}",
			"glass_blur_quality" to "string-${R.string.pref_glass_blur_quality}",
		))
		settings.map { it.breadcrumbs }.distinct() shouldBe fullAppOnly(listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.appearance_group_immersive}",
			),
		))
	}

	@Test
	fun `navigation appearance search index matches visible settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceNavigationSettings }

		settings.map { it.key to it.title } shouldContainExactly fullAppOnly(listOf(
			"nav_main" to "string-${R.string.main_screen_sections}",
			"main_fab" to "string-${R.string.main_screen_fab}",
			"nav_pinned" to "string-${R.string.pin_navigation_ui}",
			"nav_bar_style" to "string-${R.string.nav_bar_style}",
			"nav_labels" to "string-${R.string.nav_bar_text}",
			"nav_height" to "string-${R.string.pref_nav_height}",
			"nav_capsule" to "string-${R.string.pref_nav_capsule}",
			"nav_layered_surface" to "string-${R.string.pref_nav_layered_surface}",
		))
		settings.map { it.breadcrumbs }.distinct() shouldBe fullAppOnly(listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.appearance_navigation_group}",
			),
		))
	}

	@Test
	fun `cache limits are found by tier and by the sliders that became one`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
		fun find(alias: Int) = settings.filter { "string-$alias" in it.aliases }.map { it.key to it.destination }

		find(R.string.cache_preset_balanced) shouldBe
			fullAppOnly(listOf("cache_limits" to SettingsDestination.StorageAndNetworkSettings))
		find(R.string.tts_audio_cache_limit) shouldBe
			fullAppOnly(listOf("novel_cache_mb" to SettingsDestination.CacheLimitsSettings))
		find(R.string.video_proxy_cache_limit) shouldBe
			fullAppOnly(listOf("video_cache_mb" to SettingsDestination.CacheLimitsSettings))
	}

	@Test
	fun `panorama search index matches visible settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.PanoramaSettings }

		settings.map { it.key to it.title } shouldContainExactly fullAppOnly(listOf(
			"panorama_layout_mode" to "string-${R.string.panorama_settings_layout_mode}",
			"panorama_style" to "string-${R.string.panorama_settings_style}",
			"details_panorama_scroll_linked" to "string-${R.string.pref_details_panorama_scroll_linked}",
			"panorama_animation_enabled" to "string-${R.string.pref_panorama_animation}",
			"panorama_blur" to "string-${R.string.pref_panorama_blur}",
			"panorama_top_opacity" to "string-${R.string.pref_panorama_top_opacity}",
			"panorama_transition_intensity" to "string-${R.string.pref_panorama_transition_intensity}",
		))
		settings.map { it.breadcrumbs }.distinct() shouldBe fullAppOnly(listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.panorama_settings_title}",
			),
		))
	}

    @Test
    fun `every place that hid adult content leads to the one choice`() {
        val settings = SettingsSearchHelper(context).inflatePreferences()
        listOf(
            R.string.disable_nsfw,
            R.string.disable_sources_and_browse_nsfw,
            R.string.disable_history_nsfw,
            R.string.disable_favourites_nsfw,
            R.string.disable_feed_nsfw,
            R.string.disable_updates_nsfw,
            R.string.disable_suggestions_nsfw,
            R.string.disable_bookmarks_nsfw,
        ).forEach { name ->
            settings.filter { "string-$name" in it.aliases }.map { it.title to it.destination } shouldBe
                fullAppOnly(listOf("string-${R.string.adult_content}" to SettingsDestination.SourcesSettings))
        }
    }

	@Test
	fun `space settings are included in search index`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.SpacesSettings }

		settings.map { it.key to it.title } shouldContainExactly fullAppOnly(listOf(
			"spaces" to "string-${R.string.spaces}",
			"entity_space_enabled" to "string-${R.string.spaces_enabled}",
			"entity_space_switcher_position" to "string-${R.string.space_switcher_position}",
			"add_custom_space" to "string-${R.string.add_custom_space}",
		))
		settings.map { it.breadcrumbs } shouldContainExactly fullAppOnly(listOf(
			listOf("string-${R.string.users}"),
			listOf("string-${R.string.users}", "string-${R.string.spaces}"),
			listOf("string-${R.string.users}", "string-${R.string.spaces}"),
			listOf("string-${R.string.users}", "string-${R.string.spaces}"),
		))
	}

	@Test
	fun `renamed update reminders are still found by their old name`() {
		val index = SettingsSearchHelper(context).inflatePreferences()

		val hits = index.searchSettings("string-${R.string.check_for_new_chapters_alias}")

		if (EditionProfile.isPure) {
			hits.shouldBeEmpty()
			return
		}
		hits.shouldNotBeEmpty()
		hits.forEach { it.destination shouldBe SettingsDestination.TrackerSettings }
	}

    @Test
    fun `what translates is found by the names it was split into`() {
        val services = SettingsSearchHelper(context).inflatePreferences().filter {
            it.key == "reader_translation_service"
        }
        services.map { it.title to it.destination } shouldBe fullAppOnly(
            listOf("string-${R.string.reader_translation_service}" to SettingsDestination.TranslationSettings),
        )
        services.flatMap { it.aliases } shouldBe fullAppOnly(
            listOf(
                "string-${R.string.reader_translation_mode}",
                "string-${R.string.reader_translation_onnx_model_selection}",
                "string-${R.string.reader_translation_open_api_settings}",
            ),
        )
    }

	@Test
	fun `local content directories are found when searching local source aliases`() {
		val index = SettingsSearchHelper(context).inflatePreferences()

		listOf(
			"local source",
			"string-${R.string.local_source_alias}",
			"string-${R.string.local_manga_directories}",
			"string-${R.string.local_storage}",
		).forEach { query ->
			val hits = index.searchSettings(query)
			hits.map { it.key } shouldContainExactly listOf("local_content_directories")
			hits.single().destination shouldBe SettingsDestination.DownloadsSettings
		}
	}

	@Test
	fun `panorama advanced rows are indexed for their collapsed group`() {
		val settings = SettingsSearchHelper(context).inflatePreferences().associateBy { it.key }

		listOf("panorama_blur", "panorama_top_opacity", "panorama_transition_intensity").forEach { key ->
			settings.shouldOpenInFullAppOnly(key, SettingsDestination.PanoramaSettings)
		}
	}
}
