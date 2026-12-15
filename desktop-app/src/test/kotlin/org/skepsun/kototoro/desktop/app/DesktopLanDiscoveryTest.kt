package org.skepsun.kototoro.desktop.app

import javax.jmdns.ServiceInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.LanNearbySync
import org.skepsun.kototoro.sync.lan.LanPairingDiscovery

class DesktopLanDiscoveryTest {
    private val id = "0123456789abcdef0123456789abcdef"
    private val name = "Kototoro-0123456789ab"
    private val onLink = "192.168.1.14"
    private val target = "peer.local."

    @Test
    fun parsesOnlyAnonymousLocalScopedInvite() {
        val result = candidate()
        assertEquals(id, result?.id)
        assertEquals(onLink, result?.address)
        assertEquals(43820, result?.port)
        assertEquals(id, candidate(instance = "$name (2)")?.id)
        val published = ServiceInfo.create("_kototoro-pair._tcp.local.", name, 43820, 0, 0,
            LanPairingDiscovery.advertisement(id))
        assertEquals(id, candidate(txt = published.textBytes)?.id)
    }

    @Test
    fun syncHintSurvivesDnsSdWithoutExposingAPinOrName() {
        val hint = "00112233445566778a856da94e47c420"
        val instance = "Kototoro-" + hint.take(12)
        val published = ServiceInfo.create(LanNearbySync.SERVICE_TYPE + ".local.", instance, 43820, 0, 0,
            LanPairingDiscovery.advertisement(hint))
        assertEquals(hint, candidate(instance = instance, txt = published.textBytes)?.id)
        assertNull(candidate(instance = instance, txt = published.textBytes, addresses = listOf("8.8.8.8")))
    }

    @Test
    fun rejectsMixedAddressesOffLinkAndUnrelatedInstance() {
        assertNull(candidate(addresses = listOf(onLink, "192.168.1.15")))
        assertNull(candidate(addresses = listOf("203.0.113.25")))
        assertNull(candidate(addresses = emptyList()))
        assertNull(candidate(instance = "Kototoro-123456789abc"))
        assertNull(candidate(server = "external.example.org"))
        assertNull(candidate(server = null))
        assertNull(candidate(port = 0))
    }

    @Test
    fun rejectsDuplicateUnknownInvalidVersionAndTruncatedFields() {
        assertNull(candidate(txt = txt("v=1", "v=1", "id=$id")))
        assertNull(candidate(txt = txt("v=1", "id=$id", "name=private")))
        assertNull(candidate(txt = txt("v=2", "id=$id")))
        assertNull(candidate(txt = txt("v=1", "id=$id").dropLast(1).toByteArray()))
    }

    private fun candidate(
        instance: String = name,
        server: String? = target,
        port: Int = 43820,
        txt: ByteArray = txt("v=1", "id=$id"),
        addresses: List<String> = listOf(onLink),
    ) = DesktopLanDiscovery.candidate(instance, server, port, txt, addresses) { it == onLink }

    private fun txt(vararg fields: String): ByteArray = fields.flatMap { field ->
        listOf(field.length.toByte()) + field.encodeToByteArray().toList()
    }.toByteArray()
}
