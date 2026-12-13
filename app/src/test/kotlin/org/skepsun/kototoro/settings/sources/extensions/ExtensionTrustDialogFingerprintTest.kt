package org.skepsun.kototoro.settings.sources.extensions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType

class ExtensionTrustDialogFingerprintTest {

    @Test
    fun `URL based repositories never show a signing fingerprint`() {
        val unsignedTypes = listOf(
            ExternalExtensionType.JAR, ExternalExtensionType.CLOUDSTREAM, ExternalExtensionType.IREADER,
        )
        for (type in unsignedTypes) {
            assertNull(type.sha256FingerprintForTrustDialog("7a6024d7"), type.name)
            assertNull(type.sha256FingerprintForTrustDialog("ab".repeat(32)), type.name)
        }
    }

    @Test
    fun `APK repositories show a correctly formatted SHA-256 value`() {
        val apkTypes = listOf(
            ExternalExtensionType.MIHON, ExternalExtensionType.ANIYOMI, ExternalExtensionType.TSUNDOKU,
        )
        val expectedLine = "ABABABAB ABABABAB ABABABAB ABABABAB"
        val expected = "$expectedLine\n$expectedLine"
        for (type in apkTypes) {
            assertEquals(expected, type.sha256FingerprintForTrustDialog("aB".repeat(32)), type.name)
            assertEquals(expected, type.sha256FingerprintForTrustDialog(List(32) { "aB" }.joinToString(":")), type.name)
        }
    }

    @Test
    fun `absent or malformed values do not get a SHA-256 label`() {
        val type = ExternalExtensionType.MIHON
        for (value in listOf("", "7a6024d7", "-7a6024d", "a".repeat(63), "a".repeat(65), "zz".repeat(32))) {
            assertNull(type.sha256FingerprintForTrustDialog(value), value)
        }
    }
}
