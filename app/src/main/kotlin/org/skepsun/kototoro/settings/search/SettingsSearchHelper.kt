package org.skepsun.kototoro.settings.search

import android.content.Context
import dagger.Reusable
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.LocalizedAppContext
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.PureSettingsPolicy
import org.skepsun.kototoro.settings.PureSettingsRow
import org.skepsun.kototoro.settings.SettingsDestination
import org.skepsun.kototoro.settings.compose.AUTO_SYNC_METHOD_SEARCH_KEY
import javax.inject.Inject

@Reusable
class SettingsSearchHelper @Inject constructor(
    @LocalizedAppContext private val context: Context,
) {

    fun inflatePreferences(): List<SettingsItem> {
        val result = ArrayList<SettingsItem>()

        val appearanceBreadcrumbs = listOf(context.getString(R.string.appearance))
        fun addAppearanceItems(
            entries: List<Pair<String, Int>>,
            destination: SettingsDestination,
            sectionTitleRes: Int? = null,
        ) {
            val breadcrumbs = if (sectionTitleRes == null) {
                appearanceBreadcrumbs
            } else {
                appearanceBreadcrumbs + context.getString(sectionTitleRes)
            }
            entries.forEach { (key, titleRes) ->
                result.add(
                    SettingsItem(
                        key = key,
                        title = context.getString(titleRes),
                        breadcrumbs = breadcrumbs,
                        destination = destination,
                    ),
                )
            }
        }
        addAppearanceItems(listOf(
            "interface_style" to R.string.interface_style,
            "color_theme" to R.string.color_theme,
            "theme" to R.string.appearance_mode,
            "background_style" to R.string.background_style,
            "amoled_theme" to R.string.black_dark_theme,
            "app_font_preset" to R.string.pref_app_font_preset,
            "app_locale" to R.string.language,
            "background_artwork_source" to R.string.background_artwork_source,
        ), SettingsDestination.AppearanceSettings)
        addAppearanceItems(listOf(
            "list_mode_2" to R.string.list_mode,
            "grid_size" to R.string.grid_size,
            "rail_animation_intensity" to R.string.pref_rail_animation_intensity,
            "quick_filter" to R.string.show_quick_filters,
            "tablet_list_preview" to R.string.pref_tablet_list_preview,
            AppSettings.KEY_TABLET_PREVIEW_CARD_STYLE to R.string.pref_tablet_preview_card_style,
            "tablet_list_filter_panel" to R.string.pref_tablet_list_filter_panel,
            "progress_indicators" to R.string.show_reading_indicators,
        ), SettingsDestination.AppearanceListSettings, R.string.appearance_group_lists)
        addAppearanceItems(listOf(
            AppSettings.KEY_CARD_BADGES to R.string.badges_in_lists,
        ), SettingsDestination.AppearanceBadgesSettings, R.string.badges_in_lists)
        addAppearanceItems(listOf(
            "description_collapse" to R.string.collapse_long_description,
            AppSettings.KEY_DETAILS_SUMMARY_CARDS to R.string.details_summary_cards,
            "panorama_enabled" to R.string.pref_panorama_cover,
            "pages_tab" to R.string.show_pages_thumbs,
            "details_translate_button" to R.string.details_translate_button_visible,
            "modern_details_dock" to R.string.modern_details_dock,
            "details_tab" to R.string.default_tab,
        ), SettingsDestination.AppearanceDetailsSettings, R.string.appearance_group_details)
        addAppearanceItems(listOf(
            "home_hero_mode" to R.string.pref_home_hero_mode,
            "home_hero_background" to R.string.pref_home_hero_background,
            "home_hero_content_layout" to R.string.pref_home_hero_content_layout,
            "search_suggest_types" to R.string.search_suggestions,
            "dynamic_shortcuts" to R.string.history_shortcuts,
        ), SettingsDestination.AppearanceHomeSettings, R.string.appearance_group_home)
        addAppearanceItems(listOf(
            "background_artwork_opacity" to R.string.background_artwork_opacity,
            "background_artwork_overlay_strength" to R.string.background_artwork_overlay_strength,
            "background_artwork_blur" to R.string.background_artwork_blur,
            "tablet_ui_mode" to R.string.tablet_ui_mode,
            "loading_circle_style" to R.string.pref_loading_circle_style,
            "popup_radius" to R.string.pref_popup_radius,
            "shared_element_transitions" to R.string.shared_element_transitions,
            "exit_confirm" to R.string.exit_confirmation,
            "protect_app" to R.string.protect_application,
            "screenshots_policy" to R.string.screenshots_policy,
        ), SettingsDestination.AppearanceInterfaceSettings, R.string.appearance_group_interface_and_behavior)

        val glassBreadcrumbs = listOf(
            context.getString(R.string.appearance),
            context.getString(R.string.appearance_group_glass_tuner),
        )
        listOf(
            "glass_tuner" to R.string.appearance_group_glass_tuner,
            "glass_effect" to R.string.pref_glass_effect,
            "reduce_visual_effects" to R.string.pref_reduce_visual_effects,
        ).forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = glassBreadcrumbs,
                    destination = SettingsDestination.AppearanceGlassSettings,
                ),
            )
        }

        val immersiveBreadcrumbs = listOf(
            context.getString(R.string.appearance),
            context.getString(R.string.appearance_group_immersive),
        )
        listOf(
            "appearance_immersive" to R.string.appearance_group_immersive,
            "glass_immersive_top" to R.string.pref_glass_immersive_top,
            "glass_immersive_bottom" to R.string.pref_glass_immersive_bottom,
            "glass_immersive_strength" to R.string.pref_glass_immersive_strength,
            "glass_edge_blur" to R.string.pref_glass_edge_blur,
            "glass_blur_quality" to R.string.pref_glass_blur_quality,
        ).forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = immersiveBreadcrumbs,
                    destination = SettingsDestination.AppearanceImmersiveSettings,
                ),
            )
        }

        addAppearanceItems(
            entries = listOf(
                "show_language_preset_filter" to R.string.show_language_preset_filter,
                "hidden_language_preset" to R.string.fixed_language_preset,
                "show_content_type_filter" to R.string.show_content_type_filter,
                "hidden_content_type" to R.string.fixed_content_type,
                "show_source_tag_filter" to R.string.show_source_tag_filter,
                "hidden_source_tag" to R.string.fixed_source_tag,
            ),
            destination = SettingsDestination.AppearanceSearchFiltersSettings,
            sectionTitleRes = R.string.search_bar_filters,
        )

        val navigationBreadcrumbs = listOf(
            context.getString(R.string.appearance),
            context.getString(R.string.appearance_navigation_group),
        )
        val navigationKeys = listOf(
            "nav_main" to R.string.main_screen_sections,
            "main_fab" to R.string.main_screen_fab,
            "nav_pinned" to R.string.pin_navigation_ui,
            "nav_bar_style" to R.string.nav_bar_style,
            "nav_labels" to R.string.nav_bar_text,
            "nav_height" to R.string.pref_nav_height,
            "nav_capsule" to R.string.pref_nav_capsule,
            "nav_layered_surface" to R.string.pref_nav_layered_surface,
        )
        // What the rows that became one choice used to be called.
        val navigationAliases = mapOf(
            "nav_bar_style" to listOf(
                R.string.pref_nav_floating, R.string.pref_nav_full_width, R.string.pref_nav_indicator_style,
            ),
            "nav_labels" to listOf(R.string.show_labels_in_navbar, R.string.pref_nav_labels_always_visible),
            "nav_height" to listOf(R.string.pref_nav_floating_height),
        )
        navigationKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = navigationBreadcrumbs,
                    destination = SettingsDestination.AppearanceNavigationSettings,
                    aliases = navigationAliases[key].orEmpty().map(context::getString),
                ),
            )
        }

        val panoramaBreadcrumbs = listOf(
            context.getString(R.string.appearance),
            context.getString(R.string.panorama_settings_title),
        )
        val panoramaKeys = listOf(
            "panorama_layout_mode" to R.string.panorama_settings_layout_mode,
            "panorama_style" to R.string.panorama_settings_style,
            "details_panorama_scroll_linked" to R.string.pref_details_panorama_scroll_linked,
            "panorama_animation_enabled" to R.string.pref_panorama_animation,
            "panorama_blur" to R.string.pref_panorama_blur,
            "panorama_top_opacity" to R.string.pref_panorama_top_opacity,
            "panorama_transition_intensity" to R.string.pref_panorama_transition_intensity,
        )
        panoramaKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = panoramaBreadcrumbs,
                    destination = SettingsDestination.PanoramaSettings,
                ),
            )
        }

        result.add(
            SettingsItem(
                key = "spaces",
                title = context.getString(R.string.spaces),
                breadcrumbs = listOf(context.getString(R.string.users)),
                destination = SettingsDestination.SpacesSettings,
            ),
        )
        val spacesBreadcrumbs = listOf(context.getString(R.string.users), context.getString(R.string.spaces))
        val spacesKeys = listOf(
            "entity_space_enabled" to R.string.spaces_enabled,
            "entity_space_switcher_position" to R.string.space_switcher_position,
            "add_custom_space" to R.string.add_custom_space,
        )
        spacesKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = spacesBreadcrumbs,
                    destination = SettingsDestination.SpacesSettings,
                ),
            )
        }

        val playbackBreadcrumbs = listOf(context.getString(R.string.playback_settings))
        val playbackKeys = listOf(
            "video_decoder_mode" to R.string.video_decoder_mode,
            "playback_ai_video_settings_entry" to R.string.ai_settings,
            "video_glass_controls" to R.string.video_glass_controls,
            "video_watched_threshold" to R.string.video_watched_threshold,
        )
        playbackKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = playbackBreadcrumbs,
                    destination = SettingsDestination.PlaybackSettings,
                ),
            )
        }

        val aiBreadcrumbs = listOf(context.getString(R.string.ai_settings))
        val aiKeys = listOf(
            "ai_models" to R.string.reader_translation_manage_ocr_models,
            "ai_api" to R.string.ai_api_settings,
            "ai_translation" to R.string.translation_settings,
            "ai_image" to R.string.ai_image_enhancement_settings,
            "ai_tts" to R.string.tts_settings_title,
            "ai_video" to R.string.ai_video_enhancement_settings,
        )
        aiKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = emptyList(),
                    destination = SettingsDestination.AISettings,
                ),
            )
        }

        val aiImageKeys = listOf(
            "reader_super_resolution_enabled" to R.string.reader_super_resolution,
            "reader_super_resolution_engine" to R.string.reader_super_resolution_engine,
            "reader_super_resolution_model" to R.string.reader_super_resolution_model,
            "reader_super_resolution_output_quality" to R.string.reader_super_resolution_output_quality,
        )
        aiImageKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = aiBreadcrumbs,
                    destination = SettingsDestination.AiImageEnhancementSettings,
                ),
            )
        }
        val aiVideoKeys = listOf(
            "video_enhancement_algorithm" to R.string.video_enhancement_algorithm,
            "video_anime4k_preset" to R.string.video_enhancement_anime4k_preset,
            "video_fsr_sharpness" to R.string.video_enhancement_fsr_sharpness_search,
            "video_enhancement_remember" to R.string.video_enhancement_remember,
        )
        aiVideoKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = listOf(context.getString(R.string.ai_settings)),
                    destination = SettingsDestination.AiVideoEnhancementSettings,
                ),
            )
        }
        val ttsBreadcrumbs = listOf(context.getString(R.string.ai_settings), context.getString(R.string.tts_settings_title))
        val ttsKeys = listOf(
            "tts_engine_type" to R.string.tts_engine_type,
            "tts_test" to R.string.tts_test,
            "tts_system_voice" to R.string.tts_system_voice,
            "tts_legado_voice" to R.string.tts_legado_voice,
            "tts_import_legado_clipboard" to R.string.tts_legado_import_clipboard,
            "tts_import_legado_url" to R.string.tts_legado_import_url,
            "tts_manage_legado" to R.string.tts_legado_manage_sources,
        )
        ttsKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = ttsBreadcrumbs,
                    destination = SettingsDestination.TtsSettings,
                ),
            )
        }
        val ocrModelsBreadcrumbs = listOf(context.getString(R.string.ai_settings), context.getString(R.string.reader_translation_ocr_models_title))
        val ocrModelsKeys = listOf(
            "reader_translation_onnx_models" to R.string.reader_translation_onnx_models_title,
            "reader_translation_ocr_language_models" to R.string.reader_translation_ocr_language_models_title,
            "reader_translation_ocr_detector_models" to R.string.reader_translation_ocr_detector_models_title,
            "reader_translation_ocr_recognizer_models" to R.string.reader_translation_ocr_recognizer_models_title,
            "reader_translation_onnx_bubble_detector_models" to R.string.reader_translation_onnx_bubble_detector_models_title,
            "reader_translation_onnx_super_resolution_models" to R.string.reader_translation_onnx_super_resolution_models_title,
        )
        ocrModelsKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = ocrModelsBreadcrumbs,
                    destination = SettingsDestination.OcrModelsSettings,
                ),
            )
        }

        val sourcesBreadcrumbs = listOf(context.getString(R.string.source_preferences))
        val sourcesKeys = listOf(
            "sources_sort_order" to R.string.sort_order,
            "show_source_on_cards" to R.string.show_source_on_cards,
            "sources_grid" to R.string.show_in_grid_view,
            "sources_grouped_by_language" to R.string.group_sources_by_language,
            "setup_wizard" to R.string.setup_wizard,
            "no_nsfw" to R.string.adult_content,
            "incognito_nsfw" to R.string.incognito_for_nsfw,
            "tags_warnings" to R.string.tags_warnings,
            "mirror_switching" to R.string.mirror_switching,
            "handle_links" to R.string.handle_links
        )
        // One choice now; each of these was a name to look for.
        val adultContentAliases = listOf(
            R.string.disable_nsfw,
            R.string.disable_sources_and_browse_nsfw,
            R.string.disable_history_nsfw,
            R.string.disable_favourites_nsfw,
            R.string.disable_feed_nsfw,
            R.string.disable_updates_nsfw,
            R.string.disable_suggestions_nsfw,
            R.string.disable_bookmarks_nsfw,
        ).map(context::getString)
        sourcesKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = sourcesBreadcrumbs,
                    destination = SettingsDestination.SourcesSettings,
                    aliases = if (key == "no_nsfw") adultContentAliases else emptyList(),
                ),
            )
        }

        val readerBreadcrumbs = listOf(context.getString(R.string.reader_settings))
        val novelReaderBreadcrumbs = readerBreadcrumbs + context.getString(R.string.novel)
        val readerKeys = listOf(
            "reader_mode" to R.string.default_mode,
            "reader_mode_detect" to R.string.detect_reader_mode,
            "zoom_mode" to R.string.scale_mode,
            "reader_zoom_buttons" to R.string.reader_zoom_buttons,
            "webtoon_zoom" to R.string.webtoon_zoom,
            "webtoon_zoom_out" to R.string.default_webtoon_zoom_out,
            "webtoon_gaps" to R.string.webtoon_gaps,
            "reader_tap_actions" to R.string.reader_actions,
            "reader_ai_settings_entry" to R.string.ai_settings,
            "reader_taps_ltr" to R.string.reader_control_ltr,
            "reader_volume_buttons" to R.string.switch_pages_volume_buttons,
            "reader_navigation_inverted" to R.string.reader_navigation_inverted,
            "reader_animation2" to R.string.pages_animation,
            "webtoon_pull_gesture" to R.string.enable_pull_gesture_title,
            "enhanced_colors" to R.string.enhanced_colors,
            "reader_optimize" to R.string.reader_optimize,
            "reader_reduce_page_preloading" to R.string.reader_reduce_page_preloading,
            "reader_crop" to R.string.crop_pages,
            "reader_fullscreen" to R.string.fullscreen_mode,
            "reader_orientation" to R.string.screen_orientation,
            "reader_screen_on" to R.string.keep_screen_on,
            "reader_multitask" to R.string.reader_multitask,
            "reader_bar" to R.string.reader_info_bar,
            "reader_bar_layout" to R.string.reader_info_bar_layout,
            "reader_bar_cutout_avoidance" to R.string.reader_info_bar_cutout_avoidance,
            "reader_bar_transparent" to R.string.reader_info_bar_transparent,
            "reader_chapter_toast" to R.string.reader_chapter_toast,
            "reader_chapter_break" to R.string.reader_chapter_break,
            "reader_chapter_title_bottom" to R.string.reader_chapter_title_at_bottom,
            AppSettings.KEY_READER_HIDE_MENU_BLUR to R.string.reader_hide_menu_blur,
            "reader_floating_controls_pinned" to R.string.reader_floating_controls_pinned,
            "reader_background" to R.string.background,
            "pages_save_manga_title_length" to R.string.page_save_manga_title_length,
            "pages_preload" to R.string.preload_pages,
            "reader_threads" to R.string.reader_threads,
            "avif_animation_memory_limit_mb" to R.string.avif_animation_memory_limit,
            "avif_animation_downsampling" to R.string.avif_animation_downsampling,
            "reader_experimental_scene_engine" to R.string.reader_experimental_scene_engine,
            "reader_experimental_paged_scene_engine" to R.string.reader_experimental_paged_scene_engine,
            "reader_prefetch_limit" to R.string.prefetch_limit,
            "eink_mode" to R.string.eink_mode,
            "eink_refresh" to R.string.eink_refresh,
            "eink_refresh_duration" to R.string.eink_refresh_duration,
            "eink_refresh_every" to R.string.eink_refresh_every,
            "eink_refresh_color" to R.string.eink_refresh_color,
        )
        readerKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = readerBreadcrumbs,
                    destination = SettingsDestination.ReaderSettings,
                ),
            )
        }
        // Rows the novel tab keeps in its collapsed group; a hit opens the group.
        val novelReaderKeys = listOf(
            "novel_line_spacing" to R.string.novel_line_spacing,
            "novel_paragraph_spacing" to R.string.novel_paragraph_spacing,
            "novel_margin_horizontal" to R.string.novel_margin_horizontal,
            "novel_margin_vertical" to R.string.novel_margin_vertical,
            "novel_paragraph_indent" to R.string.novel_first_line_indent,
            "novel_page_turn_animation" to R.string.novel_page_turn_animation,
            "novel_dual_page" to R.string.novel_dual_page_mode,
            "novel_fullscreen" to R.string.novel_fullscreen_mode,
            "novel_show_reading_status" to R.string.novel_show_reading_status,
            "novel_reading_status_transparent" to R.string.novel_transparent_status_bar,
        )
        novelReaderKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = novelReaderBreadcrumbs,
                    destination = SettingsDestination.ReaderSettings,
                ),
            )
        }
        result.add(
            SettingsItem(
                key = "replace_rules",
                title = context.getString(R.string.replace_rules),
                breadcrumbs = novelReaderBreadcrumbs,
                destination = SettingsDestination.ReplaceRulesSettings,
            ),
        )
        val translationBreadcrumbs = listOf(context.getString(R.string.ai_settings), context.getString(R.string.translation_settings))
        val translationKeys = listOf(
            "reader_translation_source_lang" to R.string.reader_translation_source_lang,
            "reader_translation_target_lang" to R.string.reader_translation_target_lang,
            "reader_translation_paddle_det_model_id" to R.string.reader_translation_ocr_det_model_selection,
            "reader_translation_paddle_official_model_id" to R.string.reader_translation_ocr_recognizer_model_selection,
        )
        result.add(
            SettingsItem(
                key = "reader_translation_service",
                title = context.getString(R.string.reader_translation_service),
                breadcrumbs = translationBreadcrumbs,
                destination = SettingsDestination.TranslationSettings,
                // The rows it took over.
                aliases = listOf(
                    R.string.reader_translation_mode,
                    R.string.reader_translation_onnx_model_selection,
                    R.string.reader_translation_open_api_settings,
                ).map(context::getString),
            ),
        )
        translationKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = translationBreadcrumbs,
                    destination = SettingsDestination.TranslationSettings,
                ),
            )
        }
        val translationApiBreadcrumbs = translationBreadcrumbs + context.getString(R.string.ai_api_settings)
        val translationApiKeys = listOf(
            "reader_translation_api_provider_preset" to R.string.reader_translation_api_provider_preset,
            "reader_translation_api_endpoint" to R.string.reader_translation_api_endpoint,
            "reader_translation_api_key" to R.string.reader_translation_api_key,
            "reader_translation_api_model" to R.string.reader_translation_api_model,
            "reader_translation_api_fetch_models" to R.string.reader_translation_api_models_fetch,
        )
        translationApiKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = translationApiBreadcrumbs,
                    destination = SettingsDestination.TranslationApiSettings,
                ),
            )
        }
        val networkStorageBreadcrumbs = listOf(context.getString(R.string.network))
        val networkStorageKeys = listOf(
            "prefetch_content" to R.string.prefetch_content,
            "pages_preload" to R.string.preload_pages,
            "proxy" to R.string.proxy,
            "doh" to R.string.dns_over_https,
            "doh_custom_url" to R.string.pref_doh_custom_url,
            "doh_custom_ips" to R.string.pref_doh_custom_ips,
            "images_proxy_2" to R.string.images_proxy_title,
            "github_mirror" to R.string.pref_github_mirror,
            "huggingface_mirror" to R.string.pref_huggingface_mirror,
            "ssl_bypass" to R.string.ignore_ssl_errors,
            "no_offline" to R.string.disable_connectivity_check,
            "adblock" to R.string.adblock
        )
        networkStorageKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = networkStorageBreadcrumbs,
                    destination = SettingsDestination.StorageAndNetworkSettings,
                ),
            )
        }

        val backupsBreadcrumbs = listOf(context.getString(R.string.users), context.getString(R.string.backup_and_sync))
        val backupsKeys = listOf(
            AUTO_SYNC_METHOD_SEARCH_KEY to R.string.auto_sync_method,
            "backup_periodic_output" to R.string.backups_output_directory,
            "backup_periodic_freq" to R.string.backup_frequency,
            "backup_periodic_trim" to R.string.delete_old_backups,
            "backup_periodic_count" to R.string.max_backups_count,
            "backup_periodic_webdav_server_url" to R.string.webdav_server_url,
            "backup_periodic_webdav_username" to R.string.webdav_username,
            "backup_periodic_webdav_password" to R.string.webdav_password,
            "backup_periodic_webdav_remote_path" to R.string.webdav_remote_path,
            "backup_periodic_webdav_test" to R.string.test_connection,
            "backup_periodic_webdav_upload_now" to R.string.webdav_upload_now,
            "backup_periodic_webdav_restore_now" to R.string.webdav_restore_now,
            "backup_periodic_webdav_auto_restore" to R.string.webdav_auto_merge,
            "backup_periodic_webdav_keep_local_copy" to R.string.webdav_keep_local_copy,
            "backup" to R.string.create_backup,
            "restore" to R.string.restore_backup
        )
        // The switches and the page that the choice of a method replaced.
        val backupsAliases = mapOf(
            AUTO_SYNC_METHOD_SEARCH_KEY to listOf(
                R.string.sync_settings,
                R.string.periodic_backups,
                R.string.webdav_integration,
                R.string.sync_webdav_enable,
                R.string.google_drive_sync,
                R.string.sync_google_drive_enable,
            ),
            "backup_periodic_webdav_auto_restore" to listOf(R.string.webdav_auto_restore),
        )
        backupsKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = backupsBreadcrumbs,
                    destination = SettingsDestination.BackupsSettings,
                    aliases = backupsAliases[key].orEmpty().map(context::getString),
                ),
            )
        }

        val cacheLimitsBreadcrumbs = listOf(
            context.getString(R.string.storage_and_network),
            context.getString(R.string.cache_limits),
        )
        result.add(
            SettingsItem(
                key = "cache_limits",
                title = context.getString(R.string.cache_limits),
                breadcrumbs = cacheLimitsBreadcrumbs.take(1),
                destination = SettingsDestination.StorageAndNetworkSettings,
                aliases = listOf(
                    R.string.cache_preset_compact,
                    R.string.cache_preset_balanced,
                    R.string.cache_preset_performance,
                ).map(context::getString),
            ),
        )
        val cacheLimitsKeys = listOf(
            "pages_cache_mb" to R.string.pages_cache_limit,
            "thumbs_cache_mb" to R.string.thumbnails_cache_limit,
            "novel_cache_mb" to R.string.novel_and_speech_cache_limit,
            "reader_super_resolution_cache_limit" to R.string.reader_super_resolution_cache_limit,
            "video_cache_mb" to R.string.video_cache_limit,
            "torrent_cache_mb" to R.string.torrent_cache_limit,
            "chapter_thumbs_cache_mb" to R.string.chapter_thumbnails_cache_limit,
            "favicon_cache_mb" to R.string.favicons_cache_limit,
            "video_danmaku_cache_mb" to R.string.danmaku_cache_limit,
            "http_cache_mb_limit" to R.string.network_cache_limit,
        )
        // The names of the two sliders that one of these stands for.
        val cacheLimitsAliases = mapOf(
            "novel_cache_mb" to listOf(R.string.novel_cache_limit, R.string.tts_audio_cache_limit),
            "video_cache_mb" to listOf(R.string.video_playback_cache_limit, R.string.video_proxy_cache_limit),
        )
        cacheLimitsKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = cacheLimitsBreadcrumbs,
                    destination = SettingsDestination.CacheLimitsSettings,
                    aliases = cacheLimitsAliases[key].orEmpty().map(context::getString),
                ),
            )
        }

        val dataCleanupBreadcrumbs = listOf(
            context.getString(R.string.storage_and_network),
            context.getString(R.string.data_removal),
        )
        val dataCleanupKeys = listOf(
            "local_manga_clear" to R.string.clear_local_manga_storage,
            "local_novels_clear" to R.string.clear_local_novel_storage,
            "local_videos_clear" to R.string.clear_local_video_storage,
            "search_history_clear" to R.string.clear_search_history,
            "updates_feed_clear" to R.string.clear_updates_feed,
            "thumbs_cache_clear" to R.string.clear_thumbs_cache,
            "favicons_cache_clear" to R.string.clear_favicons_cache,
            "pages_cache_clear" to R.string.clear_pages_cache,
            "novel_cache_clear" to R.string.clear_novel_cache,
            "video_cache_clear" to R.string.clear_video_cache,
            "video_proxy_cache_clear" to R.string.clear_video_proxy_cache,
            "video_danmaku_cache_clear" to R.string.clear_danmaku_cache,
            "tts_cache_clear" to R.string.clear_tts_audio_cache,
            "sr_cache_clear" to R.string.reader_super_resolution_clear_cache,
            "http_cache_clear" to R.string.clear_network_cache,
            "manga_data_clear" to R.string.clear_database,
            "cookies_clear" to R.string.clear_cookies,
            "webview_clear" to R.string.clear_browser_data,
            "chapters_clear" to R.string.delete_read_chapters,
            "chapters_clear_auto" to R.string.delete_read_chapters_auto
        )
        dataCleanupKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = dataCleanupBreadcrumbs,
                    destination = SettingsDestination.DataCleanupSettings,
                ),
            )
        }
        val downloadsBreadcrumbs = listOf(context.getString(R.string.downloads))
        // Users coming from other readers or older builds often search "Local source" / "Local storage".
        val localContentDirectoriesAliases = listOf(
            context.getString(R.string.local_source_alias),
            "Local source",
            context.getString(R.string.local_manga_directories),
            context.getString(R.string.local_storage),
        ).distinct()
        val downloadsKeys = listOf(
            "local_content_directories" to R.string.local_content_directories,
            "downloads_slowdown" to R.string.download_slowdown,
            "pages_dir" to R.string.default_page_save_dir,
            "downloads_format" to R.string.preferred_download_format,
            "downloads_video_quality" to R.string.download_video_quality,
            "downloads_external_app" to R.string.external_download_preferred,
            "downloads_novel_images" to R.string.download_novel_images,
            "downloads_metered_network" to R.string.download_over_cellular,
            "pages_dir_ask" to R.string.ask_for_dest_dir_every_time,
            "pages_dir_per_manga" to R.string.pages_save_per_manga_folder,
        )
        downloadsKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = downloadsBreadcrumbs,
                    destination = SettingsDestination.DownloadsSettings,
                    aliases = if (key == "local_content_directories") {
                        localContentDirectoriesAliases
                    } else {
                        emptyList()
                    },
                ),
            )
        }

        val trackerBreadcrumbs = listOf(context.getString(R.string.check_for_new_chapters))
        // "章节检查更新" was this page's name before it became 更新提醒; the old wording still finds its rows.
        val trackerAliases = listOf(context.getString(R.string.check_for_new_chapters_alias))
        val trackerKeys = listOf(
            "tracker_enabled" to R.string.check_new_chapters_title,
            "tracker_wifi" to R.string.only_using_wifi,
            "tracker_freq" to R.string.frequency_of_check,
            "track_sources" to R.string.track_sources,
            "track_categories" to R.string.favourites_categories,
            "notifications_settings" to R.string.notifications_settings,
            "tracker_download" to R.string.download_new_chapters,
            "tracker_debug" to R.string.tracker_debug_info,
            "ignore_dose" to R.string.disable_battery_optimization
        )
        trackerKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = trackerBreadcrumbs,
                    destination = SettingsDestination.TrackerSettings,
                    aliases = trackerAliases,
                ),
            )
        }

        val servicesBreadcrumbs = listOf(context.getString(R.string.services))
        val servicesKeys = listOf(
            "suggestions" to R.string.suggestions,
            "related_manga" to R.string.related_manga,
            "stats_on" to R.string.reading_stats,
            "reading_time" to R.string.reading_time_estimation,
            "anilist" to R.string.anilist,
            "kitsu" to R.string.kitsu,
            "mal" to R.string.mal,
            "shikimori" to R.string.shikimori,
            "bangumi" to R.string.bangumi,
            "mangaupdates" to R.string.mangaupdates,
            "discord_rpc" to R.string.discord_rpc
        )
        servicesKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = servicesBreadcrumbs,
                    destination = SettingsDestination.ServicesSettings,
                ),
            )
        }

        val aboutKeys = listOf(
            "app_version" to R.string.check_for_updates,
            "updates_unstable" to R.string.allow_unstable_updates,
            "changelog" to R.string.changelog,
            "about_help" to R.string.user_manual,
            "about_github" to R.string.source_code,
            "about_donate" to R.string.about_donate,
            "about_donate_afdian" to R.string.about_donate_afdian,
            "about_app_translation" to R.string.about_app_translation_summary,
            "about_discord" to R.string.about_discord,
            "crash_logs" to R.string.crash_logs,
            "diagnostic_session" to R.string.diag_title
        )
        aboutKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = emptyList(),
                    destination = SettingsDestination.AboutSettings,
                ),
            )
        }

        // Pure has no storage and network page; the proxy page stands alone there.
        val proxyBreadcrumbs = listOf(
            context.getString(if (EditionProfile.isPure) R.string.proxy else R.string.storage_and_network),
        )
        val proxyKeys = listOf(
            "proxy_type_2" to R.string.type,
            "proxy_address" to R.string.address,
            "proxy_port" to R.string.port,
            "proxy_auth" to R.string.authorization_optional,
            "proxy_login" to R.string.username,
            "proxy_password" to R.string.password,
            "proxy_test" to R.string.test_connection
        )
        proxyKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = proxyBreadcrumbs,
                    destination = SettingsDestination.ProxySettings,
                ),
            )
        }

        val suggestionsBreadcrumbs = listOf(context.getString(R.string.services))
        val suggestionsKeys = listOf(
            "suggestions" to R.string.suggestions_enable,
            "suggestions_wifi" to R.string.only_using_wifi,
            "suggestions_disabled_sources" to R.string.include_disabled_sources,
            "suggestions_notifications" to R.string.notifications_enable,
            "suggestions_exclude_tags" to R.string.suggestions_excluded_genres,
            "suggestions_preferred_tags" to R.string.suggestions_preferred_genres,
            "suggestions_preferred_sources" to R.string.suggestions_preferred_sources,
            "suggestions_excluded_sources" to R.string.suggestions_excluded_sources,
            "track_warning" to R.string.suggestions_info
        )
        suggestionsKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = suggestionsBreadcrumbs,
                    destination = SettingsDestination.SuggestionsSettings,
                ),
            )
        }

        val discordBreadcrumbs = listOf(context.getString(R.string.services))
        val discordKeys = listOf(
            "discord_rpc" to R.string.discord_rpc,
            "discord_token" to R.string.discord_token,
            "discord_logout" to R.string.logout,
            "discord_rpc_skip_nsfw" to R.string.disable_nsfw
        )
        discordKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = discordBreadcrumbs,
                    destination = SettingsDestination.DiscordSettings,
                ),
            )
        }

        val notificationBreadcrumbs = listOf(context.getString(R.string.notifications_settings))
        val notificationKeys = listOf(
            "notifications" to R.string.notifications,
            "reader_chapter_toast" to R.string.reader_chapter_toast
        )
        notificationKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = notificationBreadcrumbs,
                    destination = SettingsDestination.NotificationSettings,
                ),
            )
        }

        val extensionBreadcrumbs = listOf(context.getString(R.string.extension_management))
        val extensionKeys = listOf(
            "extensions_update_all" to R.string.update_all_extensions,
            "extensions_manage" to R.string.manage_extension_repositories,
            "remote_sources" to R.string.manage_sources,
            "json_sources" to R.string.json_sources_directory,
            "extensions" to R.string.extensions,
        )
        extensionKeys.forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = extensionBreadcrumbs,
                    destination = SettingsDestination.UnifiedSources(),
                ),
            )
        }

        val extensionSettingsBreadcrumbs = listOf(
            context.getString(R.string.extension_management),
            context.getString(R.string.extension_settings),
        )
        listOf(
            "jar_priority_order" to R.string.jar_priority_order_title,
            "extension_install_behavior" to R.string.extension_install_behavior,
            "sideload_system_apk_updates" to R.string.sideload_system_apk_updates,
        ).forEach { (key, titleRes) ->
            result.add(
                SettingsItem(
                    key = key,
                    title = context.getString(titleRes),
                    breadcrumbs = extensionSettingsBreadcrumbs,
                    destination = SettingsDestination.ExtensionSettings,
                ),
            )
        }

        if (EditionProfile.isPure) {
            result.addAll(PureSettingsRow.searchItems(context))
        }
        return PureSettingsPolicy.filterSearchItems(result, isPure = EditionProfile.isPure)
    }
}
