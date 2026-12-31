package org.skepsun.kototoro.core.lnreader

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.lnreader.LNReaderResourceLimitException

class LNReaderOperationAdmissionTest {
    private val mib = 1024L * 1024L
    private fun snapshot(available: Long = 512, java: Long = 256, low: Boolean = false, lowRam: Boolean = false) =
        LNReaderMemorySnapshot(available * mib, java * mib, low, lowRam)

    @Test fun choosesMeasuredTierAndRejectsLowMemory() {
        assertEquals(128, LNReaderAdmissionGate.budgetFor(LNReaderOperation.DETAILS, snapshot()))
        assertEquals(96, LNReaderAdmissionGate.budgetFor(LNReaderOperation.DETAILS, snapshot(270)))
        assertEquals(64, LNReaderAdmissionGate.budgetFor(LNReaderOperation.DETAILS, snapshot(210)))
        assertEquals(64, LNReaderAdmissionGate.budgetFor(LNReaderOperation.LIST, snapshot(java = 80)))
        assertEquals(64, LNReaderAdmissionGate.budgetFor(LNReaderOperation.DECLARATION, snapshot()))
        assertNull(LNReaderAdmissionGate.budgetFor(LNReaderOperation.DETAILS, snapshot(low = true)))
        assertNull(LNReaderAdmissionGate.budgetFor(LNReaderOperation.DETAILS, snapshot(lowRam = true)))
        assertNull(LNReaderAdmissionGate.budgetFor(LNReaderOperation.DETAILS, snapshot(100)))
    }

    @Test fun legacyConcurrencyAndRealAdmissionAreExclusive() = runBlocking {
        val gate = LNReaderAdmissionGate({ snapshot() }, waitMillis = 100)
        val first = gate.acquire(false, LNReaderOperation.LIST)
        val second = gate.acquire(false, LNReaderOperation.LIST)
        try {
            assertNull(first.budget)
            assertNull(second.budget)
            assertThrows(LNReaderResourceLimitException::class.java) { runBlocking { gate.acquire(true, LNReaderOperation.DETAILS) } }
        } finally {
            first.close()
            second.close()
        }
        val real = gate.acquire(true, LNReaderOperation.DETAILS)
        try {
            assertEquals(128, real.budget?.heapMiB)
            assertThrows(LNReaderResourceLimitException::class.java) { runBlocking { gate.acquire(false, LNReaderOperation.LIST) } }
            val waiter = async { gate.acquire(true, LNReaderOperation.LIST) }
            delay(20)
            waiter.cancelAndJoin()
        } finally {
            real.close()
            real.close()
        }
        gate.acquire(true, LNReaderOperation.LIST).use { assertEquals(96, it.budget?.heapMiB) }
    }
}
