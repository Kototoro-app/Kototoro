package org.skepsun.kototoro.reader.domain.prepared

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PreparedSrChapterMemoTest {
    @Test fun `same revision validates once changed unreliable and evicted revisions revalidate`() = runBlocking {
        val memo = PreparedSrChapterMemo<String, String, Int>(capacity = 2)
        var scans = 0
        suspend fun open(key: String, revision: Int?) = memo.verified(key, revision) { "$key:${++scans}" }
        assertEquals("a:1", open("a", 1))
        repeat(30) { assertEquals("a:1", open("a", 1)) }
        assertEquals("a:2", open("a", 2))
        assertEquals("a:3", open("a", null))
        assertEquals("a:4", open("a", null))
        assertEquals("a:5", open("a", 2))
        open("b", 1)
        open("c", 1)
        assertEquals("a:8", open("a", 2))
    }

    @Test fun `concurrent cold requests share verification while other chapter proceeds`() = runBlocking {
        val memo = PreparedSrChapterMemo<String, String, Int>(capacity = 2)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val scans = AtomicInteger()
        val first = async {
            memo.verified("a", 1) {
                scans.incrementAndGet()
                started.complete(Unit)
                finish.await()
                "validated"
            }
        }
        started.await()
        val concurrent = async { memo.verified("a", 1) { error("duplicate scan") } }
        val other = async { memo.verified("b", 1) { "other" } }
        assertEquals("other", withTimeout(2000) { other.await() })
        finish.complete(Unit)
        assertEquals("validated", first.await())
        assertEquals("validated", concurrent.await())
        assertEquals(1, scans.get())
    }

    @Test fun `cancelled revision does not publish stale or partial validation`() = runBlocking {
        val memo = PreparedSrChapterMemo<String, String, Int>(capacity = 1)
        assertEquals("old", memo.verified("a", 1) { "old" })
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val pending = async {
            memo.verified("a", 2) {
                started.complete(Unit)
                finish.await()
                "partial"
            }
        }
        started.await()
        pending.cancelAndJoin()
        assertEquals("fresh", memo.verified("a", 2) { "fresh" })
        assertEquals("fresh", memo.verified("a", 2) { error("duplicate") })
    }

    @Test fun `capacity does not block unrelated reader when all memo slots are busy`() = runBlocking {
        val memo = PreparedSrChapterMemo<String, String, Int>(capacity = 1)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val pending = async {
            memo.verified("a", 1) {
                started.complete(Unit)
                finish.await()
                "a"
            }
        }
        started.await()
        assertEquals("b", withTimeout(2000) { memo.verified("b", 1) { "b" } })
        finish.complete(Unit)
        assertEquals("a", pending.await())
    }
}
