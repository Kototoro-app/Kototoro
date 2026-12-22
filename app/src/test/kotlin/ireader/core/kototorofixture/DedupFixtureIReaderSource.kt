package ireader.core.kototorofixture

import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageInfo
import android.os.Bundle
import io.mockk.every
import io.mockk.mockk

/**
 * Manifest of a test IReader extension for the #1199 managed-copy tests.
 *
 * The IReader source API is Java 21 bytecode and the app unit tests run on Java 17, so no class here may
 * implement or reference `ireader.core.source.Source`. Instead the manifest declares [SOURCE_CLASS], a class
 * name that deliberately does not exist under `ireader.core.`: the extension class loader delegates that
 * package to its parent, so loading it fails deterministically with [ClassNotFoundException] right after the
 * loader has picked and staged an APK copy, which is exactly the point the tests observe.
 */
object DedupFixtureIReaderSource {
    const val PACKAGE_NAME = "ireader.dedup.en"
    const val REPO_PACKAGE_NAME = "ireader-en-dedup"
    const val FEATURE = "ireader"
    const val SOURCE_CLASS = "ireader.core.kototorofixture.AbsentDedupSource"

    fun versionName(versionCode: Int): String = "2.$versionCode"

    /** A package as PackageManager reports it, with the manifest keys the IReader loader reads. */
    fun packageInfo(versionCode: Int, sourceDir: String?): PackageInfo {
        val metaData = mockk<Bundle> {
            every { getString("source.class") } returns SOURCE_CLASS
            every { getInt("source.nsfw", 0) } returns 0
        }
        return PackageInfo().apply {
            packageName = PACKAGE_NAME
            versionName = versionName(versionCode)
            @Suppress("DEPRECATION")
            this.versionCode = versionCode
            reqFeatures = arrayOf(FeatureInfo().apply { name = FEATURE })
            applicationInfo = ApplicationInfo().apply {
                packageName = PACKAGE_NAME
                this.metaData = metaData
                this.sourceDir = sourceDir
            }
        }
    }
}
