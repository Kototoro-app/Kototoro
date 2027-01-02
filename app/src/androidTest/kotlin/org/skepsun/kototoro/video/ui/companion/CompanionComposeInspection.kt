package org.skepsun.kototoro.video.ui.companion

import android.app.Activity
import android.graphics.Point
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlin.math.roundToInt

/**
 * A read-only test inspection of the REAL Compose root attached to the selected Activity.
 *
 * Platform UiAutomation intentionally omits some non-default displays. The Compose test root
 * provides the actual placed semantics/layout even there. The fixture may derive coordinates
 * and observe input focus, but must never invoke semantics actions, force accessibility,
 * measure/layout or alter the app to manufacture an interaction.
 */
@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
internal object CompanionComposeInspection {
    data class Control(val semanticsId: Int, val label: String, val bounds: Rect, val focused: Boolean)
    data class Inspection(
        val displayId: Int,
        val rootWidth: Int,
        val rootHeight: Int,
        val windowFocused: Boolean,
        val control: Control?,
        val focused: Control?,
        val trace: List<String>,
    )

    /** Main-thread only; no interaction side effects. */
    fun inspect(activity: Activity, expectedDisplayId: Int, label: String): Inspection? {
        val display = activity.display ?: return null
        if (display.displayId != expectedDisplayId) return null
        val decor = activity.window.decorView
        if (!decor.isAttachedToWindow || !decor.isShown) return null
        fun findRoot(view: View): ViewRootForTest? {
            if (view is ViewRootForTest) return view
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) findRoot(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        val root = findRoot(decor) ?: return null
        val rootView = root.view
        if (!rootView.isAttachedToWindow || !rootView.isShown || rootView.display?.displayId != expectedDisplayId ||
            rootView.width <= 0 || rootView.height <= 0) return null

        val onScreen = IntArray(2).also(rootView::getLocationOnScreen)
        val inWindow = IntArray(2).also(rootView::getLocationInWindow)
        val xOffset = onScreen[0] - inWindow[0]
        val yOffset = onScreen[1] - inWindow[1]
        @Suppress("DEPRECATION")
        val displaySize = Point().also(display::getRealSize)
        val visibleDisplay = Rect(0, 0, displaySize.x, displaySize.y)
        fun bounds(node: SemanticsNode): Rect? {
            val rect = node.boundsInWindow
            if (!rect.left.isFinite() || !rect.top.isFinite() || !rect.right.isFinite() || !rect.bottom.isFinite()) return null
            val screen = Rect(
                rect.left.roundToInt() + xOffset,
                rect.top.roundToInt() + yOffset,
                rect.right.roundToInt() + xOffset,
                rect.bottom.roundToInt() + yOffset,
            )
            if (screen.isEmpty || !visibleDisplay.contains(screen)) return null
            return screen
        }
        fun labels(node: SemanticsNode): List<String> =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

        var target: Control? = null
        var focused: Control? = null
        val trace = mutableListOf<String>()
        var remaining = 180
        fun visit(node: SemanticsNode, clickableAncestor: SemanticsNode?, depth: Int) {
            if (remaining-- <= 0 || depth > 25) return
            // Read action *presence* only; never call the action.
            val ownClick = node.config.contains(SemanticsActions.OnClick)
            val action = if (ownClick) node else clickableAncestor
            val names = labels(node)
            val nodeBounds = bounds(node)
            val hasFocus = node.config.getOrNull(SemanticsProperties.Focused) == true
            val disabled = node.config.contains(SemanticsProperties.Disabled)
            if (trace.size < 60 && (names.isNotEmpty() || ownClick || hasFocus)) {
                trace += "id=${node.id} labels=$names bounds=$nodeBounds click=$ownClick focused=$hasFocus disabled=$disabled"
            }
            if (hasFocus && nodeBounds != null) {
                focused = Control(node.id, names.joinToString(), nodeBounds, true)
            }
            if (target == null && label in names && nodeBounds != null && action != null &&
                !action.config.contains(SemanticsProperties.Disabled)) {
                val actionBounds = bounds(action)
                if (actionBounds?.contains(nodeBounds) == true) {
                    target = Control(
                        action.id, label, actionBounds, action.config.getOrNull(SemanticsProperties.Focused) == true,
                    )
                }
            }
            for (child in node.children) visit(child, action, depth + 1)
        }
        visit(root.semanticsOwner.rootSemanticsNode, null, 0)
        if (target == null) {
            // A real Button normally merges its Text into its action node. If this runtime does
            // not merge it, locate the actual clickable ancestor in the unmerged tree.
            remaining = 180
            visit(root.semanticsOwner.unmergedRootSemanticsNode, null, 0)
        }
        return Inspection(
            displayId = expectedDisplayId,
            rootWidth = rootView.width,
            rootHeight = rootView.height,
            windowFocused = activity.hasWindowFocus(),
            control = target,
            focused = focused,
            trace = trace,
        )
    }
}
