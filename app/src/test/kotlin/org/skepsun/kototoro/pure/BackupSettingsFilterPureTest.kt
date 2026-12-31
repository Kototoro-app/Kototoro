package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import org.skepsun.kototoro.list.ui.ListDisplaySection

class BackupSettingsFilterPureTest {

    @Test
    fun `pure restore preserves editable theme, palette, reader, download, tracker, nsfw and privacy keys`() {
        val allowedKeys = listOf(
            AppSettings.KEY_THEME,
            AppSettings.KEY_THEME_AMOLED,
            AppSettings.KEY_MAIN_FAB,
            "pure_seed_color",
            "pure_cover_adaptive_tint",
            AppSettings.KEY_APP_LOCALE,
            AppSettings.KEY_CONTENT_LANGUAGES,
            AppSettings.KEY_READER_MODE,
            AppSettings.KEY_READER_CONTROL_LTR,
            AppSettings.KEY_READER_SCREEN_ON,
            AppSettings.KEY_READER_VOLUME_BUTTONS,
            AppSettings.KEY_DOWNLOADS_METERED_NETWORK,
            AppSettings.KEY_LOCAL_STORAGE,
            AppSettings.KEY_LOCAL_MANGA_DIRS,
            AppSettings.KEY_TRACKER_ENABLED,
            AppSettings.KEY_TRACKER_WIFI_ONLY,
            AppSettings.KEY_PREFERRED_TRACKING_SITE,
            AppSettings.KEY_DISABLE_NSFW,
            AppSettings.KEY_APP_PASSWORD_NUMERIC,
            AppSettings.KEY_PROTECT_APP_BIOMETRIC,
            AppSettings.KEY_SCREENSHOTS_POLICY,
        )

        allowedKeys.forEach { key ->
            assertTrue(
                BackupSettingsFilter.isRestorableKey(key, isPure = true),
                "Expected key '$key' to be restorable in Pure",
            )
        }
    }

    @Test
    fun `pure restore keeps the display options of every page`() {
        val keys = ListDisplaySection.entries.flatMap {
            listOf(AppSettings.listModeKeyOf(it), AppSettings.gridSizeKeyOf(it), AppSettings.extraInfoKeyOf(it))
        } + listOf(
            AppSettings.KEY_GRID_SIZE,
            AppSettings.KEY_SHOW_EXTRA_INFO_ON_CARDS,
            AppSettings.KEY_SOURCE_HEALTH_BANNER,
            AppSettings.KEY_EXPLORE_SOURCE_ROWS,
        )
        keys.forEach { key ->
            assertTrue(BackupSettingsFilter.isRestorableKey(key, isPure = true), "Expected '$key' to be restorable")
        }
    }

