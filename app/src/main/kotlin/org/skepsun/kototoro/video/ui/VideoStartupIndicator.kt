package org.skepsun.kototoro.video.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Main-thread only. The first playable link can arrive before the resolver finishes listing mirrors. */
internal class VideoStartupIndicator(private val show: (Boolean) -> Unit) {
    private var resolver: Any? = null
    private var preparing = false
    private var started = false
    private var buffering = false

    fun setBuffering(value: Boolean) {
        if (buffering == value) return
        buffering = value
        updateVisibility()
    }

    private fun updateVisibility() = show(buffering || preparing || (!started && resolver != null))

    fun launchResolution(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Job = scope.launch {
        if (started) return@launch block()
        val token = Any()
        resolver = token
        updateVisibility()
        try {
            block()
        } finally {
            // A nested resolver or a media request may already own the indicator.
            if (resolver === token) {
                resolver = null
                updateVisibility()
            }
        }
    }

    fun load(request: () -> Unit) {
        if (started) return request()
        resolver = null
        preparing = true
        updateVisibility()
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
        updateVisibility()
    }
}
