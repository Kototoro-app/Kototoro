package org.skepsun.kototoro.settings.about

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import javax.inject.Inject
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class DiagnosticSessionInstrumentedTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)

    // HiltTestApplication does not run the production background HTTP client warm-up.
    @Inject @field:BaseHttpClient lateinit var httpClient: OkHttpClient

    @Test fun optInReopenStopPreviewAndExplicitTextExport() {
        hiltRule.inject()
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val open = Intent(context, DiagnosticSessionActivity::class.java)
        ActivityScenario.launch<DiagnosticSessionActivity>(open).use {
            click(context.getString(R.string.diag_start))
            waitNode(context.getString(R.string.diag_stop))
        }

        ActivityScenario.launch<DiagnosticSessionActivity>(open).use { scenario ->
            click(context.getString(R.string.diag_stop))
            waitNode(context.getString(R.string.diag_preview))
            val preview = waitNode("Kototoro Android diagnostics v1", prefix = true).text.toString()
            assertTrue(preview.contains("duration_ms="))
            scenario.recreate()
            assertEquals(preview, waitNode("Kototoro Android diagnostics v1", prefix = true).text.toString())

            // Simulate a user choosing a fresh file; never write in the user's Downloads.
            val file = File.createTempFile("diagnostic-export-test", ".txt", context.cacheDir)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val picker = inst.addMonitor(
                IntentFilter(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    addDataType("text/plain")
                },
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri)), true,
            )
            try {
                assertEquals(0L, file.length())
                click(context.getString(R.string.diag_save))
                val deadline = SystemClock.elapsedRealtime() + 5000
                while (file.length() == 0L && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25)
                assertTrue(picker.hits > 0)
                assertEquals(preview, file.readText())
            } finally {
                inst.removeMonitor(picker)
                file.delete()
            }
            click(context.getString(R.string.diag_discard))
            waitNode(context.getString(R.string.diag_start))
        }
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = waitNode(label)
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            node = node.parent
        }
        error("No clickable diagnostic control: $label")
    }

    private fun waitNode(label: String, prefix: Boolean = false): AccessibilityNodeInfo {
        val inst = InstrumentationRegistry.getInstrumentation()
        val packageName = inst.targetContext.packageName
        val automation = inst.uiAutomation
        val deadline = SystemClock.elapsedRealtime() + 8000
        fun match(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.let { if (prefix) it.startsWith(label) else it.toString() == label } == true) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { match(it) }?.let { return it }
            return null
        }
        while (SystemClock.elapsedRealtime() < deadline) {
            automation.rootInActiveWindow?.takeIf { it.packageName == packageName }?.let { match(it) }?.let { return it }
            SystemClock.sleep(30)
        }
        error("Missing diagnostic control or preview")
    }
}
