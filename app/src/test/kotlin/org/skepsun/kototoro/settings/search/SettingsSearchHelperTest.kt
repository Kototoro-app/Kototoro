package org.skepsun.kototoro.settings.search

import android.content.Context
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.SettingsDestination

class SettingsSearchHelperTest {
	private val context = mockk<Context> {
		every { getString(any()) } answers { "string-${firstArg<Int>()}" }
	}

    @Test
    fun `reader compatibility settings remain searchable when their group is collapsed`() {
        val settings = SettingsSearchHelper(context).inflatePreferences().associateBy { it.key }
        listOf("reader_threads", "avif_animation_memory_limit_mb", "avif_animation_downsampling",
            "reader_experimental_scene_engine", "reader_experimental_paged_scene_engine").forEach { key ->
            settings.getValue(key).destination shouldBe SettingsDestination.ReaderSettings
        }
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

		settings.map { it.key to it.title } shouldContainExactly expectedSettings.map { (key, titleRes) ->
			key to "string-$titleRes"
		}
		settings.map { it.breadcrumbs }.distinct() shouldBe listOf(listOf("string-${R.string.appearance}"))
	}

	@Test
	fun `appearance search results open focused subpages`() {
		val settings = SettingsSearchHelper(context).inflatePreferences().associateBy { it.key }

		settings.getValue("list_mode_2").destination shouldBe SettingsDestination.AppearanceListSettings
		settings.getValue("description_collapse").destination shouldBe
			SettingsDestination.AppearanceDetailsSettings
		settings.getValue("home_hero_mode").destination shouldBe SettingsDestination.AppearanceHomeSettings
		settings.getValue("app_font_preset").destination shouldBe SettingsDestination.AppearanceSettings
        settings.getValue("app_locale").destination shouldBe SettingsDestination.AppearanceSettings
        listOf("background_artwork_opacity", "background_artwork_overlay_strength", "background_artwork_blur")
            .forEach { key ->
                settings.getValue(key).destination shouldBe SettingsDestination.AppearanceInterfaceSettings
            }
		settings.getValue(AppSettings.KEY_CARD_BADGES).destination shouldBe SettingsDestination.AppearanceBadgesSettings
		settings.getValue("show_language_preset_filter").destination shouldBe
			SettingsDestination.AppearanceSearchFiltersSettings
	}

	@Test
	fun `glass appearance search index opens glass settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceGlassSettings }

		settings.map { it.key to it.title } shouldContainExactly listOf(
			"glass_tuner" to "string-${R.string.appearance_group_glass_tuner}",
			"glass_effect" to "string-${R.string.pref_glass_effect}",
			"reduce_visual_effects" to "string-${R.string.pref_reduce_visual_effects}",
		)
		settings.map { it.breadcrumbs }.distinct() shouldBe listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.appearance_group_glass_tuner}",
			),
		)
	}


	@Test
	fun `immersive appearance search index opens immersive settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceImmersiveSettings }

		settings.map { it.key to it.title } shouldContainExactly listOf(
			"appearance_immersive" to "string-${R.string.appearance_group_immersive}",
			"glass_immersive_top" to "string-${R.string.pref_glass_immersive_top}",
			"glass_immersive_bottom" to "string-${R.string.pref_glass_immersive_bottom}",
			"glass_immersive_strength" to "string-${R.string.pref_glass_immersive_strength}",
			"glass_edge_blur" to "string-${R.string.pref_glass_edge_blur}",
			"glass_blur_quality" to "string-${R.string.pref_glass_blur_quality}",
		)
		settings.map { it.breadcrumbs }.distinct() shouldBe listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.appearance_group_immersive}",
			),
		)
	}

	@Test
	fun `navigation appearance search index matches visible settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.AppearanceNavigationSettings }

		settings.map { it.key to it.title } shouldContainExactly listOf(
			"nav_main" to "string-${R.string.main_screen_sections}",
			"main_fab" to "string-${R.string.main_screen_fab}",
			"nav_pinned" to "string-${R.string.pin_navigation_ui}",
			"nav_labels" to "string-${R.string.show_labels_in_navbar}",
			"nav_labels_always_visible" to "string-${R.string.pref_nav_labels_always_visible}",
			"nav_floating" to "string-${R.string.pref_nav_floating}",
			"nav_layered_surface" to "string-${R.string.pref_nav_layered_surface}",
			"nav_indicator_style" to "string-${R.string.pref_nav_indicator_style}",
			"nav_full_width" to "string-${R.string.pref_nav_full_width}",
			"nav_capsule" to "string-${R.string.pref_nav_capsule}",
			"nav_accent_sample_blue" to "string-${R.string.pref_nav_accent_sample_blue}",
			"nav_height" to "string-${R.string.pref_nav_height}",
			"nav_floating_height" to "string-${R.string.pref_nav_floating_height}",
		)
		settings.map { it.breadcrumbs }.distinct() shouldBe listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.appearance_navigation_group}",
			),
		)
	}

	@Test
	fun `panorama search index matches visible settings`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.PanoramaSettings }

		settings.map { it.key to it.title } shouldContainExactly listOf(
			"panorama_layout_mode" to "string-${R.string.panorama_settings_layout_mode}",
			"panorama_style" to "string-${R.string.panorama_settings_style}",
			"details_panorama_scroll_linked" to "string-${R.string.pref_details_panorama_scroll_linked}",
			"panorama_animation_enabled" to "string-${R.string.pref_panorama_animation}",
			"panorama_blur" to "string-${R.string.pref_panorama_blur}",
			"panorama_top_opacity" to "string-${R.string.pref_panorama_top_opacity}",
			"panorama_transition_intensity" to "string-${R.string.pref_panorama_transition_intensity}",
		)
		settings.map { it.breadcrumbs }.distinct() shouldBe listOf(
			listOf(
				"string-${R.string.appearance}",
				"string-${R.string.panorama_settings_title}",
			),
		)
	}

	@Test
	fun `space settings are included in search index`() {
		val settings = SettingsSearchHelper(context).inflatePreferences()
			.filter { it.destination == SettingsDestination.SpacesSettings }

		settings.map { it.key to it.title } shouldContainExactly listOf(
			"spaces" to "string-${R.string.spaces}",
			"entity_space_enabled" to "string-${R.string.spaces_enabled}",
			"entity_space_switcher_position" to "string-${R.string.space_switcher_position}",
			"add_custom_space" to "string-${R.string.add_custom_space}",
		)
		settings.map { it.breadcrumbs } shouldContainExactly listOf(
			listOf("string-${R.string.users}"),
			listOf("string-${R.string.users}", "string-${R.string.spaces}"),
			listOf("string-${R.string.users}", "string-${R.string.spaces}"),
			listOf("string-${R.string.users}", "string-${R.string.spaces}"),
		)
	}

	@Test
	fun `renamed update reminders are still found by their old name`() {
		val index = SettingsSearchHelper(context).inflatePreferences()

		val hits = index.searchSettings("string-${R.string.check_for_new_chapters_alias}")

		hits.shouldNotBeEmpty()
		hits.forEach { it.destination shouldBe SettingsDestination.TrackerSettings }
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
			settings.getValue(key).destination shouldBe SettingsDestination.PanoramaSettings
		}
	}
}
