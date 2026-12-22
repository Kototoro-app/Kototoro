package org.skepsun.kototoro.mihon

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.extensions.runtime.ExternalExtensionLoaderSupport
import org.skepsun.kototoro.extensions.runtime.ExternalExtensionMetadataSupport
import org.skepsun.kototoro.extensions.runtime.LocalApkExtensionSupport
import org.skepsun.kototoro.extensions.runtime.ExternalExtensionSourceLoaderSupport
import org.skepsun.kototoro.extensions.runtime.tachiyomi.ExternalApkCandidateResolver
import org.skepsun.kototoro.extensions.runtime.tachiyomi.ExternalApkCandidateSelection
import org.skepsun.kototoro.extensions.runtime.tachiyomi.TachiyomiApkClassification
import org.skepsun.kototoro.extensions.runtime.tachiyomi.TachiyomiApkClassifier
import org.skepsun.kototoro.extensions.runtime.tachiyomi.TachiyomiApkEcosystemSpecs
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.mihon.compat.KotoInjektBridge
import org.skepsun.kototoro.mihon.model.MihonExtensionInfo
import org.skepsun.kototoro.mihon.model.MihonLoadResult
import org.skepsun.kototoro.mihon.util.ChildFirstPathClassLoader
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Loader for Mihon extension APKs.
 *
 * Scans for installed Mihon extensions and loads their Source implementations.
 */