    @Test
    fun `pure restore drops locked appearance, glass, nav, spaces, ai, community, media, network and tap grid keys`() {
        val droppedKeys = listOf(
            // Locked appearance & fonts
            AppSettings.KEY_INTERFACE_STYLE,
            AppSettings.KEY_COLOR_THEME,
            AppSettings.KEY_BACKGROUND_STYLE,
            AppSettings.KEY_APP_FONT_PRESET,
            AppSettings.KEY_EXPRESSIVE_APP_FONT_PRESET,
            // General and home layouts: Pure edits neither
            AppSettings.KEY_LIST_MODE,
            AppSettings.KEY_LIST_MODE_HOME,
            AppSettings.KEY_TOP_BAR_STYLE,
            AppSettings.KEY_PANORAMA_ENABLED,
            AppSettings.KEY_REDUCED_VISUAL_EFFECTS,
            AppSettings.KEY_READER_MODE_DETECT,
            AppSettings.KEY_READER_HIDE_MENU_BLUR,
            // Liquid Glass / backdrop
            AppSettings.KEY_GLASS_EFFECT_ENABLED,
            AppSettings.KEY_GLASS_IMMERSIVE_TOP,
            AppSettings.KEY_GLASS_IMMERSIVE_BOTTOM,
            AppSettings.KEY_GLASS_EDGE_BLUR,
            AppSettings.KEY_GLASS_BLUR_QUALITY,
            AppSettings.KEY_CUSTOM_GLASS_PRESETS,
            // Navigation & startup customization
            AppSettings.KEY_NAV_MAIN,
            AppSettings.KEY_NAV_FLOATING,
            AppSettings.KEY_NAV_PINNED,
            AppSettings.KEY_STARTUP_PAGE,
            // Spaces
            AppSettings.KEY_ACTIVE_SPACE,
            AppSettings.KEY_ENTITY_SPACE_ENABLED,
            AppSettings.KEY_SPACE_SWITCHER_ENABLED,
            AppSettings.KEY_SPACE_PERSISTENT_NAVIGATION_ENABLED,
            AppSettings.KEY_SPACE_IMMERSIVE_SWITCH_ENABLED,
            AppSettings.KEY_SPACE_ROUTE_PREFERENCES_ENABLED,
            // AI / OCR / Super-resolution / Suggestions
            AppSettings.KEY_READER_TRANSLATION_ENABLED,
            AppSettings.KEY_CHAPTER_TRANSLATE_BUTTON,
            AppSettings.KEY_READER_TRANSLATION_API_KEY,
            AppSettings.KEY_READER_SUPER_RESOLUTION_ENABLED,
            AppSettings.KEY_SUGGESTIONS,
            // Community & Discord RPC
            AppSettings.KEY_COMMUNITY_ENABLED,
            AppSettings.KEY_DISCORD_RPC,
            // Video, novel & JSON repo keys
            AppSettings.KEY_VIDEO_DECODER_MODE,
            AppSettings.KEY_VIDEO_DANMAKU_ENABLED,
            AppSettings.KEY_LOCAL_NOVEL_STORAGE,
            AppSettings.KEY_LOCAL_VIDEO_STORAGE,
            AppSettings.KEY_NOVEL_READER_CONTROLS,
            AppSettings.KEY_LEGADO_REPOS,
            AppSettings.KEY_TVBOX_REPOS,
            AppSettings.KEY_LNREADER_REPOS,
            AppSettings.KEY_ACTIVE_TVBOX_REPOSITORY,
            // Proxy & DoH
            AppSettings.KEY_PROXY_TYPE,
            AppSettings.KEY_PROXY_ADDRESS,
            AppSettings.KEY_PROXY_PORT,
            AppSettings.KEY_DOH,
            AppSettings.KEY_GITHUB_MIRROR,
            AppSettings.KEY_APP_UPDATE_MIRROR,
            // WebDAV: the account, its switches and the sync state belong to the device
            AppSettings.KEY_BACKUP_WEBDAV_ENABLED,
            AppSettings.KEY_BACKUP_WEBDAV_URL,
            AppSettings.KEY_BACKUP_WEBDAV_USERNAME,
            AppSettings.KEY_BACKUP_WEBDAV_PASSWORD,
            AppSettings.KEY_BACKUP_WEBDAV_AUTO_RESTORE,
            AppSettings.KEY_BACKUP_WEBDAV_DATA_VERSION,
            AppSettings.KEY_DOH_CUSTOM_URL,
            // Deletes downloads, so the choice stays with the device
            AppSettings.KEY_CHAPTERS_CLEAR_AUTO,
            // Tap grid / reader controls
            AppSettings.KEY_READER_CONTROLS,
            // Device-local & secrets
            AppSettings.KEY_APP_PASSWORD,
            AppSettings.KEY_PROXY_PASSWORD,
            AppSettings.KEY_TRACKER_WEBHOOK_URL,
            AppSettings.KEY_AVAILABLE_SOURCES,
            // Source scores belong to the device
            AppSettings.KEY_SOURCE_SCORE_DOWNLOAD,
            AppSettings.KEY_SOURCE_SCORE_ADULT,
            AppSettings.KEY_SOURCE_SCORE_REGION,
            AppSettings.KEY_SOURCE_SCORE_SYNC_STATE,
            AppSettings.KEY_SOURCE_SCORE_UPLOAD,
            AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE,
            AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
        )

        droppedKeys.forEach { key ->
            assertFalse(
                BackupSettingsFilter.isRestorableKey(key, isPure = true),
                "Expected key '$key' to be dropped in Pure",
            )
        }
    }

    @Test
    fun `standard restore keeps non-excluded keys and still rejects device-local secrets`() {
        assertTrue(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_INTERFACE_STYLE, isPure = false))
        assertTrue(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_GLASS_EFFECT_ENABLED, isPure = false))
        assertTrue(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_ENTITY_SPACE_ENABLED, isPure = false))
        assertTrue(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_VIDEO_DECODER_MODE, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_APP_PASSWORD, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_TRACKER_WEBHOOK_URL, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_AVAILABLE_SOURCES, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_DOWNLOAD, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_ADULT, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_REGION, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_SYNC_STATE, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE, isPure = false))
        assertFalse(BackupSettingsFilter.isRestorableKey(AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE, isPure = false))
    }
}
