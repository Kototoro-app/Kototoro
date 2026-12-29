package org.skepsun.kototoro.main.ui.navigation3

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Transition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.metadata
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SceneDecoratorStrategy
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.navigation3.ui.defaultPopTransitionSpec
import androidx.navigation3.ui.defaultPredictivePopTransitionSpec
import androidx.navigation3.ui.defaultTransitionSpec
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.LocalReturnCoverMillis
import org.skepsun.kototoro.core.ui.compose.NextFrameOnReturn
import org.skepsun.kototoro.main.ui.compose.MainNavigationMotion

/**
 * Renders the selected top-level tab's full back stack with a single [NavDisplay].
 *
 * The innermost entry of the selected tab's stack is shown as the current scene:
 * a [TopLevelNavKey] renders the tab content, while a [DetailsNavKey],
 * [ContentListNavKey] or [SearchNavKey] on top renders the immersive destination
 * (details / source list / search) over the tab.
 *
 * Navigation-3 shared-element semantics are used for the hero transition: every
 * entry's content receives `LocalNavAnimatedVisibilityScope` = the NavDisplay's
 * inner `AnimatedContent` scope (`LocalNavAnimatedContentScope`), so both the
 * leaving list scene and the entering details scene register their shared bounds
 * against the same active scene transition and the cover hero animates.
 *
 * Scene motion is owned by [KototoroMotionCatalog]: the global [NavDisplay]
 * defaults (FadeThrough for tab / space switches) and the per-entry
 * [NavDisplay.TransitionKey] metadata overrides (content list / details /
 * search). See docs/architecture/navigation3-motion-system.md.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainTopLevelNavDisplay(
    navState: MainNavState,
    modifier: Modifier = Modifier,
    sharedTransitionScope: SharedTransitionScope? = null,
    detailsTransitionStyle: ListToDetailsTransition = ListToDetailsTransition.HERO_EXPAND,
    renderEntry: @Composable (MainNavKey) -> Unit,
) {
    val viewModelStoreOwner = checkNotNull(LocalViewModelStoreOwner.current) {
        "MainTopLevelNavDisplay requires a ViewModelStoreOwner"
    }
    val saveableStateHolder = rememberSaveableStateHolder()
    val glassMotion = LocalGlassDetailsMotion.current
    val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
    val currentRenderEntry = rememberUpdatedState(renderEntry)
    val saveableDecorator = rememberSaveableStateHolderNavEntryDecorator<MainNavKey>(saveableStateHolder)
    val viewModelStoreDecorator = rememberViewModelStoreNavEntryDecorator<MainNavKey>(viewModelStoreOwner)
    val entryDecorators = remember(saveableDecorator, viewModelStoreDecorator) {
        listOf(saveableDecorator, viewModelStoreDecorator)
    }
    val front = remember { FrontPage() }
    // Reduced visual effects take the shared elements away.
    val detailsCoverMillis = if (sharedTransitionScope == null) 0 else {
        detailsCoverMillis(detailsTransitionStyle, glassMotion, isPureEdition)
    }
    // Decorate each top-level stack independently so switching tabs does not clear its state.
    val decoratedEntriesByTopLevel: Map<TopLevelNavKey, List<NavEntry<MainNavKey>>> = allTopLevelNavKeys.associateWith { key ->
        val backStack: List<MainNavKey> = navState.stackFor(key).toList()
        rememberDecoratedNavEntries(
            backStack = backStack,
            entryDecorators = entryDecorators,
            entryProvider = { entryKey ->
                // The navigation relation is (previous top of stack, new top of stack).
                val prev = backStack.takeWhile { it != entryKey }.lastOrNull()
                navEntry(
                    key = entryKey,
                    prev = prev,
                    detailsTransitionStyle = detailsTransitionStyle,
                    glassMotion = glassMotion,
                    isPureEdition = isPureEdition,
                    front = front,
                    detailsCoverMillis = detailsCoverMillis,
                    isCovered = {
                        val stack = navState.stackFor(key)
                        navState.selectedTopLevel != key || (stack.lastOrNull() != entryKey && entryKey in stack)
                    },
                    renderEntry = { key -> currentRenderEntry.value(key) },
                )
            },
        )
    }
    val sceneStrategies: List<SceneStrategy<MainNavKey>> = listOf(
        remember { SinglePaneSceneStrategy<MainNavKey>() },
    )
    // Global default: sibling / space switches cross-fade in Standard and use Navigation 3's
    // built-in default transitions in Pure.
    val fadeThrough = remember { KototoroMotionCatalog.preset(KototoroMotion.FadeThrough) }
    NavDisplay(
        entries = decoratedEntriesByTopLevel.getValue(navState.selectedTopLevel),
        modifier = modifier,
        contentAlignment = Alignment.TopStart,
        sceneStrategies = sceneStrategies,
        sceneDecoratorStrategies = emptyList<SceneDecoratorStrategy<MainNavKey>>(),
        sharedTransitionScope = if (isPureEdition) null else sharedTransitionScope,
        transitionSpec = if (isPureEdition) defaultTransitionSpec() else {
            { fadeThrough.enter(this) }
        },
        popTransitionSpec = if (isPureEdition) defaultPopTransitionSpec() else {
            { fadeThrough.pop(this) }
        },
        predictivePopTransitionSpec = if (isPureEdition) defaultPredictivePopTransitionSpec() else {
            { progress -> fadeThrough.predictivePop(this, progress) }
        },
        onBack = { navState.pop() },
    )
}

private fun navEntry(
    key: MainNavKey,
    prev: MainNavKey?,
    detailsTransitionStyle: ListToDetailsTransition,
    glassMotion: GlassDetailsMotion?,
    isPureEdition: Boolean,
    front: FrontPage,
    detailsCoverMillis: Int,
    isCovered: () -> Boolean,
    renderEntry: @Composable (MainNavKey) -> Unit = {},
): NavEntry<MainNavKey> {
    return NavEntry(
        key = key,
        metadata = transitionMetadata(key, prev, detailsTransitionStyle, glassMotion, isPureEdition),
    ) { entryKey ->
        val scope = LocalNavAnimatedContentScope.current
        val motion = LocalGlassDetailsMotion.current
        // A source list or search opened *from* details owns that transition.
        // Only run a reveal for the original push and its corresponding pop.
        val entryMotion = if (entryKey is DetailsNavKey && motion != null) {
            val shown = rememberSaveable { mutableStateOf(false) }
            val state = scope.transition.currentState
            if (!shown.value && state == EnterExitState.Visible) SideEffect { shown.value = true }
            motion.takeIf { shouldRevealDetails(isCovered(), shown.value, state) }
        } else motion
        // Asked before this page itself becomes the one in front.
        val coverMillis = remember { if (front.isDetailsFrom(entryKey)) detailsCoverMillis else 0 }
        NoteFrontPage(front, entryKey, prev, scope.transition)
        CompositionLocalProvider(
            LocalNavAnimatedVisibilityScope provides scope,
            LocalReturnCoverMillis provides coverMillis,
            LocalGlassDetailsMotion provides entryMotion,
        ) {
            NextFrameOnReturn { renderEntry(entryKey) }
        }
    }
}

/** The page in front and the one it was opened from. A page that comes back finds here which one leaves. */
internal class FrontPage {
    private var key: MainNavKey? = null
    private var openedFrom: MainNavKey? = null

