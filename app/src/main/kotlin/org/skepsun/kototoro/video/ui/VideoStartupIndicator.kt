package org.skepsun.kototoro.video.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Main-thread only. The first playable link can arrive before the resolver finishes listing mirrors. */
internal class VideoStartupIndicator(private val show: (Boolean) -> Unit) {
    private var resolver: Any? = null
    private var preparing = false
    private var started = false

    fun launchResolution(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Job = scope.launch {
        if (started) return@launch block()
        val token = Any()
        resolver = token
        show(true)
        try {
            block()
        } finally {
            // A nested resolver or a media request may already own the indicator.
            if (resolver === token) {
                resolver = null
                show(preparing)
            }
        }
    }

    fun load(request: () -> Unit) {
        if (started) return request()
        resolver = null
        preparing = true
        show(true)
        try {
            request()
        } catch (error: Throwable) {
            finishLoad()
            throw error
        }
    }

    fun finishLoad(ready: Boolean = false) {
        if (!preparing) return
        preparing = false
        started = ready
        show(!started && resolver != null)
    }
}
