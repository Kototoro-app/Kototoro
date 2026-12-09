package org.skepsun.kototoro.extensions.runtime

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.mihon.compat.MihonRequestContext
import org.skepsun.kototoro.mihon.compat.MihonSourceAddressOverride
import org.skepsun.kototoro.parsers.model.ContentSource

class ExternalExtensionManagerRuntime<ResultT, SuccessT, ErrorT, SourceT, WrappedSourceT>(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ecosystem: String = "external",
) {

    private val _installedExtensions = MutableStateFlow<List<SuccessT>>(emptyList())
    val installedExtensions: StateFlow<List<SuccessT>> = _installedExtensions.asStateFlow()

    private val _failedExtensions = MutableStateFlow<List<ErrorT>>(emptyList())
    val failedExtensions: StateFlow<List<ErrorT>> = _failedExtensions.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val loadMutex = Mutex()

    @Volatile
    private var sourceSnapshot = SourceSnapshot<SourceT, WrappedSourceT>()

    @Volatile
    private var isPackageObserverRegistered = false

    fun initialize(loadAction: suspend () -> Unit) {
        registerPackageObserver(loadAction)
        scope.launchInRuntime(loadAction)
    }

    suspend fun loadExtensions(
        loadResults: suspend (Context) -> List<ResultT>,
        processResults: (List<ResultT>) -> ProcessedExternalExtensions<SuccessT, ErrorT, SourceT, WrappedSourceT>,
    ) {
        loadMutex.withLock {
            _isLoading.value = true
            try {
                val loadStartedAt = SystemClock.elapsedRealtime()
                val results = loadResults(context)
                val loadMs = SystemClock.elapsedRealtime() - loadStartedAt
                val processed = processResults(results)
                // A source whose extension was uninstalled must not keep redirecting its host.
                sourceSnapshot.wrappedSourceById.forEach { (id, wrapped) ->
                    if (id !in processed.wrappedSourceById) {
                        (wrapped as? ContentSource)?.let(MihonSourceAddressOverride::forget)
                    }
                }
                sourceSnapshot = SourceSnapshot(
                    sourceById = processed.sourceById,
                    wrappedSourceById = processed.wrappedSourceById,
                )
                // Install stored addresses now: covers and other saved URLs are requested before a
                // source makes its first repository call.
                processed.wrappedSourceById.values.forEach { wrapped ->
                    (wrapped as? ContentSource)?.let { source ->
                        MihonRequestContext.onSourceRegistered?.let { install -> runCatching { install(source) } }
                    }
                }
                _installedExtensions.value = processed.successful
                _failedExtensions.value = processed.failed
                _changes.value++
                Log.i(
                    "ExtensionRuntime",
                    "$ecosystem results=${results.size} load_ms=$loadMs " +
                        "total_ms=${SystemClock.elapsedRealtime() - loadStartedAt}",
                )
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun getInstalledExtensions(): List<SuccessT> = installedExtensions.value

    fun getSourceById(sourceId: Long): SourceT? = sourceSnapshot.sourceById[sourceId]

    fun getWrappedSourceById(sourceId: Long): WrappedSourceT? = sourceSnapshot.wrappedSourceById[sourceId]

    fun getWrappedSources(): List<WrappedSourceT> = sourceSnapshot.wrappedSourceById.values.toList()

    fun getSourceCount(): Int = sourceSnapshot.sourceById.size

    fun hasExtensions(): Boolean = installedExtensions.value.isNotEmpty()

    private fun registerPackageObserver(loadAction: suspend () -> Unit) {
        if (isPackageObserverRegistered) return
        // Broadcasts only request a reload: requests that arrive while one is pending (a burst of
        // package events, or a batch update holding ExternalExtensionReloadGate) fold into one.
        val reloadRequests = Channel<Unit>(Channel.CONFLATED)
        registerExternalExtensionPackageObserver(context) {
            reloadRequests.trySend(Unit)
        }
        scope.launch {
            ExternalExtensionReloadGate.forcedReloads.drop(1).collect {
                reloadRequests.trySend(Unit)
            }
        }
        scope.launch {
            for (request in reloadRequests) {
                delay(PACKAGE_RELOAD_DEBOUNCE_MS)
                ExternalExtensionReloadGate.awaitOpen()
                reloadRequests.tryReceive()
                runCatching { loadAction() }
                    .onFailure { Log.e("ExtensionRuntime", "$ecosystem package reload failed", it) }
            }
        }
        isPackageObserverRegistered = true
    }

    private fun CoroutineScope.launchInRuntime(loadAction: suspend () -> Unit) {
        launch {
            loadAction()
        }
    }

    private companion object {
        const val PACKAGE_RELOAD_DEBOUNCE_MS = 1_000L
    }

    private data class SourceSnapshot<SourceT, WrappedSourceT>(
        val sourceById: Map<Long, SourceT> = emptyMap(),
        val wrappedSourceById: Map<Long, WrappedSourceT> = emptyMap(),
    )
}
