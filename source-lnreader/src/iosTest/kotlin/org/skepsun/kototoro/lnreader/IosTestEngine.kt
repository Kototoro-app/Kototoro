@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.runBlocking
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create

actual fun createTestEngine(): LNReaderJsEngine = JavaScriptCoreEngine()

actual fun runBlockingTest(block: suspend () -> Unit) = runBlocking { block() }

/** The simulator reads the Mac's `/tmp`, where the JVM probe leaves its recording. */
actual fun readRecording(): String? =
    NSString.create(contentsOfFile = RECORDING_PATH, encoding = NSUTF8StringEncoding, error = null)?.toString()
