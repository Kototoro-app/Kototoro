package org.skepsun.kototoro.settings.sources.extensions

import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.normalizeExtensionFingerprint

internal fun String.formatExtensionFingerprint(): String {
    return uppercase()
        .chunked(8)
        .chunked(4)
        .joinToString("\n") { line -> line.joinToString(" ") }
}

/** Only describes repository metadata in the trust dialog; does not decide whether to trust it. */
internal fun ExternalExtensionType.sha256FingerprintForTrustDialog(value: String): String? = when (this) {
    // These repositories store a URL-derived identifier, not a signing certificate digest.
    ExternalExtensionType.JAR,
    ExternalExtensionType.CLOUDSTREAM,
    ExternalExtensionType.IREADER -> null

    ExternalExtensionType.MIHON,
    ExternalExtensionType.ANIYOMI,
    ExternalExtensionType.TSUNDOKU -> value.normalizeExtensionFingerprint()
        .takeIf { it.length == 64 && it.all { char -> char in '0'..'9' || char in 'a'..'f' } }
        ?.formatExtensionFingerprint()
}
