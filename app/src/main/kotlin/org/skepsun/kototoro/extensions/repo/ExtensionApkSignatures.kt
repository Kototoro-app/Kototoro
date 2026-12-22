package org.skepsun.kototoro.extensions.repo

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest

internal fun PackageInfo.signingFingerprints(): Set<String> {
    return getSignaturesCompat().mapTo(LinkedHashSet()) { signature ->
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}

private fun PackageInfo.getSignaturesCompat(): Array<Signature> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
        val signingInfo = signingInfo ?: return emptyArray()
        if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        }
    }

    else -> {
        @Suppress("DEPRECATION")
        signatures ?: emptyArray()
    }
}
