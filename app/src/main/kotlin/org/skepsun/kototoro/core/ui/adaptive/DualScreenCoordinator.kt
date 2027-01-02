package org.skepsun.kototoro.core.ui.adaptive

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DeviceProductInfo
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputDevice
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** These are evidence, not an inference from the logical display ID or presentation flag. */
enum class DisplayOrigin { BUILT_IN, EXTERNAL, UNKNOWN }

data class DualScreenDisplay(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val origin: DisplayOrigin,
    val isActive: Boolean,
    val isPrivate: Boolean,
    val isSecure: Boolean,
    val densityDpi: Int = 0,
    val refreshRates: Set<Int> = emptySet(),
    val isDefaultDisplay: Boolean = false,
) {
    internal fun matchesPanel(shortSide: Int, longSide: Int): Boolean =
        minOf(width, height) == shortSide && maxOf(width, height) == longSide
}

enum class DualScreenRole { NEITHER, HANDHELD_SCREEN }

data class DualScreenSnapshot(
    val currentDisplayId: Int?,
    val displays: List<DualScreenDisplay>,
    val trustedDisplayIds: Set<Int>,
    val hasGamepad: Boolean,
    val hasBuiltInGamepad: Boolean,
    val isKnownHandheld: Boolean = false,
) {
    val isDualScreenHandheld: Boolean
        get() = trustedDisplayIds.size == 2

    val role: DualScreenRole
        get() = if (currentDisplayId in trustedDisplayIds) DualScreenRole.HANDHELD_SCREEN else DualScreenRole.NEITHER

    /**
     * Controller presentation is a device/UI policy, not destination availability.
     * Verified stock handhelds still need the controller UI when the secondary panel
     * is hidden or sleeping (some integrated gamepads report themselves as virtual).
     * An unrelated current external/private screen never supplies this evidence.
     */
    val prefersControllerUi: Boolean
        get() {
            if (currentDisplayId == null) return isDualScreenHandheld || isKnownHandheld
            val current = displays.firstOrNull { it.id == currentDisplayId } ?: return false
            if (current.isPrivate || current.origin == DisplayOrigin.EXTERNAL) return false
            return role == DualScreenRole.HANDHELD_SCREEN ||
                (isKnownHandheld && (current.origin == DisplayOrigin.BUILT_IN || current.isDefaultDisplay))
        }

    /** The other panel relative to the activity, never an assumed display 0/1/2. */
    val secondaryDisplayId: Int?
        get() = if (role == DualScreenRole.HANDHELD_SCREEN) {
            trustedDisplayIds.singleOrNull { id ->
                id != currentDisplayId && displays.any { it.id == id && it.isActive && !it.isPrivate }
            }
        } else {
            null
        }
}

