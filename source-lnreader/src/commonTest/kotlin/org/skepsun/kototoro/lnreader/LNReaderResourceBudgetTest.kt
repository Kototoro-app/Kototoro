package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LNReaderResourceBudgetTest {
    @Test
    fun completionCountsUntilGuestTakesIt() {
        val budget = LNReaderResourceBudget(64)
        budget.beginRequest("a")
        budget.beginRequest("b")
        budget.acceptResponse(budget.maxResponseBytes)
        budget.consumed("a")
        budget.beginRequest("c")
        assertFailsWith<LNReaderResourceLimitException> { budget.beginRequest("d") }
        assertFailsWith<LNReaderResourceLimitException> { budget.throwIfFailed() }
    }

    @Test
    fun ingressAndEnvelopeFailuresLatchForTheOperation() {
        val budget = LNReaderResourceBudget(96)
        repeat(24) { budget.acceptResponse(budget.maxResponseBytes) }
        assertFailsWith<LNReaderResourceLimitException> { budget.acceptResponse(1) }
        assertFailsWith<LNReaderResourceLimitException> { budget.beginRequest("after-failure") }
        val envelope = LNReaderResourceBudget(64)
        assertFailsWith<LNReaderResourceLimitException> { envelope.checkEnvelope(envelope.maxEnvelopeChars + 1) }
    }

    @Test
    fun caughtOversizedFetchCannotBecomeAnEmptyCatalogue() = runBlockingTest {
        val budget = LNReaderResourceBudget(64)
        val http = object : LNReaderHttp {
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse =
                LNReaderHttpResponse(200, "OK", request.url, listOf("Content-Type" to "text/html"),
                    ByteArray((budget.maxResponseBytes + 1).toInt()))

            override fun decode(bytes: ByteArray, charset: String): String? = null
        }
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "budget", http, InMemoryLNReaderStorage(), resourceBudget = budget,
        )
        try {
            val error = assertFailsWith<LNReaderResourceLimitException> {
                context.runScript("""
                    try {
                        await fetch("https://fixture.example/large");
                    } catch (_) {}
                    return "empty catalogue";
                """.trimIndent())
            }
            assertTrue(error.message.orEmpty().contains("response"))
            assertFailsWith<LNReaderResourceLimitException> { context.evaluate("1") }
        } finally {
            context.closeAndJoin()
        }
    }

    @Test
    fun concurrentFetchesCannotBypassOutstandingAdmission() = runBlockingTest {
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "concurrent-budget", FakeHttp(emptyMap()), InMemoryLNReaderStorage(),
            resourceBudget = LNReaderResourceBudget(64),
        )
        try {
            assertFailsWith<LNReaderResourceLimitException> {
                context.runScript("""
                    try {
                        await Promise.all([
                            fetch("https://fixture.example/a"),
                            fetch("https://fixture.example/b"),
                            fetch("https://fixture.example/c")
                        ]);
                    } catch (_) {}
                    return "empty catalogue";
                """.trimIndent())
            }
        } finally {
            context.closeAndJoin()
        }
    }

    @Test
    fun onlyExplicitlyAdmittedContextLoadsRealCheerio() = runBlockingTest {
        val legacy = LNReaderPluginContext.load(createTestEngine(), "", "legacy", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        val real = LNReaderPluginContext.load(createTestEngine(), "", "real", FakeHttp(emptyMap()), InMemoryLNReaderStorage(),
            resourceBudget = LNReaderResourceBudget(64))
        try {
            assertEquals("undefined|function", legacy.evaluate("[typeof __lnBundledCheerio,typeof __nativeCheerio].join('|')"))
            assertEquals("object|undefined", real.evaluate("[typeof __lnBundledCheerio,typeof __nativeCheerio].join('|')"))
            assertEquals("undefined", real.evaluate("typeof require('cheerio').load('<p>x</p>')('p').attr('missing')"))
        } finally {
            legacy.close()
            real.closeAndJoin()
        }
    }
    @Test
    fun cancellationJoinsPendingFetchBeforeReturningReservation() = runBlockingTest {
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val http = object : LNReaderHttp {
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        delay(30)
                        finished.complete(Unit)
                    }
                }
            }
            override fun decode(bytes: ByteArray, charset: String): String? = null
        }
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "cancel-staged", http, InMemoryLNReaderStorage(),
            resourceBudget = LNReaderResourceBudget(64),
        )
        coroutineScope {
            val job = launch {
                context.runScript("await fetch('https://fixture.example/slow'); return 'done';")
            }
            started.await()
            job.cancelAndJoin()
            context.closeAndJoin()
            assertTrue(finished.isCompleted)
        }
    }
    @Test
    fun oversizedResultFailsInsideGuestBeforeHostTransfer() = runBlockingTest {
        val budget = LNReaderResourceBudget(64)
        val context = LNReaderPluginContext.load(
            createTestEngine(), "", "output-budget", FakeHttp(emptyMap()), InMemoryLNReaderStorage(),
            resourceBudget = budget,
        )
        try {
            val error = assertFailsWith<LNReaderResourceLimitException> {
                context.runScript("return 'x'.repeat(${budget.maxEnvelopeChars + 1});")
            }
            assertTrue(error.message.orEmpty().contains("result"))
        } finally {
            context.closeAndJoin()
        }
    }
}
