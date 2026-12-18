package eu.kanade.tachiyomi.animesource.model

// Extension ABI types from Aniyomi's Apache-2.0 source API (extensions-lib v17).
class AnimeRelation(val name: String, val animes: List<SAnime>)
class SAnimeEpisodeUpdate(val anime: SAnime, val episodes: List<SEpisode>)
class SAnimeSeasonUpdate(val anime: SAnime, val seasons: List<SAnime>)
open class ThumbnailInfo(val tileInfo: List<TileInfo>, val imageTileUrls: List<String>)
data class TileInfo(val imageIndex: Int, val timeMs: Long, val x: Int, val y: Int, val width: Int, val height: Int)
