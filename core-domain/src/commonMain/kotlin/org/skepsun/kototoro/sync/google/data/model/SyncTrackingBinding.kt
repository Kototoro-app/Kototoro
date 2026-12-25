package org.skepsun.kototoro.sync.google.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.model.ContentIdentityKeys

/** One explicit association (or removal) per source work and public tracking site. */
@Serializable
data class SyncTrackingBinding(
    // Carry the source identity here, not just a numeric id; different devices can reuse an id.
    @SerialName("owner") val owner: SyncContent,
    @SerialName("service") val service: Int,
    @SerialName("remote_id") val remoteId: Long? = null,
    @SerialName("created_at") val createdAt: Long = 0L,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("use_metadata") val useMetadata: Boolean = false,
    @SerialName("item") val item: SyncTrackingCatalogItem? = null,
) {
    val identity: Pair<String, Int> get() =
        ContentIdentityKeys.contentCompactKey(owner.source, owner.id, owner.url, owner.publicUrl) to service
}

/** Copies only the cached public item attached to an explicit binding, not the site cache or accounts. */
@Serializable
data class SyncTrackingCatalogItem(
    @SerialName("title") val title: String,
    @SerialName("alt_titles") val altTitles: String? = null,
    @SerialName("primary_title") val primaryTitle: String? = null,
    @SerialName("secondary_title") val secondaryTitle: String? = null,
    @SerialName("rating") val rating: Float? = null,
    @SerialName("score_max") val scoreMax: Float? = null,
    @SerialName("rank") val rank: Int? = null,
    @SerialName("summary") val summary: String? = null,
    @SerialName("tags") val tags: String? = null,
    @SerialName("year") val year: Int? = null,
    @SerialName("authors") val authors: String? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("total_episodes") val totalEpisodes: Int? = null,
    @SerialName("publish_date") val publishDate: String? = null,
    @SerialName("site_url") val siteUrl: String? = null,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    @SerialName("remote_hid") val remoteHid: String? = null,
) {
    constructor(row: TrackingSiteItemEntity) : this(
        row.title, row.altTitles, row.primaryTitle, row.secondaryTitle, row.rating, row.scoreMax, row.rank,
        row.summary, row.tags, row.year, row.authors, row.coverUrl, row.totalEpisodes, row.publishDate,
        row.siteUrl, row.updatedAt, row.remoteHid,
    )

    fun toEntity(service: Int, remoteId: Long) = TrackingSiteItemEntity(
        service = service, remoteId = remoteId, title = title, altTitles = altTitles, primaryTitle = primaryTitle,
        secondaryTitle = secondaryTitle, rating = rating, scoreMax = scoreMax, rank = rank, summary = summary,
        progressText = null, updatedAtText = null, tags = tags, year = year, authors = authors, coverUrl = coverUrl,
        totalEpisodes = totalEpisodes, publishDate = publishDate, siteUrl = siteUrl, cachedAt = updatedAt,
        updatedAt = updatedAt, remoteHid = remoteHid,
    )
}
