package org.skepsun.kototoro.reader.ui

import android.content.ContentResolver
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultLauncher
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path.Companion.toPath
import okio.Source
import okio.buffer
import okio.openZip
import okio.sink
import okio.source
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.LocalizedAppContext
import org.skepsun.kototoro.core.image.BitmapDecoderCompat
import org.skepsun.kototoro.core.os.OpenDocumentTreeHelper
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.MimeTypes
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.toExportFileName
import org.skepsun.kototoro.core.util.ext.toFileOrNull
import org.skepsun.kototoro.core.util.ext.writeAllCancellable
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.domain.PageLoader
import java.io.File
import javax.inject.Provider
import kotlin.coroutines.resume

class PageSaveHelper @AssistedInject constructor(
    @Assisted activityResultCaller: ActivityResultCaller,
    @LocalizedAppContext private val context: Context,
    private val settings: AppSettings,
    private val pageLoaderProvider: Provider<PageLoader>,
) : ActivityResultCallback<Uri?> {

    private val savePageRequest = activityResultCaller.registerForActivityResult(PageSaveContract(), this)
    private val cropPageRequest = activityResultCaller.registerForActivityResult(PageCropContract(), this)
    private val pickDirectoryRequest = OpenDocumentTreeHelper(activityResultCaller, this)

    private var continuation: CancellableContinuation<Uri>? = null

    override fun onActivityResult(result: Uri?) {
        continuation?.also { cont ->
            if (result != null) {
                cont.resume(result)
            } else {
                cont.cancel()
            }
        }
    }

    suspend fun save(tasks: Collection<Task>): Collection<Uri> = when (tasks.size) {
        0 -> emptySet()
        1 -> setOf(saveImpl(tasks.first()))
        else -> saveImpl(tasks)
    }

    suspend fun saveToTempFile(task: Task): File {
        val pageLoader = getPageLoader()
        val pageUrl = pageLoader.getPageUrl(task.page).toUri()
        val pageUri = pageLoader.loadPage(task.page, force = false)
        val proposedName = task.getFileBaseName(context.resources, settings.pagesSaveMangaTitleLength) + "." +
            getPageExtension(pageUrl, pageUri)
        val destination = File(checkNotNull(context.getExternalFilesDir(TEMP_DIR)), proposedName)
        copyImpl(pageUri, destination.toUri())
        return destination
    }

    /**
     * Saves the page file as it is, so the format, quality and any animation (GIF, APNG, animated
     * WebP/AVIF) survive. Re-encoding only happens in [cropAndAnnotate], when the user edits the page.
     */
    private suspend fun saveImpl(task: Task): Uri {
        val pageLoader = getPageLoader()
        val pageUrl = pageLoader.getPageUrl(task.page).toUri()
        val pageUri = pageLoader.loadPage(task.page, force = false)
        val proposedName = task.getFileBaseName(context.resources, settings.pagesSaveMangaTitleLength) +
            "." + getPageExtension(pageUrl, pageUri)
        return saveToDestination(task.manga, proposedName, pageUri)
    }

    /**
     * Opens the crop editor and saves its result. The page is re-encoded as a still image: JPEG and WebP
     * keep their format, anything else (GIF, AVIF, JXL, ...) becomes PNG and an animation is lost.
     */
    suspend fun cropAndSave(
        task: Task,
        replacing: Uri? = null,
        asSeparateCopy: Boolean = false,
    ): Uri {
        require(!asSeparateCopy || replacing == null)
        val pageLoader = getPageLoader()
        val pageUrl = pageLoader.getPageUrl(task.page).toUri()
        val pageUri = pageLoader.loadPage(task.page, force = false)
        val outputFormat = getOutputFormat(pageUrl, pageUri)
        val baseName = task.getFileBaseName(context.resources, settings.pagesSaveMangaTitleLength)
        val proposedName = croppedPageExportName(baseName, outputFormat.extension, asSeparateCopy)
        deleteStaleTempFiles()
        val tempSource = ensurePlatformDecodable(saveToTempFile(task))
        val adjacent = saveAdjacentToTempFiles(task)
        val tempOutput = createTempOutputFile(outputFormat.extension)
        val sourceBounds = getImageBounds(tempSource)
        return try {
            val cropped = cropPageRequest.launchAndAwait(
                PageCropRequest(
                    source = tempSource.toUri(),
                    destination = tempOutput.toUri(),
                    compressFormat = outputFormat.compressFormat,
                    compressQuality = cropQuality(outputFormat, tempSource),
                    sourceWidth = sourceBounds.first,
                    sourceHeight = sourceBounds.second,
                    previousSource = adjacent.previous?.toUri(),
                    nextSource = adjacent.next?.toUri(),
                    stitchDirection = task.stitchDirection,
                ),
            )
            val destination = saveToDestination(task.manga, proposedName, cropped)
            // Do not delete the prior copy until the replacement is fully written. The picker can
            // also return the exact same document under a different tree grant.
            if (replacing != null && !isSameDocument(replacing, destination)) {
                deleteSavedCopy(replacing)
            }
            destination
        } finally {
            tempSource.delete()
            adjacent.delete()
            tempOutput.delete()
        }
    }

    private fun isSameDocument(a: Uri, b: Uri): Boolean = a == b ||
        (a.authority == b.authority && runCatching {
            DocumentsContract.getDocumentId(a) == DocumentsContract.getDocumentId(b)
        }.getOrDefault(false))

    private suspend fun saveToDestination(manga: Content, proposedName: String, source: Uri): Uri {
        val directory = withContext(Dispatchers.IO) {
            if (getDefaultSaveDir() != null) getMangaSaveDir(manga, create = true) else null
        }
        saveNewDocument(directory, proposedName, source)?.let { return it }
        val defaultUri = withContext(Dispatchers.IO) {
            getMangaSaveDir(manga, create = false)?.uri?.buildUpon()?.appendPath(proposedName)?.toString()
        }
        val selected = savePageRequest.launchAndAwait(defaultUri ?: proposedName)
        // A URI returned by the system picker can be an existing file that the user chose to replace.
        copyImpl(source, selected)
        return selected
    }

    private suspend fun saveNewDocument(directory: DocumentFile?, name: String, source: Uri): Uri? =
        withContext(Dispatchers.IO) {
            val dir = directory ?: return@withContext null
            val mime = MimeTypes.getMimeTypeFromExtension(name)?.toString() ?: return@withContext null
            // Keep listing and allocation together for all save entry points in this process.
            // Between processes the DocumentsProvider is responsible for atomic creation.
            val destination = exportCreationMutex.withLock {
                context.contentResolver.createNewPageDocument(dir.uri, mime, name)
            } ?: return@withContext null
            try {
                copyImpl(source, destination)
                destination
            } catch (e: Throwable) {
                // Only the newly allocated automatic destination is eligible for cleanup.
                withContext(NonCancellable) { deleteSavedCopy(destination) }
                throw e
            }
        }

    /** Removes a newly allocated failed export or a successfully replaced explicit copy. */
    private suspend fun deleteSavedCopy(uri: Uri?) {
        uri ?: return
        withContext(Dispatchers.IO) {
            runCatching { DocumentFile.fromSingleUri(context, uri)?.delete() }.onFailure { it.printStackTraceDebug() }
        }
    }

    suspend fun cropAndAnnotate(task: Task): Uri? {
        val pageLoader = getPageLoader()
        val pageUrl = pageLoader.getPageUrl(task.page).toUri()
        val pageUri = pageLoader.loadPage(task.page, force = false)
        val outputFormat = getOutputFormat(pageUrl, pageUri)
        deleteStaleTempFiles()
        val tempSource = ensurePlatformDecodable(saveToTempFile(task))
        val adjacent = saveAdjacentToTempFiles(task)
        val tempOutput = createTempOutputFile(outputFormat.extension)
        val sourceBounds = getImageBounds(tempSource)
        val chapterIndex = task.manga.chapters?.indexOfFirst { it.id == task.chapterId }?.coerceAtLeast(0) ?: 0
        return try {
            cropPageRequest.launchAndAwait(
                PageCropRequest(
                    source = tempSource.toUri(),
                    destination = tempOutput.toUri(),
                    compressFormat = outputFormat.compressFormat,
                    compressQuality = cropQuality(outputFormat, tempSource),
                    sourceWidth = sourceBounds.first,
                    sourceHeight = sourceBounds.second,
                    isAnnotationMode = true,
                    mangaId = task.manga.id,
                    chapterId = task.chapterId,
                    chapterIndex = chapterIndex,
                    page = task.pageNumber - 1,
                    previousSource = adjacent.previous?.toUri(),
                    nextSource = adjacent.next?.toUri(),
                    stitchDirection = task.stitchDirection,
                ),
            )
        } finally {
            tempSource.delete()
            adjacent.delete()
            tempOutput.delete()
        }
    }

    private suspend fun saveImpl(tasks: Collection<Task>): Collection<Uri> {
        val pageLoader = getPageLoader()
        // A picked directory takes every page as is; the default one may split them per manga.
        suspend fun pickDir(): DocumentFile {
            val defaultUri = withContext(Dispatchers.IO) {
                getMangaSaveDir(tasks.first().manga, create = false)?.uri
            }
            return DocumentFile.fromTreeUri(context, pickDirectoryRequest.launchAndAwait(defaultUri))
                ?: throw IOException("Cannot get destination directory")
        }
        var pickedDir = if (withContext(Dispatchers.IO) { getDefaultSaveDir() == null }) pickDir() else null
        val mangaDirs = HashMap<Long, DocumentFile>()

        val result = ArrayList<Uri>(tasks.size)
        for (task in tasks) {
            val pageUrl = pageLoader.getPageUrl(task.page).toUri()
            val pageUri = pageLoader.loadPage(task.page, force = false)
            val name = task.getFileBaseName(context.resources, settings.pagesSaveMangaTitleLength) +
                "." + getPageExtension(pageUrl, pageUri)
            val destinationDir = pickedDir ?: withContext(Dispatchers.IO) {
                mangaDirs[task.manga.id] ?: getMangaSaveDir(task.manga, create = true)?.also {
                    mangaDirs[task.manga.id] = it
                }
            }
            val destination = saveNewDocument(destinationDir, name, pageUri) ?: run {
                if (pickedDir != null) throw IOException("Cannot create destination file")
                pickDir().also { pickedDir = it }.let { manualDir ->
                    saveNewDocument(manualDir, name, pageUri) ?: throw IOException("Cannot create destination file")
                }
            }
            result.add(destination)
        }
        return result
    }

    /**
     * Copies the pages next to the task's one for the crop editor to stitch on. Either side is left out
     * when the caller knows no such page or it fails to load; the page itself is saved regardless.
     */
    private suspend fun saveAdjacentToTempFiles(task: Task): AdjacentFiles = coroutineScope {
        val previous = async { saveAdjacentToTempFile(task.previousPage) }
        val next = async { saveAdjacentToTempFile(task.nextPage) }
        AdjacentFiles(previous.await(), next.await())
    }

    private suspend fun saveAdjacentToTempFile(page: ContentPage?): File? {
        page ?: return null
        return runCatchingCancellable {
            val pageUri = getPageLoader().loadPage(page, force = false)
            val destination = createTempOutputFile(ADJACENT_EXTENSION)
            try {
                copyImpl(pageUri, destination.toUri())
                ensurePlatformDecodable(destination)
            } catch (e: Throwable) {
                destination.delete()
                throw e
            }
        }.onFailure { it.printStackTraceDebug() }.getOrNull()
    }

    /**
     * The crop editor (uCrop) and the region crop read the file with the platform decoder, which cannot
     * open JPEG XL (or AVIF below Android 12): the editor failed to load and closed at once, saving
     * nothing. Such a page is decoded with the app's own decoders and rewritten as a lossless PNG.
     */
    private suspend fun ensurePlatformDecodable(file: File): File = runInterruptible(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            return@runInterruptible file
        }
        val bitmap = BitmapDecoderCompat.decode(file)
        val converted = File.createTempFile("decoded_", ".png", file.parentFile)
        try {
            converted.outputStream().buffered().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IOException("Cannot re-encode ${file.name}")
                }
            }
        } catch (e: Throwable) {
            converted.delete()
            throw e
        } finally {
            bitmap.recycle()
        }
        file.delete()
        converted
    }

    private suspend fun getPageExtension(url: Uri, fileUri: Uri): String {
        val name = requireNotNull(
            if (url.isZipUri() || url.isContentZipUri()) {
                url.fragment?.substringAfterLast(File.separatorChar)
            } else {
                url.lastPathSegment
            },
        ) { "Invalid page url: $url" }
        var extension = name.substringAfterLast('.', "")
        if (extension.length !in 2..4) {
            extension = fileUri.toFileOrNull()?.let { file -> getImageExtension(file) } ?: EXTENSION_FALLBACK
        }
        return extension
    }

    private suspend fun getOutputFormat(url: Uri, fileUri: Uri): OutputFormat {
        val ext = getPageExtension(url, fileUri)
        return when {
            ext.equals("jpg", true) || ext.equals("jpeg", true) -> OutputFormat("jpg", Bitmap.CompressFormat.JPEG)
            // Lossy pages written back as PNG come out several times larger than they arrived.
            ext.equals("webp", true) -> OutputFormat("webp", webpCompressFormat())
            else -> OutputFormat("png", Bitmap.CompressFormat.PNG)
        }
    }

    /**
     * A JPEG is re-encoded at about the quality it came with, so a crop or a stitched strip stays about
     * as large as its pages; a fixed high quality nearly doubles a typical webtoon page.
     */
    private suspend fun cropQuality(format: OutputFormat, source: File): Int = when (format.compressFormat) {
        Bitmap.CompressFormat.JPEG -> runInterruptible(Dispatchers.IO) { estimateJpegQuality(source) }
            ?.coerceIn(MIN_JPEG_QUALITY, CROP_QUALITY)
            ?: CROP_QUALITY

        Bitmap.CompressFormat.PNG -> CROP_QUALITY
        else -> WEBP_QUALITY
    }

    @Suppress("DEPRECATION")
    private fun webpCompressFormat(): Bitmap.CompressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Bitmap.CompressFormat.WEBP_LOSSY
    } else {
        Bitmap.CompressFormat.WEBP
    }

    /**
     * Drops what an editor session killed with the process left behind; a stitched page can be large.
     * Anything this recent may still be in use, for example a page handed to a share sheet.
     */
    private suspend fun deleteStaleTempFiles() = runInterruptible(Dispatchers.IO) {
        val dir = context.getExternalFilesDir(TEMP_DIR) ?: return@runInterruptible
        val threshold = System.currentTimeMillis() - STALE_TEMP_FILE_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < threshold) file.delete()
        }
    }

    private fun createTempOutputFile(extension: String): File {
        val dir = checkNotNull(context.getExternalFilesDir(TEMP_DIR))
        return File.createTempFile("crop_", ".$extension", dir)
    }

    private suspend fun <I> ActivityResultLauncher<I>.launchAndAwait(input: I): Uri {
        continuation?.cancel()
        return withContext(Dispatchers.Main) {
            try {
                suspendCancellableCoroutine { cont ->
                    continuation = cont
                    launch(input)
                }
            } finally {
                continuation = null
            }
        }
    }

    private suspend fun getPageLoader() = withContext(Dispatchers.Main.immediate) {
        pageLoaderProvider.get()
    }

    /** The configured directory, or null when the user is asked for a destination every time. */
    private fun getDefaultSaveDir(): DocumentFile? = if (settings.isPagesSavingAskEnabled) {
        null
    } else {
        settings.getPagesSaveDir(context)
    }

    /**
     * The configured directory, or its folder for [manga] when per-manga folders are on. Without
     * [create] a missing folder falls back to the directory itself, so a picker opened there and then
     * cancelled leaves no empty folder behind.
     */
    private fun getMangaSaveDir(manga: Content, create: Boolean): DocumentFile? {
        val root = settings.getPagesSaveDir(context) ?: return null
        if (!settings.isPagesSavePerMangaFolder) {
            return root
        }
        val name = manga.title.toExportFileName(MANGA_FOLDER_NAME_LENGTH)
        return root.findFile(name)?.takeIf { it.isDirectory }
            ?: if (create) root.createDirectory(name) else root
    }

    private fun getSource(uri: Uri): Source = when {
        uri.isFileUri() -> uri.toFile().source()
        uri.isZipUri() -> FileSystem.SYSTEM.openZip(uri.schemeSpecificPart.toPath())
            .source(requireNotNull(uri.fragment).toPath())

        uri.isContentZipUri() -> ContentZipArchive.openEntry(context.contentResolver, uri).source()
        uri.scheme == ContentResolver.SCHEME_CONTENT -> context.contentResolver.openInputStream(uri)?.source()
            ?: throw IOException("Input stream is null: $uri")

        else -> throw IllegalArgumentException("Bad uri $uri: unsupported scheme")
    }

    private suspend fun copyImpl(source: Uri, destination: Uri) = withContext(Dispatchers.IO) {
        runInterruptible {
            context.contentResolver.openOutputStream(destination) ?: throw IOException("Output stream is null")
        }.sink().buffer().use { sink ->
            getSource(source).use { input ->
                sink.writeAllCancellable(input)
            }
        }
    }

    private suspend fun getImageExtension(file: File): String? = runInterruptible(Dispatchers.IO) {
        MimeTypes.getExtension(BitmapDecoderCompat.probeMimeType(file))
    }

    private suspend fun getImageBounds(file: File): Pair<Int, Int> = runInterruptible(Dispatchers.IO) {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, options)
        options.outWidth to options.outHeight
    }

    private class AdjacentFiles(val previous: File?, val next: File?) {

        fun delete() {
            previous?.delete()
            next?.delete()
        }
    }

    private data class OutputFormat(
        val extension: String,
        val compressFormat: Bitmap.CompressFormat,
    )

    data class Task(
        val manga: Content,
        val chapterId: Long,
        val pageNumber: Int,
        val page: ContentPage,
        /** Neighbours in the same chapter that the crop editor offers to stitch on, when known. */
        val previousPage: ContentPage? = null,
        val nextPage: ContentPage? = null,
        val stitchDirection: StitchDirection = StitchDirection.TOP_TO_BOTTOM,
    ) {

        /** `Title - Chapter 105 - Page 14`; a name already taken gets a numeric suffix. */
        fun getFileBaseName(resources: Resources, mangaTitleLength: Int): String {
            val chapter = manga.findChapterById(chapterId)
            val chapterLabel = chapter?.let { ch ->
                val number = ch.numberString()
                val volume = ch.volumeString()
                when {
                    number != null && volume != null ->
                        resources.getString(R.string.chapter_volume_number, volume, number)

                    number != null -> resources.getString(R.string.chapter_number, number)
                    !ch.title.isNullOrBlank() -> ch.title?.toExportFileName(CHAPTER_TITLE_LENGTH)
                    else -> null
                }
            }
            return listOfNotNull(
                manga.title.toExportFileName(mangaTitleLength.coerceAtLeast(0)),
                chapterLabel,
                resources.getString(R.string.reader_page_label, pageNumber),
            ).joinToString(" - ").toExportFileName()
        }
    }

    @AssistedFactory
    interface Factory {

        fun create(activityResultCaller: ActivityResultCaller): PageSaveHelper
    }

    private companion object {

        private val exportCreationMutex = Mutex()

        private const val CROP_QUALITY = 95
        private const val MIN_JPEG_QUALITY = 60
        private const val WEBP_QUALITY = 90
        private const val EXTENSION_FALLBACK = "png"
        private const val TEMP_DIR = "pages"
        private const val MANGA_FOLDER_NAME_LENGTH = 100
        private const val CHAPTER_TITLE_LENGTH = 48
        private const val ADJACENT_EXTENSION = "tmp"
        private const val STALE_TEMP_FILE_AGE_MS = 60 * 60 * 1000L
    }
}

internal fun croppedPageExportName(baseName: String, extension: String, asSeparateCopy: Boolean): String =
    if (asSeparateCopy) "$baseName-crop.$extension" else "$baseName.$extension"
