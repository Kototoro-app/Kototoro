package org.skepsun.kototoro.macrobenchmark

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Scrolling the favourites grid at several column counts. Cards composed per scrolled pixel grow with about the
 * square of the columns, so per-card costs that three columns hide show up at five and six.
 *
 * See the README for how to install the target and run it against the Pure edition.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class FavouritesGridScrollBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    private val targetPackage: String by lazy {
        InstrumentationRegistry.getArguments().getString(ARG_TARGET_PACKAGE) ?: DEFAULT_TARGET_PACKAGE
    }

    @Test
    fun scroll3Columns() = measureScroll(columns = 3)

    @Test
    fun scroll5Columns() = measureScroll(columns = 5)

    @Test
    fun scroll6Columns() = measureScroll(columns = 6)

    private fun measureScroll(columns: Int) = benchmarkRule.measureRepeated(
        packageName = targetPackage,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.UseIfAvailable),
        startupMode = null,
        iterations = ITERATIONS,
        setupBlock = {
            // A fresh process, so every iteration decodes its covers instead of finding them in memory.
            killProcess()
            pressHome()
            startGrid(columns)
        },
    ) {
        // Down over covers that still have to be decoded, then back over ones the memory cache holds.
        repeat(DOWN_FLINGS) { fling(fromY = 0.8f, toY = 0.2f) }
        repeat(UP_FLINGS) { fling(fromY = 0.2f, toY = 0.8f) }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.startGrid(columns: Int) {
        startActivityAndWait(
            Intent().apply {
                component = ComponentName(targetPackage, TARGET_ACTIVITY)
                putExtra(EXTRA_COLUMNS, columns)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            },
        )
        check(device.wait(Until.hasObject(By.desc(CARD_TITLE)), READY_TIMEOUT_MS)) { "The benchmark grid did not come up" }
        val tops = device.findObjects(By.desc(CARD_TITLE)).map { it.visibleBounds.top }
        val shown = tops.count { it == tops.min() }
        check(shown == columns) { "The benchmark grid shows $shown columns instead of $columns" }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.fling(fromY: Float, toY: Float) {
        val x = device.displayWidth / 2
        device.swipe(x, (device.displayHeight * fromY).toInt(), x, (device.displayHeight * toY).toInt(), SWIPE_STEPS)
    }

    private companion object {
        const val ARG_TARGET_PACKAGE = "targetPackage"
        const val DEFAULT_TARGET_PACKAGE = "org.skepsun.kototoro"
        const val TARGET_ACTIVITY = "org.skepsun.kototoro.favourites.benchmark.FavouritesGridBenchmarkActivity"
        const val EXTRA_COLUMNS = "columns"

        /** Every work of the fixture has its number at the end of its title. */
        val CARD_TITLE: Pattern = Pattern.compile(".* \\d+")

        /** The first launch also renders and stores the covers. */
        const val READY_TIMEOUT_MS = 60_000L
        const val ITERATIONS = 5
        const val DOWN_FLINGS = 6
        const val UP_FLINGS = 4
        const val SWIPE_STEPS = 12
    }
}
