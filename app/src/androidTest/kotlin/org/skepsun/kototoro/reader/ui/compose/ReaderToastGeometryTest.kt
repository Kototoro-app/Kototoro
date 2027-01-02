package org.skepsun.kototoro.reader.ui.compose

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationConfig

@RunWith(AndroidJUnit4::class)
class ReaderToastGeometryTest {
    @Test
    fun chapterMarginsOnPhone() = verify("Chapter 27", LayoutDirection.Ltr, 1f, false)

    @Test
    fun chapterMarginsAtLargeFontInRtl() = verify(
        "الفصل ٢٧: " + "عنوان طويل ".repeat(8).trimEnd(), LayoutDirection.Rtl, 1.7f, false,
    )

    @Test
    fun chapterMarginsOnTv() = verify("Chapter 27", LayoutDirection.Ltr, 1f, true)

    private fun verify(label: String, direction: LayoutDirection, fontScale: Float, tv: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val probe = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        val mode = if (tv) UiPresentationMode.TV else UiPresentationMode.STANDARD
        val expected = with(Density(context.resources.displayMetrics.density)) {
            (if (tv) 20.dp else 10.dp).roundToPx()
        }
        var plate: Rect? = null
        var root: RootForTest? = null
        ActivityScenario.launch<IdleProbeActivity>(probe).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        root = LocalView.current as RootForTest
                        CompositionLocalProvider(
                            LocalDensity provides Density(LocalDensity.current.density, fontScale),
                            LocalLayoutDirection provides direction,
                            LocalUiPresentationConfig provides UiPresentationConfig(mode, mode),
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                ReaderMessageHost(
                                    message = ReaderMessage(1L, label, durationMillis = null),
                                    animationsEnabled = false,
                                    onExpired = {}, onAction = {}, onSecondaryAction = {},
                                    modifier = Modifier.onGloballyPositioned { plate = it.boundsInRoot() },
                                )
                            }
                        }
                    }
                }
            }
            // Read the rendered text's unmerged bounds; Android accessibility can merge the whole toast.
            // Read both positions from the same frame on the UI thread.
            val deadline = SystemClock.uptimeMillis() + 10_000
            do {
                var checked = false
                scenario.onActivity {
                    val host = plate ?: return@onActivity
                    val text = root?.semanticsOwner?.unmergedRootSemanticsNode?.findText(label)?.boundsInRoot
                        ?: return@onActivity
                    if (text.isEmpty || host.isEmpty) return@onActivity
                    assertEquals("left inset", expected.toFloat(), text.left - host.left, 0.5f)
                    assertEquals("right inset", expected.toFloat(), host.right - text.right, 0.5f)
                    checked = true
                }
                if (checked) return
                SystemClock.sleep(50)
            } while (SystemClock.uptimeMillis() < deadline)
            error("Toast text was not laid out: $label")
        }
    }

    private fun SemanticsNode.findText(label: String): SemanticsNode? {
        if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return this
        return children.firstNotNullOfOrNull { it.findText(label) }
    }
}
