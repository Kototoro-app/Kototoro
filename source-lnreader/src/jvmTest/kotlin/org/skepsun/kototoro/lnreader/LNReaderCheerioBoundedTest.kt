package org.skepsun.kototoro.lnreader

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class LNReaderCheerioBoundedTest {

    @Test
    fun realCheerioHandlesLargeChapterListWithAndroidEngineLimits() = runBlockingTest {
        val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default).apply {
            memoryLimit = 64L shl 20
            maxStackSize = 1L shl 20
        }
        val engine = object : LNReaderJsEngine {
            override suspend fun evaluate(script: String, fileName: String): String? =
                qjs.evaluate<Any?>(script, fileName)?.toString()
            override fun defineFunction(name: String, body: (List<String?>) -> String?) =
                qjs.defineBinding(name, FunctionBinding<String?> { args -> body(args.map { it?.toString() }) })
            override fun close() = qjs.close()
        }
        val before = qjs.memoryUsage.memoryUsedSize
        val started = System.nanoTime()
        val context = LNReaderPluginContext.load(engine, "", "bounded-cheerio", FakeHttp(emptyMap()), InMemoryLNReaderStorage(), resourceBudget = LNReaderResourceBudget(64))
        try {
            val initMillis = (System.nanoTime() - started) / 1_000_000
            val afterLoad = qjs.memoryUsage.memoryUsedSize
            val exercise = System.nanoTime()
            val result = context.evaluate("""
                (function() {
                    const row = '<li class="wp-manga-chapter"><a href="/novel/example/chapter/12345">Chapter 12345</a>'
                        + '<span class="chapter-release-date">December 31, 2026</span></li>';
                    const html = '<ul>' + row.repeat(7000) + '</ul>';
                    const h = require('cheerio').load(html);
                    globalThis.__boundedCheerio = h;
                    const chapters = h('ul li.wp-manga-chapter');
                    return [html.length, chapters.length, chapters.last().find('a').text()].join('|');
                })()
            """.trimIndent())
            val parts = result.orEmpty().split('|')
            assertTrue(parts[0].toInt() > 1_000_000)
            assertEquals("7000", parts[1])
            assertEquals("Chapter 12345", parts[2])
            assertTrue(qjs.memoryUsage.mallocSize <= qjs.memoryLimit)
            println("LNReader Cheerio context: initMillis=$initMillis, catalogueMillis=" +
                (System.nanoTime() - exercise) / 1_000_000 + ", heapBytes=$before/$afterLoad/" +
                qjs.memoryUsage.memoryUsedSize + ", htmlChars=" + parts[0])
        } finally {
            context.close()
        }
    }
    @Test
    fun stagedNinetySixMiBHandlesFourMiBCatalogue() = runBlockingTest {
        assertBudgetedCatalogue(96, 28149, ordinaryRows = true)
    }

    @Test
    fun stagedOneHundredTwentyEightMiBHandlesNodeDenseCatalogue() = runBlockingTest {
        assertBudgetedCatalogue(128, 104857, ordinaryRows = false)
    }

    private suspend fun assertBudgetedCatalogue(cap: Int, rows: Int, ordinaryRows: Boolean) {
        val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default).apply {
            memoryLimit = cap.toLong() shl 20
            maxStackSize = 1L shl 20
            evaluationTimeoutMillis = 25_000
        }
        val engine = object : LNReaderJsEngine {
            override suspend fun evaluate(script: String, fileName: String): String? =
                qjs.evaluate<Any?>(script, fileName)?.toString()
            override fun defineFunction(name: String, body: (List<String?>) -> String?) =
                qjs.defineBinding(name, FunctionBinding<String?> { args -> body(args.map { it?.toString() }) })
            override fun close() = qjs.close()
        }
        val context = LNReaderPluginContext.load(engine, "", "adaptive-cheerio", FakeHttp(emptyMap()),
            InMemoryLNReaderStorage(), resourceBudget = LNReaderResourceBudget(cap))
        try {
            val row = if (ordinaryRows) {
                "<li class=\"wp-manga-chapter\"><a href=\"/novel/example/chapter/12345\">Chapter 12345</a>" +
                    "<span class=\"chapter-release-date\">December 31, 2026</span></li>"
            } else "<li>x</li>"
            val started = System.nanoTime()
            val result = context.evaluate("""
                (function() {
                    const h = require('cheerio').load('<ul>' + '$row'.repeat($rows) + '</ul>');
                    globalThis.__boundedCheerio = h;
                    return h('li').length;
                })()
            """.trimIndent())
            assertEquals(rows.toString(), result)
            assertTrue(qjs.memoryUsage.mallocSize <= qjs.memoryLimit)
            println("Staged real Cheerio cap=$cap MiB rows=$rows elapsedMillis=" +
                (System.nanoTime() - started) / 1_000_000 + " malloc=" + qjs.memoryUsage.mallocSize)
        } finally {
            context.closeAndJoin()
        }
    }
    @Test
    fun actualQuickJsDeadlineInterruptsBusyEvaluation() = runBlockingTest {
        val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default).apply {
            memoryLimit = 64L shl 20
            maxStackSize = 1L shl 20
            evaluationTimeoutMillis = 100
        }
        try {
            assertFailsWith<QuickJsInterruptedException> {
                qjs.evaluate<Any?>("while (true) {}", "<deadline-fixture>")
            }
        } finally {
            // The library's close interrupts and waits on the native JS execution lock.
            qjs.close()
        }
    }
}