    fun set(key: MainNavKey, openedFrom: MainNavKey?) {
        this.key = key
        this.openedFrom = openedFrom
    }

    fun isDetailsFrom(page: MainNavKey): Boolean = key is DetailsNavKey && openedFrom == page
}

// The target also changes with a predictive Back, and changes back when the gesture is cancelled.
@Composable
private fun NoteFrontPage(
    front: FrontPage,
    key: MainNavKey,
    openedFrom: MainNavKey?,
    transition: Transition<EnterExitState>,
) {
    if (transition.targetState == EnterExitState.Visible) SideEffect { front.set(key, openedFrom) }
}

/**
 * How long details stay in front of the page they came from. The page turn moves the two side by side, and Pure
 * cross-fades them.
 */
internal fun detailsCoverMillis(
    style: ListToDetailsTransition,
    glassMotion: GlassDetailsMotion?,
    isPureEdition: Boolean,
): Int = when {
    isPureEdition -> 0
    glassMotion != null -> if (glassMotion.reduced) 0 else glassMotion.returnDuration
    style == ListToDetailsTransition.LEGACY_SLIDE -> 0
    else -> MainNavigationMotion.HeroMillis
}

internal fun shouldRevealDetails(covered: Boolean, shown: Boolean, state: EnterExitState): Boolean =
    !covered && !(shown && state == EnterExitState.PreEnter)

// Before the first details frame there is no reveal clock. Only bridge that gap when
// the list was actually on screen. Restoring details from search or a source has no clock either.
@Composable
internal fun rememberDirectDetailsPushPending(navState: MainNavState, hasScene: Boolean): Boolean {
    val stack = navState.currentStack()
    val current = stack.lastOrNull()
    val origin = remember(navState) { mutableStateOf<TopLevelNavKey?>(null) }
    val pending = !hasScene && current is DetailsNavKey && stack.size == 2 && stack.first() == origin.value
    if (!pending) SideEffect { origin.value = current as? TopLevelNavKey }
    return pending
}

/**
 * Navigation-relation -> scene metadata. Top-level / sibling entries fade through
 * (also the NavDisplay default); source lists use Hierarchical; search uses the
 * Z-axis workspace; details use HeroExpand by default, or the selectable legacy
 * full-width page turn when the user opts into it. In Pure, returns null so
 * entries defer to Navigation 3's built-in default transitions.
 */
internal fun resolveNavigationTransitionPreset(
    key: MainNavKey,
    prev: MainNavKey?,
    detailsTransitionStyle: ListToDetailsTransition,
    glassMotion: GlassDetailsMotion?,
    isPureEdition: Boolean,
): KototoroMotionPreset? = when {
    isPureEdition -> null
    key is DetailsNavKey && glassMotion != null -> KototoroMotionCatalog.glassDetails(glassMotion)
    key is DetailsNavKey && detailsTransitionStyle == ListToDetailsTransition.LEGACY_SLIDE -> KototoroMotionCatalog.legacySlide
    else -> KototoroMotionCatalog.preset(KototoroMotionCatalog.forRelation(prev, key))
}

private fun transitionMetadata(
    key: MainNavKey,
    prev: MainNavKey?,
    detailsTransitionStyle: ListToDetailsTransition,
    glassMotion: GlassDetailsMotion?,
    isPureEdition: Boolean,
): Map<String, Any> {
    val preset = resolveNavigationTransitionPreset(
        key = key,
        prev = prev,
        detailsTransitionStyle = detailsTransitionStyle,
        glassMotion = glassMotion,
        isPureEdition = isPureEdition,
    ) ?: return emptyMap()
    return metadata {
        put(NavDisplay.TransitionKey, preset.enter)
        put(NavDisplay.PopTransitionKey, preset.pop)
        put(NavDisplay.PredictivePopTransitionKey, preset.predictivePop)
    }
}
