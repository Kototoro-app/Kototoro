package eu.kanade.tachiyomi.animesource.model

class AnimeRelation(val name: String, val animes: List<SAnime>)

class SAnimeEpisodeUpdate(val anime: SAnime, val episodes: List<SEpisode>)

class SAnimeSeasonUpdate(val anime: SAnime, val seasons: List<SAnime>)
