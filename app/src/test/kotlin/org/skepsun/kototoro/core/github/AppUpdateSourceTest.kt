package org.skepsun.kototoro.core.github

import org.json.JSONArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Locale

class AppUpdateSourceTest {

	@Test
	fun `locales default to GitHub while GitCode route is temporarily disabled`() {
		assertEquals(
			AppUpdateSource.GITHUB,
			preferredUpdateSource(Locale.forLanguageTag("zh-Hans-SG")),
		)
		assertEquals(
			AppUpdateSource.GITHUB,
			preferredUpdateSource(Locale.Builder().setLanguage("en").setRegion("CN").build()),
		)
		assertEquals(
			AppUpdateSource.GITHUB,
			preferredUpdateSource(Locale.US),
		)
	}

	@Test
	fun `update source values remain stable for preferences`() {
		assertEquals("github", AppUpdateSource.GITHUB.value)
		assertEquals("gitcode", AppUpdateSource.GITCODE.value)
		assertEquals(AppUpdateSource.GITHUB, AppUpdateSource.fromValue("github"))
		assertEquals(AppUpdateSource.GITCODE, AppUpdateSource.fromValue("gitcode"))
		assertEquals(null, AppUpdateSource.fromValue("unknown"))
	}

	@Test
	fun `GitCode releases use tag version and select matching ABI`() {
		val releases = JSONArray(
			"""
			[
			  {
			    "tag_name": "v2.0.0",
			    "name": "Kototoro 2.0.0",
			    "body": "Release notes",
			    "assets": [
			      {
			        "name": "Kototoro-2.0.0-x86-release.apk",
			        "browser_download_url": "https://example.test/x86.apk"
			      },
			      {
			        "name": "Kototoro-2.0.0-arm64-v8a-release.apk",
			        "browser_download_url": "https://example.test/arm64.apk"
			      }
			    ]
			  }
			]
			""".trimIndent(),
		)

		val version = parseUpdateReleases(
			jsonArray = releases,
			source = AppUpdateSource.GITCODE,
			repository = "2401_87187946/Kototoro",
			supportedAbis = listOf("arm64-v8a"),
			isPure = false,
		).single()

		assertEquals("2.0.0", version.name)
		assertEquals(AppUpdateSource.GITCODE, version.source)
		assertEquals("https://example.test/arm64.apk", version.apkUrl)
		assertEquals(0L, version.apkSize)
		assertEquals("https://gitcode.com/2401_87187946/Kototoro/releases/v2.0.0", version.url)
	}

	@Test
	fun `GitCode nightly tag maps to nightly app version`() {
		val releases = JSONArray(
			"""
			[
			  {
			    "tag_name": "nightly-20260816",
			    "assets": [
			      {
			        "name": "Kototoro-N20260816-universal-nightly.apk",
			        "browser_download_url": "https://example.test/nightly.apk"
			      }
			    ]
			  }
			]
			""".trimIndent(),
		)

		val version = parseUpdateReleases(
			jsonArray = releases,
			source = AppUpdateSource.GITCODE,
			repository = "2401_87187946/Kototoro-Nightly",
			supportedAbis = listOf("arm64-v8a"),
			isPure = false,
		).single()

		assertEquals("N20260816", version.name)
		assertEquals("https://example.test/nightly.apk", version.apkUrl)
	}

	@Test
	fun `each edition only takes its own APK from a shared release`() {
		val standard = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64").map { "Kototoro-2.8.0-$it-release.apk" } +
			"Kototoro-2.8.0-release.apk"
		val pure = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal").map { "Kototoro-Pure-2.8.0-$it.apk" }
		// Pure first, so a wrong match cannot hide behind the order.
		val names = pure + standard

		for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
			assertEquals("Kototoro-2.8.0-$abi-release.apk", pickedApk(names, abi, isPure = false))
			assertEquals("Kototoro-Pure-2.8.0-$abi.apk", pickedApk(names, abi, isPure = true))
		}
		assertEquals("Kototoro-2.8.0-release.apk", pickedApk(names, "riscv64", isPure = false))
		assertEquals("Kototoro-Pure-2.8.0-universal.apk", pickedApk(names, "riscv64", isPure = true))
		assertEquals(null, pickedApk(standard, "arm64-v8a", isPure = true))
		assertEquals(null, pickedApk(pure, "arm64-v8a", isPure = false))
	}

	@Test
	fun `Pure names never match the ABI pattern of already installed versions`() {
		for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal")) {
			assertEquals(false, "-$abi-" in "Kototoro-Pure-2.8.0-$abi.apk")
		}
	}

	private fun pickedApk(names: List<String>, abi: String, isPure: Boolean): String? {
		val assets = names.joinToString { """{"name": "$it", "browser_download_url": "$it"}""" }
		return parseUpdateReleases(
			jsonArray = JSONArray("""[{"tag_name": "v2.8.0", "assets": [$assets]}]"""),
			source = AppUpdateSource.GITHUB,
			repository = "Kototoro-app/Kototoro",
			supportedAbis = listOf(abi),
			isPure = isPure,
		).singleOrNull()?.apkUrl
	}
}
