package org.skepsun.kototoro.video.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnlineSubtitleRequestJobTest {
    @Test
    fun immediateFailureClearsBusyState() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var busy = true
            var failed = false
            var owner: Job? = null
            scope.launchOnlineSubtitleRequest(register = { owner = it }) {
                try {
                    throw IllegalStateException("Provider rejected before suspension")
                } catch (_: IllegalStateException) {
                    failed = true
                } finally {
                    if (owner === currentCoroutineContext().job) busy = false
                }
            }
            assertTrue(failed)
            assertTrue(owner?.isCompleted == true)
            assertFalse(busy)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun immediateSuccessClearsBusyState() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var busy = true
            var owner: Job? = null
            scope.launchOnlineSubtitleRequest(register = { owner = it }) {
                try {
                    // A provider or picker may complete without suspending.
                } finally {
                    if (owner === currentCoroutineContext().job) busy = false
                }
            }
            assertTrue(owner?.isCompleted == true)
            assertFalse(busy)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun replacedRequestCannotClearNewBusyState() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var busy = true
            var owner: Job? = null
            val previous = CompletableDeferred<Unit>()
            val current = CompletableDeferred<Unit>()
            scope.launchOnlineSubtitleRequest(register = { owner = it }) {
                try {
                    previous.await()
                } finally {
                    if (owner === currentCoroutineContext().job) busy = false
                }
            }
            val oldJob = requireNotNull(owner)
            scope.launchOnlineSubtitleRequest(register = { owner = it }) {
                try {
                    current.await()
                } finally {
                    if (owner === currentCoroutineContext().job) busy = false
                }
            }
            previous.complete(Unit)
            oldJob.join()
            assertTrue(busy)
            current.complete(Unit)
            requireNotNull(owner).join()
            assertFalse(busy)
        } finally {
            scope.cancel()
        }
    }
}
