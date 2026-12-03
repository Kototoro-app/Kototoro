package org.skepsun.kototoro.extensions.runtime

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExternalExtensionReloadGateTest {

	@Test
	fun `awaitOpen waits until every hold is released`() = runBlocking {
		ExternalExtensionReloadGate.hold()
		ExternalExtensionReloadGate.hold()
		var opened = false
		val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
			ExternalExtensionReloadGate.awaitOpen()
			opened = true
		}

		ExternalExtensionReloadGate.release()
		yield()
		assertFalse(opened)

		ExternalExtensionReloadGate.release()
		waiter.join()
		assertTrue(opened)
	}

	@Test
	fun `release asks the runtimes to reload only when requested`() = runBlocking {
		val before = ExternalExtensionReloadGate.forcedReloads.value

		ExternalExtensionReloadGate.hold()
		ExternalExtensionReloadGate.release()
		assertEquals(before, ExternalExtensionReloadGate.forcedReloads.value)

		ExternalExtensionReloadGate.hold()
		ExternalExtensionReloadGate.release(requestReload = true)
		assertEquals(before + 1, ExternalExtensionReloadGate.forcedReloads.value)
		ExternalExtensionReloadGate.awaitOpen()
	}

	@Test
	fun `an unbalanced release does not leave the gate negative`() = runBlocking {
		ExternalExtensionReloadGate.release()
		ExternalExtensionReloadGate.hold()
		ExternalExtensionReloadGate.release()
		ExternalExtensionReloadGate.awaitOpen()
	}
}
