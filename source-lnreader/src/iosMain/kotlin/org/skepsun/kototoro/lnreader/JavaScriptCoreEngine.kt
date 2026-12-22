@file:OptIn(ExperimentalForeignApi::class)

package org.skepsun.kototoro.lnreader

import kotlinx.cinterop.CPointer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.utf16
import kotlinx.cinterop.value
import platform.JavaScriptCore.JSClassCreate
import platform.JavaScriptCore.JSClassDefinition
import platform.JavaScriptCore.JSClassRef
import platform.JavaScriptCore.JSContextGetGlobalObject
import platform.JavaScriptCore.JSContextRef
import platform.JavaScriptCore.JSEvaluateScript
import platform.JavaScriptCore.JSGlobalContextCreate
import platform.JavaScriptCore.JSGlobalContextRef
import platform.JavaScriptCore.JSGlobalContextRelease
import platform.JavaScriptCore.JSObjectGetPrivate
import platform.JavaScriptCore.JSObjectMake
import platform.JavaScriptCore.JSObjectRef
import platform.JavaScriptCore.JSObjectSetProperty
import platform.JavaScriptCore.JSStringCreateWithCharacters
import platform.JavaScriptCore.JSStringGetCharactersPtr
import platform.JavaScriptCore.JSStringGetLength
import platform.JavaScriptCore.JSStringRef
import platform.JavaScriptCore.JSStringRelease
import platform.JavaScriptCore.JSValueIsNull
import platform.JavaScriptCore.JSValueIsUndefined
import platform.JavaScriptCore.JSValueMakeString
import platform.JavaScriptCore.JSValueMakeUndefined
import platform.JavaScriptCore.JSValueRef
import platform.JavaScriptCore.JSValueRefVar
import platform.JavaScriptCore.JSValueToStringCopy
import platform.JavaScriptCore.kJSPropertyAttributeNone
import platform.posix.memset

private typealias NativeFunction = (List<String?>) -> String?

/**
 * [LNReaderJsEngine] on the system JavaScriptCore, through its C API: no embedded JVM and no JIT entitlement needed
 * beyond what every app has. Native functions are JS objects of one class whose private data is the Kotlin body.
 * Promise jobs run when JavaScriptCore releases its API lock at the end of each evaluation.
 *
 * Time limit: the public API cannot interrupt a running script (the watchdog is private SPI), so each engine evaluates
 * on its own thread and a caller that stops waiting (a timeout or cancellation) abandons the engine: [evaluate]
 * returns at once, every later call into a native function throws (which ends scripts that poll the host), and the
 * context is never touched again, so a runaway script cannot wedge later calls, which get engines of their own. Once
 * an abandoned evaluation stops cooperatively, [close] releases its thread and context; only a script spinning
 * without ever calling the host keeps its thread until the app exits.
 */
@OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
class JavaScriptCoreEngine : LNReaderJsEngine {
    private var context: JSGlobalContextRef? = JSGlobalContextCreate(null)
    private val worker = newSingleThreadContext("lnreader-jsc")
    private val scope = CoroutineScope(SupervisorJob() + worker)
    @Volatile
    private var running: Deferred<String?>? = null

    /** Set once a caller gave up on a running evaluation; the engine is unusable from then on. */
    @Volatile
    var abandoned: Boolean = false
        private set

    override suspend fun evaluate(script: String, fileName: String): String? {
        check(!abandoned) { "JavaScript engine abandoned after a timeout" }
        val ctx = checkNotNull(context) { "JavaScript context closed" }
        val job = scope.async { evaluateNow(ctx, script, fileName) }
        running = job
        try {
            return job.await()
        } catch (error: CancellationException) {
            if (job.isActive) abandoned = true
            throw error
        } finally {
            if (!abandoned) running = null
        }
    }

    private fun evaluateNow(ctx: JSGlobalContextRef, script: String, fileName: String): String? {
        return memScoped {
            val source = jsString(script)
            val url = jsString(fileName)
            val exception = alloc<JSValueRefVar>()
            exception.value = null
            val result = JSEvaluateScript(ctx, source, null, url, 1, exception.ptr)
            JSStringRelease(source)
            JSStringRelease(url)
            exception.value?.let { throw LNReaderJsException(describe(ctx, it)) }
            textOf(ctx, result)
        }
    }

    override fun defineFunction(name: String, body: (List<String?>) -> String?) {
        val ctx = checkNotNull(context) { "JavaScript context closed" }
        val guarded: NativeFunction = { args ->
            // Cooperative stop: a script the caller gave up on fails at its next call into the host.
            check(!abandoned) { "Plugin call timed out" }
            body(args)
        }
        val data = StableRef.create<NativeFunction>(guarded)
        val function = JSObjectMake(ctx, functionClass, data.asCPointer())
        val jsName = jsString(name)
        JSObjectSetProperty(ctx, JSContextGetGlobalObject(ctx), jsName, function, kJSPropertyAttributeNone, null)
        JSStringRelease(jsName)
    }

