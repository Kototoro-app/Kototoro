package org.skepsun.kototoro.core.library

import android.content.Context
import android.net.Network
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** One foreground manual reconnect. Caller chooses a local network and an already paired peer. */
internal class AndroidLanPairedProgress(
    context: Context,
    network: Network,
    private val library: LibraryLanProgressSync,
    private val enabledOnlineSources: suspend () -> Set<String>,
) {
    private val discovery = AndroidLanDiscovery(context, network)
    private val appContext = context.applicationContext
    private val active = Mutex()

    suspend fun listen(peerPin: String, publish: (address: String, port: Int) -> Unit): LanProgressImportResult =
        once(peerPin) { trust ->
            withLanResource(discovery::bindListener) { bound ->
                val server = requireNotNull(bound)
                server.soTimeout = 500
                publish(requireNotNull(server.inetAddress.hostAddress), server.localPort)
                var report: LanProgressImportResult? = null
                while (report == null) {
                    check(withContext(Dispatchers.IO) { trust.isPaired(peerPin) }) { "Peer is no longer paired" }
                    report = withLanResource({
                        try { server.accept() } catch (_: SocketTimeoutException) { null }
                    }) { socket ->
                        if (socket == null || !discovery.allowsPeer(socket.inetAddress)) {
                            null
                        } else {
                            trust.exchangeProgress(socket, peerPin, false, library, enabledOnlineSources)
                        }
                    }
                }
                report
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
