package org.skepsun.kototoro.settings

import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.settings.search.SettingsItem
import kotlin.reflect.KClass

/**
 * Route and search allowlist for Kototoro Pure settings.
 *
 * Pure exposes a focused single-page settings screen with a tight allowlist of sub-destinations;
 * any blocked legacy/multi-media/AI/glass/Spaces destination redirects cleanly back to
 * [SettingsDestination.Root].
 *
 * [SettingsDestination.ServicesSettings] is left out, and the source scores with it: they could not be turned off or
 * cleared here, so `SourceScoreFeature` keeps them from measuring, downloading and sorting anything in Pure.
 */
object PureSettingsPolicy {

    val allowedDestinations: Set<KClass<out SettingsDestination>> = setOf(
        SettingsDestination.Root::class,
        SettingsDestination.UnifiedSources::class,
        // Opened from extension management; the rest of the source preferences stay out of Pure.
        SettingsDestination.ExtensionSettings::class,
        SettingsDestination.SourceSettings::class,
        SettingsDestination.DownloadsSettings::class,
        SettingsDestination.BackupsSettings::class,
        SettingsDestination.SyncSettings::class,
        SettingsDestination.UsersSettings::class,
        SettingsDestination.DataCleanupSettings::class,
        SettingsDestination.AboutSettings::class,
        SettingsDestination.ChangelogSettings::class,
        // No row on the Pure settings page: a proxy error leads here, and so does the settings search.
        SettingsDestination.ProxySettings::class,
    )

    /** Search keys of rows that reachable pages leave out in Pure: novel, video, AI and unsupported extensions. */
    val hiddenSearchKeys: Set<String> = setOf(
        "json_sources",
        "downloads_video_quality",
        "downloads_external_app",
        "downloads_novel_images",
        "local_novels_clear",
        "local_videos_clear",
        "novel_cache_clear",
        "video_cache_clear",
        "video_proxy_cache_clear",
        "video_danmaku_cache_clear",
        "tts_cache_clear",
        "sr_cache_clear",
        "sync_server_address",
        "about_app_translation",
    )

    fun isDestinationAllowed(
        destination: SettingsDestination,
        isPure: Boolean = EditionProfile.isPure,
    ): Boolean = !isPure || destination::class in allowedDestinations

    fun resolveDestination(
        destination: SettingsDestination,
        isPure: Boolean = EditionProfile.isPure,
    ): SettingsDestination = if (isDestinationAllowed(destination, isPure)) {
        destination
    } else {
        SettingsDestination.Root
    }

    /**
     * Whether leaving a page nothing in settings led to goes back to the caller on two-pane layouts too, where it
     * otherwise lands on the root page. Extension settings belong to extension management, a separate activity.
     */
    fun returnsToCaller(
        destination: SettingsDestination,
        isPure: Boolean = EditionProfile.isPure,
    ): Boolean = isPure && destination == SettingsDestination.ExtensionSettings

    fun filterSearchItems(
        items: List<SettingsItem>,
        isPure: Boolean = EditionProfile.isPure,
    ): List<SettingsItem> = if (!isPure) {
        items
    } else {
        items.filter { it.key !in hiddenSearchKeys && isDestinationAllowed(it.destination, isPure = true) }
    }
}
