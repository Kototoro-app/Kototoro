package org.skepsun.kototoro.core.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.Inet4Address
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidLanDiscoveryTest {
    @Test
    fun advertiseDiscoverAndRejectSelfOnSelectedNetwork() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        val (discovery, manager, network) = selectedDiscovery()
        val host = checkNotNull(manager.getLinkProperties(network)?.linkAddresses?.map { it.address }
            ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress })
        val id = "0".repeat(32)
        assertNull(discovery.manual(id, "localhost", 4484))
        assertNull(discovery.manual(id, "8.8.8.8", 4484))
        assertNull(discovery.manual(id, host.hostAddress.orEmpty(), 4484))
        ServerSocket(0, 1, host).use { listener ->
            withTimeout(20_000) {
                val registration = kotlinx.coroutines.CompletableDeferred<String>()
                val advertiser = launch(start = CoroutineStart.UNDISPATCHED) {
                    discovery.advertise(id, listener).collect { registration.complete(it) }
                }
                try {
                    val serviceName = registration.await()
                    val found = async {
                        discovery.browse().first { row -> row.any { it.service.serviceName == serviceName } }
                            .single { it.service.serviceName == serviceName }
                    }.await()
                    assertEquals(network, found.service.network)
                    assertNull(withTimeoutOrNull(1_500) { discovery.resolve(found) })
                } finally {
                    advertiser.cancelAndJoin()
                }
            }
        }
    }
    /** Optional Android emulator -> synthetic Windows loopback fixture. Not a LAN PAKE exchange. */
    @Test
    fun manualConnectBindsEmulatorNetwork() {
        val port = InstrumentationRegistry.getArguments().getString("lanManualFixturePort")?.toIntOrNull()
        assumeTrue(port != null)
        val (discovery) = selectedDiscovery()
        val endpoint = checkNotNull(discovery.manual("1".repeat(32), "10.0.2.2", checkNotNull(port)))
        discovery.connect(endpoint).use { socket ->
            socket.soTimeout = 3_000
            socket.getOutputStream().write(47)
            assertEquals(48, socket.getInputStream().read())
        }
    }

    private fun selectedDiscovery(): Triple<AndroidLanDiscovery, ConnectivityManager, android.net.Network> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
        val network = checkNotNull(manager.allNetworks.firstOrNull {
            val caps = manager.getNetworkCapabilities(it) ?: return@firstOrNull false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }) { "Fixture requires a Wi-Fi or wired test network" }
        return Triple(AndroidLanDiscovery(context, network), manager, network)
    }
}
