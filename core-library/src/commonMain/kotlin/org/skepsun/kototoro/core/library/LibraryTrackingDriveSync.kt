package org.skepsun.kototoro.core.library

import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaPrefsEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteUnlinkEntity
import org.skepsun.kototoro.core.model.ContentIdentityKeys
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingCatalogItem
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncMerger
import org.skepsun.kototoro.sync.google.domain.SyncContentStore
import org.skepsun.kototoro.sync.google.domain.importSyncContent

/** Portable public bindings only: no bookmarks, account credentials/lists, or automatic matches. */
suspend fun MangaDatabase.dumpDriveTrackingBindings(): List<SyncTrackingBinding> {
    val tracking = getTrackingSiteDao()
    val manual = tracking.findManualLinks()
    val removals = tracking.findUnlinks()
    val ids = manual.map { it.mangaId }.distinct()
    val owners = ids.chunked(500).flatMap { getMangaDao().findEntitiesByIds(it) }.associateBy { it.id }
    val prefs = manual.map { it.mangaId }.distinct().chunked(500)
        .flatMap { getPreferencesDao().findByIds(it) }.associateBy { it.mangaId }
    val items = manual.groupBy { it.service }.flatMap { (service, links) ->
        links.map { it.remoteId }.distinct().chunked(500).flatMap { tracking.findItems(service, it) }
    }.associateBy { it.service to it.remoteId }
    val links = manual.mapNotNull { link ->
        val owner = owners[link.mangaId] ?: return@mapNotNull null
        val pref = prefs[link.mangaId]
        val cachedItem = items[link.service to link.remoteId]
        if (link.service == 11 && (cachedItem == null ||
                runCatching { requireTrackingCatalogIdentity(null, cachedItem) }.isFailure)) return@mapNotNull null
        SyncTrackingBinding(
            owner = SyncContent(owner), service = link.service, remoteId = link.remoteId,
            createdAt = link.createdAt, updatedAt = link.updatedAt,
            useMetadata = pref?.metadataSourceKind == "tracking" && pref.metadataSourceService == link.service &&
                pref.metadataSourceRemoteId == link.remoteId,
            item = cachedItem?.let(::SyncTrackingCatalogItem),
        )
    }
    val unlinks = removals.map { removal ->
        val owner = SyncContent(
            id = 0, title = "", url = removal.url, publicUrl = removal.publicUrl,
            rating = 0f, isNsfw = false, coverUrl = "", source = removal.source,
        )
        SyncTrackingBinding(owner = owner, service = removal.service, updatedAt = removal.removedAt)
    }
    return GoogleDriveSyncMerger.compactTrackingBindings(links + unlinks)
}

