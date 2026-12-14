package org.skepsun.kototoro.core.library

import android.content.Context
import android.net.Network
import android.os.Build
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** One foreground reconnect. Caller chooses a local network and an already paired peer. */
internal class AndroidLanPairedProgress(
    context: Context,
    network: Network,
    private val library: LibraryLanProgressSync,
    private val enabledOnlineSources: suspend () -> Set<String>,
) {
    private val discovery = AndroidLanDiscovery(context, network, pairedSync = true)
    private val appContext = context.applicationContext
    private val active = Mutex()

    suspend fun listen(peerPin: String, publish: (address: String, port: Int) -> Unit): LanProgressImportResult =
        once(peerPin) { trust ->
            withLanResource(discovery::bindListener) { bound ->
                val server = requireNotNull(bound)
                server.soTimeout = 500
                publish(requireNotNull(server.inetAddress.hostAddress), server.localPort)
                coroutineScope {
                    val registration = if (Build.VERSION.SDK_INT >= 34) launch {
                        // NSD may be unavailable. Always keep the explicit numeric endpoint usable.
                        discovery.advertise(trust.syncHint(peerPin), server).catch { error ->
                            if (error !is IOException && error !is SecurityException && error !is IllegalStateException) throw error
                        }.collect()
                    } else null
                    try {
                        acceptProgress(trust, peerPin, server)
                    } finally {
                        registration?.cancel()
                    }
                }
            }
        }

    private suspend fun acceptProgress(trust: AndroidLanTrust, peerPin: String, server: java.net.ServerSocket): LanProgressImportResult {
        var report: LanProgressImportResult? = null
        while (report == null) {
            check(withContext(Dispatchers.IO) { trust.isPaired(peerPin) }) { "Peer is no longer paired" }
            report = withLanResource({
                try { server.accept() } catch (_: SocketTimeoutException) { null }
            }) { socket ->
                if (socket == null || !discovery.allowsPeer(socket.inetAddress)) {
                    null
                } else {
                    acceptAuthenticatedOrNull {
                        trust.exchangeProgress(socket, peerPin, false, library, enabledOnlineSources)
                    }
                }
            }
        }
        return report
    }

    /** A matching public hint narrows the candidate list; pinned TLS authenticates the peer. */
    suspend fun findAndConnect(peerPin: String): LanProgressImportResult = once(peerPin) { trust ->
        check(Build.VERSION.SDK_INT >= 34)
        var found = emptyList<AndroidLanDiscovery.Candidate>()
        withTimeoutOrNull(2_500) { discovery.browse().collect { found = it } }
        val candidates = found
        if (candidates.size !in 1..8) throw NearbySyncUnavailable()
        val endpoint = coroutineScope {
            candidates.map { candidate ->
                async {
                    try {
                        withTimeoutOrNull(3_000) { discovery.resolve(candidate) }
                            ?.takeIf { trust.matchesSyncHint(it.invitationId, peerPin) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll().filterNotNull().singleOrNull()
        } ?: throw NearbySyncUnavailable()
        withLanResource({ discovery.connect(endpoint) }) { opened ->
            val socket = requireNotNull(opened)
            if (!discovery.allowsPeer(socket.inetAddress)) throw IOException("The local network changed")
            trust.exchangeProgress(socket, peerPin, true, library, enabledOnlineSources)
        }
    }

    suspend fun connect(peerPin: String, host: String, port: Int): LanProgressImportResult =
        once(peerPin) { trust ->
            withLanResource({ discovery.connectPaired(host, port) }) { connected ->
                val socket = requireNotNull(connected)
                if (!discovery.allowsPeer(socket.inetAddress)) throw IOException("The local network changed")
                trust.exchangeProgress(socket, peerPin, true, library, enabledOnlineSources)
            }
        }

    private suspend fun once(
        peerPin: String,
        operation: suspend (AndroidLanTrust) -> LanProgressImportResult,
    ): LanProgressImportResult {
        check(active.tryLock()) { "Another LAN data operation is active" }
        try {
            return withTimeout(90_000) {
                val trust = withContext(Dispatchers.IO) {
                    AndroidLanTrust(appContext).also { check(it.isPaired(peerPin)) { "No existing LAN grant" } }
                }
                operation(trust)
            }
        } finally {
            active.unlock()
        }
    }
}
