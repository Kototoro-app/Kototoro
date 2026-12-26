package org.skepsun.kototoro.main.ui.navigation3

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.runtime.serialization.NavKeySerializer
import androidx.savedstate.SavedState
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import org.skepsun.kototoro.core.edition.EditionProfile

@Stable
class MainNavState internal constructor(
    private val readSelectedTopLevel: () -> TopLevelNavKey,
    private val writeSelectedTopLevel: (TopLevelNavKey) -> Unit,
    private val stacks: Map<TopLevelNavKey, NavBackStack<MainNavKey>>,
) {
    val selectedTopLevel: TopLevelNavKey
        get() = readSelectedTopLevel()

    fun navigateTopLevel(key: TopLevelNavKey) {
        writeSelectedTopLevel(key)
    }

    fun replaceCurrentStack(keys: List<MainNavKey>) {
        replaceStack(selectedTopLevel, keys)
    }

    fun replaceStack(key: TopLevelNavKey, keys: List<MainNavKey>) {
        val stack = stackFor(key)
        stack.clear()
        stack.addAll(keys)
    }

    fun stacksSnapshot(): Map<TopLevelNavKey, List<MainNavKey>> = stacks.mapValues { (_, stack) -> stack.toList() }

    fun isInitialState(initialTopLevel: TopLevelNavKey): Boolean {
        return selectedTopLevel == initialTopLevel && stacks.all { (key, stack) -> stack.toList() == listOf(key) }
    }

    fun push(key: MainNavKey) {
        val stack = currentStack()
        if (stack.lastOrNull() != key) {
            stack.add(key)
        }
    }

    fun pop(): Boolean {
        val stack = currentStack()
        if (stack.size <= 1) {
            return false
        }
        stack.removeAt(stack.lastIndex)
        return true
    }

    /**
     * Mirrors the single-instance search destination: replaces the last
     * [SearchNavKey] on the current stack if present, otherwise appends it.
     */
    fun pushOrReplaceCurrentTopSearch(key: SearchNavKey) {
        val stack = currentStack()
        val current = stack.toMutableList()
        val lastSearchIndex = current.indexOfLast { it is SearchNavKey }
        if (lastSearchIndex >= 0) {
            current[lastSearchIndex] = key
        } else {
            current.add(key)
        }
        stack.clear()
        stack.addAll(current)
    }

    fun stackFor(key: TopLevelNavKey): NavBackStack<MainNavKey> = stacks.getValue(key)

    fun currentStack(): NavBackStack<MainNavKey> = stacks.getValue(selectedTopLevel)
}

internal fun encodeTopLevelNavKey(key: TopLevelNavKey): String = when (key) {
    HomeNavKey -> "home"
    HistoryNavKey -> "history"
    FavoritesNavKey -> "favorites"
    ExploreNavKey -> "explore"
    DiscoverNavKey -> "discover"
    FeedNavKey -> "feed"
    LocalNavKey -> "local"
    SuggestionsNavKey -> "suggestions"
    BookmarksNavKey -> "bookmarks"
    UpdatedNavKey -> "updated"
    RecordsNavKey -> "records"
    SettingsNavKey -> "settings"
}

internal fun decodeTopLevelNavKey(value: String): TopLevelNavKey? = when (value) {
    "home" -> HomeNavKey
    "history" -> HistoryNavKey
    "favorites" -> FavoritesNavKey
    "explore" -> ExploreNavKey
    "discover" -> DiscoverNavKey
    "feed" -> FeedNavKey
    "local" -> LocalNavKey
    "suggestions" -> SuggestionsNavKey
    "bookmarks" -> BookmarksNavKey
    "updated" -> UpdatedNavKey
    "records" -> RecordsNavKey
    "settings" -> SettingsNavKey
    else -> null
}

private val navBackStackSerializer = NavBackStackSerializer(NavKeySerializer<MainNavKey>())

private val mainNavStateSaver = listSaver<MainNavState, Any>(
    save = { state ->
        listOf<Any>(encodeTopLevelNavKey(state.selectedTopLevel)) +
            allTopLevelNavKeys.map { encodeToSavedState(navBackStackSerializer, state.stackFor(it)) }
    },
    restore = { saved ->
        val fallbackTopLevel = if (EditionProfile.isPure) ExploreNavKey else HomeNavKey
        mainNavStateOf(decodeTopLevelNavKey(saved.first() as String) ?: fallbackTopLevel) { key ->
            (saved.getOrNull(allTopLevelNavKeys.indexOf(key) + 1) as? SavedState)
                ?.let { decodeFromSavedState(navBackStackSerializer, it) }
        }
    },
)

private fun mainNavStateOf(
    selectedTopLevel: TopLevelNavKey,
    restoredStack: (TopLevelNavKey) -> NavBackStack<MainNavKey>? = { null },
): MainNavState {
    val selectedTopLevelState = mutableStateOf(selectedTopLevel)
    return MainNavState(
        readSelectedTopLevel = { selectedTopLevelState.value },
        writeSelectedTopLevel = { selectedTopLevelState.value = it },
        stacks = allTopLevelNavKeys.associateWith { key -> restoredStack(key) ?: NavBackStack(key) },
    )
}

/**
 * Saved as one value. The shell holds a state for every Space, and a `rememberNavBackStack` per tab cost thirty saver
 * and registry lookups each time the shell recomposed.
 */
@Composable
fun rememberMainNavState(
    initialTopLevel: TopLevelNavKey,
): MainNavState = rememberSaveable(saver = mainNavStateSaver) { mainNavStateOf(initialTopLevel) }
