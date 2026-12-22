package org.skepsun.kototoro.extensions.install

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ExtensionApkValidationTest {

    private val expectedPackage = "eu.kanade.tachiyomi.extension.en.example"
    private val storedFingerprint = "aa:bb:cc"
    private val normalizedStoredFingerprint = "aabbcc"

    @Test
    fun `a matching downloaded APK passes validation`() {
        assertDoesNotThrow {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(versionCode = 7L),
                anchorSigningFingerprints = null,
            )
        }
    }

    @Test
    fun `a package name mismatch is rejected`() {
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(packageName = "eu.kanade.tachiyomi.extension.en.other"),
                anchorSigningFingerprints = null,
            )
        }
    }

    @Test
    fun `an APK older than the repository version is rejected`() {
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(versionCode = 6L),
                anchorSigningFingerprints = null,
            )
        }
    }

    @Test
    fun `a newer APK version is accepted`() {
        assertDoesNotThrow {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(versionCode = 8L),
                anchorSigningFingerprints = null,
            )
        }
    }

    @Test
    fun `repository signature hash must match the downloaded APK`() {
        assertDoesNotThrow {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = storedFingerprint,
                actual = identity(signingFingerprints = setOf(normalizedStoredFingerprint)),
                anchorSigningFingerprints = null,
            )
        }
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = storedFingerprint,
                actual = identity(signingFingerprints = setOf("ddeeff")),
                anchorSigningFingerprints = null,
            )
        }
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = storedFingerprint,
                actual = identity(signingFingerprints = emptySet()),
                anchorSigningFingerprints = null,
            )
        }
    }

    @Test
    fun `an anchored update must keep the installed signing certificate`() {
        assertDoesNotThrow {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(signingFingerprints = setOf("AABBCC", "ddeeff")),
                anchorSigningFingerprints = setOf(normalizedStoredFingerprint, "DDEEFF"),
            )
        }
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(signingFingerprints = setOf(normalizedStoredFingerprint, "ddeeff")),
                anchorSigningFingerprints = setOf(normalizedStoredFingerprint),
            )
        }
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(signingFingerprints = setOf("ddeeff")),
                anchorSigningFingerprints = setOf(normalizedStoredFingerprint),
            )
        }
    }

    @Test
    fun `an existing package without readable signatures fails closed`() {
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(signingFingerprints = setOf(normalizedStoredFingerprint)),
                anchorSigningFingerprints = emptySet(),
            )
        }
        assertThrows(IllegalStateException::class.java) {
            validateExtensionApkIdentity(
                expectedPackageName = expectedPackage,
                expectedVersionCode = 7L,
                expectedSignatureHash = "",
                actual = identity(signingFingerprints = emptySet()),
                anchorSigningFingerprints = setOf(normalizedStoredFingerprint),
            )
        }
    }

    private fun identity(
        packageName: String = expectedPackage,
        versionCode: Long = 7L,
        signingFingerprints: Set<String> = setOf(normalizedStoredFingerprint),
    ): ExtensionApkIdentity {
        return ExtensionApkIdentity(
            packageName = packageName,
            versionCode = versionCode,
            signingFingerprints = signingFingerprints,
        )
    }
}
