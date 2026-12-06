package org.skepsun.kototoro.core

import android.app.Application.ActivityLifecycleCallbacks
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.WorkerThread
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.InvalidationTracker
import androidx.work.Configuration
import dagger.hilt.EntryPoint
import coil3.ImageLoader
import coil3.SingletonImageLoader
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import com.kyant.backdrop.BackdropQuality
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttp
import org.acra.ACRA
import org.acra.ReportField
import org.acra.config.dialog
import org.acra.data.StringFormat
import kotlinx.coroutines.withContext
import org.acra.ktx.initAcra
import org.conscrypt.Conscrypt
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamPluginGuard
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import com.github.tvbox.osc.base.App
import org.skepsun.kototoro.aniyomi.AniyomiExtensionManager
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.installTraditionalLabels
import org.skepsun.kototoro.core.os.AppValidator
import org.skepsun.kototoro.core.os.RomCompat
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.dialog.CrashReportCopyDialog
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.data.LocalStorageManager
import org.skepsun.kototoro.local.data.index.LocalContentIndex
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.mihon.MihonExtensionManager
import org.skepsun.kototoro.ireader.IReaderExtensionManager
import org.skepsun.kototoro.parsers.util.suspendlazy.getOrNull
import org.skepsun.kototoro.settings.work.WorkScheduleManager
import java.security.Security
import javax.inject.Provider

open class BaseApp : App(), Configuration.Provider, SingletonImageLoader.Factory {

