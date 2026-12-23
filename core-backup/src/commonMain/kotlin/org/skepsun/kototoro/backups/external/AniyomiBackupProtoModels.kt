package org.skepsun.kototoro.backups.external

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class AniyomiBackup(
    @ProtoNumber(1) val backupManga: List<AniyomiBackupManga> = emptyList(),
    @ProtoNumber(2) val backupCategories: List<MihonBackupCategory> = emptyList(),
    @ProtoNumber(501) val backupAnime: List<AniyomiBackupAnime> = emptyList(),
    // Anime categories are numbered independently of the manga categories at 2.
    @ProtoNumber(502) val backupAnimeCategories: List<MihonBackupCategory> = emptyList(),
    // Aniyomi Backup.kt: manga sources at 101, anime sources at 103.
    @ProtoNumber(101) val backupSources: List<MihonBackupSource> = emptyList(),
    @ProtoNumber(103) val backupAnimeSources: List<MihonBackupSource> = emptyList(),
)

@Serializable
data class AniyomiBackupManga(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: List<String> = emptyList(),
    @ProtoNumber(8) val status: Int = 0,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(13) val dateAdded: Long = 0,
    @ProtoNumber(100) val favorite: Boolean = true,
    @ProtoNumber(16) val chapters: List<MihonBackupChapter> = emptyList(),
    @ProtoNumber(17) val categories: List<Long> = emptyList(),
    @ProtoNumber(104) val history: List<MihonBackupHistory> = emptyList(),
    @ProtoNumber(106) val lastModifiedAt: Long = 0,
    @ProtoNumber(107) val favoriteModifiedAt: Long? = null,
)

@Serializable
data class AniyomiBackupAnime(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: List<String> = emptyList(),
    @ProtoNumber(8) val status: Int = 0,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(13) val dateAdded: Long = 0,
    @ProtoNumber(100) val favorite: Boolean = true,
    @ProtoNumber(16) val episodes: List<AniyomiBackupEpisode> = emptyList(),
    @ProtoNumber(17) val categories: List<Long> = emptyList(),
    @ProtoNumber(104) val history: List<AniyomiBackupHistory> = emptyList(),
    @ProtoNumber(106) val lastModifiedAt: Long = 0,
    @ProtoNumber(107) val favoriteModifiedAt: Long? = null,
)

@Serializable
data class AniyomiBackupEpisode(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val name: String = "",
    @ProtoNumber(4) val seen: Boolean = false,
)

@Serializable
data class AniyomiBackupHistory(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val lastRead: Long,
)
