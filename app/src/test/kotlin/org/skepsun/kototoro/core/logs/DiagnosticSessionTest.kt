package org.skepsun.kototoro.core.logs

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DiagnosticSessionTest {
    private var clock = 100L
    private val session = DiagnosticSession { clock }

    @Test fun offByDefaultAndNoPartialExport() {
        assertNull(session.token())
        session.record(DiagnosticEvent.NOVEL_READER_OPEN)
        assertNull(session.report(10, 34))
        session.begin()
        assertNull(session.report(10, 34))
        session.stop()
        assertFalse(session.report(10, 34)!!.contains("NOVEL"))
        session.clear()
        assertNull(session.report(10, 34))
    }

    @Test fun offFactoryAndReaderNeverTakeMonitorOrReadClock() {
        val reads = AtomicInteger()
        val recorder = DiagnosticSession { reads.incrementAndGet(); 100L }
        val executor = Executors.newSingleThreadExecutor()
        try {
            // Another thread holds the monitor throughout. Both paths must still complete.
            fun checkOff() = synchronized(recorder) {
                val before = reads.get()
                executor.submit {
                    repeat(1000) {
                        assertSame(okhttp3.EventListener.NONE, DiagnosticHttpListener.create(recorder))
                        recorder.record(DiagnosticEvent.COMIC_READER_OPEN)
                        recorder.record(DiagnosticEvent.CONTENT_HTTP_END, 1L)
                    }
                }.get(3, TimeUnit.SECONDS)
                assertEquals(before, reads.get())
            }
            checkOff()
            recorder.begin()
            recorder.stop()
            checkOff()
            assertFalse(recorder.report(1, 2)!!.contains("READER_OPEN"))
            recorder.clear()
            checkOff()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun queuedReaderAndFactoryCannotAttachToNextGeneration() {
        session.begin()
        val entered = CountDownLatch(2)
        val reader = thread(start = false) {
            entered.countDown()
            session.record(DiagnosticEvent.COMIC_READER_OPEN)
        }
        val factory = java.util.concurrent.FutureTask {
            entered.countDown()
            DiagnosticHttpListener.create(session)
        }
        val caller = Thread(factory)
        try {
            synchronized(session) {
                reader.start()
                caller.start()
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                // The two active paths have captured the old generation and are
                // waiting to recheck it under the monitor.
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (reader.state != Thread.State.BLOCKED || caller.state != Thread.State.BLOCKED) {
                    assertTrue(System.nanoTime() < deadline, "active paths did not reach the monitor")
                    Thread.yield()
                }
                session.stop()
                session.clear()
                session.begin()
            }
            reader.join(3000)
            assertFalse(reader.isAlive)
            assertSame(okhttp3.EventListener.NONE, factory.get(3, TimeUnit.SECONDS))
            session.record(DiagnosticEvent.NOVEL_READER_OPEN)
            session.stop()
            val report = session.report(1, 2)!!
            assertFalse(report.contains("COMIC_READER_OPEN"))
            assertTrue(report.contains("NOVEL_READER_OPEN"))
        } finally {
            reader.join(3000)
            caller.join(3000)
        }
    }

    @Test fun eventAtExactDeadlineCannotEnterReport() {
        session.begin()
        clock += DiagnosticSession.MAX_MS
        session.record(DiagnosticEvent.COMIC_READER_OPEN)
        assertNull(session.token())
        val report = session.report(1, 2)!!
        assertTrue("duration_ms=600000" in report)
        assertFalse("COMIC_READER_OPEN" in report)
    }

    @Test fun boundedEventsAndTimeoutEvenWithoutUserReturning() {
        session.begin()
        repeat(300) { session.record(DiagnosticEvent.COMIC_READER_OPEN); clock += 1 }
        clock += DiagnosticSession.MAX_MS
        session.record(DiagnosticEvent.NOVEL_READER_OPEN)
        assertNull(session.token())
        val text = session.report(1, 2)!!
        assertEquals(256, text.lines().count { "COMIC_READER_OPEN" in it })
        assertTrue(text.contains("duration_ms=600000 omitted=44"))
        assertFalse(text.contains("NOVEL"))
        assertTrue(text.toByteArray().size < 16 * 1024)
    }

    @Test fun inFlightCompletionsCannotCrossSessions() {
        session.begin()
        val token = session.token()
        clock += 20
        session.stop()
        val frozen = session.report(1, 2)
        session.record(DiagnosticEvent.CONTENT_HTTP_END, token)
        assertEquals(frozen, session.report(1, 2))
        session.clear()
        session.begin()
        session.record(DiagnosticEvent.CONTENT_HTTP_END, token)
        session.record(DiagnosticEvent.NOVEL_READER_CLOSE)
        session.stop()
        val text = session.report(1, 2)!!
        assertFalse("HTTP_END" in text)
        assertTrue("NOVEL_READER_CLOSE" in text)
    }

    @Test fun contentNetworkReportOnlyIncludesAllowlistedOutcomes() {
        val request = Request.Builder().url("https://sensitive.example/private-title?token=secret-search")
            .header("Authorization","Bearer SECRET_AUTH").header("Cookie","SECRET_COOKIE").build()
        val call = OkHttpClient().newCall(request) // Never executed.
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(403).message("PRIVATE_MSG").build()
        assertSame(okhttp3.EventListener.NONE, DiagnosticHttpListener.create(session))
        session.begin()
        val listener = DiagnosticHttpListener.create(session)
        listener.callStart(call)
        listener.responseHeadersEnd(call, response)
        listener.callFailed(call, UnknownHostException("private-user@example.org /storage/作者名/SECRET.txt"))
        session.stop()
        assertEquals(
            listOf("Kototoro Android diagnostics v1","build=1 sdk=2 duration_ms=0 omitted=0",
                "+0ms CONTENT_HTTP_START","+0ms CONTENT_HTTP_CLIENT_ERROR","+0ms CONTENT_DNS_FAILURE"),
            session.report(1, 2)!!.trimEnd().lines(),
        )
    }
}
