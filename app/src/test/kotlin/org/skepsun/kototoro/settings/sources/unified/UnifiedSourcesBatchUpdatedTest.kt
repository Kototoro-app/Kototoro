package org.skepsun.kototoro.settings.sources.unified

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs

class UnifiedSourcesBatchUpdatedTest : FunSpec({

	test("a package the batch updated to the offered version shows as installed") {
		val item = batchPackageItem(id = "mihon:pkg.one", versionCode = 5)

		val merged = listOf(item).withBatchUpdatedPackages(mapOf("mihon:pkg.one" to 5L))

		merged.single().state shouldBe UnifiedSourcePackageState.INSTALLED
		merged.single().installedVersionName shouldBe "1.5"
	}

	test("a newer offered version than the one the batch installed stays an update") {
		val item = batchPackageItem(id = "mihon:pkg.one", versionCode = 6)

		val merged = listOf(item).withBatchUpdatedPackages(mapOf("mihon:pkg.one" to 5L))

		merged.single() shouldBeSameInstanceAs item
	}

	test("nothing updated keeps the same list instance") {
		val items = listOf(batchPackageItem(id = "mihon:pkg.one", versionCode = 5))

		items.withBatchUpdatedPackages(mapOf("mihon:pkg.two" to 5L)) shouldBeSameInstanceAs items
		items.withBatchUpdatedPackages(emptyMap()) shouldBeSameInstanceAs items
	}
})

private fun batchPackageItem(id: String, versionCode: Long): UnifiedSourcePackageItem {
	return UnifiedSourcePackageItem(
		id = id,
		kind = UnifiedSourceKind.MIHON,
		name = "Package $id",
		packageName = id.substringAfter(':'),
		repositoryId = null,
		repositoryName = null,
		versionName = "1.$versionCode",
		versionCode = versionCode,
		language = null,
		isInstalled = true,
		isNsfw = false,
		sourceCount = 1,
		sourceNames = listOf("Source $id"),
		state = UnifiedSourcePackageState.UPDATE_AVAILABLE,
		installedVersionName = "1.0",
	)
}
