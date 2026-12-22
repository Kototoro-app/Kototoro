package org.skepsun.kototoro.extensions.install

import org.skepsun.kototoro.extensions.repo.ExtensionFingerprintTrust
import org.skepsun.kototoro.extensions.repo.normalizeExtensionFingerprint

internal data class ExtensionApkIdentity(
    val packageName: String,
    val versionCode: Long,
    val signingFingerprints: Set<String>,
)

/**
 * Validates a downloaded APK before it replaces a managed copy or becomes the new managed copy of a
 * system-installed extension. A failure must never touch the system package or any previous managed
 * archive.
 */
internal fun validateExtensionApkIdentity(
    expectedPackageName: String,
    expectedVersionCode: Long,
    expectedSignatureHash: String,
    actual: ExtensionApkIdentity,
    anchorSigningFingerprints: Set<String>?,
) {
    check(actual.packageName == expectedPackageName) {
        "Downloaded APK package ${actual.packageName} does not match expected $expectedPackageName"
    }
    check(actual.versionCode >= expectedVersionCode) {
        "Downloaded APK version ${actual.versionCode} is older than expected $expectedVersionCode"
    }
    if (expectedSignatureHash.isNotBlank()) {
        check(
            actual.signingFingerprints.isNotEmpty() &&
                ExtensionFingerprintTrust.isTrusted(expectedSignatureHash, actual.signingFingerprints),
        ) {
            "Downloaded APK signature does not match the repository signing key"
        }
    }
    if (anchorSigningFingerprints != null) {
        check(actual.signingFingerprints.isNotEmpty()) {
            "Downloaded APK has no signing certificate"
        }
        check(anchorSigningFingerprints.isNotEmpty()) {
            "Installed extension has no signing certificate to anchor the update"
        }
        val normalizedAnchor = anchorSigningFingerprints
            .mapTo(HashSet()) { it.normalizeExtensionFingerprint() }
            .filterTo(HashSet()) { it.isNotEmpty() }
        val normalizedActual = actual.signingFingerprints
            .mapTo(HashSet()) { it.normalizeExtensionFingerprint() }
            .filterTo(HashSet()) { it.isNotEmpty() }
        check(
            normalizedActual.isNotEmpty() &&
                normalizedActual.all { fingerprint -> fingerprint in normalizedAnchor },
        ) {
            "Downloaded APK signature does not match the installed extension"
        }
    }
}
