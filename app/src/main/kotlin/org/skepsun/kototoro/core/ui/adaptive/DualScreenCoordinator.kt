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
import android.view.Display
import android.view.InputDevice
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
) {
    val isDualScreenHandheld: Boolean
        get() = trustedDisplayIds.size == 2

    val role: DualScreenRole
        get() = if (currentDisplayId in trustedDisplayIds) DualScreenRole.HANDHELD_SCREEN else DualScreenRole.NEITHER

    /** The other panel relative to the activity, never an assumed display 0/1/2. */
    val secondaryDisplayId: Int?
        get() = if (role == DualScreenRole.HANDHELD_SCREEN) {
            trustedDisplayIds.singleOrNull { it != currentDisplayId }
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
    ): DualScreenSnapshot {
        val publicActive = displays.filter { it.isActive && !it.isPrivate }.distinctBy { it.id }
        // A generic external controller must not turn a phone, tablet, or foldable into a TV.
        val builtIn = publicActive.filter { it.origin == DisplayOrigin.BUILT_IN }
        // On older releases the display type was not a public API. The narrow Thor
        // fallback is based on model identity AND its two known physical panel modes
        // AND the named second panel. Do not generalize to all presentation displays.
        // Source: PPSSPP-Duo/docs/ppsspp-duo.md, AYN Thor stock model properties.
        val isThor = manufacturer.equals("AYN", ignoreCase = true) &&
            model.equals("AYN Thor", ignoreCase = true)
        val thorPanels = if (isThor && !platformCanIdentifyBuiltIn) {
            val main = publicActive.singleOrNull {
                it.isSecure && it.origin != DisplayOrigin.EXTERNAL && it.matchesPanel(1080, 1920)
            }
            val secondary = publicActive.singleOrNull {
                it.isSecure && it.name == "Screen-2" && it.matchesPanel(1080, 1240)
            }
            if (main != null && secondary != null && main.id != secondary.id) {
                listOf(main, secondary)
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        val trusted = when {
            builtIn.size == 2 && (hasBuiltInGamepad || isThor) -> builtIn
            thorPanels.size == 2 -> thorPanels
            else -> emptyList()
        }
        return DualScreenSnapshot(
            currentDisplayId = currentDisplayId,
            displays = displays.toList(),
            trustedDisplayIds = trusted.mapTo(linkedSetOf()) { it.id },
            hasGamepad = hasGamepad,
            hasBuiltInGamepad = hasBuiltInGamepad,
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
        val displays = manager?.displays.orEmpty().filter { it.isValid }.map { display ->
            val mode = display.mode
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
            )
        }.sortedBy { it.id }
        val inputs = context.getSystemService(InputManager::class.java)
        val controllers = inputs?.inputDeviceIds.orEmpty().mapNotNull { inputs?.getInputDevice(it) }
            .filter { device ->
                !device.isVirtual && (Build.VERSION.SDK_INT < 29 || device.isEnabled) &&
                    (device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
                        device.supportsSource(InputDevice.SOURCE_JOYSTICK))
            }
        return DualScreenTopology.resolve(
            currentDisplayId = activityDisplayId(context),
            displays = displays,
            hasGamepad = controllers.isNotEmpty(),
            hasBuiltInGamepad = Build.VERSION.SDK_INT >= 29 && controllers.any { !it.isExternal },
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            platformCanIdentifyBuiltIn = canIdentifyBuiltIn,
        )
    }

    fun observe(context: Context): Flow<DualScreenSnapshot> = callbackFlow {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val inputManager = context.getSystemService(InputManager::class.java)
        val handler = Handler(Looper.getMainLooper())
        fun publish() {
            trySend(snapshot(context))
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
            displayManager?.unregisterDisplayListener(displayListener)
            inputManager?.unregisterInputDeviceListener(inputListener)
        }
    }.conflate().distinctUntilChanged()

    /** Return null rather than guessing another display or silently launching on the current one. */
    fun launchOptions(context: Context, intent: Intent, displayId: Int): ActivityOptions? {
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
