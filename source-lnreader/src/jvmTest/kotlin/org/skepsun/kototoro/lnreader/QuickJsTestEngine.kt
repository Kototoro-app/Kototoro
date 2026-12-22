package org.skepsun.kototoro.lnreader

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** QuickJS through quickjs-kt, the engine Android runs LNReader plugins on. */
class QuickJsTestEngine : LNReaderJsEngine {
    private val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default)

    override suspend fun evaluate(script: String, fileName: String): String? = try {
        qjs.evaluate<Any?>(script, fileName)?.toString()
    } catch (error: QuickJsException) {
        throw LNReaderJsException(error.message ?: "JavaScript error", error)
    }

    override fun defineFunction(name: String, body: (List<String?>) -> String?) {
        qjs.defineBinding(name, FunctionBinding<String?> { args -> body(args.map { it?.toString() }) })
    }

    override fun close() = qjs.close()
}

actual fun createTestEngine(): LNReaderJsEngine = QuickJsTestEngine()

actual fun runBlockingTest(block: suspend () -> Unit) = runBlocking { block() }

actual fun readRecording(): String? = java.io.File(RECORDING_PATH).takeIf { it.isFile }?.readText()