    override fun close() {
        val ctx = context ?: return
        context = null
        val active = running
        // job.await() can resume the caller on the worker thread itself; closing the worker inline would join itself
        // and deadlock permanently. Shut it down off-thread, then release the context once the worker has stopped.
        val toClose = worker
        val release = {
            cleanupScope.launch {
                toClose.close()
                JSGlobalContextRelease(ctx)
            }
            Unit
        }
        if (abandoned || active?.isActive == true) {
            abandoned = true
            // Wait for a cooperatively-stopping script to leave JSEvaluateScript before releasing its context; a
            // script that never calls back into the host never finishes and safely keeps its thread and context.
            if (active == null || active.isCompleted) {
                release()
            } else {
                active.invokeOnCompletion { release() }
            }
            return
        }
        release()
    }

    private companion object {
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        /** Function objects carrying a [StableRef] to their body, released when JavaScriptCore collects them. */
        val functionClass: JSClassRef by lazy {
            val definition = nativeHeap.alloc<JSClassDefinition>()
            memset(definition.ptr, 0, sizeOf<JSClassDefinition>().convert())
            val name = "KototoroNativeFunction".encodeToByteArray()
            val className = nativeHeap.allocArray<ByteVar>(name.size + 1)
            name.forEachIndexed { index, byte -> className[index] = byte }
            className[name.size] = 0
            definition.className = className
            definition.callAsFunction = staticCFunction(::callNative)
            definition.finalize = staticCFunction(::finalizeNative)
            checkNotNull(JSClassCreate(definition.ptr)) { "JSClassCreate failed" }
        }

        fun jsString(value: String): JSStringRef? = JSStringCreateWithCharacters(value.utf16, value.length.convert())

        fun textOf(ctx: JSContextRef?, value: JSValueRef?): String? {
            if (value == null || JSValueIsUndefined(ctx, value) || JSValueIsNull(ctx, value)) return null
            val string = JSValueToStringCopy(ctx, value, null) ?: return null
            try {
                val length = JSStringGetLength(string).toInt()
                val chars = JSStringGetCharactersPtr(string) ?: return ""
                return CharArray(length) { chars[it].toInt().toChar() }.concatToString()
            } finally {
                JSStringRelease(string)
            }
        }

        fun describe(ctx: JSContextRef?, error: JSValueRef): String = textOf(ctx, error) ?: "JavaScript error"
    }
}

private fun callNative(
    ctx: JSContextRef?,
    function: JSObjectRef?,
    @Suppress("UNUSED_PARAMETER") thisObject: JSObjectRef?,
    argumentCount: ULong,
    arguments: CPointer<JSValueRefVar>?,
    exception: CPointer<JSValueRefVar>?,
): JSValueRef? = try {
    val body = JSObjectGetPrivate(function)?.asStableRef<NativeFunction>()?.get()
    val args = List(argumentCount.toInt()) { index -> textOfValue(ctx, arguments?.get(index)) }
    val result = body?.invoke(args)
    if (result == null) {
        JSValueMakeUndefined(ctx)
    } else {
        val string = JSStringCreateWithCharacters(result.utf16, result.length.convert())
        JSValueMakeString(ctx, string).also { JSStringRelease(string) }
    }
} catch (error: Throwable) {
    // A Kotlin exception must not unwind through JavaScriptCore; it becomes a JavaScript exception instead.
    val message = "Native error: " + (error.message ?: error.toString())
    val string = JSStringCreateWithCharacters(message.utf16, message.length.convert())
    exception?.set(0, JSValueMakeString(ctx, string))
    JSStringRelease(string)
    JSValueMakeUndefined(ctx)
}

private fun finalizeNative(function: JSObjectRef?) {
    JSObjectGetPrivate(function)?.asStableRef<NativeFunction>()?.dispose()
}

private fun textOfValue(ctx: JSContextRef?, value: JSValueRef?): String? {
    if (value == null || JSValueIsUndefined(ctx, value) || JSValueIsNull(ctx, value)) return null
    val string = JSValueToStringCopy(ctx, value, null) ?: return null
    try {
        val length = JSStringGetLength(string).toInt()
        val chars = JSStringGetCharactersPtr(string) ?: return ""
        return CharArray(length) { chars[it].toInt().toChar() }.concatToString()
    } finally {
        JSStringRelease(string)
    }
}
