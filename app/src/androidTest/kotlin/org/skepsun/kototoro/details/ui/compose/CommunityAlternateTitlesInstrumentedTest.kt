package org.skepsun.kototoro.details.ui.compose

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class CommunityAlternateTitlesInstrumentedTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    @Test fun opensAndCopiesOnlyTheChosenAlias() {
        hilt.inject()
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val titles = listOf("Original Title", "Alias / with slash", "别名")
        val preview = titles.joinToString(" / ")
        val copied = AtomicReference<String?>()
        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    var open by remember { mutableStateOf(false) }
                    MaterialTheme {
                        DetailsAlternateTitlesRow(preview, MaterialTheme.colorScheme.onSurface) { open = true }
                        if (open) DetailsAlternateTitlesSheet(titles, { copied.set(it) }) { open = false }
                    }
                }
            }
            fun node(label: String): AccessibilityNodeInfo {
                val until = SystemClock.uptimeMillis() + 10_000
                val seen = linkedSetOf<String>()
                fun find(current: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    current.text?.toString()?.let(seen::add)
                    current.contentDescription?.toString()?.let(seen::add)
                    if (current.text?.toString() == label || current.contentDescription?.toString() == label) return current
                    for (index in 0 until current.childCount) {
                        current.getChild(index)?.let(::find)?.let { return it }
                    }
                    return null
                }
                do {
                    val root = inst.uiAutomation.rootInActiveWindow
                    if (root != null && root.packageName?.toString() == context.packageName) {
                        find(root)?.let { return it }
                    }
                    SystemClock.sleep(100)
                } while (SystemClock.uptimeMillis() < until)
                throw AssertionError("Missing accessible label: $label; QA window labels: $seen")
            }
            fun click(label: String) {
                var current: AccessibilityNodeInfo? = node(label)
                while (current != null && !current.isClickable) current = current.parent
                assertTrue(current?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            }
            click(preview)
            node(context.getString(R.string.details_alternate_titles))
            titles.forEach { title ->
                click(context.getString(R.string.details_copy_alternate_title, title))
                inst.waitForIdleSync()
                assertEquals(title, copied.get())
            }
        }
    }
}
