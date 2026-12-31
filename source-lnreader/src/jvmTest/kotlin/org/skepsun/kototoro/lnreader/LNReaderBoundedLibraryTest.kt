package org.skepsun.kototoro.lnreader

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LNReaderBoundedLibraryTest {

    @Test
    fun realLibrariesRunWithinAndroidQuickJsLimits() = runBlockingTest {
        // Match Android QuickJsLNReaderEngine's 64 MiB heap and 1 MiB stack.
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
        val context = LNReaderPluginContext.load(engine, "", "bounded", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        try {
            val afterLoad = qjs.memoryUsage.memoryUsedSize
            val initMillis = (System.nanoTime() - started) / 1_000_000
            val exercise = System.nanoTime()
            val result = context.evaluate("""
                (function() {
                    const html = '<div>' + '<p>Sample &CounterClockwiseContourIntegral;</p>'.repeat(2500) + '</div>';
                    let count = 0;
                    const parser = new (require('htmlparser2').Parser)({ onopentag: tag => { if(tag === 'p') count++; } });
                    parser.end(html);
                    const encoded = require('urlencode').encode('测试', 'gbk');
                    const date = require('dayjs')('2024-03-31').subtract(1,'month').format('YYYY-MM-DD');
                    return [count, encoded, date].join('|');
                })()
            """.trimIndent())
            val afterExercise = qjs.memoryUsage.memoryUsedSize
            assertEquals("2500|%B2%E2%CA%D4|2024-02-29", result)
            assertTrue(qjs.memoryUsage.mallocSize <= qjs.memoryLimit)
            // Observational measurements only (no environment-dependent speed assertion).
            println("LNReader basic library context: initMillis=$initMillis, exerciseMillis=" +
                (System.nanoTime() - exercise) / 1_000_000 + ", heapBytes=$before/$afterLoad/$afterExercise")
        } finally {
            context.close()
        }
    }
}
