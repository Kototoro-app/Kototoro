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
 */
object PureSettingsPolicy {

    val allowedDestinations: Set<KClass<out SettingsDestination>> = setOf(
        SettingsDestination.Root::class,
        SettingsDestination.UnifiedSources::class,
        SettingsDestination.SourceSettings::class,
        SettingsDestination.DownloadsSettings::class,
        SettingsDestination.BackupsSettings::class,
        SettingsDestination.SyncSettings::class,
        SettingsDestination.UsersSettings::class,
        SettingsDestination.DataCleanupSettings::class,
        SettingsDestination.AboutSettings::class,
        SettingsDestination.ChangelogSettings::class,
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

    fun filterSearchItems(
        items: List<SettingsItem>,
        isPure: Boolean = EditionProfile.isPure,
    ): List<SettingsItem> = if (!isPure) {
        items
    } else {
        items.filter { isDestinationAllowed(it.destination, isPure = true) }
    }
}
