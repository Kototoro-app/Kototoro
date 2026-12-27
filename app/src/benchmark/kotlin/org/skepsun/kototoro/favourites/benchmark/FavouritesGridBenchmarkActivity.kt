package org.skepsun.kototoro.favourites.benchmark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.contentCoverCacheKey
import org.skepsun.kototoro.core.ui.compose.gridPosterCardStyle
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.list.ui.compose.GridHorizontalPadding
import org.skepsun.kototoro.list.ui.compose.GridSpacing
import org.skepsun.kototoro.list.ui.compose.KototoroContentListScreen
import org.skepsun.kototoro.list.ui.compose.resolveGridColumnCount
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.parsers.model.Content
import java.io.ByteArrayOutputStream

/**
 * The favourites grid over a synthetic library, for `FavouritesGridScrollBenchmark`.
 *
 * It draws the production [KototoroContentListScreen], cards, shared-element modifiers and image loader. The library
 * is built in memory instead of being written to the database, because the benchmark build shares its application id
 * with the release app. The shell around the page (top bar, bottom bar, edge blur) is not part of it.
 *
 * Covers are put in Coil's disk cache beforehand, so a run decodes them like a library that has been opened before
 * and never touches the network.
 */
class FavouritesGridBenchmarkActivity : BaseComposeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val columns = intent.getIntExtra(EXTRA_COLUMNS, DEFAULT_COLUMNS)
        setComposeContent { BenchmarkPage(columns) }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Composable
    private fun BenchmarkPage(columns: Int) {
        val library by produceState<List<ContentGridModel>?>(null) {
            value = withContext(Dispatchers.IO) { createLibrary().also(::seedCovers) }
        }
        val items = library ?: return
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SharedTransitionLayout {
                AnimatedVisibility(visible = true) {
                    CompositionLocalProvider(
                        LocalSharedTransitionScope provides this@SharedTransitionLayout,
                        LocalNavAnimatedVisibilityScope provides this@AnimatedVisibility,
                    ) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val gridScale = remember(maxWidth, columns) { gridScaleFor(columns, maxWidth) }
                            FavouritesGrid(items, gridScale)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun FavouritesGrid(items: List<ContentGridModel>, gridScale: Float) {
        KototoroContentListScreen(
            items = items,
            listMode = ListMode.COMPACT_GRID,
            isRefreshing = false,
            onRefresh = {},
            onLoadMore = {},
            hasMoreItems = false,
            gridScale = gridScale,
            selectedItemsIds = emptySet(),
            onItemClick = {},
            onItemLongClick = {},
            onClearSelection = {},
            onSelectionAction = {},
            contentPadding = PaddingValues(top = 96.dp, bottom = 96.dp),
        )
    }

    /** The largest grid size setting that gives [columns] columns on this screen. */
    private fun gridScaleFor(columns: Int, width: Dp): Float {
        val available = width - GridHorizontalPadding * 2
        return (MAX_GRID_PERCENT downTo MIN_GRID_PERCENT).firstOrNull { percent ->
            val itemWidth = ListMode.COMPACT_GRID.gridPosterCardStyle(percent / 100f).itemWidth
            resolveGridColumnCount(available, itemWidth, GridSpacing) == columns
        }?.div(100f) ?: error("A $width wide window cannot show $columns columns")
    }

    private fun createLibrary(): List<ContentGridModel> = List(ITEM_COUNT) { index ->
        val title = TITLES[index % TITLES.size] + " ${index + 1}"
        ContentGridModel(
            manga = Content(
                id = index + 1L,
                title = title,
                altTitles = emptySet(),
                url = "/benchmark/$index",
                publicUrl = "https://benchmark.invalid/work/$index",
                rating = 0.8f,
                contentRating = null,
                coverUrl = "https://benchmark.invalid/cover/$index.jpg",
                tags = emptySet(),
                state = null,
                authors = emptySet(),
                source = UnknownContentSource,
            ),
            override = null,
            counter = if (index % 3 == 0) index % 120 + 1 else 0,
            progress = if (index % 2 == 0) {
                ReadingProgress((index % 10) / 10f, 100, ProgressIndicatorMode.PERCENT_READ)
            } else {
                null
            },
            isFavorite = true,
            isSaved = index % 5 == 0,
            isPinned = index < 4,
            scoreText = if (index % 4 == 0) null else "8.${index % 10}",
        )
    }

    private fun seedCovers(library: List<ContentGridModel>) {
        val cache = checkNotNull(SingletonImageLoader.get(this).diskCache) { "The image loader has no disk cache" }
        val covers = List(COVER_VARIANTS, ::createCover)
        library.forEachIndexed { index, item ->
            val key = checkNotNull(contentCoverCacheKey(item.manga, item.coverUrl))
            if (cache.openSnapshot(key)?.also { it.close() } != null) return@forEachIndexed
            val editor = checkNotNull(cache.openEditor(key)) { "Cannot write cover $index" }
            // Coil serves an entry with empty metadata as is, without asking the network.
            cache.fileSystem.write(editor.metadata) {}
            cache.fileSystem.write(editor.data) { write(covers[index % covers.size]) }
            editor.commit()
        }
    }

    private fun createCover(variant: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(COVER_WIDTH, COVER_HEIGHT, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val hue = variant * 360f / COVER_VARIANTS
        paint.shader = LinearGradient(
            0f, 0f, COVER_WIDTH.toFloat(), COVER_HEIGHT.toFloat(),
            Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.9f)),
            Color.HSVToColor(floatArrayOf((hue + 60f) % 360f, 0.8f, 0.4f)),
            Shader.TileMode.CLAMP,
        )
        val canvas = Canvas(bitmap)
        canvas.drawPaint(paint)
        paint.shader = null
        // Detail for the decoder to work on; a bare gradient would decode faster than a real cover.
        val random = java.util.Random(variant.toLong())
        repeat(160) {
            paint.color = Color.argb(150, random.nextInt(256), random.nextInt(256), random.nextInt(256))
            canvas.drawCircle(
                random.nextInt(COVER_WIDTH).toFloat(),
                random.nextInt(COVER_HEIGHT).toFloat(),
                8f + random.nextInt(50),
                paint,
            )
        }
        return ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out))
            bitmap.recycle()
            out.toByteArray()
        }
    }

    private companion object {
        const val EXTRA_COLUMNS = "columns"
        const val DEFAULT_COLUMNS = 5
        const val ITEM_COUNT = 600
        const val COVER_VARIANTS = 24
        const val COVER_WIDTH = 460
        const val COVER_HEIGHT = 650
        const val MIN_GRID_PERCENT = 50
        const val MAX_GRID_PERCENT = 200
        val TITLES = listOf(
            "The Long Adventurous Title of a Serialized Work",
            "无职转生：到了异世界就拿出真本事",
            "Extraordinarily Uncharacteristic",
            "葬送のフリーレン",
            "Short",
        )
    }
}
