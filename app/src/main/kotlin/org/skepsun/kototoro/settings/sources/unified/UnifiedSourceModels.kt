package org.skepsun.kototoro.settings.sources.unified

import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode
import org.skepsun.kototoro.core.lnreader.LNReaderPluginInfo
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.core.model.ContentSourceAvailability

enum class UnifiedSourceKind {
    NATIVE,
    JAR,
    CLOUDSTREAM,
    MIHON,
    ANIYOMI,
    IREADER,
    LEGADO,
    TVBOX,
    JS,
    LNREADER,
    TSUNDOKU,
}

enum class UnifiedRepositoryCapability {
    REFRESH,
    VERSIONED_INDEX,
    INSTALL_PACKAGE,
    IMPORT_JSON_LIST,
    TRUST_FINGERPRINT,
}

enum class UnifiedRepositoryLocationType {
    REMOTE_URL,
    LOCAL_FILE,
    INLINE_IMPORT,
    PRESET_ONLY,
}

enum class UnifiedSourcePackageState {
    AVAILABLE,
    UPDATE_AVAILABLE,
    INSTALLED,
    INSTALLING,
    UNTRUSTED,
    INCOMPATIBLE,
}

enum class UnifiedSourcePackageInstallLocation {
    SYSTEM,
    LOCAL_APK,
}

data class UnifiedRecommendedRepository(
    val kind: UnifiedSourceKind,
    val name: String,
    val url: String,
    val locationType: UnifiedRepositoryLocationType,
    val capabilities: Set<UnifiedRepositoryCapability>,
    val note: String? = null,
)

data class UnifiedSourceRepositoryItem(
    val id: String,
    val kind: UnifiedSourceKind,
    val name: String,
    val url: String,
    val locationType: UnifiedRepositoryLocationType,
    val website: String,
    val isConfigured: Boolean,
    val isPreset: Boolean,
    val capabilities: Set<UnifiedRepositoryCapability>,
    val version: String? = null,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
)

data class UnifiedSourcePackageItem(
    val id: String,
    val kind: UnifiedSourceKind,
    val name: String,
    val packageName: String?,
    val repositoryId: String?,
    val repositoryName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val libVersion: Double? = null,
    val language: String?,
    val isInstalled: Boolean,
    val isNsfw: Boolean,
    val sourceCount: Int,
    val sourceNames: List<String>,
    val iconUrl: String? = null,
    val state: UnifiedSourcePackageState = if (isInstalled) {
        UnifiedSourcePackageState.INSTALLED
    } else {
        UnifiedSourcePackageState.AVAILABLE
    },
    val installedVersionName: String? = null,
    val installProgressPercent: Int? = null,
    val installLocation: UnifiedSourcePackageInstallLocation? = null,
    val installPayload: RepoAvailableExtension? = null,
    val lnReaderPayload: LNReaderPluginInfo? = null,
    val jsonPayload: UnifiedJsonPackagePayload? = null,
    val activeSourceCount: Int = 0,
    val shadowedSourceCount: Int = 0,
    val sourceWebsites: List<UnifiedSourceWebsite> = emptyList(),
)

internal fun UnifiedSourcePackageItem.preferredInstallMode(): ExtensionInstallMode {
    return when (installLocation) {
        UnifiedSourcePackageInstallLocation.SYSTEM -> ExtensionInstallMode.SYSTEM
        UnifiedSourcePackageInstallLocation.LOCAL_APK,
        null -> ExtensionInstallMode.LOCAL_APK
    }
}

/**
 * Install mode for updates initiated from the package UI. When
 * [updateSideloadEnabled] is set, updates of system-installed sideloadable APK
 * extensions use the app-managed local APK flow while keeping the system copy.
 * New installs, already managed local packages, and non-APK kinds keep their rule.
 */
internal fun UnifiedSourcePackageItem.preferredInstallMode(
    updateSideloadEnabled: Boolean,
): ExtensionInstallMode {
    if (
        updateSideloadEnabled &&
        state == UnifiedSourcePackageState.UPDATE_AVAILABLE &&
        kind.isSideloadKind() &&
        installLocation == UnifiedSourcePackageInstallLocation.SYSTEM
    ) {
        return ExtensionInstallMode.LOCAL_APK
    }
    return preferredInstallMode()
}

data class UnifiedJsonPackagePayload(
    val content: String,
    val sourceLocator: String,
    val sourceTitle: String,
)

data class UnifiedSourceItem(
    val id: String,
    val kind: UnifiedSourceKind,
    val source: ContentSource,
    val title: String,
    val language: String?,
    val contentType: ContentType,
    val repositoryId: String?,
    val repositoryName: String?,
    val packageId: String?,
    val packageName: String?,
    val isEnabled: Boolean,
    val isPinned: Boolean,
    val isAvailable: Boolean,
    val isInstalled: Boolean,
    val isNsfw: Boolean,
    val isBroken: Boolean,
    val testAvailability: ContentSourceAvailability = ContentSourceAvailability.UNKNOWN,
    val quality: org.skepsun.kototoro.sourcescore.domain.SourceQuality? = null,
    val manualPosition: Int = Int.MAX_VALUE,
    /** Locked enabled state, null when the source is not locked. */
    val lock: Boolean? = null,
)

internal fun UnifiedSourcePackageItem.matchesRepositoryFilter(repositoryId: String?): Boolean =
    repositoryId == null || this.repositoryId == repositoryId

internal fun UnifiedSourceItem.effectiveRepositoryId(
    packagesById: Map<String, UnifiedSourcePackageItem>,
): String? = repositoryId ?: packageId?.let { packagesById[it]?.repositoryId }

internal fun UnifiedSourceItem.matchesRepositoryFilter(
    repositoryId: String?,
    packagesById: Map<String, UnifiedSourcePackageItem>,
): Boolean = repositoryId == null || effectiveRepositoryId(packagesById) == repositoryId

data class UnifiedSourceCatalogState(
    val repositories: List<UnifiedSourceRepositoryItem> = emptyList(),
    val packages: List<UnifiedSourcePackageItem> = emptyList(),
    val sources: List<UnifiedSourceItem> = emptyList(),
)

/**
 * Keeps package identity stable across repository catalogs.
 *
 * Multiple repositories may publish the same package. Once those entries are matched to one
 * installed package, they share its id and must be represented by a single UI item.
 */
internal fun List<UnifiedSourcePackageItem>.withUniquePackageIds(): List<UnifiedSourcePackageItem> {
    return distinctBy(UnifiedSourcePackageItem::id)
}