/** Pure selection, kept isolated from Android services for deterministic topology tests. */
internal object DualScreenTopology {
    fun resolve(
        currentDisplayId: Int?,
        displays: List<DualScreenDisplay>,
        hasGamepad: Boolean,
        hasBuiltInGamepad: Boolean,
        manufacturer: String,
        model: String,
        platformCanIdentifyBuiltIn: Boolean,
        product: String = "",
    ): DualScreenSnapshot {
        // The device remains a handheld when one panel is sleeping; only launching is gated by ON.
        val publicPanels = displays.filter { !it.isPrivate }.distinctBy { it.id }
        // A generic external controller must not turn a phone, tablet, or foldable into a TV.
        val builtIn = publicPanels.filter { it.origin == DisplayOrigin.BUILT_IN }
        val isThor = manufacturer.equals("AYN", ignoreCase = true) &&
            model.equals("AYN Thor", ignoreCase = true)
        val isRetroid = manufacturer.equals("Moorechip", ignoreCase = true) &&
            listOf("Retroid Pocket Duo", "Retroid Pocket Duo Lite", "Retroid Pocket Duo Lite Plus")
                .any { model.equals(it, ignoreCase = true) }
        val isPocketDs = product.equals("AYANEO_PocketDS", ignoreCase = true) &&
            model.equals("Pocket DS", ignoreCase = true)
        val knownHandheld = isThor || isRetroid || isPocketDs

        // Before 36.1 there is no public Display.isInternal(). The fallback requires
        // corroborated model identity AND observed panel signatures, not simply two displays.
        // Real firmware may change these values; a failed match leaves explicit TV mode available.
        // Thor: PPSSPP-Duo/docs/ppsspp-duo.md (named native second screen);
        // Retroid: stormpanda/better-dual-screen-assistant/docs/devices/RETROID_POCKET_DUO.md
        // and zjz1012/rp-duo-dev-notes/docs/00-device-profile.md (panel modes/density, model).
        // Pocket DS: armada-os/armada#173 (stock Android product/model), ayaneo.com/article/892
        // (native sizes and 165 Hz upper panel). Never interpret ambiguous third displays as a panel.
        val legacyPanels = if (knownHandheld && !platformCanIdentifyBuiltIn) {
            // Explicitly external sinks are excluded, including on known models. An OEM
            // presentation flag alone is not proof of external origin.
            fun panel(matches: (DualScreenDisplay) -> Boolean): DualScreenDisplay? =
                publicPanels.singleOrNull { it.isSecure && matches(it) }
            val main = panel {
                it.origin != DisplayOrigin.EXTERNAL && it.matchesPanel(1080, 1920) &&
                    when {
                        isRetroid -> it.densityDpi == 369 && 120 in it.refreshRates && 60 in it.refreshRates
                        isPocketDs -> 165 in it.refreshRates && 60 in it.refreshRates
                        else -> true
                    }
            }
            val secondary = panel {
                when {
                    isThor -> it.origin != DisplayOrigin.EXTERNAL &&
                        it.name == "Screen-2" && it.matchesPanel(1080, 1240)
                    isRetroid -> it.origin != DisplayOrigin.EXTERNAL && it.matchesPanel(960, 1280) &&
                        it.densityDpi == 320 && 120 in it.refreshRates && 60 in it.refreshRates
                    isPocketDs -> it.origin != DisplayOrigin.EXTERNAL && it.matchesPanel(768, 1024)
                    else -> false
                }
            }
            if (main != null && secondary != null && main.id != secondary.id) listOf(main, secondary) else emptyList()
        } else {
            emptyList()
        }
        val trusted = when {
            builtIn.size == 2 && (hasBuiltInGamepad || knownHandheld) -> builtIn
            legacyPanels.size == 2 -> legacyPanels
            else -> emptyList()
        }
        return DualScreenSnapshot(
            currentDisplayId = currentDisplayId,
            displays = displays.toList(),
            trustedDisplayIds = trusted.mapTo(linkedSetOf()) { it.id },
            hasGamepad = hasGamepad,
            hasBuiltInGamepad = hasBuiltInGamepad,
            isKnownHandheld = knownHandheld,
        )
    }
}

/**
 * Foreground topology probe shared by presentation selection and future companion screens.
 * Does not create a display, request permissions, or move an activity. Every launch must
 * revalidate the destination because topology and platform launch policy can change.
 */
object DualScreenCoordinator {
    fun snapshot(context: Context): DualScreenSnapshot {
        val manager = context.getSystemService(DisplayManager::class.java)
        val canIdentifyBuiltIn = Build.VERSION.SDK_INT >= 36 &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1
        val displays = manager?.displays.orEmpty().filter { it.isValid }.mapNotNull { display ->
            // A display may disappear while its metadata is being read.
            runCatching {
                val mode = display.mode
                @Suppress("DEPRECATION")
                val metrics = DisplayMetrics().also(display::getRealMetrics)
                DualScreenDisplay(
                    id = display.displayId,
                    name = display.name,
                    width = mode.physicalWidth,
                    height = mode.physicalHeight,
                    rotation = display.rotation,
                    origin = displayOrigin(display, canIdentifyBuiltIn),
                    isActive = display.state == Display.STATE_ON,
                    isPrivate = display.flags and Display.FLAG_PRIVATE != 0,
                    isSecure = display.flags and Display.FLAG_SECURE != 0,
                    densityDpi = metrics.densityDpi,
                    refreshRates = display.supportedModes.mapTo(linkedSetOf()) { kotlin.math.round(it.refreshRate).toInt() },
                    isDefaultDisplay = display.displayId == Display.DEFAULT_DISPLAY,
                ).takeIf { display.isValid }
            }.getOrNull()
        }.sortedBy { it.id }
        val inputs = context.getSystemService(InputManager::class.java)
        val controllers = (inputs?.inputDeviceIds ?: intArrayOf()).asSequence().mapNotNull { inputs?.getInputDevice(it) }
            .filter { device ->
                !device.isVirtual && (Build.VERSION.SDK_INT < 29 || device.isEnabled) &&
                    (device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
                        device.supportsSource(InputDevice.SOURCE_JOYSTICK))
            }.toList()
        return DualScreenTopology.resolve(
            currentDisplayId = activityDisplayId(context),
            displays = displays,
            hasGamepad = controllers.isNotEmpty(),
            hasBuiltInGamepad = Build.VERSION.SDK_INT >= 29 && controllers.any { !it.isExternal },
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            platformCanIdentifyBuiltIn = canIdentifyBuiltIn,
            product = Build.PRODUCT,
        )
    }

