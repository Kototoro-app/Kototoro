@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.ios

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import org.skepsun.kototoro.core.library.LibraryLanProgressSync
import org.skepsun.kototoro.sync.lan.AuthenticatedLanProgressChannel
import org.skepsun.kototoro.sync.lan.LanProgressFrame
import platform.Foundation.NSData
import platform.Foundation.create

/** Success with a null response means an authenticated terminator, never a premature EOF. */
interface IosLanFrameReply {
    fun completed(payload: NSData?)
    fun failed()
}

/** Implement only with a mutually authenticated, approved device connection. */
interface IosLanProgressPipe {
    fun send(payload: NSData?, reply: IosLanFrameReply)
    fun receive(maxPayloadBytes: Int, reply: IosLanFrameReply)
    fun cancel()
}

class IosLanProgressReport internal constructor(
    val changed: Int = 0,
    val skipped: Int = 0,
    val unchanged: Int = 0,
    val unavailableSource: Int = 0,
    val missingWork: Int = 0,
    val ambiguousWork: Int = 0,
    val addedWorks: Int = 0,
)

/** Owns the connection for one exchange against the app's shared Room database. */
class IosLanProgressSync internal constructor(private val library: IosLibrary) {

    @Throws(Exception::class)
    suspend fun exchange(
        pipe: IosLanProgressPipe,
        initiator: Boolean,
        enabledOnlineSources: List<String>,
        sourcesForWorkImport: IosSources? = null,
    ): IosLanProgressReport = try {
        val store = LibraryLanProgressSync(library.database) { name ->
            sourcesForWorkImport?.homepage(name)
        }.forExchange(sourcesForWorkImport != null)
        val storedStates = library.sourceStates()
        val sources = enabledOnlineSources.asSequence()
            .filter { it in library.knownSources && storedStates[it] != false }
            .toSet()
        var report = IosLanProgressReport()
        store.exchange(
            IosLanProgressChannel(pipe), initiator,
            { store.exportBatches(sources) },
            { payloads ->
                val refreshedStates = library.sourceStates()
                val permitted = sources.filterTo(mutableSetOf()) {
                    it in library.knownSources && refreshedStates[it] != false
                }
                val result = store.importBatches(payloads, permitted)
                report = IosLanProgressReport(
                    result.changed, result.skipped, result.unchanged,
                    result.unavailableSource, result.missingWork, result.ambiguousWork, result.addedWorks,
                )
            },
        )
        report
    } finally {
        pipe.cancel()
    }
}

internal class IosLanProgressChannel(private val pipe: IosLanProgressPipe) : AuthenticatedLanProgressChannel {
    override suspend fun send(frame: LanProgressFrame) {
        val bytes = when (frame) {
            LanProgressFrame.End -> null
            is LanProgressFrame.Batch -> frame.payload
        }
        val data = bytes?.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        check(awaitFrame { pipe.send(data, it) } == null)
    }

    override suspend fun receive(maxPayloadBytes: Int): LanProgressFrame {
        val data = awaitFrame { pipe.receive(maxPayloadBytes, it) } ?: return LanProgressFrame.End
        require(data.length in 1uL..maxPayloadBytes.toULong()) { "Invalid iOS LAN frame" }
        val bytes = requireNotNull(data.bytes).readBytes(data.length.toInt())
        return LanProgressFrame.Batch(bytes)
    }

    @OptIn(ExperimentalAtomicApi::class)
    private suspend fun awaitFrame(start: (IosLanFrameReply) -> Unit): NSData? =
        suspendCancellableCoroutine { continuation ->
            val resolved = AtomicBoolean(false)
            continuation.invokeOnCancellation {
                resolved.store(true)
                pipe.cancel()
            }
            val reply = object : IosLanFrameReply {
                override fun completed(payload: NSData?) {
                    if (resolved.compareAndSet(false, true)) continuation.resume(payload)
                }

                override fun failed() {
                    if (resolved.compareAndSet(false, true)) {
                        continuation.resumeWithException(IllegalStateException("The local peer connection closed"))
                    }
                }
            }
            if (!resolved.load()) start(reply)
        }
}
