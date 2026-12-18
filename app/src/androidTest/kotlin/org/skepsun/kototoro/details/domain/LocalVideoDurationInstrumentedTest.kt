package org.skepsun.kototoro.details.domain

import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalVideoDurationInstrumentedTest {

    @Test
    fun fileAndProviderReportTheSameDuration() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = File.createTempFile("video-duration-", ".mp4", context.cacheDir)
        try {
            instrumentation.context.assets.open("video/two-second-video.mp4").use { input ->
                fixture.outputStream().use { output -> input.copyTo(output) }
            }
            val reader = LocalVideoDurationReader(context)
            val providerUri = FileProvider.getUriForFile(context, "${context.packageName}.files", fixture)

            assertEquals(2_000L, reader.read(Uri.fromFile(fixture)))
            assertEquals(2_000L, reader.read(providerUri))
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun corruptMissingAndRemoteInputsHaveNoDuration() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File.createTempFile("invalid-video-duration-", ".mp4", context.cacheDir)
        try {
            fixture.writeText("not a video")
            val reader = LocalVideoDurationReader(context)
            assertNull(reader.read(Uri.fromFile(fixture)))
            assertNull(reader.read(Uri.parse("https://example.invalid/video.mp4")))
            assertNull(reader.read(Uri.fromFile(File(fixture.path + ".missing"))))
        } finally {
            fixture.delete()
        }
    }
}