    fun observe(context: Context): Flow<DualScreenSnapshot> = callbackFlow {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val inputManager = context.getSystemService(InputManager::class.java)
        val handler = Handler(Looper.getMainLooper())
        // Coalesce simultaneous display/config and input changes into one main-loop probe.
        // Downstream conflation and distinctUntilChanged avoid duplicate UI updates.
        val pending = AtomicBoolean(false)
        val closed = AtomicBoolean(false)
        val probe = Runnable {
            pending.set(false)
            if (!closed.get()) trySend(snapshot(context))
        }
        fun publish() {
            if (!closed.get() && pending.compareAndSet(false, true)) handler.post(probe)
        }
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = publish()
            override fun onDisplayRemoved(displayId: Int) = publish()
            override fun onDisplayChanged(displayId: Int) = publish()
        }
        val inputListener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = publish()
            override fun onInputDeviceRemoved(deviceId: Int) = publish()
            override fun onInputDeviceChanged(deviceId: Int) = publish()
        }
        displayManager?.registerDisplayListener(displayListener, handler)
        inputManager?.registerInputDeviceListener(inputListener, handler)
        // Register first so we cannot miss a change between initial read and subscription.
        publish()
        awaitClose {
            closed.set(true)
            handler.removeCallbacks(probe)
            displayManager?.unregisterDisplayListener(displayListener)
            inputManager?.unregisterInputDeviceListener(inputListener)
        }
    }.conflate().distinctUntilChanged()

    /** Return null rather than guessing another display or silently launching on the current one. */
    fun launchOptions(context: Context, intent: Intent, displayId: Int): ActivityOptions? = runCatching {
        launchOptionsOrNull(context, intent, displayId)
    }.getOrNull()

    private fun launchOptionsOrNull(context: Context, intent: Intent, displayId: Int): ActivityOptions? {
        if (snapshot(context).secondaryDisplayId != displayId ||
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)
        ) return null
        if (Build.VERSION.SDK_INT >= 29 &&
            context.getSystemService(ActivityManager::class.java)
                ?.isActivityStartAllowedOnDisplay(context, displayId, intent) != true
        ) return null
        return ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
    }

    private fun displayOrigin(display: Display, canIdentifyBuiltIn: Boolean): DisplayOrigin {
        if (Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1 &&
            canIdentifyBuiltIn
        ) {
            return if (display.isInternal) DisplayOrigin.BUILT_IN else DisplayOrigin.EXTERNAL
        }
        if (Build.VERSION.SDK_INT >= 31) {
            return when (display.deviceProductInfo?.connectionToSinkType) {
                DeviceProductInfo.CONNECTION_TO_SINK_BUILT_IN -> DisplayOrigin.BUILT_IN
                DeviceProductInfo.CONNECTION_TO_SINK_DIRECT,
                DeviceProductInfo.CONNECTION_TO_SINK_TRANSITIVE -> DisplayOrigin.EXTERNAL
                else -> DisplayOrigin.UNKNOWN
            }
        }
        return DisplayOrigin.UNKNOWN
    }

    @Suppress("DEPRECATION")
    private fun activityDisplayId(context: Context): Int? {
        // Application context may not have a display. Never guess the activity role from it.
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull() ?: return null
        return if (Build.VERSION.SDK_INT >= 30) {
            activity.display?.displayId
        } else {
            activity.windowManager.defaultDisplay.displayId
        }
    }
}
