package org.skepsun.kototoro.core.lnreader

import android.app.ActivityManager
import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.TimeSource
import org.skepsun.kototoro.lnreader.LNReaderResourceBudget
import org.skepsun.kototoro.lnreader.LNReaderResourceLimitException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class LNReaderOperation(val preferredMiB: Int) {
    DECLARATION(64), LIST(96), DETAILS(128), CHAPTER(96),
}

/** Pure, testable admission snapshot; not an estimate that the guest owns all available device memory. */
internal data class LNReaderMemorySnapshot(
    val availableAboveThreshold: Long,
    val javaHeapHeadroom: Long,
    val lowMemory: Boolean,
    val lowRamDevice: Boolean,
)

/**
 * In the staged mode one real runtime excludes other LNReader runtimes; legacy contexts continue to run
 * concurrently when no staged context is active. Waiting is cancellable and bounded. The reservation is owned
 * by the whole repository operation (including fetch cleanup and native close).
 */
internal class LNReaderAdmissionGate(
    private val snapshot: () -> LNReaderMemorySnapshot,
    private val waitMillis: Long = 10_000,
) {
    private var legacyActive = 0
    private var realActive = false

    internal class Lease(
        val budget: LNReaderResourceBudget?,
        private val release: () -> Unit,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        override fun close() {
            if (closed.compareAndSet(false, true)) release()
        }
    }

    @Synchronized
    private fun tryAcquire(real: Boolean, operation: LNReaderOperation): Lease? {
        if (realActive || (real && legacyActive > 0)) return null
        if (!real) {
            legacyActive++
            return Lease(null) { release(false) }
        }
        val admission = budgetFor(operation, snapshot()) ?: throw LNReaderResourceLimitException(
            "Experimental LNReader Cheerio not admitted: insufficient device/heap memory",
        )
        realActive = true
        return Lease(LNReaderResourceBudget(admission)) { release(true) }
    }

    @Synchronized
    private fun release(real: Boolean) {
        if (real) realActive = false else legacyActive--
    }

    suspend fun acquire(real: Boolean, operation: LNReaderOperation): Lease {
        val started = TimeSource.Monotonic.markNow()
        while (true) {
            currentCoroutineContext().ensureActive()
            // No suspending handoff after obtaining the lease: timeout/cancellation cannot discard it.
            tryAcquire(real, operation)?.let { return it }
            if (started.elapsedNow().inWholeMilliseconds >= waitMillis) {
                throw LNReaderResourceLimitException("LNReader runtime is busy; retry the operation")
            }
            delay(50)
        }
    }

    companion object {
        private const val MIB = 1024L * 1024L

        /**
         * Measured allocator sizes motivate tiers, not a global increase. Reserve conservative host-copy headroom
         * (64/96 MiB for the bounded two-response pipeline), plus 64 MiB system margin. Low-RAM or low-memory
         * devices cannot enrol yet. These are staged guardrails, not a proof that Android cannot kill the process.
         */
        fun budgetFor(operation: LNReaderOperation, memory: LNReaderMemorySnapshot): Int? {
            if (memory.lowMemory || memory.lowRamDevice) return null
            return listOf(128, 96, 64).firstOrNull { tier ->
                val host = if (tier == 64) 64L else 96L
                tier <= operation.preferredMiB &&
                    memory.javaHeapHeadroom >= host * MIB &&
                    memory.availableAboveThreshold >= (tier + host + 64L) * MIB
            }
        }
    }
}

internal object LNReaderOperationAdmission {
    // One process-wide gate, shared by all repository instances.
    private var gate: LNReaderAdmissionGate? = null

    @Synchronized
    private fun gateFor(context: Context): LNReaderAdmissionGate = gate ?: LNReaderAdmissionGate({
        val manager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo()
        if (manager == null) LNReaderMemorySnapshot(0, 0, true, true)
        else {
            manager.getMemoryInfo(memory)
            val runtime = Runtime.getRuntime()
            LNReaderMemorySnapshot(
                availableAboveThreshold = (memory.availMem - memory.threshold).coerceAtLeast(0),
                javaHeapHeadroom = (runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())).coerceAtLeast(0),
                lowMemory = memory.lowMemory,
                lowRamDevice = manager.isLowRamDevice,
            )
        }
    }).also { gate = it }

    suspend fun acquire(context: Context, real: Boolean, operation: LNReaderOperation): LNReaderAdmissionGate.Lease =
        gateFor(context.applicationContext).acquire(real, operation)
}
