package org.skepsun.kototoro.lnreader

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
        val context = LNReaderPluginContext.load(engine, "", "bounded-cheerio", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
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
}
