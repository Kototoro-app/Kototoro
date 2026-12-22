package org.skepsun.kototoro.settings.sources.unified

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode

class UnifiedSourcePackageInstallModeTest : FunSpec({

    test("system-installed package update uses the system APK installer") {
        packageItem(UnifiedSourcePackageInstallLocation.SYSTEM).preferredInstallMode() shouldBe ExtensionInstallMode.SYSTEM
    }

    test("sideload-installed package update stays in the app-private APK store") {
        packageItem(UnifiedSourcePackageInstallLocation.LOCAL_APK).preferredInstallMode() shouldBe ExtensionInstallMode.LOCAL_APK
    }

    test("new package without an installation history keeps the sideload default") {
        packageItem(null).preferredInstallMode() shouldBe ExtensionInstallMode.LOCAL_APK
    }

    test("enabled setting sideloads system-installed APK updates for every supported kind") {
        listOf(
            UnifiedSourceKind.MIHON,
            UnifiedSourceKind.ANIYOMI,
            UnifiedSourceKind.IREADER,
            UnifiedSourceKind.TSUNDOKU,
        ).forEach { kind ->
            packageItem(
                installLocation = UnifiedSourcePackageInstallLocation.SYSTEM,
                kind = kind,
            ).preferredInstallMode(updateSideloadEnabled = true) shouldBe ExtensionInstallMode.LOCAL_APK
        }
    }

    test("disabled setting keeps the system installer for system-installed APK updates") {
        listOf(
            UnifiedSourceKind.MIHON,
            UnifiedSourceKind.ANIYOMI,
            UnifiedSourceKind.IREADER,
            UnifiedSourceKind.TSUNDOKU,
        ).forEach { kind ->
            packageItem(
                installLocation = UnifiedSourcePackageInstallLocation.SYSTEM,
                kind = kind,
            ).preferredInstallMode(updateSideloadEnabled = false) shouldBe ExtensionInstallMode.SYSTEM
        }
    }

    test("enabled setting only changes update actions") {
        listOf(
            UnifiedSourcePackageState.AVAILABLE,
            UnifiedSourcePackageState.INSTALLED,
            UnifiedSourcePackageState.INSTALLING,
            UnifiedSourcePackageState.UNTRUSTED,
            UnifiedSourcePackageState.INCOMPATIBLE,
        ).forEach { state ->
            packageItem(
                installLocation = UnifiedSourcePackageInstallLocation.SYSTEM,
                state = state,
            ).preferredInstallMode(updateSideloadEnabled = true) shouldBe ExtensionInstallMode.SYSTEM
        }
    }

    test("enabled setting does not affect managed-local or unknown locations") {
        packageItem(
            installLocation = UnifiedSourcePackageInstallLocation.LOCAL_APK,
        ).preferredInstallMode(updateSideloadEnabled = true) shouldBe ExtensionInstallMode.LOCAL_APK
        packageItem(
            installLocation = null,
        ).preferredInstallMode(updateSideloadEnabled = true) shouldBe ExtensionInstallMode.LOCAL_APK
    }

    test("enabled setting does not affect non-sideload package kinds") {
        listOf(
            UnifiedSourceKind.NATIVE,
            UnifiedSourceKind.JAR,
            UnifiedSourceKind.CLOUDSTREAM,
            UnifiedSourceKind.LEGADO,
            UnifiedSourceKind.TVBOX,
            UnifiedSourceKind.JS,
            UnifiedSourceKind.LNREADER,
        ).forEach { kind ->
            packageItem(
                installLocation = UnifiedSourcePackageInstallLocation.SYSTEM,
                kind = kind,
            ).preferredInstallMode(updateSideloadEnabled = true) shouldBe ExtensionInstallMode.SYSTEM
        }
    }
})

private fun packageItem(
    installLocation: UnifiedSourcePackageInstallLocation?,
    kind: UnifiedSourceKind = UnifiedSourceKind.MIHON,
    state: UnifiedSourcePackageState = UnifiedSourcePackageState.UPDATE_AVAILABLE,
): UnifiedSourcePackageItem {
    return UnifiedSourcePackageItem(
        id = "package:MIHON:org.example.extension",
        kind = kind,
        name = "Example",
        packageName = "org.example.extension",
        repositoryId = "repo:MIHON:https://example.org/index.json",
        repositoryName = "Example repo",
        versionName = "2.0.0",
        versionCode = 2L,
        language = "en",
        isInstalled = true,
        isNsfw = false,
        sourceCount = 1,
        sourceNames = listOf("Example source"),
        state = state,
        installedVersionName = "1.0.0",
        installLocation = installLocation,
    )
}
