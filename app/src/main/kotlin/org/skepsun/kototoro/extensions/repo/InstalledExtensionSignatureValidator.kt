package org.skepsun.kototoro.extensions.repo

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import org.skepsun.kototoro.extensions.runtime.LocalApkExtensionSupport

@Singleton
class InstalledExtensionSignatureValidator @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val cache = ConcurrentHashMap<String, Set<String>>()

    fun isTrusted(packageName: String, expectedFingerprint: String): Boolean {
        return ExtensionFingerprintTrust.isTrusted(expectedFingerprint, getFingerprints(packageName))
    }

    /**
     * First SHA-256 fingerprint (hex) of the installed / managed extension for [packageName],
     * or `null` when it cannot be determined. Used to record the `signing_digest` of a source
     * origin (plan T3A.7); never guesses.
     */
    fun firstFingerprint(packageName: String): String? {
        return getFingerprints(packageName).firstOrNull()
    }

    /**
     * Signing fingerprints of the system package, or of the managed-local copy when the system has
     * no such package. Returns `null` when neither exists; an empty set means the package exists but
     * its signing certificates could not be read, which callers must treat as untrusted.
     */
    fun getInstalledSigningFingerprints(packageName: String): Set<String>? {
        val systemInfo = context.packageManager.getPackageInfoCompat(packageName)
        if (systemInfo != null) {
            return runCatching { systemInfo.signingFingerprints() }.getOrElse { emptySet() }
        }
        // A package that exists but cannot be queried must fail closed rather than look like a
        // brand-new install with no signing anchor.
        if (isPackageInstalled(packageName)) {
            return emptySet()
        }
        val managedInfo = runCatching { getManagedPackageInfo(packageName) }.getOrNull() ?: return null
        return runCatching { managedInfo.signingFingerprints() }.getOrElse { emptySet() }
    }

    fun invalidate(packageName: String) {
        cache.remove(packageName)
    }

    private fun getFingerprints(packageName: String): Set<String> {
        return cache.getOrPut(packageName) {
            runCatching {
                val packageInfo = context.packageManager.getPackageInfoCompat(packageName)
                    ?: getManagedPackageInfo(packageName)
                    ?: return@getOrPut emptySet()
                packageInfo.signingFingerprints()
            }.getOrDefault(emptySet())
        }
    }

    private fun getManagedPackageInfo(packageName: String): PackageInfo? {
        return listOf("mihon", "aniyomi", "ireader", "tsundoku").firstNotNullOfOrNull { ecosystem ->
            LocalApkExtensionSupport.getLocalArchivePackageInfoOrNull(
                context = context,
                pkgManager = context.packageManager,
                ecosystem = ecosystem,
                packageName = packageName,
            )
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)
    }

    private fun PackageManager.getPackageInfoCompat(packageName: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(
                        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            PackageManager.GET_SIGNING_CERTIFICATES
                        } else {
                            @Suppress("DEPRECATION")
                            PackageManager.GET_SIGNATURES
                        }).toLong(),
                    ),
                )
            }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                getPackageInfo(
                    packageName,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        PackageManager.GET_SIGNING_CERTIFICATES
                    } else {
                        PackageManager.GET_SIGNATURES
                    },
                )
            }.getOrNull()
        }
    }
}
