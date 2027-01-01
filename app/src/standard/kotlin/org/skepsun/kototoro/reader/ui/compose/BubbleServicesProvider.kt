package org.skepsun.kototoro.reader.ui.compose

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.dictionary.StarDictLibrary
import androidx.compose.ui.unit.IntRect
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderInspectRegionSession
import org.skepsun.kototoro.reader.translate.domain.MlKitReaderOcrEngine
import org.skepsun.kototoro.reader.translate.domain.TextRegion
import kotlin.math.ceil
import kotlin.math.floor

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface BubbleDependencies {
    fun settings(): org.skepsun.kototoro.core.prefs.AppSettings
    fun ocr(): MlKitReaderOcrEngine
    fun dictionaries(): StarDictLibrary
}

@Composable
internal fun rememberBubbleServices(): BubbleServices? {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        LocalBubbleServices(context, EntryPointAccessors.fromApplication(context, BubbleDependencies::class.java))
    }
}

internal class LocalBubbleServices(private val context: Context, private val dependencies: BubbleDependencies) : BubbleServices {
    override var language: String
        get() = normalizeBubbleScript(dependencies.settings().readerBubbleOcrLanguage)
        set(value) { dependencies.settings().readerBubbleOcrLanguage = normalizeBubbleScript(value) }
    override val library get() = dependencies.dictionaries()

    override suspend fun recognize(page: BubblePage, language: String): String = withContext(Dispatchers.IO) {
        // Never resolve a URL, fetch a chapter or invoke a translation/model-download pipeline.
        requireNotNull(ReaderInspectRegionSession.open(context, page.uri)).use { session ->
            val size = session.orientedSize
            val f = page.fraction
            val region = IntRect(floor(f.left * size.width).toInt(), floor(f.top * size.height).toInt(),
                ceil(f.right * size.width).toInt(), ceil(f.bottom * size.height).toInt())
            val bitmap = requireNotNull(session.decodeRegion(region, maxDimension = 1536)).asAndroidBitmap()
            try {
                dependencies.ocr().recognize(bitmap, listOf(TextRegion(Rect(0, 0, bitmap.width, bitmap.height))), language)
                    .joinToString("\n") { it.text }
            } finally { bitmap.recycle() }
        }
    }
}
