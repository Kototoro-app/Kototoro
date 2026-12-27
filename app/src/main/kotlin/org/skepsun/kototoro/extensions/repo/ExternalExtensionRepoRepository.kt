package org.skepsun.kototoro.extensions.repo

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.db.dao.ExternalExtensionRepoDao
import org.skepsun.kototoro.core.db.entity.ExternalExtensionRepoEntity
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExternalExtensionRepoRepository @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val dao: ExternalExtensionRepoDao,
    private val service: ExtensionRepoService,
) {

    fun observeByType(type: ExternalExtensionType): Flow<List<ExternalExtensionRepo>> {
        return dao.observeByType(type).map { list -> list.map { it.toDomain() } }
    }

    suspend fun getByType(type: ExternalExtensionType): List<ExternalExtensionRepo> {
        upgradeLegacyCloudstreamReposIfNeeded(type)
        return dao.getByType(type).map { it.toDomain() }
    }

    suspend fun addRepo(type: ExternalExtensionType, indexUrl: String): AddRepoResult {
        return when (val prepared = prepareAddRepo(type, indexUrl)) {
            is PrepareAddRepoResult.Ready -> confirmAddRepo(prepared.repo)
            is PrepareAddRepoResult.DuplicateFingerprint -> AddRepoResult.DuplicateFingerprint(prepared.existingRepo)
            is PrepareAddRepoResult.FetchFailed -> AddRepoResult.FetchFailed(prepared.error)
            PrepareAddRepoResult.InvalidUrl -> AddRepoResult.InvalidUrl
            is PrepareAddRepoResult.RepoAlreadyExists -> AddRepoResult.RepoAlreadyExists
        }
    }

    suspend fun prepareAddRepo(type: ExternalExtensionType, indexUrl: String, replacingBaseUrl: String? = null): PrepareAddRepoResult {
        Log.d(TAG, "prepareAddRepo:start type=$type input=$indexUrl")
        val normalizedIndexUrl = service.normalizeIndexUrl(indexUrl, type) ?: return PrepareAddRepoResult.InvalidUrl
            .also { Log.d(TAG, "prepareAddRepo:invalidUrl type=$type input=$indexUrl") }
        val baseUrl = service.baseUrlFromIndexUrl(normalizedIndexUrl)
        Log.d(TAG, "prepareAddRepo:normalized type=$type normalizedIndexUrl=$normalizedIndexUrl baseUrl=$baseUrl")
        val existingByBaseUrl = dao.get(type, baseUrl)
        if (existingByBaseUrl != null) {
            Log.d(TAG, "prepareAddRepo:duplicateBaseUrl type=$type baseUrl=$baseUrl")
            return PrepareAddRepoResult.RepoAlreadyExists(existingByBaseUrl.toDomain())
        }
        val repo = runCatching { service.fetchRepoDetails(baseUrl, type) }
            .onFailure { error ->
                Log.e(TAG, "prepareAddRepo:fetchFailed type=$type baseUrl=$baseUrl message=${error.message}", error)
            }
            .getOrElse { error ->
                return PrepareAddRepoResult.FetchFailed(error)
            }
        val existingResolvedRepo = dao.get(type, repo.baseUrl)
        if (existingResolvedRepo != null) {
            Log.d(TAG, "prepareAddRepo:duplicateResolvedBaseUrl type=$type baseUrl=${repo.baseUrl}")
            return PrepareAddRepoResult.RepoAlreadyExists(existingResolvedRepo.toDomain())
        }
        val duplicate = dao.getByFingerprint(type, repo.signingKeyFingerprint)
        if (duplicate != null && duplicate.baseUrl != replacingBaseUrl) {
            Log.d(
                TAG,
                "prepareAddRepo:duplicateFingerprint type=$type baseUrl=$baseUrl fingerprint=${repo.signingKeyFingerprint} existingBaseUrl=${duplicate.baseUrl}",
            )
            return PrepareAddRepoResult.DuplicateFingerprint(duplicate.toDomain())
        }
        Log.d(TAG, "prepareAddRepo:ready type=$type baseUrl=$baseUrl name=${repo.displayName}")
        return PrepareAddRepoResult.Ready(repo)
    }

    suspend fun confirmAddRepo(repo: ExternalExtensionRepo, replacingBaseUrl: String? = null): AddRepoResult {
        Log.d(TAG, "confirmAddRepo:start type=${repo.type} baseUrl=${repo.baseUrl} name=${repo.displayName}")
        if (dao.get(repo.type, repo.baseUrl) != null) {
            Log.d(TAG, "confirmAddRepo:duplicateBaseUrl type=${repo.type} baseUrl=${repo.baseUrl}")
            return AddRepoResult.RepoAlreadyExists
        }
        val duplicate = dao.getByFingerprint(repo.type, repo.signingKeyFingerprint)
        if (duplicate != null && duplicate.baseUrl != replacingBaseUrl) {
            Log.d(
                TAG,
                "confirmAddRepo:duplicateFingerprint type=${repo.type} baseUrl=${repo.baseUrl} fingerprint=${repo.signingKeyFingerprint} existingBaseUrl=${duplicate.baseUrl}",
            )
            return AddRepoResult.DuplicateFingerprint(duplicate.toDomain())
        }
        if (duplicate != null) {
            // Same signing key under a new address: the edited repository is replaced, the unique key allows no overlap.
            delete(repo.type, duplicate.baseUrl)
        }
        dao.upsert(repo.toEntity())
        Log.d(TAG, "confirmAddRepo:success type=${repo.type} baseUrl=${repo.baseUrl} name=${repo.displayName}")
        return AddRepoResult.Success(repo)
    }

    suspend fun delete(repo: ExternalExtensionRepo) = delete(repo.type, repo.baseUrl)

    private suspend fun delete(type: ExternalExtensionType, baseUrl: String) {
        dao.delete(type, baseUrl)
        if (EditionProfile.isPure) RepositoryRemovalLog.record(appContext, type, baseUrl)
    }

    /**
     * Stores a user-edited display name. [refresh] keeps this name instead of the one
     * published by the index, so a rename survives every repository refresh.
     */
    suspend fun rename(type: ExternalExtensionType, baseUrl: String, name: String) {
        val existing = dao.get(type, baseUrl) ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        // displayName prefers shortName, so it has to be cleared for the user name to show.
        if (existing.name == trimmed && existing.shortName == null) return
        dao.upsert(
            existing.copy(
                name = trimmed,
                shortName = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun refresh(type: ExternalExtensionType) {
        upgradeLegacyCloudstreamReposIfNeeded(type)
        getByType(type).forEach { refresh(it) }
    }

    suspend fun refresh(repo: ExternalExtensionRepo) {
        val refreshed = runCatching { service.fetchRepoDetails(repo.baseUrl, repo.type) }
        val now = System.currentTimeMillis()
        // Read the row again: it may have been renamed or deleted while the request was running.
        val current = dao.get(repo.type, repo.baseUrl)?.toDomain() ?: return
        val entity = if (refreshed.isSuccess) {
            refreshed.getOrThrow().copy(
                // Keep the locally stored name: it may be a user rename. The index only names
                // the repository on first add, a refresh must not revert it.
                name = current.name,
                shortName = current.shortName,
                createdAt = current.createdAt,
                updatedAt = now,
                lastSuccessAt = now,
                lastError = null,
            ).toEntity()
        } else {
            val error = refreshed.exceptionOrNull()
            Log.e(TAG, "refresh:failed type=${repo.type} baseUrl=${repo.baseUrl} message=${error?.message}", error)
            current.copy(
                updatedAt = now,
                lastError = error?.getDisplayMessage(appContext.resources)
                    ?: appContext.getString(R.string.extension_repository_refresh_failed_message),
            ).toEntity()
        }
        if (entity.baseUrl != repo.baseUrl) {
            delete(repo.type, repo.baseUrl)
        }
        dao.upsert(entity)
    }

    suspend fun getAvailableExtensions(type: ExternalExtensionType): List<RepoAvailableExtension> = coroutineScope {
        getCatalogExtensions(type)
            .filter { it.isCompatible }
    }

    suspend fun getCatalogExtensions(type: ExternalExtensionType): List<RepoAvailableExtension> = coroutineScope {
        getCatalogExtensions(getByType(type))
    }

    suspend fun getCatalogExtensions(
        repositories: Collection<ExternalExtensionRepo>,
    ): List<RepoAvailableExtension> = coroutineScope {
        repositories
            .map { repo -> async { fetchCatalogExtensions(repo) } }
            .awaitAll()
            .flatten()
            .groupBy { it.pkgName }
            .map { (_, list) -> list.maxByOrNull { it.versionCode }!! }
            .sortedWith(compareBy<RepoAvailableExtension> { it.lang }.thenBy { it.name.lowercase() })
    }

    private suspend fun fetchCatalogExtensions(repo: ExternalExtensionRepo): List<RepoAvailableExtension> {
        return try {
            service.fetchAvailableExtensionsOrThrow(repo).also {
                clearCatalogRefreshError(repo)
            }
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            markCatalogRefreshFailed(repo, error)
            emptyList()
        }
    }

    private suspend fun upgradeLegacyCloudstreamReposIfNeeded(type: ExternalExtensionType) {
        if (type != ExternalExtensionType.CLOUDSTREAM) return
        dao.getByType(type)
            .map { it.toDomain() }
            .filter { repo -> !service.looksLikeResolvedCloudstreamMetadataUrl(repo.baseUrl) }
            .forEach { repo ->
                runCatching { service.fetchRepoDetails(repo.baseUrl, repo.type) }
                    .onSuccess { resolved ->
                        if (resolved.baseUrl != repo.baseUrl) {
                            Log.d(
                                TAG,
                                "upgradeLegacyCloudstreamReposIfNeeded:migrated oldBaseUrl=${repo.baseUrl} newBaseUrl=${resolved.baseUrl}",
                            )
                            if (dao.get(type, resolved.baseUrl) == null) {
                                dao.delete(type, repo.baseUrl)
                                dao.upsert(
                                    resolved.copy(
                                        // Keep a user rename across the legacy address migration.
                                        name = repo.name,
                                        shortName = repo.shortName,
                                        createdAt = repo.createdAt,
                                        updatedAt = maxOf(repo.updatedAt, System.currentTimeMillis()),
                                        lastSuccessAt = maxOf(repo.lastSuccessAt, System.currentTimeMillis()),
                                        lastError = null,
                                    ).toEntity(),
                                )
                            } else {
                                dao.delete(type, repo.baseUrl)
                            }
                        }
                    }
                    .onFailure { error ->
                        Log.w(
                            TAG,
                            "upgradeLegacyCloudstreamReposIfNeeded:skip baseUrl=${repo.baseUrl} message=${error.message}",
                        )
                    }
            }
    }

    private suspend fun clearCatalogRefreshError(repo: ExternalExtensionRepo) {
        if (repo.lastError == null) return
        val current = dao.get(repo.type, repo.baseUrl)?.toDomain() ?: return
        dao.upsert(
            current.copy(
                updatedAt = System.currentTimeMillis(),
                lastError = null,
            ).toEntity(),
        )
    }

    private suspend fun markCatalogRefreshFailed(repo: ExternalExtensionRepo, error: Throwable) {
        val current = dao.get(repo.type, repo.baseUrl)?.toDomain() ?: return
        dao.upsert(
            current.copy(
                updatedAt = System.currentTimeMillis(),
                lastError = error.getDisplayMessage(appContext.resources),
            ).toEntity(),
        )
    }

    sealed interface AddRepoResult {
        data class Success(val repo: ExternalExtensionRepo) : AddRepoResult
        data class DuplicateFingerprint(val existingRepo: ExternalExtensionRepo) : AddRepoResult
        data class FetchFailed(val error: Throwable) : AddRepoResult
        data object InvalidUrl : AddRepoResult
        data object RepoAlreadyExists : AddRepoResult
    }

    sealed interface PrepareAddRepoResult {
        data class Ready(val repo: ExternalExtensionRepo) : PrepareAddRepoResult
        data class DuplicateFingerprint(val existingRepo: ExternalExtensionRepo) : PrepareAddRepoResult
        data class FetchFailed(val error: Throwable) : PrepareAddRepoResult
        data object InvalidUrl : PrepareAddRepoResult
        data class RepoAlreadyExists(val existingRepo: ExternalExtensionRepo) : PrepareAddRepoResult
    }

    private companion object {
        const val TAG = "ExtensionRepo"
    }
}

private fun ExternalExtensionRepoEntity.toDomain(): ExternalExtensionRepo {
    return ExternalExtensionRepo(
        type = type,
        baseUrl = baseUrl,
        name = name,
        shortName = shortName,
        website = website,
        signingKeyFingerprint = signingKeyFingerprint,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastSuccessAt = lastSuccessAt,
        lastError = lastError,
        version = version,
    )
}

private fun ExternalExtensionRepo.toEntity(): ExternalExtensionRepoEntity {
    return ExternalExtensionRepoEntity(
        type = type,
        baseUrl = baseUrl,
        name = name,
        shortName = shortName,
        website = website,
        signingKeyFingerprint = signingKeyFingerprint,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastSuccessAt = lastSuccessAt,
        lastError = lastError,
        version = version,
    )
}
