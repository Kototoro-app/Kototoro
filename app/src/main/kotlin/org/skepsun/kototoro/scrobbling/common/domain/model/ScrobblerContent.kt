package org.skepsun.kototoro.scrobbling.common.domain.model

import org.skepsun.kototoro.list.ui.model.ListModel

data class ScrobblerContent(
    val id: Long,
    val name: String,
    val altName: String?,
    val cover: String?,
    val url: String,
    val mediaType: String? = null,
    val status: String? = null,
    val startYear: Int? = null,
    val primaryTitle: String? = null,
    val secondaryTitle: String? = null,
    val subtitle: String? = null,
    val progressText: String? = null,
    val updatedAtText: String? = null,
    val score: Float? = null,
    val scoreMax: Float? = null,
    val totalEpisodes: Int? = null,
    val isBestMatch: Boolean = false,
    val titleVariants: Map<String, String> = emptyMap(),
) : ListModel {

    override fun areItemsTheSame(other: ListModel): Boolean {
        return other is ScrobblerContent && other.id == id
    }

    override fun toString(): String {
        return "ScrobblerContent #$id \"$name\" $url"
    }
}
