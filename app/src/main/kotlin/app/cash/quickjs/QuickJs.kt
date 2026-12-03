package app.cash.quickjs

import com.dokar.quickjs.QuickJs as DokarQuickJs
import com.dokar.quickjs.QuickJsException as DokarQuickJsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.Closeable

class QuickJs private constructor(
	private val delegate: DokarQuickJs,
) : Closeable {

	companion object {
		@JvmStatic
		fun create(): QuickJs {
			QuickJsNativeLoader.load()
			return QuickJs(DokarQuickJs.create(jobDispatcher = Dispatchers.Default))
		}
	}

	fun evaluate(script: String, fileName: String): Any? = translating {
		runBlocking {
			delegate.evaluate<Any?>(script, fileName, false)
		}
	}

	fun evaluate(script: String): Any? = evaluate(script, "main.js")

	fun <T> set(name: String, type: Class<T>, value: T) {
		val literal = toJsLiteral(value)
		evaluate("globalThis[${name.quote()}] = $literal;", "set.js")
	}

	@Suppress("UNCHECKED_CAST")
	fun <T> get(name: String, type: Class<T>): T? {
		val value = evaluate("globalThis[${name.quote()}];", "get.js")
		return if (type.isInstance(value)) value as T else null
	}

	fun compile(script: String, fileName: String): ByteArray = translating {
		delegate.compile(script, fileName, false)
	}

	fun execute(bytecode: ByteArray): Any? = translating {
		runBlocking {
			delegate.evaluate<Any?>(bytecode)
		}
	}

	/**
	 * Extensions catch `app.cash.quickjs.QuickJsException` around scripts expected to throw (Comix evaluates the
	 * site's browser bundle, ignores its `window`/timer errors and then reads the key it left on globalThis), so
	 * quickjs-kt's own exception type must not escape.
	 */
	private inline fun <T> translating(block: () -> T): T = try {
		block()
	} catch (e: DokarQuickJsException) {
		throw QuickJsException(e.message, e)
	}

	override fun close() {
		delegate.close()
	}

	@Suppress("ProtectedInFinal")
	protected fun finalize() {
		close()
	}

	private fun String.quote(): String = buildString(length + 2) {
		append('"')
		for (ch in this@quote) {
			when (ch) {
				'\\' -> append("\\\\")
				'"' -> append("\\\"")
				'\n' -> append("\\n")
				'\r' -> append("\\r")
				'\t' -> append("\\t")
				else -> append(ch)
			}
		}
		append('"')
	}

	private fun toJsLiteral(value: Any?): String = when (value) {
		null -> "null"
		is String -> value.quote()
		is Boolean -> value.toString()
		is Number -> value.toString()
		else -> throw QuickJsException("Unsupported value type: ${value::class.java.name}")
	}
}
