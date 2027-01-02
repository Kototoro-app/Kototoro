package org.skepsun.kototoro.core.ui.adaptive

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.prefs.observeAsFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Platform facts used by the pure presentation-mode decision. */
data class UiDeviceCharacteristics(
    val isTelevision: Boolean = false,
    val hasLeanbackFeature: Boolean = false,
    val uiModeType: Int = Configuration.UI_MODE_TYPE_UNDEFINED,
    val isDualScreenHandheld: Boolean = false,
    val prefersControllerUi: Boolean = false,
) {
    val isTvDevice: Boolean
        get() = isTelevision ||
            hasLeanbackFeature ||
            uiModeType == Configuration.UI_MODE_TYPE_TELEVISION

    companion object {
        fun from(
            context: Context,
            dualScreen: DualScreenSnapshot = DualScreenCoordinator.snapshot(context),
        ): UiDeviceCharacteristics {
            val configuration = context.resources.configuration
            val uiModeType = configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
            return UiDeviceCharacteristics(
                isTelevision = uiModeType == Configuration.UI_MODE_TYPE_TELEVISION,
                hasLeanbackFeature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
                uiModeType = uiModeType,
                isDualScreenHandheld = dualScreen.isDualScreenHandheld &&
                    (dualScreen.currentDisplayId == null || dualScreen.role == DualScreenRole.HANDHELD_SCREEN),
                prefersControllerUi = dualScreen.prefersControllerUi,
            )
        }
    }
}

/** Pure decision table for the AUTO/STANDARD/TV preference. */
object UiPresentationModeResolver {

    fun resolve(
        requestedMode: UiPresentationMode,
        device: UiDeviceCharacteristics,
    ): UiPresentationMode = when (requestedMode) {
        UiPresentationMode.TV -> UiPresentationMode.TV
        UiPresentationMode.STANDARD -> UiPresentationMode.STANDARD
        UiPresentationMode.AUTO -> if (device.isTvDevice || device.isDualScreenHandheld || device.prefersControllerUi) {
            UiPresentationMode.TV
        } else {
            UiPresentationMode.STANDARD
        }
    }

    fun resolveConfig(
        requestedMode: UiPresentationMode,
        device: UiDeviceCharacteristics,
    ): UiPresentationConfig = UiPresentationConfig(
        requestedMode = requestedMode,
        effectiveMode = resolve(requestedMode, device),
    )
}

/** Alias kept short for call sites that need a mode decision without the config object. */
fun resolvePresentationMode(
    requestedMode: UiPresentationMode,
    device: UiDeviceCharacteristics,
): UiPresentationMode = UiPresentationModeResolver.resolve(requestedMode, device)

@Composable
fun rememberUiPresentationConfig(settings: AppSettings): UiPresentationConfig {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val requestedMode by settings.observeAsState(AppSettings.KEY_UI_PRESENTATION_MODE) {
        uiPresentationMode
    }
    val topologyFlow = remember(context, configuration) { DualScreenCoordinator.observe(context) }
    val topology by topologyFlow.collectAsStateWithLifecycle(
        initialValue = remember(context, configuration) { DualScreenCoordinator.snapshot(context) },
    )
    val device = remember(context, configuration.uiMode, topology) {
        UiDeviceCharacteristics.from(context, topology)
    }
    return remember(requestedMode, device) {
        UiPresentationModeResolver.resolveConfig(requestedMode, device)
    }
}

fun resolveUiPresentationConfig(
    context: Context,
    settings: AppSettings,
): UiPresentationConfig = UiPresentationModeResolver.resolveConfig(
    requestedMode = settings.uiPresentationMode,
    device = UiDeviceCharacteristics.from(context),
)

/** Legacy key/gesture hosts can use the same live policy as composed chrome. */
fun observeUiPresentationConfig(context: Context, settings: AppSettings): Flow<UiPresentationConfig> =
    combine(
        DualScreenCoordinator.observe(context),
        settings.observeAsFlow(AppSettings.KEY_UI_PRESENTATION_MODE) { uiPresentationMode },
    ) { displays, requestedMode ->
        UiPresentationModeResolver.resolveConfig(requestedMode, UiDeviceCharacteristics.from(context, displays))
    }.distinctUntilChanged()
