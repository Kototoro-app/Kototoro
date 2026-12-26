package org.skepsun.kototoro.core.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.MaterialTheme
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.LocalComposeModalBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.lagradost.cloudstream3.MainActivity as CloudstreamHostActivity
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamPluginGuard
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.adaptive.PresentationModeExitButton
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.rememberUiPresentationConfig
import org.skepsun.kototoro.core.ui.compose.KototoroSnackbarHost
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.rememberGlassTuning
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.main.ui.protect.ScreenshotPolicyHelper

abstract class BaseComposeActivity :
    // Cloudstream plugins cast the context they load with to its activity.
    CloudstreamHostActivity(),
    ScreenshotPolicyHelper.ContentContainer {

    // Cloudstream plugins restart the app through the activity they loaded with; see CloudstreamPluginGuard.
    // `startActivity(Intent)` lands here too.
    override fun startActivity(intent: Intent?, options: Bundle?) {
        CloudstreamPluginGuard.checkRestart(this, intent)
        super.startActivity(intent, options)
    }

    data class ComposeModal(
        val key: String,
        val content: @Composable () -> Unit,
    )

    private var isAmoledTheme = false
    private lateinit var entryPoint: BaseActivityEntryPoint

    lateinit var exceptionResolver: ExceptionResolver
        private set

    private val modalStack = emptyList<ComposeModal>().toMutableStateList()
    private var nextModalId = 0

    val snackbarHostState = SnackbarHostState()

    val kototoroAppSettings: AppSettings
        get() = entryPoint.settings

    override fun attachBaseContext(newBase: Context) {
        entryPoint = EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(newBase.applicationContext)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            AppCompatDelegate.setApplicationLocales(entryPoint.settings.appLocales)
        }
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val settings = entryPoint.settings
        isAmoledTheme = settings.isAmoledTheme
        applyConfiguredTheme(settings)
        putDataToExtras(intent)
        exceptionResolver = entryPoint.exceptionResolverFactory.create(this)
        super.onCreate(savedInstanceState)
        configureKototoroEdgeToEdge()

        observeBrowserInteractiveChallenges(entryPoint.webViewExecutor)
    }

    override fun onNewIntent(intent: Intent) {
        putDataToExtras(intent)
        super.onNewIntent(intent)
    }

    protected fun setComposeContent(content: @Composable () -> Unit) {
        setContent {
            val cornerRadius by kototoroAppSettings.observeAsState(AppSettings.KEY_POPUP_RADIUS) {
                cornerRadius
            }
            val presentationConfig = rememberUiPresentationConfig(kototoroAppSettings)
            // Glass Finish Tuner (ADR 0001): expose the live tuning state to the
            // whole activity so every GlassSurface / bottom-nav pill reads the
            // resolved per-scope parameters instead of hardcoded values. When
            // nothing has been tuned the state resolves to exact legacy values.
            val glassTuning = rememberGlassTuning(kototoroAppSettings)
            KototoroTheme(cornerRadius = cornerRadius) {
                val disableBackdrop = EditionProfile.uiPolicy.disableLiquidGlassBackdrop
                val modalBackdropBackground = MaterialTheme.colorScheme.background
                val inheritedLiquidGlassBackdrop = if (disableBackdrop) null else LocalLiquidGlassBackdrop.current
                CompositionLocalProvider(
                    LocalGlassTuning provides glassTuning,
                    LocalUiPresentationConfig provides presentationConfig,
                    LocalLiquidGlassBackdrop provides inheritedLiquidGlassBackdrop,
                ) {
                    // The compose modal layer is drawn over this window, so a modal can sample what is behind it
                    // (see LocalComposeModalBackdrop). Capturing costs a layer, so it only runs while a modal is up,
                    // and only for the iOS style, the one style that draws glass.
                    val modalBackdrop = if (disableBackdrop) {
                        null
                    } else {
                        rememberLayerBackdrop {
                            drawRect(modalBackdropBackground)
                            drawContent()
                        }
                    }
                    val captureForModals = modalBackdrop != null &&
                        modalStack.isNotEmpty() &&
                        LocalInterfaceStyle.current == InterfaceStyle.IOS
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (captureForModals && modalBackdrop != null) {
                                        Modifier.layerBackdrop(modalBackdrop)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            content()
                        }
                        PresentationModeExitButton(
                            settings = kototoroAppSettings,
                            modifier = Modifier.align(Alignment.TopEnd),
                        )
                        KototoroSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding(),
                        )
                        modalStack.forEach { modal ->
                            key(modal.key) {
                                CompositionLocalProvider(
                                    LocalComposeModalBackdrop provides modalBackdrop?.takeIf { captureForModals },
                                ) {
                                    modal.content()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun showComposeModal(key: String = "compose-modal-${nextModalId++}", content: @Composable () -> Unit) {
        modalStack.add(ComposeModal(key, content))
    }

    fun dismissComposeModal() {
        if (modalStack.isNotEmpty()) {
            modalStack.removeAt(modalStack.lastIndex)
        }
    }

    fun dismissComposeModal(key: String) {
        val index = modalStack.indexOfLast { it.key == key }
        if (index >= 0) {
            modalStack.removeAt(index)
        }
    }

    fun dismissAllComposeModals() {
        modalStack.clear()
    }

    override fun isNsfwContent(): Flow<Boolean> = flowOf(false)

    protected fun isDarkAmoledTheme(): Boolean {
        val uiMode = resources.configuration.uiMode
        val isNight = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return isNight && isAmoledTheme
    }

    private fun applyConfiguredTheme(settings: AppSettings) {
        applyKototoroActivityTheme(settings)
    }

    private fun putDataToExtras(intent: Intent?) {
        intent?.putExtra(org.skepsun.kototoro.core.nav.AppRouter.KEY_DATA, intent.data)
    }
}
