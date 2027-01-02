package org.skepsun.kototoro.video.ui.companion

import android.app.Activity
import android.util.Log
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import java.util.concurrent.CopyOnWriteArrayList

/** Test-only transparent observer. Every event and return value goes through the original callback. */
internal class SecondaryWindowInputProbe private constructor(
    private val activity: Activity,
    private val role: String,
    private val original: Window.Callback,
) : Window.Callback by original {
    data class Touch(val action: Int, val localX: Float, val localY: Float, val rawX: Float, val rawY: Float)
    data class Key(val action: Int, val keyCode: Int)

    val touches = CopyOnWriteArrayList<Touch>()
    val keys = CopyOnWriteArrayList<Key>()

    // InputEvent's assigned display id is not in the public SDK on all releases. The
    // real destination Activity display is logged independently; only read this getter
    // when the runtime exposes it, without changing hidden-API enforcement.
    private fun eventDisplay(event: InputEvent): Any? = runCatching {
        event.javaClass.getMethod("getDisplayId").invoke(event)
    }.getOrNull()

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val point = Touch(event.actionMasked, event.x, event.y, event.rawX, event.rawY)
        touches += point
        Log.i(TAG, "TOUCH role=$role windowDisplay=${activity.display?.displayId} eventDisplay=${eventDisplay(event)}" +
            " source=${event.source} action=${MotionEvent.actionToString(event.action)} local=(${point.localX},${point.localY})" +
            " raw=(${point.rawX},${point.rawY})")
        return original.dispatchTouchEvent(event).also { consumed ->
            Log.i(TAG, "TOUCH_DELEGATED role=$role action=${point.action} consumed=$consumed")
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        keys += Key(event.action, event.keyCode)
        Log.i(TAG, "KEY role=$role windowDisplay=${activity.display?.displayId} eventDisplay=${eventDisplay(event)}" +
            " source=${event.source} action=${event.action} key=${KeyEvent.keyCodeToString(event.keyCode)}")
        return original.dispatchKeyEvent(event).also { consumed ->
            Log.i(TAG, "KEY_DELEGATED role=$role key=${event.keyCode} consumed=$consumed")
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        Log.i(TAG, "GENERIC role=$role windowDisplay=${activity.display?.displayId} eventDisplay=${eventDisplay(event)}" +
            " source=${event.source} action=${MotionEvent.actionToString(event.action)} x=${event.x} y=${event.y}")
        return original.dispatchGenericMotionEvent(event)
    }

    /** Main-thread only; avoid clobbering an independently replaced callback. */
    fun detach() {
        if (activity.window.callback === this) activity.window.callback = original
    }

    companion object {
        private const val TAG = "DuoSecondaryInput"

        /** Main-thread only; call after the Activity has created its actual content. */
        fun attach(activity: Activity, role: String): SecondaryWindowInputProbe {
            val original = requireNotNull(activity.window.callback)
            val probe = SecondaryWindowInputProbe(activity, role, original)
            activity.window.callback = probe
            Log.i(TAG, "OBSERVING role=$role actualDisplay=${activity.display?.displayId}")
            return probe
        }
    }
}
