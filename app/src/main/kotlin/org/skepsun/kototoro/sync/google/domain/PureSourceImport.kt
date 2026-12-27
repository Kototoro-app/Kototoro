package org.skepsun.kototoro.sync.google.domain

import org.skepsun.kototoro.core.db.entity.ExternalExtensionRepoEntity
import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.core.extensions.jarPackageKey
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage

/**
 * What Kototoro Pure takes over from the full app's part of the Drive library file: manga repositories and
 * extensions it does not have. The way is one-way and only ever adds. Nothing Pure does reaches the full app, a
 * removal in the full app leaves Pure's copy alone, and what the user removed in Pure stays away.
 */
internal object PureSourceImport {

    fun repositories(
        cloud: GoogleDriveSyncSnapshot,
        local: List<ExternalExtensionRepoEntity>,
        removed: Set<Pair<ExternalExtensionType, String>>,
    ): List<ExternalExtensionRepoEntity> {
        val urls = local.mapTo(HashSet()) { it.type to it.baseUrl }
        // The database allows one repository per signing key.
        val fingerprints = local.mapTo(HashSet()) { it.type to it.signingKeyFingerprint }
        return cloud.repositories.filter {
            it.type in PureContentPolicy.EXTENSION_TYPES &&
                (it.type to it.baseUrl) !in removed &&
                urls.add(it.type to it.baseUrl) &&
                fingerprints.add(it.type to it.signingKeyFingerprint)
        }.map {
            // Not added by the user: a removal on any Pure device, however old, counts for more.
            it.toEntity().copy(createdAt = 0L)
        }
    }

    /** @param skipped [keyOf] packages the user removed in Pure */
    fun extensions(
        cloud: GoogleDriveSyncSnapshot,
        skipped: Set<String>,
        isInstalled: (SyncExtensionPackage) -> Boolean,
    ): List<SyncExtensionPackage> = candidates(cloud).filter { keyOf(it.kind, it.packageId) !in skipped && !isInstalled(it) }

    fun candidates(cloud: GoogleDriveSyncSnapshot): List<SyncExtensionPackage> =
        cloud.extensions.filter { !it.isDeleted && it.kind.lowercase() in PureContentPolicy.EXTENSION_PACKAGE_KINDS }

    /** JAR file names may carry a version, so a JAR is known by its package key. */
    fun keyOf(kind: String, packageId: String): String {
        val normalizedKind = kind.lowercase()
        return "$normalizedKind/${if (normalizedKind == "jar") packageId.jarPackageKey() else packageId}"
    }
}
