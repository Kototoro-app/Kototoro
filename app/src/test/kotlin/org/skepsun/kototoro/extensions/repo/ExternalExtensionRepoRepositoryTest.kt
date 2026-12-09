package org.skepsun.kototoro.extensions.repo

import android.content.Context
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.nulls.shouldBeNull
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import org.skepsun.kototoro.core.db.dao.ExternalExtensionRepoDao
import org.skepsun.kototoro.core.db.entity.ExternalExtensionRepoEntity

/** In-memory stand-in for the Room table, keyed like the real primary key. */
private class FakeRepoDao : ExternalExtensionRepoDao {
	val rows = LinkedHashMap<Pair<ExternalExtensionType, String>, ExternalExtensionRepoEntity>()

	override suspend fun getAll() = rows.values.toList()
	override fun observeByType(type: ExternalExtensionType) = emptyFlow<List<ExternalExtensionRepoEntity>>()
	override suspend fun getByType(type: ExternalExtensionType) = rows.values.filter { it.type == type }
	override suspend fun get(type: ExternalExtensionType, baseUrl: String) = rows[type to baseUrl]
	override suspend fun getByFingerprint(type: ExternalExtensionType, fingerprint: String) =
		rows.values.firstOrNull { it.type == type && it.signingKeyFingerprint == fingerprint }

	override suspend fun upsert(repo: ExternalExtensionRepoEntity) {
		rows[repo.type to repo.baseUrl] = repo
	}

	override suspend fun delete(repo: ExternalExtensionRepoEntity) {
		rows.remove(repo.type to repo.baseUrl)
	}

	override suspend fun delete(type: ExternalExtensionType, baseUrl: String) {
		rows.remove(type to baseUrl)
	}

	override suspend fun deleteAll() = rows.clear()
}

class ExternalExtensionRepoRepositoryTest : FunSpec({

	val type = ExternalExtensionType.MIHON
	val baseUrl = "https://example.org/repo"

	fun entity(name: String, shortName: String? = null) = ExternalExtensionRepoEntity(
		type = type,
		baseUrl = baseUrl,
		name = name,
		shortName = shortName,
		website = "https://example.org",
		signingKeyFingerprint = "fp",
		createdAt = 1,
		updatedAt = 1,
		lastSuccessAt = 1,
		lastError = null,
		version = null,
	)

	fun remoteDetails(name: String) = ExternalExtensionRepo(
		type = type,
		baseUrl = baseUrl,
		name = name,
		shortName = null,
		website = "https://example.org",
		signingKeyFingerprint = "fp",
		createdAt = 0,
		updatedAt = 0,
		lastSuccessAt = 0,
		lastError = null,
	)

	test("a rename replaces the short name and survives a refresh") {
		val dao = FakeRepoDao().also { it.rows[type to baseUrl] = entity("Index name", shortName = "Short") }
		val service = mockk<ExtensionRepoService>()
		coEvery { service.fetchRepoDetails(baseUrl, type) } returns remoteDetails("Index name")
		val repository = ExternalExtensionRepoRepository(mockk<Context>(relaxed = true), dao, service)

		repository.rename(type, baseUrl, "  My repo  ")
		dao.rows[type to baseUrl]!!.name shouldBe "My repo"
		dao.rows[type to baseUrl]!!.shortName.shouldBeNull()

		repository.refresh(repository.getByType(type).single())
		dao.rows[type to baseUrl]!!.name shouldBe "My repo"
	}

	test("a rename made while a refresh is running is kept") {
		val dao = FakeRepoDao().also { it.rows[type to baseUrl] = entity("Index name") }
		val service = mockk<ExtensionRepoService>()
		val repository = ExternalExtensionRepoRepository(mockk<Context>(relaxed = true), dao, service)
		val stale = repository.getByType(type).single()
		coEvery { service.fetchRepoDetails(baseUrl, type) } coAnswers {
			repository.rename(type, baseUrl, "My repo")
			remoteDetails("Index name")
		}

		repository.refresh(stale)
		dao.rows[type to baseUrl]!!.name shouldBe "My repo"
	}

	test("a blank rename is ignored") {
		val dao = FakeRepoDao().also { it.rows[type to baseUrl] = entity("Keep") }
		val repository = ExternalExtensionRepoRepository(mockk<Context>(relaxed = true), dao, mockk())

		repository.rename(type, baseUrl, "   ")
		dao.rows[type to baseUrl]!!.name shouldBe "Keep"
	}

	test("a refresh finishing after the repository was deleted does not bring it back") {
		val dao = FakeRepoDao().also { it.rows[type to baseUrl] = entity("Gone") }
		val service = mockk<ExtensionRepoService>()
		val repository = ExternalExtensionRepoRepository(mockk<Context>(relaxed = true), dao, service)
		val stale = repository.getByType(type).single()
		coEvery { service.fetchRepoDetails(baseUrl, type) } coAnswers {
			dao.rows.remove(type to baseUrl)
			remoteDetails("Gone")
		}

		repository.refresh(stale)
		dao.rows[type to baseUrl].shouldBeNull()
	}

	test("a failed refresh after a delete is not written back either") {
		val dao = FakeRepoDao().also { it.rows[type to baseUrl] = entity("Gone") }
		val service = mockk<ExtensionRepoService>()
		val context = mockk<Context>(relaxed = true)
		val repository = ExternalExtensionRepoRepository(context, dao, service)
		val stale = repository.getByType(type).single()
		coEvery { service.fetchRepoDetails(baseUrl, type) } coAnswers {
			dao.rows.remove(type to baseUrl)
			throw java.io.IOException("offline")
		}

		repository.refresh(stale)
		dao.rows[type to baseUrl].shouldBeNull()
	}
})
