package org.skepsun.kototoro.reader.domain.prepared

import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import android.text.format.Formatter
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@HiltAndroidTest
class PreparedSrControlsUiTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)

    @Test fun quotaAndExplicitTemporaryChoiceInRtl() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val files = File(base.cacheDir, "prepared-ui-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(base) { override fun getNoBackupFilesDir() = files }
        val settings = AppSettings(context)
        val manager = ReaderSuperResolutionManager(context, OnnxModelManager(context, OkHttpClient(), settings))
        val rt = PreparedSrRuntime(context, settings, manager)
        val source = LocalMangaSource
        val chapter = ContentChapter(7, "Fixture", 1f, 0, "https://example.invalid/item", null, 0, null, source)
        val work = Content(id = 91, title = "Offline QA", altTitles = emptySet(), url = "local:fixture", publicUrl = "",
            rating = -1f, contentRating = null, coverUrl = null, tags = emptySet(), state = null, authors = emptySet(),
            chapters = listOf(chapter), source = source)
        val temp = AtomicInteger()
        val persistent = AtomicInteger()
        try {
            val intent = Intent(base, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
            ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
                scenario.onActivity { it.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    MaterialTheme { PreparedSrStorageControls(rt) }
                } } }
                click(base.getString(R.string.prepared_sr_budget))
                click(Formatter.formatShortFileSize(base, 256 * 1024L * 1024L))
                waitFor { runBlocking { rt.space().quotaMb } == 256 }
                assertEquals(256, runBlocking { PreparedSrRuntime(context, settings, manager).space().quotaMb })
                fun select() = scenario.onActivity { it.setContent {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        MaterialTheme { PreparedSrSelectionDialog(work, listOf(chapter), {}, { temp.incrementAndGet() },
                            { persistent.incrementAndGet() }, rt) }
                    }
                } }
                select()
                click(base.getString(R.string.prepared_sr_temporary))
                waitFor { temp.get() == 1 }
                click(base.getString(R.string.prepared_sr_offline))
                waitFor { find(base.getString(R.string.prepared_sr_counts, 0, 1, 0, 0, 0, 0, 1)) != null }
                assertEquals(0, persistent.get())
                assertEquals(1, temp.get())
            }
        } finally { manager.release(); files.deleteRecursively() }
    }

    private fun find(text: String): AccessibilityNodeInfo? {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow ?: return null
        fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it)?.let { result -> return result } }
            return null
        }
        return walk(root)
    }
    private fun click(text: String) {
        waitFor {
            var node = find(text)
            while (node != null && !node.isClickable) node = node.parent
            node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }
    private fun waitFor(condition: () -> Boolean) {
        val limit = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < limit) {
            if (condition()) return
            SystemClock.sleep(60)
        }
        throw AssertionError("Timed out waiting for offline SR controls")
    }
}
