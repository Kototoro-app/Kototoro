package org.skepsun.kototoro.reader.translate.domain

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs a real model: `-e plamoModel <gguf file that the app can read>`. `-e plamoPages <json>` also translates an array
 * of pages, each an array of Japanese lines, and writes the translations to `<json>.out`.
 *
 * Some systems (HyperOS) freeze an app without a visible screen after a few seconds, and the test then hangs: keep one
 * open, for example with `adb shell am start -n <package>/leakcanary.internal.activity.LeakActivity`.
 */
@RunWith(AndroidJUnit4::class)
class PlamoTranslationDeviceTest {
    private val arguments = InstrumentationRegistry.getArguments()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun requireModel() = assumeTrue(arguments.getString("plamoModel") != null)

    private fun open(): LlamaModel {
        val startedAt = SystemClock.elapsedRealtime()
        val model = LlamaModel.open(
            File(checkNotNull(arguments.getString("plamoModel"))),
            context.applicationInfo.nativeLibraryDir,
        )
        Log.i(TAG, "loaded in ${SystemClock.elapsedRealtime() - startedAt} ms")
        return model
    }

    @Test
    fun translatesLinesTogether() = runBlocking {
        LlamaPageTranslator(open()).use { translator ->
            val lines = listOf("あと2分くらいしたらあの扉から私の友達が来る!", "その子を笑わせてほしいんだ!", "𠮟られた😀")
            val result = translator.translate(PageTranslationRequest(lines, "ja", "zh"))
            Log.i(TAG, result.toString())
            assertEquals(lines.toSet(), result.keys)
            assertTrue(result.getValue(lines[0]), "朋友" in result.getValue(lines[0]))
        }
    }

    @Test
    fun stopsWhenItIsCancelled() = runBlocking {
        open().use { model ->
            val prompt = "<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:msg|>" +
                "昨日の朝からもう24時間以上ここにいるよ。".repeat(60) +
                "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>zh-hans<|plamo:msg|>"
            val answer = async(Dispatchers.Default) { model.complete(prompt, 1024) }
            delay(500)
            val startedAt = SystemClock.elapsedRealtime()
            answer.cancel()
            answer.join()
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            assertTrue(answer.isCancelled)
            assertTrue("stopped after $elapsed ms", elapsed < 1000)
            // The model has to stay usable.
            val short = "<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:msg|>はい!" +
                "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>en<|plamo:msg|>"
            assertTrue(model.complete(short, 32).startsWith("Yes"))
        }
    }

    @Test
    fun translatesProvidedPages() = runBlocking {
        val file = arguments.getString("plamoPages")?.let(::File)
        assumeTrue(file != null)
        val pages = JSONArray(checkNotNull(file).readText())
        val output = JSONArray()
        LlamaPageTranslator(open()).use { translator ->
            for (index in 0 until pages.length()) {
                val lines = pages.getJSONArray(index).let { page -> List(page.length(), page::getString) }
                val startedAt = SystemClock.elapsedRealtime()
                val result = translator.translate(PageTranslationRequest(lines, "ja", "zh"))
                Log.i(TAG, "page ${index + 1}: ${lines.size} lines, ${SystemClock.elapsedRealtime() - startedAt} ms")
                output.put(JSONArray(lines.map { result[it].orEmpty() }))
            }
        }
        File("${file.path}.out").writeText(output.toString())
    }

    private companion object {
        const val TAG = "PlamoTranslationTest"
    }
}
