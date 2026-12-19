package org.skepsun.kototoro.details.ui.compose

import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.ui.compose.CompactContentCoverCornerRadius
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.OriginChromeVisibilityHost
import org.skepsun.kototoro.core.ui.compose.VideoHeroHeaderContent
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.compose.listCoverElement
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput
import org.skepsun.kototoro.core.ui.text.AndroidUiStrings
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.main.ui.navigation3.ContentListNavKey
import org.skepsun.kototoro.main.ui.navigation3.DetailsNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.MainNavKey
import org.skepsun.kototoro.main.ui.navigation3.MainNavState
import org.skepsun.kototoro.main.ui.navigation3.MainTopLevelNavDisplay
import org.skepsun.kototoro.main.ui.navigation3.SearchNavKey
import org.skepsun.kototoro.main.ui.navigation3.rememberDirectDetailsPushPending
import org.skepsun.kototoro.main.ui.navigation3.rememberMainNavState

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
@OptIn(ExperimentalSharedTransitionApi::class)
class DetailsStagedRevealInstrumentedTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun directPushAndNestedReturnsUseDifferentChromeLifetimes() {
        hiltRule.inject()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        EntryPointAccessors.fromApplication(context.applicationContext, BaseApp.BaseAppEntryPoint::class.java)
            .imageLoader()
        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        val page = DetailsNavKey(123L)
        val nestedPage = DetailsNavKey(456L)
        val key = "matched-book"
        val image = blueCover()
        val mounted = AtomicInteger()
        val settled = AtomicReference<MainNavKey>()
        val firstDestination = AtomicReference<Rect>()
        val retargeted = AtomicReference(false)
        val reduced = AtomicReference(false)
        var inset by mutableStateOf(0.dp)
        lateinit var nav: MainNavState
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val scale = currentAnimatorScale()
                    val host = remember(scale) {
                        requireNotNull(
                            GlassDetailsMotion.create(
                                InterfaceStyle.IOS, ListToDetailsTransition.HERO_EXPAND, false, scale, speedPercent = 50,
                            ),
                        )
                    }
                    nav = rememberMainNavState(FavoritesNavKey)
                    val top = nav.currentStack().last()
                    val pending = rememberDirectDetailsPushPending(nav, host.scene != null)
                    val time = host.revealMillis?.value
                    val destination = host.overlay.path?.destination
                    SideEffect {
                        if (top == page && GlassDetailsMotion.shouldMountOriginChrome(time, pending)) {
                            mounted.incrementAndGet()
                        }
                        reduced.set(host.reduced)
                        if (top == page && destination != null) {
                            // Reflow a matched flight after it starts, without replacing the entry or the key.
                            if (firstDestination.compareAndSet(null, destination)) inset = 36.dp
                            else if (destination != firstDestination.get()) retargeted.set(true)
                        }
                    }
                    SharedTransitionLayout {
                        CompositionLocalProvider(
                            LocalGlassDetailsMotion provides host,
                            LocalSharedTransitionScope provides this@SharedTransitionLayout,
                        ) {
                            MainTopLevelNavDisplay(nav, sharedTransitionScope = this@SharedTransitionLayout) { entry ->
                                val scope = requireNotNull(LocalNavAnimatedVisibilityScope.current)
                                val visible = scope.transition.currentState == EnterExitState.Visible
                                val idle = visible && !scope.transition.isRunning
                                val reveal = if (entry is DetailsNavKey) rememberDetailsReveal() else null
                                val complete = reveal == null ||
                                    reveal.millis.value == GlassDetailsMotion.OpenMillis.toFloat()
                                if (entry == top && idle && complete) SideEffect { settled.set(entry) }
                                Box(Modifier.fillMaxSize()) {
                                    when (entry) {
                                        FavoritesNavKey -> Box(
                                            Modifier.align(Alignment.BottomEnd).size(64.dp, 96.dp)
                                                .then(listCoverElement(key, scope, CompactContentCoverCornerRadius))
                                                .background(Color.Blue),
                                        )
                                        is DetailsNavKey -> CompositionLocalProvider(LocalDetailsReveal provides reveal) {
                                            DetailsCoverFrame(
                                                coverModel = image,
                                                contentDescription = "Cover ${entry.mangaId}",
                                                showNsfwBadge = false,
                                                sharedElementKey = if (entry == page) key else "nested-book",
                                                onClick = null,
                                                isBookCover = true,
                                                modifier = Modifier.padding(start = inset),
                                            )
                                        }
                                        else -> Box(
                                            Modifier.align(Alignment.Center).size(80.dp, 120.dp)
                                                .then(listCoverElement("nested-book", scope))
                                                .background(Color.Blue),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            awaitCondition("initial list") { settled.get() == FavoritesNavKey }
            awaitFrames(scenario)
            scenario.onActivity { nav.push(page) }
            awaitCondition("direct details") { settled.get() == page }
            assertTrue("Expected a mounted origin on direct push", mounted.get() > 0)
            if (!reduced.get()) {
                assertTrue("Expected a real shared cover path", firstDestination.get() != null)
                assertTrue("Clearance path did not follow changed poster bounds", retargeted.get())
            }
            for (child in listOf(ContentListNavKey("source"), SearchNavKey(query = "query"))) {
                scenario.onActivity { nav.push(child) }
                awaitCondition("nested destination") { settled.get() == child }
                if (child is ContentListNavKey) {
                    scenario.onActivity { nav.push(nestedPage) }
                    awaitCondition("second title") { settled.get() == nestedPage }
                    scenario.onActivity { nav.pop() }
                    awaitCondition("list under second title") { settled.get() == child }
                    awaitFrames(scenario)
                }
                mounted.set(0)
                scenario.onActivity { nav.pop() }
                awaitCondition("restored details") { settled.get() == page }
                assertEquals("Origin flashed on return from $child", 0, mounted.get())
            }
            scenario.onActivity { nav.pop() }
            awaitCondition("returned list") { settled.get() == FavoritesNavKey }
        }
    }

    private fun blueCover() = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).apply {
        eraseColor(android.graphics.Color.BLUE)
    }

    @Test
    @SdkSuppress(minSdkVersion = 31)
    fun novelBookCoverPreservesUnclippedShadowUnderStagedReveal() {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Initialize the singleton Coil ImageLoader off the main thread (matches BaseApp startup).
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            BaseApp.BaseAppEntryPoint::class.java,
        ).imageLoader()
        val coverBounds = AtomicReference<Rect>()
        val revealMillis = mutableFloatStateOf(0f)
        val coverClicks = AtomicInteger()
        val image = blueCover()
        val host = requireNotNull(
            GlassDetailsMotion.create(
                style = InterfaceStyle.IOS,
                preference = ListToDetailsTransition.HERO_EXPAND,
                reduced = false,
                animatorScale = 1f,
                speedPercent = 100,
            ),
        )
        host.originCorners["novel_shadow_key"] = CompactContentCoverCornerRadius

        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme(colorScheme = lightColorScheme()) {
                        SharedTransitionLayout {
                            AnimatedVisibility(visible = true) {
                                val reveal = remember(host) { DetailsReveal(revealMillis, host) }
                                CompositionLocalProvider(
                                    LocalGlassDetailsMotion provides host,
                                    LocalSharedTransitionScope provides this@SharedTransitionLayout,
                                    LocalNavAnimatedVisibilityScope provides this@AnimatedVisibility,
                                    LocalDetailsReveal provides reveal,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(240.dp, 300.dp)
                                            .background(Color.White),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        DetailsCoverFrame(
                                            coverModel = image,
                                            contentDescription = "Novel cover",
                                            showNsfwBadge = true,
                                            sharedElementKey = "novel_shadow_key",
                                            onClick = { coverClicks.incrementAndGet() },
                                            isBookCover = true,
                                            modifier = Modifier.onGloballyPositioned {
                                                coverBounds.set(it.boundsInWindow())
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val center = awaitRect(coverBounds).center
            val origin = IntArray(2)
            scenario.onActivity { it.window.decorView.getLocationOnScreen(origin) }
            tap(center.x + origin[0], center.y + origin[1])
            assertEquals("Unmatched invisible cover must ignore taps", 0, coverClicks.get())
            scenario.onActivity { revealMillis.floatValue = GlassDetailsMotion.OpenMillis.toFloat() }
            awaitFrames(scenario)
            tap(center.x + origin[0], center.y + origin[1])
            assertEquals("Settled cover must accept taps", 1, coverClicks.get())

            val bitmap = captureWindow(scenario)
            try {
                val rect = requireNotNull(coverBounds.get())
                // Check the rendered background, not the layout wrapper, which is intentionally cover-sized.
                var minBadgeX = bitmap.width
                var maxBadgeX = -1
                var minBadgeY = bitmap.height
                var maxBadgeY = -1
                for (y in rect.top.toInt().coerceAtLeast(0) until rect.bottom.toInt().coerceAtMost(bitmap.height)) {
                    for (x in rect.left.toInt().coerceAtLeast(0) until rect.right.toInt().coerceAtMost(bitmap.width)) {
                        val color = bitmap.getPixel(x, y)
                        if (color == android.graphics.Color.rgb(212, 50, 44)) {
                            minBadgeX = minOf(minBadgeX, x)
                            maxBadgeX = maxOf(maxBadgeX, x)
                            minBadgeY = minOf(minBadgeY, y)
                            maxBadgeY = maxOf(maxBadgeY, y)
                        }
                    }
                }
                assertTrue("Expected the adult badge in the settled frame", maxBadgeX >= minBadgeX)
                assertTrue("Adult badge must stay at the bottom end of the cover",
                    minBadgeX > rect.center.x && minBadgeY > rect.center.y)
                assertTrue("Adult badge must not inherit the cover height",
                    maxBadgeY - minBadgeY < rect.height / 3f)
                val centerX = rect.center.x.toInt().coerceIn(0, bitmap.width - 1)
                var minBelowLuminance = 1f
                val startY = (rect.bottom + 2f).toInt().coerceIn(0, bitmap.height - 1)
                val endY = (rect.bottom + 18f).toInt().coerceIn(startY, bitmap.height - 1)
                for (y in startY..endY) {
                    val pixel = bitmap.getPixel(centerX, y)
                    val lum = (
                        android.graphics.Color.red(pixel) * 0.299f +
                            android.graphics.Color.green(pixel) * 0.587f +
                            android.graphics.Color.blue(pixel) * 0.114f
                        ) / 255f
                    if (lum < minBelowLuminance) minBelowLuminance = lum
                }
                assertTrue(
                    "Expected shadow below the book (minLuminance=$minBelowLuminance, rect=$rect)",
                    minBelowLuminance < 0.96f,
                )
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun videoHeroAndTransparentInputGuardAcrossWideRtlLightAndLargeFont() {
        verifyVideoHeroAndInputGuard(
            widthDp = 411,
            darkTheme = true,
            layoutDirection = LayoutDirection.Ltr,
            fontScale = 1.0f,
        )
        verifyVideoHeroAndInputGuard(
            widthDp = 840,
            darkTheme = false,
            layoutDirection = LayoutDirection.Rtl,
            fontScale = 1.5f,
        )
    }

    private fun verifyVideoHeroAndInputGuard(
        widthDp: Int,
        darkTheme: Boolean,
        layoutDirection: LayoutDirection,
        fontScale: Float,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val host = requireNotNull(
            GlassDetailsMotion.create(
                style = InterfaceStyle.IOS,
                preference = ListToDetailsTransition.HERO_EXPAND,
                reduced = false,
                animatorScale = 1f,
                speedPercent = 100,
            ),
        )
        val revealMillis = mutableFloatStateOf(0f)
        val toolbarClicks = AtomicInteger(0)
        val focus = FocusRequester()
        val toolbarBounds = AtomicReference<Rect>()
        val heroBounds = AtomicReference<Rect>()

        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val metrics = context.resources.displayMetrics
                val density = minOf(metrics.density, metrics.widthPixels.toFloat() / widthDp)
                activity.setContent {
                    MaterialTheme(colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme()) {
                        val reveal = remember(host) { DetailsReveal(revealMillis, host) }
                        CompositionLocalProvider(
                            LocalUiStrings provides AndroidUiStrings(activity),
                            LocalDensity provides Density(density, fontScale),
                            LocalLayoutDirection provides layoutDirection,
                            LocalDetailsReveal provides reveal,
                        ) {
                            Column(
                                modifier = Modifier
                                    .width(widthDp.dp)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .statusBarsPadding()
                                    .padding(16.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .focusRequester(focus)
                                        .detailsReveal(RevealGroup.Toolbar)
                                        .clickable { toolbarClicks.incrementAndGet() }
                                        .onGloballyPositioned {
                                            toolbarBounds.set(Rect(it.positionOnScreen(), it.size.toSize()))
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Back")
                                }
                                VideoHeroHeaderContent(
                                    title = "Long Cinema Anime Title For Staged Reveal Matrix Verification",
                                    alternateTitlesText = "Alternate Localized Title",
                                    metadataSummary = "24 episodes · Ongoing · 2026",
                                    heroClearanceHeight = 32.dp,
                                    titleModifier = Modifier.detailsReveal(RevealGroup.Title),
                                    actionsModifier = { Modifier.detailsReveal(RevealGroup.Metadata) },
                                    sidePosterSlot = {
                                        Box(Modifier.size(96.dp, 132.dp).background(Color.Gray))
                                    },
                                    primaryPlayAction = {
                                        Box(Modifier.fillMaxWidth().height(44.dp).background(Color.Blue)) {
                                            Text("Play Episode 1")
                                        }
                                    },
                                    quickActions = {
                                        Text("Favourite")
                                    },
                                    modifier = Modifier.onGloballyPositioned { heroBounds.set(it.boundsInWindow()) },
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val tb = awaitRect(toolbarBounds)
            val hb = awaitRect(heroBounds)
            assertTrue("Video hero must lay out with positive size: $hb", hb.width > 0f && hb.height > 0f)

            // At millis = 0f, Toolbar alpha is 0f -> taps must be blocked.
            tap(tb.center.x, tb.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Transparent toolbar must ignore taps (rtl=$layoutDirection)", 0, toolbarClicks.get())
            // A touch leaves ordinary Android clickables in touch mode. Exercise keyboard focus
            // in the same input mode for the negative and positive assertions.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            awaitFrames(scenario)
            scenario.onActivity { assertFalse("Hidden control took focus", focus.requestFocus()) }

            // Once settled at OpenMillis, taps must succeed.
            scenario.onActivity { revealMillis.floatValue = GlassDetailsMotion.OpenMillis.toFloat() }
            awaitFrames(scenario)
            scenario.onActivity { assertTrue("Visible control needs focus", focus.requestFocus()) }
            awaitCondition("visible Back accessibility action") { hasBackAction(tb) == true }
            tap(tb.center.x, tb.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Settled toolbar must accept taps (rtl=$layoutDirection)", 1, toolbarClicks.get())
            scenario.onActivity { revealMillis.floatValue = RevealGroup.Toolbar.start + 2f }
            awaitFrames(scenario)
            awaitCondition("hidden Back accessibility action removed") { hasBackAction(tb) == false }
        }
    }

    @Test
    fun originChromeInputSuppressionBlocksClicksWhileFading() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        var suppress by mutableStateOf(true)
        val clicks = AtomicInteger(0)
        val bounds = AtomicReference<Rect>()

        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .suppressTransitionInput(suppress)
                                    .clickable { clicks.incrementAndGet() }
                                    .onGloballyPositioned { bounds.set(Rect(it.positionOnScreen(), it.size.toSize())) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Chrome")
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val rect = awaitRect(bounds)

            tap(rect.center.x, rect.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Suppressed origin chrome must not fire clicks", 0, clicks.get())

            scenario.onActivity { suppress = false }
            awaitFrames(scenario)
            tap(rect.center.x, rect.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Idle origin chrome must accept clicks", 1, clicks.get())
        }
    }

    @Test
    fun hiddenMountedOriginChromePassesClicksThroughToDetailsWithoutRemounting() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val revealMillis = mutableFloatStateOf(0f)
        var active by mutableStateOf(true)
        val detailsClicks = AtomicInteger(0)
        val chromeClicks = AtomicInteger(0)
        val chromeMountCount = AtomicInteger(0)
        val targetBounds = AtomicReference<Rect>()

        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val placed = remember(active) {
                            androidx.compose.runtime.derivedStateOf {
                                !active || GlassDetailsMotion.shouldMountOriginChrome(
                                    revealMillis = revealMillis.floatValue,
                                    directPushPending = false,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .clickable { detailsClicks.incrementAndGet() }
                                    .onGloballyPositioned {
                                        targetBounds.set(Rect(it.positionOnScreen(), it.size.toSize()))
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Details Back")
                            }
                            OriginChromeVisibilityHost(
                                isVisible = { placed.value },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                androidx.compose.runtime.DisposableEffect(Unit) {
                                    chromeMountCount.incrementAndGet()
                                    onDispose { }
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(96.dp)
                                        .suppressTransitionInput(active)
                                        .clickable { chromeClicks.incrementAndGet() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Origin Chrome")
                                }
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val rect = awaitRect(targetBounds)
            assertEquals("Origin chrome should mount once", 1, chromeMountCount.get())

            // While fading out (revealMillis = 60f -> alpha = 0.5f), origin chrome is placed and blocks taps.
            scenario.onActivity { revealMillis.floatValue = 60f }
            awaitFrames(scenario)
            tap(rect.center.x, rect.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Fading origin chrome must not fire clicks", 0, chromeClicks.get())
            assertEquals("Fading origin chrome must block underlying taps", 0, detailsClicks.get())

            // Settled on Details (revealMillis = 450f -> alpha = 0f): unplaced -> Details receives taps!
            scenario.onActivity { revealMillis.floatValue = GlassDetailsMotion.OpenMillis.toFloat() }
            awaitFrames(scenario)
            tap(rect.center.x, rect.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Hidden origin chrome must let taps reach Details", 1, detailsClicks.get())
            assertEquals("Hidden origin chrome must not fire clicks", 0, chromeClicks.get())

            // Returning (revealMillis = 60f -> alpha = 0.5f): re-placed without remounting, still suppresses clicks.
            scenario.onActivity { revealMillis.floatValue = 60f }
            awaitFrames(scenario)
            assertEquals("Origin chrome must stay mounted without remounting", 1, chromeMountCount.get())
            tap(rect.center.x, rect.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Returning origin chrome must suppress clicks during fade", 0, chromeClicks.get())
            assertEquals("Returning origin chrome must block underlying taps", 1, detailsClicks.get())

            // Settled back on list (active = false): origin chrome accepts clicks normally.
            scenario.onActivity { active = false }
            awaitFrames(scenario)
            tap(rect.center.x, rect.center.y)
            instrumentation.waitForIdleSync()
            assertEquals("Settled origin chrome must accept clicks", 1, chromeClicks.get())
            assertEquals("Origin chrome still mounted only once", 1, chromeMountCount.get())
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 31)
    fun returnBackdropCrossfadesMonotonicallyWithoutDarkDipWhileOpenStaysOpaque() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val revealMillis = mutableFloatStateOf(GlassDetailsMotion.OpenMillis.toFloat())
        var returning by mutableStateOf(true)
        val boxBounds = AtomicReference<Rect>()
        val host = requireNotNull(
            GlassDetailsMotion.create(
                style = InterfaceStyle.IOS,
                preference = ListToDetailsTransition.HERO_EXPAND,
                reduced = false,
                animatorScale = 1f,
                speedPercent = 100,
            ),
        )

        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val reveal = remember(host) { DetailsReveal(revealMillis, host) { returning } }
                        CompositionLocalProvider(LocalDetailsReveal provides reveal) {
                            Box(
                                modifier = Modifier
                                    .size(200.dp)
                                    .background(Color.White)
                                    .onGloballyPositioned { boxBounds.set(it.boundsInWindow()) },
                            ) {
                                // Mirrors DetailsScreen: dimOrigin scrim behind Artwork backdrop.
                                Box(Modifier.matchParentSize().dimOrigin(reveal).background(Color.Black))
                                Box(
                                    Modifier
                                        .matchParentSize()
                                        .detailsReveal(RevealGroup.Artwork)
                                        .background(Color(0xFF404040)),
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val rect = awaitRect(boxBounds)

            fun sampleCenterLuma(): Float {
                val bitmap = captureWindow(scenario)
                try {
                    val x = rect.center.x.toInt().coerceIn(0, bitmap.width - 1)
                    val y = rect.center.y.toInt().coerceIn(0, bitmap.height - 1)
                    val pixel = bitmap.getPixel(x, y)
                    return (
                        android.graphics.Color.red(pixel) * 0.299f +
                            android.graphics.Color.green(pixel) * 0.587f +
                            android.graphics.Color.blue(pixel) * 0.114f
                        ) / 255f
                } finally {
                    bitmap.recycle()
                }
            }

            // On Back: settled dark grey (0.25) -> smoothly rises with NO dark dip toward white (1.0).
            val samples = listOf(450f, 337.5f, 225f, 112.5f, 0f).map { ms ->
                scenario.onActivity {
                    returning = true
                    revealMillis.floatValue = ms
                }
                awaitFrames(scenario)
                sampleCenterLuma()
            }
            for (i in 1 until samples.size) {
                assertTrue(
                    "Back backdrop luminance must rise monotonically without a dark dip: $samples",
                    samples[i] > samples[i - 1] + 0.05f,
                )
            }
            assertTrue("Mid-Back should already reveal the bright origin list: $samples", samples[2] in 0.50f..0.85f)

            // On Open: at millis = 225f, Artwork is already 100% opaque (forward reveal unchanged).
            scenario.onActivity {
                returning = false
                revealMillis.floatValue = 225f
            }
            awaitFrames(scenario)
            val openMidLuma = sampleCenterLuma()
            assertTrue(
                "Open at 225ms must keep Artwork opaque (expected < 0.35, got $openMidLuma)",
                openMidLuma < 0.35f,
            )
        }
    }

    // Compose exposes the Back label and its clickable parent as separate nodes.
    // Match the action at the button's screen coordinates, including an offset window.
    private fun hasBackAction(toolbar: Rect): Boolean? {
        val bounds = android.graphics.Rect()
        fun hasAction(node: AccessibilityNodeInfo): Boolean {
            if (node.isVisibleToUser && node.isClickable) {
                node.getBoundsInScreen(bounds)
                if (bounds.contains(toolbar.center.x.toInt(), toolbar.center.y.toInt())) return true
            }
            return (0 until node.childCount).any { node.getChild(it)?.let(::hasAction) == true }
        }
        // A missing window while UiAutomation reconnects is inconclusive.
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow ?: return null
        if (root.packageName != InstrumentationRegistry.getInstrumentation().targetContext.packageName) return null
        return hasAction(root)
    }

    private fun awaitFrames(scenario: ActivityScenario<IdleProbeActivity>) {
        val drawn = CountDownLatch(1)
        scenario.onActivity {
            val view = it.window.decorView
            view.postOnAnimation { view.postOnAnimation { drawn.countDown() } }
        }
        assertTrue("Timed out waiting for frames", drawn.await(5, TimeUnit.SECONDS))
    }

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(16L)
        }
        error("Timed out waiting for $description")
    }

    private fun awaitRect(ref: AtomicReference<Rect>): Rect {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (ref.get() == null && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(16L)
        }
        return requireNotNull(ref.get()) { "Timed out waiting for laid-out bounds" }
    }

    private fun captureWindow(scenario: ActivityScenario<IdleProbeActivity>): Bitmap {
        val copied = CountDownLatch(1)
        val frame = AtomicReference<Bitmap>()
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(
                activity.window,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) frame.set(bitmap)
                    copied.countDown()
                },
                Handler(Looper.getMainLooper()),
            )
        }
        assertTrue("PixelCopy timed out", copied.await(5, TimeUnit.SECONDS))
        return requireNotNull(frame.get()) { "PixelCopy failed" }
    }

    private fun tap(x: Float, y: Float) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, x, y, 0)
        try {
            instrumentation.sendPointerSync(down)
            SystemClock.sleep(40L)
            instrumentation.sendPointerSync(up)
            instrumentation.waitForIdleSync()
        } finally {
            down.recycle()
            up.recycle()
        }
    }
}
