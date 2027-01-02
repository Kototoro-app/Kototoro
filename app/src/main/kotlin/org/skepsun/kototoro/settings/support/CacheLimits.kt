package org.skepsun.kototoro.settings.support

import androidx.annotation.StringRes
import androidx.core.content.edit
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings

/** The size in MB that each cache may reach. */
data class CacheLimits(
    val thumbnails: Int,
    val chapterThumbnails: Int,
    val favicons: Int,
    val pages: Int,
    val novels: Int,
    val speech: Int,
    /** Zero or less is no limit. */
    val upscaledPages: Int,
    val video: Int,
    val videoProxy: Int,
    val torrent: Int,
    val danmaku: Int,
    val network: Int,
) {

    val isUnlimited: Boolean
        get() = upscaledPages <= 0

    /** What the caches may take together, without one that has no limit. */
    val total: Int
        get() = thumbnails + chapterThumbnails + favicons + pages + novels + speech + upscaledPages.coerceAtLeast(0) +
            video + videoProxy + torrent + danmaku + network

    fun saveTo(settings: AppSettings) {
        settings.thumbsCacheSizeMb = thumbnails
        settings.chapterThumbsCacheSizeMb = chapterThumbnails
        settings.faviconCacheSizeMb = favicons
        settings.pagesCacheSizeMb = pages
        settings.novelCacheSizeMb = novels
        settings.ttsCacheSizeMb = speech
        settings.prefs.edit {
            putString(AppSettings.KEY_READER_SUPER_RESOLUTION_CACHE_LIMIT, upscaledPages.toString())
        }
        settings.videoCacheSizeMb = video
        settings.videoProxyCacheSizeMb = videoProxy
        settings.torrentCacheSizeMb = torrent
        settings.videoDanmakuCacheSizeMb = danmaku
        settings.httpCacheSizeMb = network
    }
}

/** One answer for all limits. A limit that was set on its own fits none of them and shows up as [CUSTOM]. */
enum class CacheLimitsTier(@StringRes val titleRes: Int, val limits: CacheLimits?) {
    COMPACT(
        R.string.cache_preset_compact,
        CacheLimits(
            thumbnails = 128,
            chapterThumbnails = 32,
            favicons = 4,
            pages = 128,
            novels = 64,
            speech = 64,
            upscaledPages = 256,
            video = 512,
            videoProxy = 512,
            torrent = 1024,
            danmaku = 32,
            network = 128,
        ),
    ),

    /** The defaults of `AppSettings`. */
    BALANCED(
        R.string.cache_preset_balanced,
        CacheLimits(
            thumbnails = 256,
            chapterThumbnails = 64,
            favicons = 8,
            pages = 200,
            novels = 100,
            speech = 100,
            upscaledPages = 512,
            video = 1024,
            videoProxy = 1024,
            torrent = 4096,
            danmaku = 64,
            network = 250,
        ),
    ),
    PERFORMANCE(
        R.string.cache_preset_performance,
        CacheLimits(
            thumbnails = 512,
            chapterThumbnails = 256,
            favicons = 16,
            pages = 1024,
            novels = 256,
            speech = 256,
            upscaledPages = 1024,
            video = 2048,
            videoProxy = 2048,
            torrent = 8192,
            danmaku = 128,
            network = 512,
        ),
    ),
    CUSTOM(R.string.custom, null),
    ;

    companion object {

        fun of(limits: CacheLimits): CacheLimitsTier = entries.firstOrNull { it.limits == limits } ?: CUSTOM
    }
}
