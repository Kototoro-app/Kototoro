package org.skepsun.kototoro.extensions.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Holds back the package-broadcast reloads of every extension runtime while a batch update runs.
 *
 * A reload re-creates the class loader of every installed extension of that ecosystem, and each updated
 * package fires two or three package broadcasts, so updating 300 extensions one by one used to load
 * ~300 APKs a few times per package and froze the app (#778). The batch holds the gate, and whoever
 * releases it reloads once.
 */
object ExternalExtensionReloadGate {

    private val holds = MutableStateFlow(0)
    private val forcedReloadsMutable = MutableStateFlow(0)

    /** Bumped by [release] when the releaser asks the runtimes to reload on its behalf. */
    val forcedReloads: StateFlow<Int> = forcedReloadsMutable.asStateFlow()

    fun hold() {
        holds.update { it + 1 }
    }

    /** [requestReload] for a releaser that cannot reload itself any more (e.g. a cleared ViewModel). */
    fun release(requestReload: Boolean = false) {
        holds.update { (it - 1).coerceAtLeast(0) }
        if (requestReload) {
            forcedReloadsMutable.update { it + 1 }
        }
    }

    suspend fun awaitOpen() {
        holds.first { it == 0 }
    }
}
