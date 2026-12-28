package org.skepsun.kototoro.core.network.webview

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScriptPollingTest {

	@Test
	fun `keeps asking until the script has its result`() = runTest {
		val answers = ArrayDeque(listOf(null, "null", "\"\"", "\"keys\""))
		assertEquals("\"keys\"", pollUntilResult(250L) { answers.removeFirst() })
	}

	@Test
	fun `stops at the timeout of the caller`() = runTest {
		assertNull(withTimeoutOrNull(1_000L) { pollUntilResult(250L) { "null" } })
	}
}
