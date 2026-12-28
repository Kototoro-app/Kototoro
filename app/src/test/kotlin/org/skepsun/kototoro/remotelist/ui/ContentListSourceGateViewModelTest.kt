package org.skepsun.kototoro.remotelist.ui

import androidx.lifecycle.SavedStateHandle
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldNotBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalForInheritanceCoroutinesApi::class)
class ContentListSourceGateViewModelTest {
	private val dispatcher = UnconfinedTestDispatcher()

	@BeforeEach
	fun setUp() = Dispatchers.setMain(dispatcher)

	@AfterEach
	fun tearDown() = Dispatchers.resetMain()

	@Test
	fun `gate opens when restored source appears in registry`() = runTest {
		val created = CompletableFuture<ContentListSourceGateViewModel>()
		val available = AtomicBoolean(false)
		val checks = Collections.synchronizedList(mutableListOf<Boolean>())
		val readyBeforeChange = AtomicReference<Boolean>()
		val registryChanges = MutableStateFlow<List<ContentSourceInfo>>(emptyList())
		val restoredSources = listOf(mockk<ContentSourceInfo>())
		val collecting = AtomicBoolean(false)
		val collectionEnd = AtomicReference<Throwable>()
		// Records how the gate stops collecting: a match aborts the flow, the 5 s fallback times it out.
		val observedRegistry = object : StateFlow<List<ContentSourceInfo>> by registryChanges {
			override suspend fun collect(collector: FlowCollector<List<ContentSourceInfo>>): Nothing {
				collecting.set(true)
				try {
					registryChanges.collect(collector)
				} catch (e: Throwable) {
					collectionEnd.set(e)
					throw e
				}
			}
		}
		val sourcesRepository = mockk<ContentSourcesRepository> {
			every { isSourceAvailable("JAR_TEST") } answers {
				// Holds the first check, which precedes the gate's 5 s fallback, until the gate itself can be read.
				val gate = created.get(10, TimeUnit.SECONDS)
				val result = available.get()
				checks += result
				if (collecting.get() && !result && readyBeforeChange.get() == null) {
					// The gate is now collecting the registry and found the source missing. Publishing the change
					// right here, without a thread switch, leaves no time for the fallback to open the gate first.
					readyBeforeChange.set(gate.isResolutionReady.value)
					available.set(true)
					registryChanges.value = restoredSources
				}
				result
			}
			every { observeEnabledSources() } returns observedRegistry
		}
		val viewModel = ContentListSourceGateViewModel(
			SavedStateHandle(mapOf("sourceName" to "JAR_TEST")),
			sourcesRepository,
		)
		created.complete(viewModel)

		// The gate resolves on the real Dispatchers.Default, so the timeout must not run on runTest's virtual clock.
		withContext(Dispatchers.Default) {
			withTimeout(10_000L) { viewModel.isResolutionReady.first { it } }
		} shouldBe true
		readyBeforeChange.get() shouldBe false
		// The gate must have opened because the check caused by the change matched, not because it gave up waiting.
		collectionEnd.get() shouldNotBe null
		collectionEnd.get().shouldNotBeInstanceOf<TimeoutCancellationException>()
		checks.last() shouldBe true
	}
}
