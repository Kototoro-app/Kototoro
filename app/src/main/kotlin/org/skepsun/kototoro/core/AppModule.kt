package org.skepsun.kototoro.core

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.SearchRecentSuggestions
import android.text.Html
import androidx.collection.arraySetOf
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorkerFactory
import androidx.room.InvalidationTracker
import androidx.work.Configuration
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.svg.SvgDecoder
import coil3.util.DebugLogger
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.backups.domain.BackupObserver
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.exceptions.resolve.CaptchaHandler
import org.skepsun.kototoro.core.image.AvifAnimationPool
import org.skepsun.kototoro.core.image.AvifImageDecoder
import org.skepsun.kototoro.core.image.JxlImageDecoder
import org.skepsun.kototoro.core.image.CbzFetcher
import org.skepsun.kototoro.core.image.PdfPageFetcher
import org.skepsun.kototoro.core.image.VideoFrameFetcher
import org.skepsun.kototoro.core.image.ContentSourceHeaderInterceptor
import org.skepsun.kototoro.core.image.TVBoxSearchCoverFetcher
import org.skepsun.kototoro.core.image.ImageFailureSuppressingInterceptor
import org.skepsun.kototoro.core.image.buildImageNetworkClient
import org.skepsun.kototoro.core.image.SuppressingCoilLogger
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.network.imageproxy.ImageProxyInterceptor
import org.skepsun.kototoro.core.os.AppShortcutManager
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.core.parser.ContentLoaderContextImpl
import org.skepsun.kototoro.core.parser.favicon.FaviconFetcher
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.parser.tvbox.TVBoxActivityLifecycleCallbacks
import org.skepsun.kototoro.core.ui.image.CoilImageGetter
import org.skepsun.kototoro.core.ui.util.ActivityRecreationHandle
import org.skepsun.kototoro.core.ui.util.ForegroundActivityHolder
import org.skepsun.kototoro.core.util.AcraScreenLogger
import org.skepsun.kototoro.core.util.FileSize
import org.skepsun.kototoro.core.util.ext.connectivityManager
import org.skepsun.kototoro.core.util.ext.isLowRamDevice
import org.skepsun.kototoro.details.ui.pager.pages.ContentPageFetcher
import org.skepsun.kototoro.details.ui.pager.pages.ContentPageKeyer
import org.skepsun.kototoro.local.data.CacheDir
import org.skepsun.kototoro.local.data.ChapterThumbnailCache
import org.skepsun.kototoro.local.data.FaviconCache
import org.skepsun.kototoro.local.data.LocalStorageCache
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.data.NovelCache
import org.skepsun.kototoro.local.data.PageCache
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.main.domain.CoverRestoreInterceptor
import org.skepsun.kototoro.main.ui.protect.AppProtectHelper
import org.skepsun.kototoro.main.ui.protect.ScreenshotPolicyHelper
import org.skepsun.kototoro.parsers.ContentLoaderContext
import org.skepsun.kototoro.search.ui.ContentSuggestionsProvider
import org.skepsun.kototoro.sync.domain.SyncController
import org.skepsun.kototoro.widget.WidgetUpdater
import org.skepsun.kototoro.core.replace.ReplaceRuleDao
import org.skepsun.kototoro.core.dictionary.DictionaryRuleDao
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryDao
import org.skepsun.kototoro.core.replace.ReplaceRuleSource
import org.skepsun.kototoro.reader.novel.DefaultNovelTextProcessor
import org.skepsun.kototoro.reader.novel.NovelTextProcessor
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface AppModule {

    @Binds
    fun bindContentLoaderContext(mangaLoaderContextImpl: ContentLoaderContextImpl): ContentLoaderContext

    @Binds
    fun bindReplaceRuleSource(repository: org.skepsun.kototoro.core.replace.ReplaceRuleRepository): ReplaceRuleSource

    @Binds
    fun bindNovelTextProcessor(processor: DefaultNovelTextProcessor): NovelTextProcessor

    @Binds
    fun bindImageGetter(coilImageGetter: CoilImageGetter): Html.ImageGetter

    companion object {

        @Provides
        @LocalizedAppContext
        fun provideLocalizedContext(
            @ApplicationContext context: Context,
        ): Context = ContextCompat.getContextForLanguage(context)

        @Provides
        @Singleton
        fun provideNetworkState(
            @ApplicationContext context: Context,
            settings: AppSettings,
        ) = NetworkState(context.connectivityManager, settings)

        @Provides
        @Singleton
        fun provideMangaDatabase(
            @ApplicationContext context: Context,
        ): MangaDatabase = MangaDatabase(context)

        @Provides
        @Singleton
        fun provideJsonSourceDao(database: MangaDatabase): org.skepsun.kototoro.core.db.dao.JsonSourceDao {
            return database.getJsonSourceDao()
        }

        @Provides
        @Singleton
        fun provideReplaceRuleDao(database: MangaDatabase): ReplaceRuleDao {
            return database.getReplaceRuleDao()
        }

        @Provides
        @Singleton
        fun provideDictionaryRuleDao(database: MangaDatabase): DictionaryRuleDao {
            return database.getDictionaryRuleDao()
        }

        @Provides
        @Singleton
        fun provideTranslationDictionaryDao(database: MangaDatabase): TranslationDictionaryDao {
            return database.getTranslationDictionaryDao()
        }

        @Provides
        @Singleton
        fun provideExternalExtensionRepoDao(database: MangaDatabase): org.skepsun.kototoro.core.db.dao.ExternalExtensionRepoDao {
            return database.getExternalExtensionRepoDao()
        }

        @Provides
        @Singleton
        fun provideSourceOriginsDao(database: MangaDatabase): org.skepsun.kototoro.core.db.dao.SourceOriginsDao {
            return database.getSourceOriginsDao()
        }

        @Provides
        @Singleton
        fun provideSourceRefreshStateDao(database: MangaDatabase): org.skepsun.kototoro.core.db.dao.SourceRefreshStateDao {
            return database.getSourceRefreshStateDao()
        }

        @Provides
        @Singleton
        fun provideJson(): kotlinx.serialization.json.Json = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
            prettyPrint = true
            coerceInputValues = true
        }

        @Provides
        @Singleton
        fun provideCoil(
            @LocalizedAppContext context: Context,
            @ContentHttpClient okHttpClientProvider: Provider<OkHttpClient>,
            faviconFetcherFactory: FaviconFetcher.Factory,
            imageProxyInterceptor: ImageProxyInterceptor,
            pageFetcherFactory: ContentPageFetcher.Factory,
            coverFetcherFactory: org.skepsun.kototoro.core.image.ContentCoverFetcher.Factory,
            tvBoxSearchCoverFetcherFactory: TVBoxSearchCoverFetcher.Factory,
            coverRestoreInterceptor: CoverRestoreInterceptor,
            networkStateProvider: Provider<NetworkState>,
            captchaHandler: CaptchaHandler,
            cloudflareHostCooldown: org.skepsun.kototoro.core.network.CloudflareHostCooldown,
            settings: AppSettings,
            @ChapterThumbnailCache videoFrameCache: LocalStorageCache,
        ): ImageLoader {
            val diskCacheFactory = {
                val rootDir = context.externalCacheDir ?: context.cacheDir
                DiskCache.Builder()
                    .directory(rootDir.resolve(CacheDir.THUMBS.dir))
                    .maxSizeBytes(FileSize.MEGABYTES.convert(settings.thumbsCacheSizeMb.toLong(), FileSize.BYTES))
                    .build()
            }
            val okHttpClientLazy = lazy {
                okHttpClientProvider.get().newBuilder().cache(null).build()
            }
            // P2 每场景超时：Coil 图片调用（封面/图标，非 Mihon 路径）整次调用上限 20s
            // （全局客户端 callTimeout 为 300s，弱网/VPN 黑洞时会长时间占住图片并发槽位）。
            val imageNetworkClient = buildImageNetworkClient(okHttpClientLazy.value)
            val avifAnimationPool = AvifAnimationPool(budgetProvider = {
                // Retain one animation at the default budget, leaving room for visible pages and AV1 decoding.
                minOf(settings.avifAnimationPolicy.memoryBudgetBytes, Runtime.getRuntime().maxMemory() / 4)
            }).also {
                context.applicationContext.registerComponentCallbacks(it)
            }
            return ImageLoader.Builder(context)
                // Interceptors, and with them the memory cache lookup, stay on the caller's thread (Coil's
                // default): dispatching them made even a cached cover miss the frame its card appears in.
                // An interceptor that blocks has to leave the main thread itself.
                .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(8))
                .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(3))
                .diskCache(diskCacheFactory)
                .logger(if (BuildConfig.DEBUG) SuppressingCoilLogger() else null)
                .allowRgb565(context.isLowRamDevice())
                .eventListener(captchaHandler)
                .components {
                    add(ImageFailureSuppressingInterceptor(cloudflareHostCooldown))
                    add(tvBoxSearchCoverFetcherFactory)
                    // Register our custom cover fetcher before OkHttpNetworkFetcherFactory so it can intercept string URLs for Mihon sources
                    add(coverFetcherFactory)
                    add(
                        OkHttpNetworkFetcherFactory(
                            callFactory = { imageNetworkClient },
                            connectivityChecker = { networkStateProvider.get() },
                        ),
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        add(AnimatedImageDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                    add(SvgDecoder.Factory())
                    add(VideoFrameFetcher.Factory(videoFrameCache))
                    add(CbzFetcher.Factory())
                    add(PdfPageFetcher.Factory())
                    add(AvifImageDecoder.Factory(avifAnimationPool) { settings.avifAnimationPolicy })
                    add(JxlImageDecoder.Factory())
                    add(faviconFetcherFactory)
                    add(ContentPageKeyer())
                    add(pageFetcherFactory)
                    add(imageProxyInterceptor)
                    add(coverRestoreInterceptor)
                    add(ContentSourceHeaderInterceptor())
                    add(org.skepsun.kototoro.cloudstream.runtime.CloudstreamArtworkHeadersInterceptor())
                }.build()
        }

        @Provides
        fun provideSearchSuggestions(
            @ApplicationContext context: Context,
        ): SearchRecentSuggestions = ContentSuggestionsProvider.createSuggestions(context)

        @Provides
        @ElementsIntoSet
        fun provideDatabaseObservers(
            widgetUpdater: WidgetUpdater,
            appShortcutManager: AppShortcutManager,
            backupObserver: BackupObserver,
            syncController: SyncController,
        ): Set<@JvmSuppressWildcards InvalidationTracker.Observer> = arraySetOf(
            widgetUpdater,
            appShortcutManager,
            backupObserver,
            syncController,
        )

        @Provides
        @ElementsIntoSet
        fun provideActivityLifecycleCallbacks(
            appProtectHelper: AppProtectHelper,
            activityRecreationHandle: ActivityRecreationHandle,
            acraScreenLogger: AcraScreenLogger,
            screenshotPolicyHelper: ScreenshotPolicyHelper,
            foregroundActivityHolder: ForegroundActivityHolder,
            tvBoxActivityLifecycleCallbacks: TVBoxActivityLifecycleCallbacks,
        ): Set<@JvmSuppressWildcards Application.ActivityLifecycleCallbacks> = arraySetOf(
            appProtectHelper,
            activityRecreationHandle,
            acraScreenLogger,
            screenshotPolicyHelper,
            foregroundActivityHolder,
            tvBoxActivityLifecycleCallbacks,
        )

        @Provides
        @Singleton
        @LocalStorageChanges
        fun provideMutableLocalStorageChangesFlow(): MutableSharedFlow<LocalContent?> = MutableSharedFlow()

        @Provides
        @LocalStorageChanges
        fun provideLocalStorageChangesFlow(
            @LocalStorageChanges flow: MutableSharedFlow<LocalContent?>,
        ): SharedFlow<LocalContent?> = flow.asSharedFlow()

        @Provides
        fun provideWorkManager(
            @ApplicationContext context: Context,
            workerFactory: HiltWorkerFactory,
        ): WorkManager {
            return runCatching {
                WorkManager.getInstance(context)
            }.getOrElse {
                WorkManager.initialize(
                    context,
                    Configuration.Builder()
                        .setWorkerFactory(workerFactory)
                        .build(),
                )
                WorkManager.getInstance(context)
            }
        }

        @Provides
        @Singleton
        @PageCache
        fun providePageCache(
            @ApplicationContext context: Context,
            settings: AppSettings,
        ) = LocalStorageCache(
            context = context,
            dir = CacheDir.PAGES,
            defaultSize = FileSize.MEGABYTES.convert(settings.pagesCacheSizeMb.toLong(), FileSize.BYTES),
            minSize = FileSize.MEGABYTES.convert(20, FileSize.BYTES),
        )

        @Provides
        @Singleton
        @ChapterThumbnailCache
        fun provideChapterThumbnailCache(
            @ApplicationContext context: Context,
            settings: AppSettings,
        ) = LocalStorageCache(
            context = context,
            dir = CacheDir.CHAPTER_THUMBS,
            defaultSize = FileSize.MEGABYTES.convert(settings.chapterThumbsCacheSizeMb.toLong(), FileSize.BYTES),
            minSize = FileSize.MEGABYTES.convert(8, FileSize.BYTES),
        )

        @Provides
        @Singleton
        @FaviconCache
        fun provideFaviconCache(
            @ApplicationContext context: Context,
            settings: AppSettings,
        ) = LocalStorageCache(
            context = context,
            dir = CacheDir.FAVICONS,
            defaultSize = FileSize.MEGABYTES.convert(settings.faviconCacheSizeMb.toLong(), FileSize.BYTES),
            minSize = FileSize.MEGABYTES.convert(2, FileSize.BYTES),
        )

        @Provides
        @Singleton
        @NovelCache
        fun provideNovelCache(
            @ApplicationContext context: Context,
            settings: AppSettings,
        ) = LocalStorageCache(
            context = context,
            dir = CacheDir.NOVELS,
            defaultSize = FileSize.MEGABYTES.convert(settings.novelCacheSizeMb.toLong(), FileSize.BYTES),
            minSize = FileSize.MEGABYTES.convert(10, FileSize.BYTES),
        )
    }
}
