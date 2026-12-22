@file:OptIn(ExperimentalForeignApi::class)

package org.skepsun.kototoro.lnreader

import kotlinx.cinterop.CPointer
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
 */
class JavaScriptCoreEngine : LNReaderJsEngine {
    private var context: JSGlobalContextRef? = JSGlobalContextCreate(null)

    override suspend fun evaluate(script: String, fileName: String): String? {
        val ctx = checkNotNull(context) { "JavaScript context closed" }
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
        val data = StableRef.create<NativeFunction>(body)
        val function = JSObjectMake(ctx, functionClass, data.asCPointer())
        val jsName = jsString(name)
        JSObjectSetProperty(ctx, JSContextGetGlobalObject(ctx), jsName, function, kJSPropertyAttributeNone, null)
        JSStringRelease(jsName)
    }

    override fun close() {
        context?.let(::JSGlobalContextRelease)
        context = null
    }

    private companion object {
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