    private val entryPoint: BaseAppEntryPoint by lazy(LazyThreadSafetyMode.NONE) {
        EntryPointAccessors.fromApplication(this, BaseAppEntryPoint::class.java)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(entryPoint.workerFactory())
            .build()

    override fun newImageLoader(context: Context): ImageLoader {
        return entryPoint.imageLoader()
    }

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate() {
        super.onCreate()
        try {
            OkHttp.initialize(this)
        } catch (e: Throwable) {
            // Ignore initialization errors
        }
        if (ACRA.isACRASenderServiceProcess()) {
            return
        }
        // Compose 1.13.0-rc01 moves lazy grids onto the default cache window, which read LazyGridSpanLayoutProvider out of
        // range while dragging the suggestions page (release crash: IndexOutOfBounds in getLineConfiguration). Keep grids on
        // the 1.12 nested prefetch until a release fixes it; recheck on 1.14 stable (cf. b/398125797) and drop this line.
        ComposeFoundationFlags.isPreferDefaultCacheWindowOverPrefetchStrategyLazyGrid = false
        // The shared tag rules can match titles before any settings screen is opened; install Android's Hant labels now.
        installTraditionalLabels()
        // Install settings edit listeners before activities can change preferences, including offline.
        entryPoint.settingsSyncStore()
        entryPoint.settings().reconcileAfterAppUpgrade(BuildConfig.VERSION_CODE)
        AppCompatDelegate.setDefaultNightMode(entryPoint.settings().theme)
        bindBackdropQuality(entryPoint.settings())
        // TLS 1.3 support for Android < 10
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            try {
                Security.insertProviderAt(Conscrypt.newProvider(), 1)
            } catch (e: Throwable) {
                // Ignore
            }
        }
        setupActivityLifecycleCallbacks()
        processLifecycleScope.launch {
            runCatching {
                ACRA.errorReporter.putCustomData("isOriginalApp", entryPoint.appValidator().isOriginalApp.getOrNull().toString())
                ACRA.errorReporter.putCustomData("isMiui", RomCompat.isMiui.getOrNull().toString())
            }
        }
        processLifecycleScope.launch(Dispatchers.Default) {
            runCatching {
                setupDatabaseObservers()
                entryPoint.localStorageChanges().collect(entryPoint.localContentIndexProvider().get())
            }
        }
        processLifecycleScope.launch(Dispatchers.IO) {
            try {
                // Copies left behind by an interrupted scan or an EPUB reader survive process death;
                // nothing owns them at startup, so reclaim them before the cache grows with the library.
                entryPoint.localStorageManager().clearUnusedLocalArchiveCache()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
        }
        // Building this part of the Dagger graph (schedulers, scrobbler storages, extension managers)
        // on the main thread slowed down startup and the UI, so it is all initialized in the background.
        // The extension scan also competed with the first frame (measured on an SM-A356E cold start), so
        // both background blocks wait for the process's first ON_RESUME before doing any work.
        processLifecycleScope.launch(Dispatchers.Default) {
            suspendCancellableCoroutine<Unit> { cont ->
                val observer = object : DefaultLifecycleObserver {
                    override fun onResume(owner: LifecycleOwner) {
                        owner.lifecycle.removeObserver(this)
                        if (cont.isActive) {
                            cont.resume(Unit)
                        }
                    }
                }
                ProcessLifecycleOwner.get().lifecycle.addObserver(observer)
                cont.invokeOnCancellation { ProcessLifecycleOwner.get().lifecycle.removeObserver(observer) }
            }
            try {
                entryPoint.workScheduleManager().init()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
            try {
                entryPoint.mihonExtensionManager().initialize()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
            try {
                entryPoint.aniyomiExtensionManager().initialize()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
            try {
                entryPoint.ireaderExtensionManager().initialize()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
            try {
                entryPoint.tsundokuExtensionManager().initialize()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
        }
        processLifecycleScope.launch(Dispatchers.IO) {
            suspendCancellableCoroutine<Unit> { cont ->
                val observer = object : DefaultLifecycleObserver {
                    override fun onResume(owner: LifecycleOwner) {
                        owner.lifecycle.removeObserver(this)
                        if (cont.isActive) {
                            cont.resume(Unit)
                        }
                    }
                }
                ProcessLifecycleOwner.get().lifecycle.addObserver(observer)
                cont.invokeOnCancellation { ProcessLifecycleOwner.get().lifecycle.removeObserver(observer) }
            }
            try {
                BaseAppHolder.setCloudstreamRuntimeManager(entryPoint.cloudstreamRuntimeManager())
                entryPoint.cloudstreamRuntimeManager().initialize()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
            try {
                org.skepsun.kototoro.core.extensions.GlobalExtensionManager.initialize(this@BaseApp)
            } catch (e: Throwable) {
                e.printStackTrace()
            }
        }
    }

    // Cloudstream plugins restart the app through `applicationContext.startActivity`; see CloudstreamPluginGuard.
    override fun startActivity(intent: Intent?) {
        CloudstreamPluginGuard.checkRestart(this, intent)
        super.startActivity(intent)
    }

    override fun startActivity(intent: Intent?, options: Bundle?) {
        CloudstreamPluginGuard.checkRestart(this, intent)
        super.startActivity(intent, options)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (ACRA.isACRASenderServiceProcess()) {
            return
        }
        initAcra {
            buildConfigClass = BuildConfig::class.java
            reportFormat = StringFormat.JSON
            reportContent = listOf(
                ReportField.PACKAGE_NAME,
                ReportField.INSTALLATION_ID,
                ReportField.APP_VERSION_CODE,
                ReportField.APP_VERSION_NAME,
                ReportField.ANDROID_VERSION,
                ReportField.PHONE_MODEL,
                ReportField.STACK_TRACE,
                ReportField.CRASH_CONFIGURATION,
                ReportField.CUSTOM_DATA,
            )

            dialog {
                text = getString(R.string.crash_copy_text)
                title = getString(R.string.error_occurred)
                positiveButtonText = getString(R.string.copy)
                reportDialogClass = CrashReportCopyDialog::class.java
                resIcon = R.drawable.ic_alert_outline
                resTheme = android.R.style.Theme_Material_Light_Dialog_Alert
            }
        }
        org.skepsun.kototoro.core.logs.CrashLogWriter.install(this)
    }

    @WorkerThread
    private fun setupDatabaseObservers() {
        val tracker = entryPoint.database().get().invalidationTracker
        entryPoint.databaseObserversProvider().get().forEach {
            tracker.addObserver(it)
        }
    }

    /** Every Backdrop surface reads [BackdropQuality]; keep it on the user's glass blur quality. */
    private fun bindBackdropQuality(settings: AppSettings) {
        BackdropQuality.inputScale = settings.glassBlurQuality.inputScale
        processLifecycleScope.launch(Dispatchers.Main) {
            settings.observe(AppSettings.KEY_GLASS_BLUR_QUALITY).collect {
                BackdropQuality.inputScale = settings.glassBlurQuality.inputScale
            }
        }
    }

    private fun setupActivityLifecycleCallbacks() {
        entryPoint.activityLifecycleCallbacks().forEach {
            registerActivityLifecycleCallbacks(it)
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BaseAppEntryPoint {
        fun databaseObserversProvider(): Provider<Set<@JvmSuppressWildcards InvalidationTracker.Observer>>
        fun activityLifecycleCallbacks(): Set<@JvmSuppressWildcards ActivityLifecycleCallbacks>
        fun database(): Provider<MangaDatabase>
        fun settings(): AppSettings

        fun settingsSyncStore(): org.skepsun.kototoro.sync.google.domain.SettingsSyncStore

        fun sourceStateModifiedStore(): org.skepsun.kototoro.sync.google.domain.SourceStateModifiedStore
        fun workerFactory(): HiltWorkerFactory
        fun appValidator(): AppValidator
        fun workScheduleManager(): WorkScheduleManager
        fun localContentIndexProvider(): Provider<LocalContentIndex>
        fun localStorageManager(): LocalStorageManager
        @LocalStorageChanges
        fun localStorageChanges(): MutableSharedFlow<LocalContent?>
        fun mihonExtensionManager(): MihonExtensionManager
        fun aniyomiExtensionManager(): AniyomiExtensionManager
        fun ireaderExtensionManager(): IReaderExtensionManager
        fun tsundokuExtensionManager(): org.skepsun.kototoro.tsundoku.TsundokuExtensionManager
        fun captchaAutoResolveCoordinator(): org.skepsun.kototoro.core.exceptions.resolve.CaptchaAutoResolveCoordinator
        fun cloudflareSolveCoordinator(): org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator
        fun webViewClearanceSolver(): org.skepsun.kototoro.core.network.webview.WebViewClearanceSolver
        fun cloudstreamRuntimeManager(): org.skepsun.kototoro.cloudstream.runtime.CloudstreamRuntimeManager
        fun jsonSourceManager(): org.skepsun.kototoro.core.jsonsource.JsonSourceManager
        fun externalExtensionRepoRepository(): org.skepsun.kototoro.extensions.repo.ExternalExtensionRepoRepository
        fun extensionInstallService(): org.skepsun.kototoro.extensions.install.ExtensionInstallService
        fun contentSourcesRepository(): org.skepsun.kototoro.explore.data.ContentSourcesRepository
        fun favouritesRepository(): org.skepsun.kototoro.favourites.domain.FavouritesRepository
        fun historyRepository(): org.skepsun.kototoro.history.data.HistoryRepository
        fun imageLoader(): ImageLoader
    }
}
