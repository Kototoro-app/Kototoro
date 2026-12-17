package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.io.File

@Composable
internal actual fun rememberRulerFontFamily(): FontFamily {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        runCatching {
            val cacheFile = File(context.cacheDir, "reader_ruler_oxanium_digits_v1.ttf")
            if (!cacheFile.isFile || cacheFile.length() == 0L) {
                val stream = checkNotNull(
                    RulerDigitFace::class.java.classLoader?.getResourceAsStream(RulerFontResourcePath),
                )
                val temp = File(context.cacheDir, "reader_ruler_oxanium_digits_v1.ttf.tmp")
                stream.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!temp.renameTo(cacheFile)) {
                    temp.copyTo(cacheFile, overwrite = true)
                    temp.delete()
                }
            }
            FontFamily(Font(cacheFile, weight = FontWeight.Normal))
        }.getOrDefault(FontFamily.SansSerif)
    }
}
