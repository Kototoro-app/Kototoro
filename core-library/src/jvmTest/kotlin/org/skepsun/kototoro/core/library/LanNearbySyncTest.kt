package org.skepsun.kototoro.core.library

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.skepsun.kototoro.sync.lan.LanPairingDiscovery

class LanNearbySyncTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)
    private val now = 1_799_999L

    @Test fun acceptsOnlyTheExpectedVersionedWireHint() {
        // Fixed vector shared by future implementations on non-JVM peers.
        assertTrue(LanNearbySync.matches("00112233445566778a856da94e47c420", a, b, now))
        assertFalse(LanNearbySync.matches("00000000000000000000000000000000", a, b, now))
    }

    @Test fun rotatingHintsAreNotIdentities() {
        val id = LanNearbySync.advertise(a, b, now)
        assertTrue(id != LanNearbySync.advertise(a, b, now))
        assertTrue(LanNearbySync.SERVICE_TYPE != LanPairingDiscovery.SERVICE_TYPE)
        assertTrue(LanNearbySync.matches(id, a, b, now + 90_000))
        assertFalse(LanNearbySync.matches(id, a, b, now + 360_000))
        assertFalse(LanNearbySync.matches(id, b, a, now))
        assertFalse(LanNearbySync.matches(id, c, b, now))
        assertFalse(LanNearbySync.matches(id, a, c, now))
        assertFalse(LanNearbySync.matches(id.take(31), a, b, now))
        assertFalse(LanNearbySync.matches(id + "0", a, b, now))
    }
}
