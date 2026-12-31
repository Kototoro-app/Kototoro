package org.skepsun.kototoro.sourcescore

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreStateStore
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder as ProbeRecorder
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreSwitches
import org.skepsun.kototoro.core.model.SourceNsfwOverrides
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.CloudFlareInterceptor
import org.skepsun.kototoro.core.network.CurlLoggingInterceptor
import org.skepsun.kototoro.core.network.GZipInterceptor
import org.skepsun.kototoro.core.network.RateLimitInterceptor
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import org.skepsun.kototoro.core.prefs.AppSettings

/** Process-wide handle so non-DI cleanup paths (history clear) can also forget pending probes. */
object SourceProbeRuntime {
    @Volatile
    var recorder: ProbeRecorder? = null

    @Volatile
    private var uploadInvalidator: (() -> Unit)? = null

    fun registerUploadInvalidator(invalidator: () -> Unit) {
        uploadInvalidator = invalidator
    }

    /** Unified invalidation entry for history/statistics clears: new authorization generation and no cached batch. */
    fun invalidateUploadAuthorization() {
        uploadInvalidator?.invoke()
    }
}

@Module
@InstallIn(SingletonComponent::class)
object SourceScoreModule {

    internal const val DEFAULT_BASE_URL = org.skepsun.kototoro.sourcescore.SOURCE_SCORE_BASE_URL

    @Provides
    @Singleton
    fun provideSourceProbeRecorder(
        db: MangaDatabase,
        settings: AppSettings,
    ): ProbeRecorder {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Settings sync and backups write the preferences directly; the requests only ever see the finished snapshot.
        scope.launch {
            settings.observe(AppSettings.KEY_SOURCE_NSFW_OVERRIDES, AppSettings.KEY_SOURCE_SFW_OVERRIDES).collect {
                SourceNsfwOverrides.update(settings.sourceNsfwOverrides, settings.sourceSfwOverrides)
            }
        }
        return ProbeRecorder(
            dao = db.getSourceProbeDao(),
            scope = scope,
            nsfwOverrides = { SourceNsfwOverrides.current },
        ).also { SourceProbeRuntime.recorder = it }
    }

    @Provides
    @Singleton
    fun provideSourceScoreStateStore(settings: AppSettings): SourceScoreStateStore = object : SourceScoreStateStore {
        override fun read(): String? = settings.sourceScoreSyncState
        override fun write(value: String?): Boolean = settings.updateSourceScoreSyncState(value)
    }

    @Provides
    @Singleton
    fun provideSourceScoreApi(
        @ApplicationContext context: Context,
        @BaseHttpClient baseClient: OkHttpClient,
    ): SourceScoreApi {
        // Debug builds only: a file replaces the published service so the client can be checked against a local server.
        val override = if (BuildConfig.DEBUG) {
            File(context.filesDir, "sourcescore/debug-base-url").takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }
        } else {
            null
        }
        return SourceScoreApi(
            createKtorOkHttpClient(createSourceScoreOkHttpClient(baseClient)),
            override ?: DEFAULT_BASE_URL,
        )
    }

    /** The score client: no cookie store, no shared HTTP cache, and no debug body/curl logging. */
    internal fun createSourceScoreOkHttpClient(baseClient: OkHttpClient): OkHttpClient {
        val builder = baseClient.newBuilder()
            .cache(null)
            .cookieJar(CookieJar.NO_COOKIES)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
        val shouldRemove = { interceptor: okhttp3.Interceptor ->
            interceptor is CloudFlareInterceptor ||
                interceptor is GZipInterceptor ||
                interceptor is RateLimitInterceptor ||
                interceptor is CurlLoggingInterceptor
        }
        builder.interceptors().removeAll(shouldRemove)
        builder.networkInterceptors().removeAll(shouldRemove)
        return builder.build()
    }

    @Provides
    @Singleton
    fun provideSourceProbeRequestGate(gate: SettingsSourceProbeGate): SourceProbeRequestGate = gate

    @Provides
    @Singleton
    fun provideSourceHealthCommunity(
        impl: org.skepsun.kototoro.migration.domain.SourceScoreHealthCommunity,
    ): org.skepsun.kototoro.migration.domain.SourceHealthCommunity = impl

    @Provides
    @Singleton
    fun provideSourceScoreService(
        db: MangaDatabase,
        api: SourceScoreApi,
        stateStore: SourceScoreStateStore,
        settings: AppSettings,
        keyStore: SourceScoreKeyStore,
        recorder: ProbeRecorder,
    ): SourceScoreService {
        val service = SourceScoreService(
            probes = db.getSourceProbeDao(),
            scores = db.getSourceScoreDao(),
            api = api,
            stateStore = stateStore,
            switches = {
                SourceScoreSwitches(
                    download = settings.isSourceScoreDownloadEnabled,
                    adult = settings.isSourceScoreAdultEnabled,
                    region = settings.sourceScoreRegion,
                    upload = settings.isSourceScoreUploadEnabled,
                )
            },
            uploadStateStore = object : SourceScoreStateStore {
                override fun read(): String? = settings.sourceScoreUploadState
                override fun write(value: String?): Boolean = settings.updateSourceScoreUploadState(value)
                override fun writeUpload(enabled: Boolean, since: Long, state: String?): Boolean =
                    settings.updateSourceScoreUpload(enabled, since, state)
            },
            uploadSinceDay = { settings.sourceScoreUploadSince },
            uploadKeyStore = keyStore,
            currentAdultSource = { source -> source in SourceNsfwOverrides.current.nsfw },
            probeRecorder = recorder,
        )
        SourceProbeRuntime.registerUploadInvalidator(service::invalidateUploadAuthorization)
        // NSFW override changes alter effective adult flags in batches: refresh the snapshot, then invalidate the
        // cached batch and any prepared authorization before the next upload step.
        val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        observerScope.launch {
            settings.observe(AppSettings.KEY_SOURCE_NSFW_OVERRIDES, AppSettings.KEY_SOURCE_SFW_OVERRIDES).collect {
                SourceNsfwOverrides.update(settings.sourceNsfwOverrides, settings.sourceSfwOverrides)
                service.invalidateUploadAuthorization()
            }
        }
        return service
    }
}