/** Call inside the host's existing database write transaction. */
suspend fun MangaDatabase.applyDriveTrackingBindings(
    rows: List<SyncTrackingBinding>,
    content: SyncContentStore,
) {
    val tracking = getTrackingSiteDao()
    val prefs = getPreferencesDao()
    val localIds = HashMap<String, Long>()
    for (row in GoogleDriveSyncMerger.compactTrackingBindings(rows)) {
        val remoteOwner = row.owner
        val localOwner = localIds[row.identity.first]?.let { content.findById(it) }
            ?: content.findLocalOwner(remoteOwner)
        val remoteIdentityRemoval = tracking.findUnlink(
            row.service, remoteOwner.source, remoteOwner.url, remoteOwner.publicUrl,
        )
        // Persist the removal independently of a local work, without importing an empty placeholder.
        if (localOwner == null && row.remoteId == null) {
            if ((remoteIdentityRemoval?.removedAt ?: 0L) < row.updatedAt) {
                tracking.upsertUnlink(TrackingSiteUnlinkEntity(
                    row.service, remoteOwner.source, remoteOwner.url, remoteOwner.publicUrl, row.updatedAt,
                ))
            }
            continue
        }
        if ((remoteIdentityRemoval?.removedAt ?: 0L) >= row.updatedAt) continue
        val remoteId = row.remoteId
        val storedItem = remoteId?.let { tracking.findItem(row.service, it) }
        val item = remoteId?.let { id ->
            row.item?.takeIf { it.title.isNotBlank() }?.toEntity(row.service, id)
        }
        // ComicK requires a verified raw HID, even for a binding without incoming catalog metadata.
        if (row.service == 11 && remoteId != null) {
            val candidate = item ?: storedItem ?: continue
            if (runCatching { requireTrackingCatalogIdentity(storedItem, candidate) }.isFailure) continue
        }
        // Some sites reuse numeric catalog IDs across media kinds. Reject a conflicting item before importing its owner.
        if (item != null && runCatching { requireTrackingCatalogIdentity(storedItem, item) }.isFailure) continue
        // The main snapshot may have used the same numeric ID for a different work.
        val localId = localOwner?.id ?: importSyncContent(listOf(remoteOwner), content)
            .localIdOf(remoteOwner.id) ?: continue
        localIds[row.identity.first] = localId
        val owner = content.findById(localId) ?: continue
        val localLink = tracking.findLinksByManga(row.service, localId)
            .filter(TrackingSiteLinkEntity::isManual).maxWithOrNull(compareBy({ it.updatedAt }, { it.remoteId }))
        val localRemoval = tracking.findUnlink(row.service, localId)
        if ((localRemoval?.removedAt ?: 0L) >= row.updatedAt || (localLink?.updatedAt ?: 0L) > row.updatedAt) continue

        val pref = prefs.find(localId)
        val wasSelectedHere = pref?.metadataSourceKind == "tracking" && pref.metadataSourceService == row.service
        if (remoteId == null) {
            tracking.deleteLinksByManga(row.service, localId)
            tracking.upsertUnlink(TrackingSiteUnlinkEntity(
                row.service, owner.source, owner.url, owner.publicUrl, row.updatedAt,
            ))
            if (wasSelectedHere && pref != null) prefs.upsert(pref.withDriveSelection(null, null))
            continue
        }
        if (localLink != null && localLink.updatedAt == row.updatedAt && localLink.remoteId > remoteId) continue
        if (item != null && (storedItem == null || item.updatedAt > storedItem.updatedAt)) {
            tracking.upsertItem(item.copy(
                progressText = storedItem?.progressText,
                updatedAtText = storedItem?.updatedAtText,
            ))
        }
        if (localLink == null || localLink.remoteId != remoteId || localLink.updatedAt != row.updatedAt) {
            tracking.deleteLinksByManga(row.service, localId)
            tracking.upsertLink(TrackingSiteLinkEntity(row.service, remoteId, localId, owner.source, 1f, true,
                row.createdAt.takeIf { it > 0 } ?: row.updatedAt, row.updatedAt))
        }
        if (localRemoval != null) tracking.deleteUnlink(row.service, owner.source, owner.url, owner.publicUrl)
        if (remoteIdentityRemoval != null) {
            tracking.deleteUnlink(row.service, remoteOwner.source, remoteOwner.url, remoteOwner.publicUrl)
        }
        val replacedSelectedTarget = wasSelectedHere && pref?.metadataSourceRemoteId != remoteId
        when {
            // Do not overwrite another explicit presentation choice (including source/base).
            row.useMetadata && (item != null || storedItem != null) &&
                (pref?.metadataSourceKind == null || replacedSelectedTarget) ->
                prefs.upsert((pref ?: newDriveTrackingPrefs(localId)).withDriveSelection(row.service, remoteId))
            replacedSelectedTarget && pref != null -> prefs.upsert(pref.withDriveSelection(null, null))
        }
    }
}

/**
 * The ZIP section is self-contained. Its owner must be resolved by source/URL rather than an
 * archive-local numeric ID. This reuses Drive's merge and explicit-unlink rules.
 * Call within the caller's existing backup write transaction. [onWorkCreated] gets the ID of every owner that was
 * missing here; it has no tags yet.
 */
suspend fun MangaDatabase.applyBackupTrackingBindings(
    rows: List<SyncTrackingBinding>,
    onWorkCreated: (Long) -> Unit = {},
) {
    if (rows.isEmpty()) return
    val dao = getMangaDao()
    val store = object : SyncContentStore {
        override suspend fun findByIdentity(content: SyncContent): MangaEntity? {
            for (url in listOf(content.url, content.publicUrl).filter { it.isNotBlank() }.distinct()) {
                dao.findBySourceAndUrl(content.source, url)?.manga?.let { return it }
                dao.findBySourceAndPublicUrl(content.source, url)?.manga?.let { return it }
            }
            return null
        }

        override suspend fun findById(id: Long) = dao.find(id)?.manga
        override suspend fun contains(id: Long) = dao.contains(id)
        override suspend fun findMinId() = dao.findMinId()
        // Only called for new works.
        override suspend fun upsert(entity: MangaEntity) {
            dao.upsert(entity)
            onWorkCreated(entity.id)
        }
    }
    applyDriveTrackingBindings(rows, store)
}

private suspend fun SyncContentStore.findLocalOwner(owner: SyncContent): MangaEntity? =
    findByIdentity(owner) ?: findById(owner.id)?.takeIf {
        ContentIdentityKeys.hasSameIdentity(it.source, it.url, it.publicUrl, owner.source, owner.url, owner.publicUrl)
    }

private fun MangaPrefsEntity.withDriveSelection(service: Int?, remoteId: Long?) = copy(
    metadataSourceKind = if (service != null && remoteId != null) "tracking" else "base",
    metadataSourceService = service, metadataSourceRemoteId = remoteId,
)

private fun newDriveTrackingPrefs(mangaId: Long) = MangaPrefsEntity(
    mangaId = mangaId, mode = -1, cfBrightness = 0f, cfContrast = 0f, cfInvert = false,
    cfGrayscale = false, cfBookEffect = false, titleOverride = null, coverUrlOverride = null,
    contentRatingOverride = null, metadataSourceKind = null, metadataSourceService = null,
    metadataSourceRemoteId = null, readingStatus = null, ignoredTrackingSuggestionService = null,
    ignoredTrackingSuggestionRemoteId = null,
)