@Singleton
class MihonExtensionLoader @Inject constructor(
    @ApplicationContext private val applicationContext: Context,
    private val injektBridge: dagger.Lazy<KotoInjektBridge>,
    private val settings: AppSettings,
) {
    companion object {
        private const val TAG = "MihonExtensionLoader"
        private const val ECOSYSTEM_DIR = "mihon"

        // Feature that marks an APK as a Mihon/Tachiyomi extension
        private const val EXTENSION_FEATURE = "tachiyomi.extension"

        // Metadata keys in AndroidManifest.xml
        private const val METADATA_SOURCE_CLASS = "tachiyomi.extension.class"
        private const val METADATA_SOURCE_FACTORY = "tachiyomi.extension.factory"
        private const val METADATA_NSFW = "tachiyomi.extension.nsfw"

        // TachiyomiX additions
        private const val METADATA_NEW_NAME = "tachiyomix.name"

        // Supported library version range
        const val LIB_VERSION_MIN = 1.2
        const val LIB_VERSION_MAX = 1.9

    }

    /**
     * Load all installed Mihon extensions.
     *
     * @param context Android context
     * @return List of load results (success, error, or untrusted)
     */
    suspend fun loadExtensions(context: Context): List<MihonLoadResult> = withContext(Dispatchers.IO) {
        try {
            // Ensure Injekt is initialized before loading any extensions
            injektBridge.get().initialize()

            val pkgManager = context.packageManager

            // Get all installed packages
            val installedPkgs = ExternalExtensionLoaderSupport.getInstalledPackages(pkgManager)
            val localPkgs = LocalApkExtensionSupport.getLocalArchivePackages(context, pkgManager, ECOSYSTEM_DIR)
            android.util.Log.d(TAG, "Filtering ${installedPkgs.size} packages...")

            // Filter to only extension packages, then have the shared resolver keep the
            // historical system-first candidate semantics for Mihon (plan §7.3). Filtering
            // is done per-list before resolution so a same-named non-extension system package
            // cannot shadow a local extension (legacy behavior preserved).
            val extPkgs = ExternalApkCandidateResolver.resolve(
                installed = installedPkgs.filter { isExtensionCandidateWithDebugLog(it) },
                local = localPkgs.filter { isExtensionCandidateWithDebugLog(it) },
                mode = ExternalApkCandidateSelection.VERSION_HIGHER_FIRST_TIE_SYSTEM,
            )

            if (extPkgs.isEmpty()) {
                android.util.Log.d(TAG, "No Mihon extensions found")
                return@withContext emptyList()
            }

            android.util.Log.d(TAG, "Found ${extPkgs.size} Mihon extension(s)")

            // Load extensions in parallel
            extPkgs.map { pkgInfo: PackageInfo ->
                async { loadExtension(context, pkgInfo) }
            }.awaitAll()
        } catch (e: Throwable) {
            android.util.Log.e(TAG, "Failed to load extensions", e)
            emptyList()
        }
    }

    /**
     * Load a single Mihon extension by package name.
     */
    suspend fun loadExtension(context: Context, packageName: String): MihonLoadResult? = withContext(Dispatchers.IO) {
        injektBridge.get().initialize()

        val pkgManager = context.packageManager
        val installed = ExternalExtensionLoaderSupport.getPackageInfoOrNull(pkgManager, packageName)
            ?.takeIf { isPackageAnExtension(it) }
        val local = LocalApkExtensionSupport.getLocalArchivePackageInfoOrNull(
            context,
            pkgManager,
            ECOSYSTEM_DIR,
            packageName,
        )?.takeIf { isPackageAnExtension(it) }
        val pkgInfo = ExternalApkCandidateResolver.resolve(
            installed = listOfNotNull(installed),
            local = listOfNotNull(local),
            mode = ExternalApkCandidateSelection.VERSION_HIGHER_FIRST_TIE_SYSTEM,
        ).firstOrNull() ?: return@withContext null

        loadExtension(context, pkgInfo)
    }

    /**
     * Get list of installed Mihon extensions (metadata only, without loading).
     */
    fun getInstalledExtensions(context: Context): List<MihonExtensionInfo> {
        val pkgManager = context.packageManager
        val installedPkgs = ExternalExtensionLoaderSupport.getInstalledPackages(pkgManager)
        val localPkgs = LocalApkExtensionSupport.getLocalArchivePackages(context, pkgManager, ECOSYSTEM_DIR)

        return ExternalApkCandidateResolver.resolve(
            installed = installedPkgs.filter { isPackageAnExtension(it) },
            local = localPkgs.filter { isPackageAnExtension(it) },
            mode = ExternalApkCandidateSelection.VERSION_HIGHER_FIRST_TIE_SYSTEM,
        )
            .mapNotNull { extractExtensionInfo(it) }
    }

    private fun isExtensionCandidateWithDebugLog(pkg: PackageInfo): Boolean {
        val isExt = isPackageAnExtension(pkg)
        if (pkg.packageName.contains("coomer", ignoreCase = true)) {
            android.util.Log.d(TAG, "!!! COOMER CHECK !!!: ${pkg.packageName}, isExt: $isExt")
        }
        return isExt
    }

    private fun isPackageAnExtension(pkgInfo: PackageInfo): Boolean {
        // Delegates to the shared ecosystem classifier in loose (Mihon) mode: the classifier
        // reproduces the historical 'feature OR (name AND metadata)' rules exactly, so this is
        // behavior-preserving and makes the classifier the single classification seam.
        val classification = TachiyomiApkClassifier.classify(
            pkgInfo = pkgInfo,
            spec = TachiyomiApkEcosystemSpecs.MIHON,
        )
        val isExtension = classification == TachiyomiApkClassification.Extension

        // Enhanced logging for debugging - LOG ALL POTENTIAL MATCHES
        if (BuildConfig.DEBUG) {
            val pkgName = pkgInfo.packageName
            val hasFeature = pkgInfo.reqFeatures?.any { it.name == EXTENSION_FEATURE } == true
            val hasPackageName = ExternalExtensionLoaderSupport.looksLikeMihonPackage(pkgName)
            val hasMetaData = ExternalExtensionMetadataSupport.hasDeclaredSource(
                metaData = pkgInfo.applicationInfo?.metaData,
                sourceClassKey = METADATA_SOURCE_CLASS,
                sourceFactoryKey = METADATA_SOURCE_FACTORY,
            )
            if (hasPackageName || isExtension) {
                android.util.Log.d(TAG, "isPackageAnExtension($pkgName): isExt=$isExtension (feature=$hasFeature, name=$hasPackageName, meta=$hasMetaData)")
                if (!hasFeature) {
                    val features = pkgInfo.reqFeatures?.joinToString { it.name } ?: "none"
                    android.util.Log.d(TAG, "$pkgName missing required feature $EXTENSION_FEATURE. Current features: $features")
                }
            }
        }

        return isExtension
    }

    private fun extractExtensionInfo(pkgInfo: PackageInfo): MihonExtensionInfo? {
        val completePkgInfo = ExternalExtensionLoaderSupport.refreshPackageInfoIfNeeded(
            applicationContext.packageManager,
            pkgInfo,
        )
        val pkgName = completePkgInfo.packageName
        val appInfo = completePkgInfo.applicationInfo ?: run {
            android.util.Log.w(TAG, "extractExtensionInfo($pkgName): skipped because applicationInfo is null")
            return null
        }
        val metaData = ExternalExtensionMetadataSupport.getMetaDataOrNull(appInfo) ?: run {
            android.util.Log.w(TAG, "extractExtensionInfo($pkgName): skipped because metaData is null")
            return null
        }

        val versionName = completePkgInfo.versionName ?: run {
            android.util.Log.w(TAG, "extractExtensionInfo($pkgName): skipped because versionName is null")
            return null
        }

        val declaredSource = ExternalExtensionMetadataSupport.getDeclaredSourceMetadataOrNull(
            metaData = metaData,
            sourceClassKey = METADATA_SOURCE_CLASS,
            sourceFactoryKey = METADATA_SOURCE_FACTORY,
            nsfwKey = METADATA_NSFW,
        ) ?: run {
            android.util.Log.w(TAG, "extractExtensionInfo($pkgName): skipped because no declaredSource could be parsed. Keys present in manifest: ${metaData.keySet()?.joinToString()}")
            return null
        }

        // Extract library version - handles different version formats
        val libVersion = declaredSource.libVersionOverride ?: try {
            versionName.split('.').let { parts ->
                if (parts.size >= 2) "${parts[0]}.${parts[1]}".toDouble()
                else parts[0].toDouble()
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "extractExtensionInfo($pkgName): Failed to parse libVersion from $versionName, defaulting to 1.4")
            1.4 // Default to 1.4 if parsing fails
        }

        // Get app name safely
        val appName = metaData.getString(METADATA_NEW_NAME) ?: try {
            ExternalExtensionLoaderSupport.getAppLabel(applicationContext, appInfo)
        } catch (e: Exception) {
            null
        } ?: pkgInfo.packageName.substringAfterLast('.')

        val lang = ExternalExtensionLoaderSupport.extractLanguage(completePkgInfo.packageName, "extension")

        return MihonExtensionInfo(
            pkgName = completePkgInfo.packageName,
            appName = appName,
            versionCode = PackageInfoCompat.getLongVersionCode(completePkgInfo),
            versionName = versionName,
            libVersion = libVersion,
            lang = lang,
            isNsfw = declaredSource.isNsfw,
            sourceClassName = declaredSource.sourceClassName,
            apkPath = appInfo.sourceDir ?: return null,
        )
    }

    private fun loadExtension(context: Context, pkgInfo: PackageInfo): MihonLoadResult {
        val completePkgInfo = ExternalExtensionLoaderSupport.refreshPackageInfoIfNeeded(
            context.packageManager,
            pkgInfo,
        )
        val pkgName = completePkgInfo.packageName
        val appInfo = completePkgInfo.applicationInfo
            ?: run {
                android.util.Log.e(TAG, "loadExtension($pkgName) FAILED: No ApplicationInfo")
                return MihonLoadResult.Error(pkgName, "No ApplicationInfo")
            }

        val versionName = completePkgInfo.versionName
            ?: run {
                android.util.Log.e(TAG, "loadExtension($pkgName) FAILED: No version name")
                return MihonLoadResult.Error(pkgName, "No version name")
            }
        val versionCode = PackageInfoCompat.getLongVersionCode(completePkgInfo)

        val metaData = ExternalExtensionMetadataSupport.getMetaDataOrNull(appInfo)
            ?: run {
                android.util.Log.e(TAG, "loadExtension($pkgName) FAILED: No meta-data in manifest")
                return MihonLoadResult.Error(pkgName, "No meta-data in manifest")
            }

        // Get source class name(s)
        val declaredSource = ExternalExtensionMetadataSupport.getDeclaredSourceMetadataOrNull(
            metaData = metaData,
            sourceClassKey = METADATA_SOURCE_CLASS,
            sourceFactoryKey = METADATA_SOURCE_FACTORY,
            nsfwKey = METADATA_NSFW,
        ) ?: run {
            android.util.Log.e(TAG, "loadExtension($pkgName) FAILED: No valid source class specified in manifest keys ${metaData.keySet()?.joinToString()}")
            return MihonLoadResult.Error(pkgName, "No source class specified in manifest")
        }

        // Extract library version - match Mihon's logic (substringBeforeLast)
        val libVersion = declaredSource.libVersionOverride ?: versionName.substringBeforeLast('.').toDoubleOrNull()
            ?: try {
                versionName.split('.').let { parts ->
                    if (parts.size >= 2) "${parts[0]}.${parts[1]}".toDouble()
                    else parts[0].toDouble()
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "loadExtension($pkgName) FAILED: Invalid lib version format ($versionName)")
                return MihonLoadResult.Error(pkgName, "Invalid lib version format: $versionName")
            }

        // Check library version compatibility
        if (libVersion < LIB_VERSION_MIN || libVersion > LIB_VERSION_MAX) {
            val err = "Incompatible lib version: $libVersion (supported: $LIB_VERSION_MIN-$LIB_VERSION_MAX) for versionName=$versionName"
            android.util.Log.e(TAG, "loadExtension($pkgName) FAILED: $err")
            return MihonLoadResult.Error(pkgName, err)
        }

        // Get app name and language
        val appName = metaData.getString(METADATA_NEW_NAME) ?: ExternalExtensionLoaderSupport.getAppLabel(context, appInfo)
        val lang = ExternalExtensionLoaderSupport.extractLanguage(pkgName, "extension")

        // Create ClassLoader for this extension
        val classLoader = try {
            val dexPath = LocalApkExtensionSupport.prepareLoadableApkPath(
                context = context,
                ecosystem = ECOSYSTEM_DIR,
                pkgName = pkgName,
                sourcePath = appInfo.sourceDir,
            )
            ChildFirstPathClassLoader(
                dexPath,
                appInfo.nativeLibraryDir,
                context.classLoader
            )
        } catch (e: Throwable) {
            return MihonLoadResult.Error(pkgName, "Failed to create ClassLoader", e)
        }

        // Load source classes
        val sources = try {
            loadSources(pkgName, declaredSource.sourceClassName, classLoader)
        } catch (e: Throwable) {
            android.util.Log.e(TAG, "Failed to load sources from $pkgName", e)
            return MihonLoadResult.Error(pkgName, "Failed to load sources: ${e.message}", e)
        }

        android.util.Log.d(TAG, "Loaded ${sources.size} source(s) from $pkgName")

        return MihonLoadResult.Success(
            pkgName = pkgName,
            appName = appName,
            versionCode = versionCode,
            versionName = versionName,
            libVersion = libVersion,
            lang = lang,
            isNsfw = declaredSource.isNsfw,
            sources = sources,
            isManagedLocal = LocalApkExtensionSupport.isManagedLocalPackage(context, ECOSYSTEM_DIR, appInfo.sourceDir),
        )
    }

    private fun loadSources(
        pkgName: String,
        sourceClassNames: String,
        classLoader: ClassLoader,
    ): List<Source> {
        return ExternalExtensionSourceLoaderSupport.loadSources(
            pkgName = pkgName,
            sourceClassNames = sourceClassNames,
            classLoader = classLoader,
            asSource = { it as? Source },
            createSourcesFromFactory = { (it as? SourceFactory)?.createSources() },
            onUnknownInstance = { className ->
                android.util.Log.w(TAG, "Unknown instance type: $className")
            },
        )
    }

}
