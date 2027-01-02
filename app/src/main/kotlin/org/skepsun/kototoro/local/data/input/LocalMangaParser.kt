package org.skepsun.kototoro.local.data.input

import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.local.shared.ComicInfo
import org.skepsun.kototoro.local.shared.LocalBookReader
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toFile
import androidx.core.net.toUri
import com.github.tvbox.osc.base.App
import com.hippo.unifile.UniFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import okio.openZip
import org.jetbrains.annotations.Blocking
import java.util.zip.ZipInputStream
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.image.VideoFrameFetcher.Companion.toVideoFrameUrl
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.core.util.AlphanumComparator
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.MimeTypes
import org.skepsun.kototoro.core.util.ext.URI_SCHEME_ZIP
import org.skepsun.kototoro.core.util.ext.isDirectory
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isImage
import org.skepsun.kototoro.core.util.ext.isRegularFile
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.zip.ZIP_ROOT_PATH
import org.skepsun.kototoro.core.util.zip.ZipEntryNames
import org.skepsun.kototoro.core.util.zip.toZipEntryPath
import org.skepsun.kototoro.core.util.zip.zipEntryName
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.toFileNameSafe
import org.skepsun.kototoro.core.util.ext.isNetworkUri
import org.skepsun.kototoro.core.util.ext.toZipUri
import org.skepsun.kototoro.core.util.ext.toListSorted
import org.skepsun.kototoro.core.util.ext.toUnderlyingZipUri
import org.skepsun.kototoro.core.util.ext.withFragmentFrom
import org.skepsun.kototoro.local.data.ContentIndex
import org.skepsun.kototoro.local.data.LocalSafArchiveCache
import org.skepsun.kototoro.local.data.hasZipExtension
import org.skepsun.kototoro.local.data.isZipArchive
import org.skepsun.kototoro.local.data.output.LocalContentOutput.Companion.ENTRY_NAME_INDEX
import org.skepsun.kototoro.local.epub.LocalEpubParser
import org.skepsun.kototoro.local.epub.buildEpubChapterUrl
import org.skepsun.kototoro.local.epub.parseEpubChapterIndex
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.longHashCode
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.parsers.util.toTitleCase
import java.io.File
import java.util.LinkedHashSet

/**
 * Content root {dir or zip file}
 * |--- index.json (optional)
 * |--- Page 1.png
 * |--- Page 2.png
 * |---Chapter 1/(dir or zip, optional)
 * |------Page 1.1.png
 * :
 * L--- Page x.png
 */
/**
 * The page files that belong to a chapter inside [rootPath].
 *
 * [pattern] is what the content index recorded for the chapter, and it only ever describes the
 * downloader's file names (`%08d_%04d%04d`): the local scan writes that pattern for whatever it
 * finds on disk, while imported or hand-copied folders keep their own names (`01.jpg`, `page_1.png`).
 * A pattern that matches nothing therefore has to fall back to the chapter's own directory instead of
 * resolving to zero pages - the symptom of getting this wrong is a reader that opens blank and whose
 * percentage never leaves -1.
 */
internal fun selectChapterEntries(
    entries: Sequence<Path>,
    rootPath: Path,
    pattern: Regex?,
    isImage: (Path) -> Boolean,
): List<Path> {
    val all = entries.toList()
    val matched = pattern?.let { regex -> all.filter { it.name.substringBefore('.').matches(regex) } }.orEmpty()
    if (matched.isNotEmpty()) {
        return matched
    }
    return all.filter { path ->
        path.parent == rootPath &&
            (isImage(path) || path.name.endsWith(".html", true) || path.name.endsWith(".xhtml", true))
    }
}

class LocalContentParser {

    private val uri: Uri?
    private val rootFile: File
    private val uniFile: UniFile?
    private val cacheDir: File
    private val displayName: String

    /** Random access to [rootFile]'s archive when it lives behind SAF; [rootFile] then only names it. */
    private val archive: ContentZipArchive?

    constructor(file: File, displayName: String = file.name, archive: ContentZipArchive? = null) {
        this.uri = null
        this.rootFile = file
        this.uniFile = null
        this.cacheDir = file.parentFile ?: App.getInstance().cacheDir
        this.displayName = displayName
        this.archive = archive
    }

    constructor(uri: Uri) {
        this.uri = uri
        this.uniFile = if (uri.scheme == "content" || uri.isContentZipUri()) {
            UniFile.fromUri(App.getInstance(), uri.toUnderlyingZipUri().buildUpon().fragment(null).build())
        } else {
            null
        }
        this.rootFile = if (uri.isFileUri()) {
            File(requireNotNull(uri.path) { "File uri path is null: $uri" })
        } else {
            File(App.getInstance().cacheDir, "saf_${uri.toString().longHashCode()}")
        }
        this.cacheDir = App.getInstance().cacheDir
        this.displayName = uniFile?.name ?: rootFile.name
        this.archive = null
    }

    constructor(file: UniFile, cacheDir: File) {
        this.uri = file.uri
        this.rootFile = file.filePath?.let(::File) ?: File(cacheDir, "saf_${file.uri.toString().longHashCode()}")
        this.uniFile = file
        this.cacheDir = cacheDir
        this.displayName = file.name ?: rootFile.name
        this.archive = null
    }

    internal fun getLinkedVideoDirectoryContent(
        episodes: List<Pair<String, UniFile>>,
        withDetails: Boolean,
    ): LocalContent {
        val root = checkNotNull(uniFile)
        val content = createUniFileContentInfo(root, LocalVideoSource).copy(
            chapters = if (withDetails) {
                episodes.mapIndexed { index, (name, file) ->
                    createUniFileChapter(file, name, index + 1, LocalVideoSource)
                }
            } else {
                null
            },
        )
        return LocalContent(content, rootFile, root.uri)
    }

    suspend fun getContent(withDetails: Boolean, forceRefresh: Boolean = false): LocalContent =
        getContentImpl(withDetails, forceRefresh, allowIndexWrite = true)

    private suspend fun getContentImpl(withDetails: Boolean, forceRefresh: Boolean, allowIndexWrite: Boolean): LocalContent {
        uniFile?.let { return getUniFileContent(it, withDetails, forceRefresh) }
        if (rootFile.isFile && displayName.endsWith(".txt", ignoreCase = true)) {
            return novelFileContent(rootFile.toUri().toString(), rootFile.lastModified(), withDetails)
        }
        if (!withDetails && displayName.endsWith(".epub", ignoreCase = true) && (archive != null || rootFile.isFile)) {
            return runInterruptible(Dispatchers.IO) {
                archive?.let { epubMetadataContent(it.fileSystem) }
                    ?: FileSystem.SYSTEM.openZip(rootFile.toOkioPath()).use(::epubMetadataContent)
            }
        }
        val hasIndexFile = rootFile.isDirectory && File(rootFile, ENTRY_NAME_INDEX).isFile
        if (rootFile.isFile && rootFile.name.endsWith(".epub", ignoreCase = true)) {
            val parser = org.skepsun.kototoro.local.epub.LocalEpubParser(rootFile)
            val content = parser.parseContent()
            if (content != null) {
                val fileUri = rootFile.toUri().toString()
                val updatedChapters = content.chapters?.map {
                    val index = parseEpubChapterIndex(it.url)
                        ?: it.url.substringAfterLast("chapter/").toIntOrNull()
                        ?: 0
                    it.copy(url = buildEpubChapterUrl(rootFile.absolutePath, index))
                }

                var extractedCoverUrl: String? = null
                runCatching {
                    okio.FileSystem.SYSTEM.openZip(rootFile.absolutePath.toPath()).use { zipFs ->
                        extractedCoverUrl = zipFs.findFirstImageUrl(ZIP_ROOT_PATH)
                    }
                }
                val updatedContent = content.copy(
                    url = fileUri,
                    publicUrl = fileUri,
                    chapters = if (withDetails) updatedChapters else null,
                    // The parser resolves the declared cover; the first image is only a fallback.
                    coverUrl = content.coverUrl?.takeIf(String::isNotBlank) ?: extractedCoverUrl ?: "",
                )
                return LocalContent(updatedContent, rootFile)
            }
        }

        // If the folder contains EPUB files, delegate to LocalEpubParser for proper parsing
        if (rootFile.isDirectory && !hasIndexFile) {
            val epubFiles = rootFile.listFiles { f -> f.isFile && f.name.endsWith(".epub", ignoreCase = true) }
            val novelFileCount = rootFile.listFiles { f -> f.isFile && f.name.isNovelName() }?.size ?: 0
            if (!allowIndexWrite) require(novelFileCount == 0) { "A local manga work is required" }
            if (novelFileCount > 1) {
                // A multi-volume folder: every .epub/.txt is a volume, not just the first one on disk.
                UniFile.fromFile(rootFile)?.let { return getUniFileContent(it, withDetails, forceRefresh) }
            }
            if (!epubFiles.isNullOrEmpty()) {
                val epubFile = epubFiles.first()
                val parser = org.skepsun.kototoro.local.epub.LocalEpubParser(epubFile)
                val epubContent = if (withDetails) parser.parseContent()
                    else LocalContentParser(epubFile).getContent(withDetails = false).manga
                if (epubContent != null) {
                    val rootUri = rootFile.toUri().toString()
                    val updatedChapters = epubContent.chapters?.map {
                        val idx = parseEpubChapterIndex(it.url)
                            ?: it.url.substringAfterLast("chapter/").toIntOrNull()
                            ?: 0
                        it.copy(url = buildEpubChapterUrl(epubFile.absolutePath, idx))
                    }
                    var extractedCoverUrl: String? = null
                    runCatching {
                        val tempParser = LocalContentParser(epubFile)
                        okio.FileSystem.SYSTEM.openZip(epubFile.absolutePath.toPath()).use { zipFs ->
                            extractedCoverUrl = with(tempParser) {
                                zipFs.findFirstImageUrl(ZIP_ROOT_PATH)
                            }
                        }
                    }
                    val updatedContent = epubContent.copy(
                        id = rootUri.longHashCode(),
                        url = rootUri,
                        publicUrl = rootUri,
                        chapters = if (withDetails) updatedChapters else null,
                        coverUrl = epubContent.coverUrl?.takeIf(String::isNotBlank) ?: extractedCoverUrl ?: "",
                    )
                    return LocalContent(updatedContent, rootFile)
                }
            }
        }

        return kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
            resolveFsAndPath().use { (fileSystem, rootPath) ->
                val index = org.skepsun.kototoro.local.data.ContentIndex.read(fileSystem, rootPath / org.skepsun.kototoro.local.data.output.LocalContentOutput.ENTRY_NAME_INDEX)
                val mangaInfo = index?.getContentInfo()
                if (mangaInfo != null) {
                    val coverEntry: okio.Path? = index.getCoverEntry()?.let { rootPath / it }?.takeIf {
                        fileSystem.exists(it)
                    }
                    // 获取隐藏的章节ID列表
                    val hiddenChapterIds = index.getHiddenChapterIds()

                    val resolvedLocalSource = when (mangaInfo.source?.contentType) {
                        org.skepsun.kototoro.parsers.model.ContentType.NOVEL, org.skepsun.kototoro.parsers.model.ContentType.HENTAI_NOVEL -> org.skepsun.kototoro.core.model.LocalNovelSource
                        org.skepsun.kototoro.parsers.model.ContentType.VIDEO, org.skepsun.kototoro.parsers.model.ContentType.HENTAI_VIDEO -> org.skepsun.kototoro.core.model.LocalVideoSource
                        else -> org.skepsun.kototoro.core.model.LocalMangaSource
                    }

                    val pagePaths by lazy {
                        fileSystem.listRecursively(rootPath)
                            .filter { it != coverEntry && it.name.isChapterPageName() && fileSystem.isRegularFile(it) }
                            .toList()
                    }
                    val isArchive = archive != null || rootFile.isZipArchive
                    val localCoverUrl = coverEntry?.let { buildChildUriString(it, resolve = true) }
                        ?: mangaInfo.coverUrl.takeIfLocalUrl()
                        ?: fileSystem.findFirstImageUrl(rootPath, recursive = true)

                    mangaInfo.copy(
                        coverUrl = localCoverUrl ?: mangaInfo.coverUrl,
                        largeCoverUrl = if (localCoverUrl != null) null else mangaInfo.largeCoverUrl,
                        chapters = mangaInfo.chapters?.mapNotNull { chapter ->
                            if (chapter.id in hiddenChapterIds) return@mapNotNull null
                            val fileName = index.getChapterFileName(chapter.id)
                            val path = fileName?.let { name ->
                                rootPath.resolveChapterPath(name)?.let { candidate ->
                                    candidate.takeIf(fileSystem::exists)
                                        ?: name.takeIf { it.endsWith(".cbz", ignoreCase = true) }
                                            ?.dropLast(4)
                                            ?.let { rootPath.resolveChapterPath(it) }
                                            ?.takeIf(fileSystem::exists)
                                }
                            }
                            val epubChapterIndex = parseEpubChapterIndex(chapter.url)
                            val hasPayload = when {
                                path == null && fileName == null && isArchive -> {
                                    val pattern = index.getChapterNamesPattern(chapter)
                                    pagePaths.any { it.name.substringBeforeLast('.').matches(pattern) }
                                }
                                path == null -> false
                                fileSystem.isRegularFile(path) -> true
                                path == rootPath && !isArchive -> pagePaths.any { it.parent == rootPath }
                                path == rootPath -> {
                                    val pattern = index.getChapterNamesPattern(chapter)
                                    pagePaths.any { it.name.substringBeforeLast('.').matches(pattern) } ||
                                        (mangaInfo.chapters?.size == 1 && mangaInfo.isLocal && pagePaths.isNotEmpty())
                                }
                                else -> pagePaths.any { it.segments.take(path.segments.size) == path.segments }
                            }
                            when {
                                !hasPayload -> chapter.takeIf { !it.source.isLocal && !it.url.isLocalChapterUrl() }
                                epubChapterIndex != null && path != null && !isArchive -> chapter.copy(
                                    url = buildEpubChapterUrl(path.toString(), epubChapterIndex),
                                    source = resolvedLocalSource,
                                )
                                else -> chapter.copy(
                                    url = buildChildUriString(path ?: rootPath, resolve = false),
                                    source = resolvedLocalSource,
                                )
                            }
                        },
                    )
            } else {
                val title = displayName.fileNameToTitle()
                var inferedSource: org.skepsun.kototoro.parsers.model.ContentSource = org.skepsun.kototoro.core.model.LocalMangaSource
                val flatFiles = fileSystem.listRecursively(rootPath).toList()
                if (flatFiles.any {
                        it.name.endsWith(".mp4", true) ||
                            it.name.endsWith(".mkv", true) ||
                            it.name.endsWith(".ts", true) ||
                            it.name.endsWith(".webm", true) ||
                            it.name.endsWith(".avi", true) ||
                            it.name.endsWith(".m3u8", true)
                    }) inferedSource = org.skepsun.kototoro.core.model.LocalVideoSource
                else if (flatFiles.any { it.name.endsWith(".epub", true) || it.name.endsWith(".txt", true) }) inferedSource = org.skepsun.kototoro.core.model.LocalNovelSource

                var detectedChapters: List<Pair<ContentChapter, String>>? = null
                // A chapter of an archive root is one of its entries, and an entry name is only
                // readable once its raw bytes are decoded (#682). Directories never need this.
                val entryNames = lazy { readEntryNames() }
                val shouldGenerateIndex = allowIndexWrite && rootFile.isDirectory && rootFile.canWrite() && fileSystem == okio.FileSystem.SYSTEM
                if (withDetails || shouldGenerateIndex) {
                    var detectedSource: org.skepsun.kototoro.parsers.model.ContentSource = org.skepsun.kototoro.core.model.LocalMangaSource
                    val chapters = fileSystem.listRecursively(rootPath)
                        .mapNotNullTo(HashSet()) { path ->
                            when {
                                !fileSystem.isRegularFile(path) -> null
                                path.isImage() -> path.parent
                                org.skepsun.kototoro.local.data.hasZipExtension(path.name) -> path
                                path.name.endsWith(".mp4", true) ||
                                    path.name.endsWith(".mkv", true) ||
                                    path.name.endsWith(".ts", true) ||
                                    path.name.endsWith(".webm", true) ||
                                    path.name.endsWith(".avi", true) ||
                                    path.name.endsWith(".m3u8", true) -> {
                                    detectedSource = org.skepsun.kototoro.core.model.LocalVideoSource
                                    path
                                }
                                path.name.endsWith(".epub", true) || path.name.endsWith(".txt", true) -> {
                                    detectedSource = org.skepsun.kototoro.core.model.LocalNovelSource
                                    path
                                }
                                else -> null
                            }
                        }.sortedWith(compareBy(org.skepsun.kototoro.core.util.AlphanumComparator()) { x -> x.toString() })
                    detectedChapters = chapters.mapIndexed { i, p ->
                        val relative = if (p.root == rootPath.root) p.relativeTo(rootPath) else p
                        val s = if (fileSystem == FileSystem.SYSTEM) {
                            relative.toString().removePrefix(Path.DIRECTORY_SEPARATOR)
                        } else {
                            relative.zipEntryName()
                        }
                        val chapter = ContentChapter(
                            id = "$i$s".longHashCode(),
                            title = entryNames.value.display(p.name)
                                .userFriendlyName().takeIf { it.isNotBlank() } ?: "1",
                            number = 0f,
                            volume = 0,
                            source = detectedSource,
                            uploadDate = 0L,
                            url = buildChildUriString(relative, resolve = false),
                            scanlator = null,
                            branch = null,
                        )
                        Pair(chapter, s)
                    }
                }

                val comicInfo = if (inferedSource == org.skepsun.kototoro.core.model.LocalMangaSource) {
                    fileSystem.readComicInfo(rootPath)
                } else {
                    null
                }
                // A single-chapter archive takes the chapter's own name and number from ComicInfo.
                if (comicInfo != null) {
                    detectedChapters = detectedChapters?.singleOrNull()?.let { (chapter, path) ->
                        listOf(chapter.copy(
                            title = comicInfo.title ?: chapter.title,
                            number = comicInfo.chapterNumber ?: chapter.number,
                        ) to path)
                    } ?: detectedChapters
                }
                val content = Content(
                    id = rootFile.absolutePath.longHashCode(),
                    title = title,
                    url = rootFile.toUri().toString(),
                    publicUrl = rootFile.toUri().toString(),
                    source = inferedSource,
                    coverUrl = fileSystem.findFirstImageUrl(rootPath)
                        ?: if (inferedSource == org.skepsun.kototoro.core.model.LocalVideoSource &&
                            fileSystem == okio.FileSystem.SYSTEM
                        ) {
                            // Listed paths go to buildChildUriString as they are, like findFirstImageUrl does; a cover
                            // fallback must never fail the whole detail load.
                            runCatching {
                                flatFiles.filter { it.isVideoFile() }
                                    .sortedWith(compareBy(org.skepsun.kototoro.core.util.AlphanumComparator()) { x -> x.toString() })
                                    .firstOrNull()
                                    ?.let { buildChildUriString(it, resolve = true).toVideoFrameUrl() }
                            }.getOrNull()
                        } else {
                            null
                        },
                    chapters = if (withDetails) detectedChapters?.map { it.first } else null,
                    altTitles = emptySet(),
                    rating = -1f,
                    contentRating = null,
                    tags = emptySet(),
                    state = null,
                    authors = emptySet(),
                    largeCoverUrl = null,
                    description = null,
                ).withComicInfo(comicInfo)

                if (shouldGenerateIndex && detectedChapters != null) {
                    runCatchingCancellable {
                        val newIndex = org.skepsun.kototoro.local.data.ContentIndex(null)
                        newIndex.setContentInfo(content.copy(chapters = null))
                        detectedChapters.forEachIndexed { idx, pair ->
                            newIndex.addChapter(IndexedValue(idx, pair.first), pair.second)
                        }
                        java.io.File(rootFile, org.skepsun.kototoro.local.data.output.LocalContentOutput.ENTRY_NAME_INDEX).writeText(newIndex.toString())
                    }.onFailure {
                        it.printStackTraceDebug()
                    }
                }

                content
            }.let { org.skepsun.kototoro.local.domain.model.LocalContent(it, rootFile, rootFile.toUri()) }
            }
        }
    }

    suspend fun getContentInfo(): Content? {
        uniFile?.let { file ->
            return if (file.isDirectory) {
                file.findFile(ENTRY_NAME_INDEX)?.openInputStream()?.bufferedReader()?.use { ContentIndex(it.readText()) }
                    ?.getContentInfo() ?: getUniFileContent(file, withDetails = false, forceRefresh = false).manga
            } else {
                getUniFileContent(file, withDetails = false, forceRefresh = false).manga
            }
        }
        val hasIndexFile = rootFile.isDirectory && File(rootFile, ENTRY_NAME_INDEX).isFile
        if (rootFile.isFile && rootFile.name.isNovelName()) {
            return getContent(withDetails = false).manga
        }

        if (rootFile.isDirectory && !hasIndexFile) {
            val epubFiles = rootFile.listFiles { f -> f.isFile && f.name.endsWith(".epub", ignoreCase = true) }
            if (!epubFiles.isNullOrEmpty()) {
                return getContent(withDetails = false).manga
            }
        }

        return kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
            resolveFsAndPath().use { (fileSystem, rootPath) ->
                val index = org.skepsun.kototoro.local.data.ContentIndex.read(fileSystem, rootPath / org.skepsun.kototoro.local.data.output.LocalContentOutput.ENTRY_NAME_INDEX)
                index?.getContentInfo()
            }
        }
    }

    /** Reopen a first-class local work after WorkManager restarted: Room does not store its chapters.
     * Never consult a network catalogue or copy an unseekable SAF document to the ordinary cache.
     */
    internal suspend fun getPersistentPreparationCatalogue(): List<ContentChapter> {
        val local = uniFile?.let { file ->
            getUniFileContent(file, withDetails = true, forceRefresh = false, seekableMangaOnly = true)
        } ?: run {
            require(uri?.isFileUri() == true && (rootFile.isDirectory || (rootFile.isZipArchive && !rootFile.name.isNovelName())))
            getContentImpl(withDetails = true, forceRefresh = false, allowIndexWrite = false)
        }
        return local.manga.chapters.orEmpty()
    }

    /** Explicit offline SR never spools a non-seekable provider into the ordinary cache. */
    internal suspend fun getSeekableArchivePages(chapter: ContentChapter): List<ContentPage> {
        val original = chapter.url.toUri()
        if (!original.isContentZipUri() && original.scheme != "content") {
            require(original.isZipUri() || original.isFileUri())
            // Unpacked folders, PDFs and loose images are not persistent ZIPs. In particular,
            // do not enumerate a folder's entire subtree merely to disable the offline action.
            if (original.isFileUri()) {
                val base = original.toFile()
                if (base.isDirectory) {
                    // A folder catalogue addresses its chapters as file:///book#chapter.cbz.
                    // Check precisely that child before opening anything, not the whole folder.
                    val relative = original.fragment.orEmpty()
                    require(relative.isNotBlank() && !File(relative).isAbsolute &&
                        relative.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
                        "A downloaded chapter archive inside this work is required"
                    }
                    val child = File(base, relative)
                    val parent = base.canonicalFile.toPath()
                    val resolved = child.canonicalFile
                    require(resolved.toPath().startsWith(parent) && resolved.isZipArchive && !resolved.name.isNovelName()) {
                        "A downloaded chapter archive inside this work is required"
                    }
                    return getPages(chapter.copy(url = resolved.toUri().toString()))
                }
                require(base.isZipArchive && !base.name.isNovelName()) { "A downloaded ZIP archive is required" }
            }
            return getPages(chapter)
        }
        val document = original.toUnderlyingZipUri().buildUpon().fragment(null).build()
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val zip = ContentZipArchive.openIfZip(App.getInstance().contentResolver, document)
                ?: throw java.io.IOException("A seekable ZIP download is required")
            zip.use {
                // A name for the virtual root only. Never reads/writes a physical file here.
                val virtual = File(cacheDir, "offline-sr-document.cbz")
                val local = chapter.copy(url = virtual.toUri().withFragmentFrom(original).toString())
                LocalContentParser(virtual, archive = it).getPages(local).map { page ->
                    val name = requireNotNull(page.url.toUri().fragment).also { entry -> require(entry.isNotEmpty()) }
                    page.copy(url = document.toZipUri(name).toString())
                }
            }
        }
    }

    suspend fun getPages(chapter: ContentChapter): List<ContentPage> {
        uniFile?.let { file ->
            if (file.isFile && file.name?.endsWith(".txt", ignoreCase = true) == true) {
                return listOf(ContentPage(chapter.id, file.uri.toString(), null, LocalNovelSource))
            }
            if (
                file.isFile && (
                    org.skepsun.kototoro.local.data.hasPdfExtension(file.name) ||
                        file.type.equals("application/pdf", ignoreCase = true)
                    )
            ) {
                return runInterruptible(Dispatchers.IO) {
                    org.skepsun.kototoro.local.data.LocalPdfPages.buildContentPages(
                        contentResolver = App.getInstance().contentResolver,
                        uri = file.uri,
                        source = chapter.source ?: LocalMangaSource,
                    )
                }
            }
            if (file.isDirectory) {
                return file.listFiles().orEmpty()
                    .filter { child -> child.isFile && child.name?.isImageName() == true }
                    .sortedWith(compareBy(AlphanumComparator()) { child -> child.name.orEmpty() })
                    .map { child ->
                        ContentPage(
                            id = child.uri.toString().longHashCode(),
                            url = child.uri.toString(),
                            preview = null,
                            source = chapter.source ?: LocalMangaSource,
                        )
                    }
            }
            return withRandomAccess(file) { localFile, archive ->
                val localUrl = localFile.toUri().withFragmentFrom(chapter.url.toUri()).toString()
                val localChapter = chapter.copy(url = localUrl)
                LocalContentParser(localFile, archive = archive).getPages(localChapter).map { page ->
                    val entry = page.url.toUri().fragment
                    val sourceUrl = if (entry.isNullOrEmpty()) file.uri.toString() else file.uri.toZipUri(entry).toString()
                    page.copy(url = sourceUrl)
                }
            }
        }
        return runInterruptible(Dispatchers.IO) {
            val chapterUri = chapter.url.toUri().resolve()
            if (org.skepsun.kototoro.local.data.LocalPdfPages.isPdfPageUri(chapterUri)) {
                return@runInterruptible listOf(
                    ContentPage(
                        id = chapterUri.toString().longHashCode(),
                        url = chapterUri.toString(),
                        preview = null,
                        source = chapter.source ?: LocalMangaSource,
                    ),
                )
            }
            if (archive == null && chapterUri.isFileUri()) {
                val chapterFile = chapterUri.toFile()
                if (org.skepsun.kototoro.local.data.LocalPdfPages.isPdfDocument(chapterFile)) {
                    return@runInterruptible org.skepsun.kototoro.local.data.LocalPdfPages.buildFilePages(
                        file = chapterFile,
                        source = chapter.source ?: LocalMangaSource,
                    )
                }
            }
            val fsAndPath = archive?.let {
                FsAndPath(it.fileSystem, chapterUri.fragment.orEmpty().toZipEntryPath(), isCloseable = false)
            } ?: chapterUri.resolveFsAndPath()
            fsAndPath.use { (fileSystem, rootPath) ->
                if (fileSystem.metadataOrNull(rootPath)?.isDirectory != true) {
                    return@runInterruptible listOf(
                        ContentPage(
                            id = chapterUri.toString().longHashCode(),
                            url = chapterUri.toString(),
                            preview = null,
                            source = chapter.source ?: LocalMangaSource,
                        )
                    )
                }
                val index = ContentIndex.read(fileSystem, rootPath / ENTRY_NAME_INDEX)
                val entries = fileSystem.listRecursively(rootPath)
                    .filter { fileSystem.isRegularFile(it) }
                // A chapter that the index cannot map is not an empty chapter: the index only knows
                // the downloader's file names, so anything imported or copied in keeps its own names
                // and has to be resolved from the directory itself.
                val pattern = index?.let { runCatching { it.getChapterNamesPattern(chapter) }.getOrNull() }
                selectChapterEntries(entries, rootPath, pattern) { it.isImage() }
                    .sortedWith(compareBy(AlphanumComparator()) { x -> x.toString() })
                    .map { x ->
                        val entryUri = if (archive != null) {
                            chapterUri.child(x, resolve = true, isZip = true)
                        } else {
                            chapterUri.child(x, resolve = true)
                        }.toString()
                        ContentPage(
                            id = entryUri.longHashCode(),
                            url = entryUri,
                            preview = null,
                            source = chapter.source ?: LocalMangaSource,
                        )
                    }
            }
        }
    }

    private suspend fun getUniFileContent(file: UniFile, withDetails: Boolean, forceRefresh: Boolean, seekableMangaOnly: Boolean = false): LocalContent {
        if (file.isFile) {
            if (seekableMangaOnly) require(file.name?.isNovelName() != true && file.name?.isVideoName() != true)
            if (file.name?.endsWith(".txt", ignoreCase = true) == true) {
                return novelFileContent(file.uri.toString(), file.lastModified(), withDetails, file.uri)
            }
            val directFile = file.filePath?.let(::File)?.takeIf { file.uri.scheme == "file" }
            if (directFile != null) {
                return LocalContentParser(directFile).getContent(withDetails, forceRefresh)
            }
            return withRandomAccess(file, forceRefresh, metadataOnly = !withDetails, allowMaterialization = !seekableMangaOnly) { localFile, archive ->
                val parsed = LocalContentParser(localFile, file.name ?: localFile.name, archive).getContent(withDetails)
                val stableCoverUrl = parsed.manga.coverUrl
                    ?.toUri()
                    ?.takeIf(Uri::isZipUri)
                    ?.fragment
                    ?.takeIf(String::isNotBlank)
                    ?.let { entry -> file.uri.toZipUri(entry).toString() }
                val localManga = parsed.manga.copy(
                    url = if (parsed.manga.isLocal) file.uri.toString() else parsed.manga.url,
                    publicUrl = if (parsed.manga.isLocal) file.uri.toString() else parsed.manga.publicUrl,
                    coverUrl = stableCoverUrl ?: parsed.manga.coverUrl,
                    chapters = parsed.manga.chapters?.map { chapter ->
                        if (!chapter.source.isLocal && !chapter.url.isLocalChapterUrl()) return@map chapter
                        val chapterUri = parseEpubChapterIndex(chapter.url)?.let { chapterIndex ->
                            buildEpubChapterUrl(file.uri.buildUpon().fragment(null).build().toString(), chapterIndex)
                        } ?: file.uri.withFragmentFrom(chapter.url.toUri()).toString()
                        chapter.copy(url = chapterUri)
                    },
                )
                // Capture metadata before releasing the parser's copy; storageUri owns subsequent reads.
                // A random-access parse has no copy at all, so the date comes from the document itself.
                LocalContent(localManga, localFile, file.uri).also { content ->
                    file.lastModified().takeIf { it > 0 }?.let { content.createdAt = it } ?: content.createdAt
                }
            }
        }

        val index = file.findFile(ENTRY_NAME_INDEX)
            ?.openInputStream()
            ?.bufferedReader()
            ?.use { ContentIndex(it.readText()) }
            ?: createUniFileIndex(file, withDetails, seekableMangaOnly)
        val info = checkNotNull(index.getContentInfo()) { "Invalid $ENTRY_NAME_INDEX in ${file.uri}" }
        val localSource = when (info.source?.contentType) {
            ContentType.NOVEL, ContentType.HENTAI_NOVEL -> LocalNovelSource
            ContentType.VIDEO, ContentType.HENTAI_VIDEO -> LocalVideoSource
            else -> LocalMangaSource
        }
        val epubFilesByTitle = lazy {
            file.walkRelative()
                .mapNotNull { (_, child) ->
                    child.name
                        ?.takeIf { it.endsWith(".epub", ignoreCase = true) }
                        ?.substringBeforeLast('.')
                        ?.let { title -> title to child }
                }
                .toMap()
        }
        val chapters = if (withDetails) {
            val listedFiles = file.listDocumentFiles()
            info.chapters?.mapNotNull { chapter ->
                if (chapter.id in index.getHiddenChapterIds()) return@mapNotNull null
                val epubChapterIndex = parseEpubChapterIndex(chapter.url)
                val fileName = index.getChapterFileName(chapter.id)
                val listedUri = fileName?.let(listedFiles::get)
                val child = if (listedUri != null) null else if (fileName != null) {
                    file.resolveRelative(fileName)
                } else chapter.scanlator
                    ?.takeIf { epubChapterIndex != null }
                    ?.let { epubFilesByTitle.value[it] }
                val hasPayload = child != null && child.exists() && if (child.isDirectory) {
                    if (fileName.isNullOrEmpty()) {
                        child.listFiles().orEmpty().any { page ->
                            page.isFile && page.name != index.getCoverEntry() && page.name.orEmpty().isChapterPageName()
                        }
                    } else {
                        child.walkRelative().any { (_, page) -> page.isFile && page.name.orEmpty().isChapterPageName() }
                    }
                } else {
                    child.isFile
                }
                val payloadUri = listedUri ?: child?.uri?.takeIf { hasPayload }
                if (payloadUri != null) {
                    val chapterUrl = epubChapterIndex?.let { chapterIndex ->
                        buildEpubChapterUrl(payloadUri.buildUpon().fragment(null).build().toString(), chapterIndex)
                    } ?: payloadUri.toString()
                    chapter.copy(url = chapterUrl, source = localSource)
                } else {
                    chapter.takeIf { !it.source.isLocal && !it.url.isLocalChapterUrl() }
                }
            }
        } else {
            null
        }
        val coverUrl = index.getCoverEntry()?.let(file::findFile)?.uri?.toString()
            ?: info.coverUrl.takeIfLocalUrl()
            ?: if (seekableMangaOnly) null else runInterruptible(Dispatchers.IO) { file.findFirstPageUrl() }
        val manga = info.copy(
            url = if (info.isLocal) file.uri.toString() else info.url,
            publicUrl = if (info.isLocal) file.uri.toString() else info.publicUrl,
            coverUrl = coverUrl ?: info.coverUrl,
            largeCoverUrl = if (coverUrl != null) null else info.largeCoverUrl,
            chapters = chapters,
        )
        return LocalContent(manga, rootFile, file.uri)
    }

    private suspend fun createUniFileIndex(root: UniFile, withDetails: Boolean, seekableMangaOnly: Boolean): ContentIndex {
        val entries = root.walkRelative()
        val videoEntries = entries.filter { (_, child) -> child.name?.isVideoName() == true }
        val novelEntries = entries.filter { (_, child) -> child.name?.isNovelName() == true }
        if (seekableMangaOnly) require(novelEntries.isEmpty() && videoEntries.isEmpty())
        val archiveEntries = entries.filter { (_, child) -> hasZipExtension(child.name.orEmpty()) }
        val imageEntries = entries.filter { (_, child) -> child.name?.isImageName() == true }
        val source = when {
            videoEntries.isNotEmpty() -> LocalVideoSource
            novelEntries.isNotEmpty() -> LocalNovelSource
            else -> LocalMangaSource
        }
        val chapters = ArrayList<Pair<ContentChapter, String?>>()
        val authors = LinkedHashSet<String>()
        var description: String? = null
        var epubCoverUrl: String? = null
        var order = 0
        var volume = 0

        if (source == LocalVideoSource) {
            videoEntries.forEach { (relativePath, child) ->
                order++
                chapters += createUniFileChapter(child, relativePath, order, LocalVideoSource) to relativePath
            }
        } else if (source == LocalNovelSource) {
            novelEntries.forEach { (relativePath, child) ->
                if (child.name?.endsWith(".epub", ignoreCase = true) == true) {
                    val parsed = runCatchingCancellable {
                        LocalContentParser(child, cacheDir).getContent(withDetails).manga
                    }.getOrNull()
                    parsed?.authors?.filterTo(authors) { it.isNotBlank() }
                    if (description == null) description = parsed?.description?.takeIf(String::isNotBlank)
                    // Keep the original document behind either a file ZIP or SAF ZIP cover URI.
                    if (epubCoverUrl == null) {
                        epubCoverUrl = parsed?.coverUrl?.toUri()
                            ?.takeIf { it.isZipUri() || it.isContentZipUri() }?.fragment
                            ?.takeIf(String::isNotBlank)
                            ?.let { entry -> child.uri.toZipUri(entry).toString() }
                    }
                    val internalChapters = parsed?.chapters.orEmpty()
                    if (internalChapters.isNotEmpty()) {
                        volume++
                        internalChapters.forEachIndexed { chapterIndex, chapter ->
                            order++
                            val chapterUri = buildEpubChapterUrl(
                                child.uri.buildUpon().fragment(null).build().toString(),
                                chapterIndex,
                            )
                            chapters += chapter.copy(
                                id = chapterUri.longHashCode(),
                                number = order.toFloat(),
                                volume = volume,
                                url = chapterUri,
                                scanlator = child.name?.substringBeforeLast('.'),
                                source = LocalNovelSource,
                            ) to relativePath
                        }
                        return@forEach
                    }
                }
                order++
                chapters += createUniFileChapter(child, relativePath, order, LocalNovelSource) to relativePath
            }
        } else {
            val imageParents = imageEntries.mapTo(LinkedHashSet()) { (relativePath, _) ->
                relativePath.substringBeforeLast('/', "")
            }
            imageParents.forEach { relativePath ->
                order++
                val chapterFile = if (relativePath.isEmpty()) root else root.resolveRelative(relativePath) ?: return@forEach
                chapters += createUniFileChapter(chapterFile, relativePath, order, LocalMangaSource) to relativePath
            }
            archiveEntries.forEach { (relativePath, child) ->
                order++
                chapters += createUniFileChapter(child, relativePath, order, LocalMangaSource) to relativePath
            }
        }

        check(chapters.isNotEmpty()) { "No supported local content in ${root.uri}" }
        val coverUrl = imageEntries.firstOrNull()?.second?.uri?.toString()
            ?: epubCoverUrl
            // No cover image anywhere: a local video series borrows a frame of its first episode.
            ?: videoEntries.firstOrNull()?.second?.uri?.toString()?.toVideoFrameUrl()
            ?: ""
        val content = createUniFileContentInfo(root, source).copy(
            coverUrl = coverUrl,
            authors = authors,
            description = description,
        )
        val comicInfo = if (!seekableMangaOnly && source == LocalMangaSource) root.readComicInfo() else null
        val index = ContentIndex(null)
        index.setContentInfo(content.withComicInfo(comicInfo))
        chapters.forEachIndexed { chapterIndex, (chapter, relativePath) ->
            index.addChapter(IndexedValue(chapterIndex, chapter), relativePath, null)
        }
        if (withDetails && !seekableMangaOnly) runCatchingCancellable {
            val indexFile = root.findFile(ENTRY_NAME_INDEX) ?: checkNotNull(root.createFile(ENTRY_NAME_INDEX))
            indexFile.openOutputStream().bufferedWriter().use { it.write(index.toString()) }
        }.onFailure { it.printStackTraceDebug() }
        return index
    }

    private fun createUniFileContentInfo(root: UniFile, source: ContentSource): Content {
        val url = root.uri.toString()
        return Content(
            id = url.longHashCode(),
            title = root.name.orEmpty().fileNameToTitle(),
            altTitles = emptySet(),
            url = url,
            publicUrl = url,
            rating = -1f,
            contentRating = null,
            coverUrl = "",
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = source,
            chapters = null,
        )
    }

    private fun createUniFileChapter(
        file: UniFile,
        relativePath: String,
        order: Int,
        source: org.skepsun.kototoro.parsers.model.ContentSource,
    ): ContentChapter {
        val url = file.uri.toString()
        val title = file.name?.substringBeforeLast('.')?.replace('_', ' ')?.toTitleCase().orEmpty()
        return ContentChapter(
            id = "$relativePath#$url".longHashCode(),
            title = title.ifBlank { order.toString() },
            number = order.toFloat(),
            volume = 0,
            url = url,
            scanlator = null,
            uploadDate = file.lastModified(),
            branch = null,
            source = source,
        )
    }

    /**
     * The first page of a folder that has no usable cover: a loose image, else the first image
     * inside the first chapter archive. The archive is streamed only up to that entry.
     */
    @Blocking
    private fun UniFile.findFirstPageUrl(): String? = runCatchingCancellable {
        val entries = walkRelative()
        entries.firstOrNull { (_, child) -> child.name?.isImageName() == true }
            ?.let { return@runCatchingCancellable it.second.uri.toString() }
        val archive = entries.firstOrNull { (_, child) -> hasZipExtension(child.name.orEmpty()) }?.second
            ?: return@runCatchingCancellable null
        val entryName = archive.openInputStream().use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                generateSequence { zip.nextEntry }
                    .firstOrNull { !it.isDirectory && it.name.substringAfterLast('/').isImageName() }
                    ?.name
            }
        } ?: return@runCatchingCancellable null
        archive.uri.toZipUri(entryName).toString()
    }.onFailure { it.printStackTraceDebug() }.getOrNull()

    /** ComicInfo.xml at the root of a work, else in its first chapter archive (Mihon writes one per chapter). */
    @Blocking
    private fun FileSystem.readComicInfo(rootPath: Path): ComicInfo? = runCatchingCancellable {
        fun FileSystem.atRoot(dir: Path): ComicInfo? = list(dir)
            .firstOrNull { it.name.equals(ComicInfo.FILE_NAME, ignoreCase = true) && isRegularFile(it) }
            ?.let { read(it) { readUtf8() } }
            ?.let(ComicInfo::parse)
        atRoot(rootPath) ?: list(rootPath)
            .filter { isRegularFile(it) && hasZipExtension(it.name) && this == FileSystem.SYSTEM }
            .minWithOrNull(compareBy(AlphanumComparator()) { it.name })
            ?.let { archive -> openZip(archive).use { zip -> zip.atRoot(ZIP_ROOT_PATH) } }
    }.onFailure { it.printStackTraceDebug() }.getOrNull()

    /** The same lookup for SAF folders; a chapter archive is streamed only up to its ComicInfo.xml. */
    @Blocking
    private fun UniFile.readComicInfo(): ComicInfo? = runCatchingCancellable {
        listFiles().orEmpty()
            .firstOrNull { it.isFile && it.name.equals(ComicInfo.FILE_NAME, ignoreCase = true) }
            ?.let { file -> file.openInputStream().use { it.readBytes().decodeToString() } }
            ?.let(ComicInfo::parse)
            ?: listFiles().orEmpty()
                .filter { it.isFile && hasZipExtension(it.name.orEmpty()) }
                .minWithOrNull(compareBy(AlphanumComparator()) { it.name.orEmpty() })
                ?.let { archive -> archive.readRootComicInfo() }
                ?.let(ComicInfo::parse)
    }.onFailure { it.printStackTraceDebug() }.getOrNull()

    /** ComicInfo.xml at the root of a SAF archive; it can sit anywhere, so only a provider that cannot seek is read through. */
    @Blocking
    private fun UniFile.readRootComicInfo(): String? {
        ContentZipArchive.open(App.getInstance().contentResolver, uri)?.use { archive ->
            val fileSystem = archive.fileSystem
            return fileSystem.list(ZIP_ROOT_PATH)
                .firstOrNull { it.name.equals(ComicInfo.FILE_NAME, ignoreCase = true) && fileSystem.isRegularFile(it) }
                ?.let { fileSystem.read(it) { readUtf8() } }
        }
        return openInputStream().use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                generateSequence { zip.nextEntry }
                    .firstOrNull { it.name.equals(ComicInfo.FILE_NAME, ignoreCase = true) }
                    ?.let { zip.readBytes().decodeToString() }
            }
        }
    }

    private fun UniFile.walkRelative(): List<Pair<String, UniFile>> {
        val result = ArrayList<Pair<String, UniFile>>()
        fun visit(directory: UniFile, prefix: String) {
            directory.listFiles().orEmpty()
                .sortedWith(compareBy(AlphanumComparator()) { it.name.orEmpty() })
                .forEach { child ->
                    val name = child.name ?: return@forEach
                    if (name.startsWith('.') || name == ENTRY_NAME_INDEX) return@forEach
                    val relativePath = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (child.isDirectory) visit(child, relativePath) else result += relativePath to child
                }
        }
        visit(this, "")
        return result
    }

    /**
     * The files directly in this folder, by name, if the user picked it with the system's folder picker. [UniFile]
     * asks the system several times about every single file, which takes seconds for a work with hundreds of chapters.
     */
    private fun UniFile.listDocumentFiles(): Map<String, Uri> {
        val folder = uri
        if (folder.scheme != "content" || !DocumentsContract.isTreeUri(folder)) return emptyMap()
        return runCatchingCancellable {
            val folderId = DocumentsContract.getDocumentId(folder)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, folderId)
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
            App.getInstance().contentResolver.query(children, columns, null, null, null)?.use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val type = cursor.getString(2)
                        if (type.isNullOrEmpty() || type == Document.MIME_TYPE_DIR) continue
                        put(name, DocumentsContract.buildDocumentUriUsingTree(folder, id))
                    }
                }
            }
        }.onFailure { it.printStackTraceDebug() }.getOrNull().orEmpty()
    }

    private fun UniFile.resolveRelative(relativePath: String): UniFile? {
        if (relativePath.isEmpty()) return this
        val segments = relativePath.split('/').filter(String::isNotEmpty)
        if (segments.any { it == "." || it == ".." }) return null
        return segments.fold(this as UniFile?) { parent, name ->
            parent?.findFile(name) ?: if (name.endsWith(".cbz", ignoreCase = true)) {
                parent?.findFile(name.substringBeforeLast('.'))
            } else {
                null
            }
        }
    }

    private fun Path.resolveChapterPath(relativePath: String): Path? {
        if (relativePath.isEmpty()) return this
        val path = relativePath.toPath()
        if (path.isAbsolute || path.segments.any { it == "." || it == ".." }) return null
        return this / path
    }

    private fun String.isChapterPageName(): Boolean =
        isImageName() || endsWith(".html", true) || endsWith(".xhtml", true)

    private fun String.isImageName(): Boolean =
        MimeTypes.getMimeTypeFromExtension(this)?.isImage == true

    private fun Path.isVideoFile(): Boolean = name.isVideoName()

    private fun String.isVideoName(): Boolean = endsWith(".mp4", true) ||
        endsWith(".mkv", true) ||
        endsWith(".ts", true) ||
        endsWith(".webm", true) ||
        endsWith(".avi", true) ||
        endsWith(".m3u8", true)

    private fun String.isNovelName(): Boolean = endsWith(".epub", true) || endsWith(".txt", true)

    /**
     * Runs [action] on a SAF archive through random access, or through a temporary copy when the
     * provider cannot seek. The [File] names the archive either way and keeps the content id the
     * copy has always had; with a non-null [ContentZipArchive] it does not exist on disk.
     */
    private suspend fun <T> withRandomAccess(
        file: UniFile,
        forceRefresh: Boolean = false,
        metadataOnly: Boolean = false,
        allowMaterialization: Boolean = true,
        action: suspend (File, ContentZipArchive?) -> T,
    ): T {
        // Chapter parsing still needs a real EPUB file; metadata can use the ZIP descriptor directly.
        val fileName = file.name.orEmpty()
        val hasKnownZipExt = hasZipExtension(fileName)
        val mayProbeZipMagic = !hasKnownZipExt && (
            org.skepsun.kototoro.local.data.isZipMimeType(file.type) ||
                (!fileName.contains('.') && fileName.isNotEmpty())
            )
        if ((hasKnownZipExt || mayProbeZipMagic) && (metadataOnly || !fileName.endsWith(".epub", ignoreCase = true))) {
            val archive = runInterruptible(Dispatchers.IO) {
                val resolver = App.getInstance().contentResolver
                if (hasKnownZipExt) {
                    ContentZipArchive.open(resolver, file.uri)
                } else {
                    ContentZipArchive.openIfZip(resolver, file.uri)
                }
            }
            if (archive != null) {
                return archive.use { action(LocalSafArchiveCache.target(cacheDir, file.safCopyName()), it) }
            }
        }
        check(allowMaterialization) { "A seekable ZIP download is required" }
        return withMaterialized(file, forceRefresh) { action(it, null) }
    }

    private fun epubMetadataContent(zip: FileSystem): LocalContent {
        val metadata = LocalBookReader().readEpubMetadata(zip, displayName.fileNameToTitle())
        val cover = metadata.cover?.takeIf { zip.exists("/$it".toPath()) }
            ?: zip.listRecursively("/".toPath()).filter { it.isImage() }.minOrNull()
                ?.toString()?.removePrefix("/")
        val base = novelFileContent(rootFile.toUri().toString(), rootFile.lastModified(), withDetails = false)
        return base.copy(manga = base.manga.copy(
            title = metadata.title,
            authors = metadata.authors.toSet(),
            description = metadata.description ?: "EPUB Ebook: ${metadata.title}",
            coverUrl = cover?.let { rootFile.toZipUri(it).toString() }.orEmpty(),
            tags = setOf(ContentTag("EPUB", "epub", LocalNovelSource)),
        ))
    }

    /** A text document is one chapter; listing it needs only its name and stable storage identity. */
    private fun novelFileContent(
        reference: String,
        modified: Long,
        withDetails: Boolean,
        storageUri: Uri? = null,
    ): LocalContent {
        val title = displayName.fileNameToTitle()
        val chapters = if (withDetails) listOf(ContentChapter(
            id = "$reference#text".longHashCode(), title = title, number = 1f, volume = 0, url = reference,
            scanlator = null, uploadDate = modified, branch = null, source = LocalNovelSource,
        )) else null
        val content = Content(
            id = rootFile.absolutePath.longHashCode(), title = title, altTitles = emptySet(),
            url = reference, publicUrl = reference, rating = -1f, contentRating = null, coverUrl = "",
            tags = emptySet(), state = ContentState.FINISHED, authors = emptySet(),
            source = LocalNovelSource, chapters = chapters,
        )
        return LocalContent(content, rootFile, storageUri).also { it.createdAt = modified }
    }

    private suspend fun <T> withMaterialized(
        file: UniFile,
        forceRefresh: Boolean = false,
        action: suspend (File) -> T,
    ): T {
        return LocalSafArchiveCache.withArchive(
            cacheDir = cacheDir,
            fileName = file.safCopyName(),
            sourceLength = file.length(),
            sourceModified = file.lastModified(),
            forceRefresh = forceRefresh,
            openInput = file::openInputStream,
            action = action,
        )
    }

    private fun UniFile.safCopyName(): String {
        val extension = name?.substringAfterLast('.', "").orEmpty()
        val suffix = extension.takeIf(String::isNotEmpty)?.let { ".$it" }.orEmpty()
        return "${uri.toString().longHashCode()}$suffix"
    }

    private fun buildChildUriString(path: Path, resolve: Boolean): String {
        return uri?.child(path, resolve).toString()
            .takeIf { uri != null }
            ?: rootFile.buildChildUriString(path, resolve, isZip = archive != null || rootFile.isZipArchive)
    }

    private fun resolveFsAndPath(): FsAndPath {
        archive?.let { return FsAndPath(it.fileSystem, ZIP_ROOT_PATH, isCloseable = false) }
        return uri?.resolveFsAndPath() ?: rootFile.resolveFsAndPath()
    }

    private fun Uri.child(path: Path, resolve: Boolean, isZip: Boolean = isZipUri() || fileFromPath().isZipArchive): Uri {
        val file = fileFromPath()
        val builder = buildUpon()
        if (isZip) {
            builder.scheme(URI_SCHEME_ZIP)
        }
        if (isZip) {
            builder.fragment(path.zipEntryName())
        } else if (!resolve) {
            builder.fragment(path.entryNameUnder(file.toOkioPath()).ifEmpty { null })
        } else {
            builder.appendEncodedPath(path.relativeTo(file.toOkioPath()).toString())
        }
        return builder.build()
    }

    private fun FileSystem.findFirstImageUrl(
        rootPath: Path,
        recursive: Boolean = false
    ): String? = runCatchingCancellable {
        val list = list(rootPath)
        for (file in list.sortedWith(compareBy(AlphanumComparator()) { x -> x.name })) {
            if (isRegularFile(file)) {
                if (file.isImage()) {
                    return@runCatchingCancellable buildChildUriString(file, resolve = true)
                }
                // Archives nested in an archive cannot be addressed by a single zip URI.
                if (recursive && file.isZip() && this == FileSystem.SYSTEM) {
                    // Address the page inside the chapter archive, which is what CbzFetcher decodes.
                    val entry = openZip(file).use { zipFs ->
                        zipFs.listRecursively(ZIP_ROOT_PATH)
                            .filter { zipFs.isRegularFile(it) && it.isImage() }
                            .minWithOrNull(compareBy(AlphanumComparator()) { it.toString() })
                    }
                    if (entry != null) {
                        return@runCatchingCancellable buildChildUriString(file, resolve = true).toUri()
                            .toZipUri(entry.zipEntryName())
                            .toString()
                    }
                }
            } else if (recursive && isDirectory(file)) {
                findFirstImageUrl(file, true)?.let {
                    return@runCatchingCancellable it
                }
            }
        }
        if (recursive) {
            null
        } else {
                findFirstImageUrl(rootPath, recursive = true)
            }
        }.onFailure { e ->
            e.printStackTraceDebug()
    }.getOrNull()

    /**
     * The entry names the archive's author wrote. An archive behind SAF already holds the channel it
     * was opened with, so only a plain file has to be read again.
     */
    private fun readEntryNames(): ZipEntryNames = when {
        archive != null -> archive.entryNames
        rootFile.isFile -> ZipEntryNames.read(rootFile)
        else -> ZipEntryNames.EMPTY
    }

    private fun String.userFriendlyName(): String = substringBeforeLast('.')
        .replace('_', ' ')
        .toTitleCase()

    private class FsAndPath(
        val fileSystem: FileSystem,
        val path: Path,
        private val isCloseable: Boolean,
    ) : AutoCloseable {

        override fun close() {
            if (isCloseable) {
                fileSystem.close()
            }
        }

        operator fun component1() = fileSystem

        operator fun component2() = path
    }

    companion object {

        private val REGEX_PARENT_PATH_PREFIX = Regex("^(/\\.\\.)+")

        @Blocking
        fun getOrNull(file: File): LocalContentParser? {
            if (!file.canRead()) {
                return null
            }
            if (file.isZipArchive) {
                return LocalContentParser(file)
            }
            if (!file.isDirectory) {
                return null
            }
            return LocalContentParser(file).takeIf { file.hasSupportedLocalContent() }
        }

        @Blocking
        fun getOrNull(file: UniFile, cacheDir: File): LocalContentParser? {
            if (!file.canRead()) return null
            if (file.isFile && file.name?.hasSupportedLocalContentExtension() == true) {
                return LocalContentParser(file, cacheDir)
            }
            if (!file.isDirectory) return null
            return LocalContentParser(file, cacheDir).takeIf { file.hasSupportedLocalContent() }
        }

        suspend fun find(roots: Iterable<File>, manga: Content): LocalContentParser? = channelFlow {
            val fileName = manga.title.toFileNameSafe()
            val idFileName = "${manga.id}_$fileName"
            for (root in roots) {
                launch {
                    val parser = getOrNull(File(root, fileName))
                        ?: getOrNull(File(root, "$fileName.cbz"))
                        ?: getOrNull(File(root, idFileName))
                        ?: getOrNull(File(root, "$idFileName.cbz"))
                    val info = runCatchingCancellable { parser?.getContentInfo() }.getOrNull()
                    if (info?.id == manga.id) {
                        send(parser)
                    } else if (parser != null && root.name == manga.title.toFileNameSafe()) {
                        send(parser)
                    }
                }
            }
        }.flowOn(Dispatchers.Default).firstOrNull()

        private fun Path.isImage(): Boolean = MimeTypes.getMimeTypeFromExtension(name)?.isImage == true

        private fun Path.isZip(): Boolean = hasZipExtension(name)

        private fun File.hasSupportedLocalContent(): Boolean {
            if (File(this, ENTRY_NAME_INDEX).isFile) {
                return true
            }
            return walkTopDown()
                .onEnter { dir -> dir == this || !dir.isHidden }
                .any { child ->
                    child.isFile && (
                        child.name.hasSupportedLocalContentExtension() ||
                            MimeTypes.getMimeTypeFromExtension(child.name)?.isImage == true
                        )
                }
        }

        private fun UniFile.hasSupportedLocalContent(): Boolean {
            val pending = ArrayDeque<UniFile>()
            pending.add(this)
            while (pending.isNotEmpty()) {
                val current = pending.removeFirst()
                for (child in current.listFiles().orEmpty()) {
                    val name = child.name ?: continue
                    if (name.startsWith('.')) continue
                    if (child.isDirectory) {
                        pending.addLast(child)
                    } else if (
                        name == ENTRY_NAME_INDEX ||
                        name.hasSupportedLocalContentExtension() ||
                        MimeTypes.getMimeTypeFromExtension(name)?.isImage == true
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        private fun String.hasSupportedLocalContentExtension(): Boolean {
            return endsWith(".epub", ignoreCase = true) ||
                endsWith(".txt", ignoreCase = true) ||
                endsWith(".cbz", ignoreCase = true) ||
                endsWith(".zip", ignoreCase = true) ||
                endsWith(".mp4", ignoreCase = true) ||
                endsWith(".mkv", ignoreCase = true) ||
                endsWith(".ts", ignoreCase = true) ||
                endsWith(".webm", ignoreCase = true) ||
                endsWith(".avi", ignoreCase = true) ||
                endsWith(".m3u8", ignoreCase = true)
        }

        private fun Uri.resolve(): Uri = if (isFileUri()) {
            val file = toFile()
            if (file.isZipArchive) {
                this
            } else if (file.isDirectory) {
                file.resolve(fragment.orEmpty()).toUri()
            } else {
                this
            }
        } else {
            this
        }

        private fun Uri.fileFromPath(): File = File(requireNotNull(path) { "Uri path is null: $this" })

        /** Fills what the folder name and pages cannot tell from ComicInfo.xml; detected chapters stay as they are. */
        private fun Content.withComicInfo(info: ComicInfo?): Content {
            if (info == null) return this
            return copy(
                title = info.series ?: title,
                description = info.summary ?: description,
                authors = info.authors.toSet().ifEmpty { authors },
                tags = info.allTags.mapTo(LinkedHashSet()) { ContentTag(title = it, key = it.lowercase(), source = source) }
                    .ifEmpty { tags },
                state = when (info.status) {
                    ComicInfo.Status.ONGOING -> ContentState.ONGOING
                    ComicInfo.Status.FINISHED -> ContentState.FINISHED
                    ComicInfo.Status.ABANDONED -> ContentState.ABANDONED
                    ComicInfo.Status.PAUSED -> ContentState.PAUSED
                    null -> state
                },
                contentRating = if (info.isAdult) ContentRating.ADULT else contentRating,
                publicUrl = info.web ?: publicUrl,
            )
        }

        /** A cover URL that needs neither the network nor the source: a file, zip or content URI. */
        private fun String?.takeIfLocalUrl(): String? = this?.takeIf { it.isNotBlank() && !it.toUri().isNetworkUri() }

        private fun File.buildChildUriString(path: Path, resolve: Boolean, isZip: Boolean = isZipArchive): String {
            val relative = path.entryNameUnder(if (isZip) null else toOkioPath())
            return if (isZip) {
                toZipUri(relative).toString()
            } else if (!resolve) {
                if (relative.isBlank()) {
                    toURI().toString()
                } else {
                    // Encode the actual filename as fragment data (e.g. literal "%2F" or "#"),
                    // not as a ready-made escaped URI component.
                    toURI().toString().toUri().buildUpon().fragment(relative).build().toString()
                }
            } else {
                resolve(relative).toURI().toString()
            }
        }

        /**
         * Names [this] inside [directory]. Directory listings yield absolute paths, which would be resolved
         * under the directory a second time if kept whole; archive file systems (null) are rooted at "/".
         * The directory itself has an empty name.
         */
        private fun Path.entryNameUnder(directory: Path?): String = when {
            directory == null -> zipEntryName()
            isAbsolute && root == directory.root && segments.take(directory.segments.size) == directory.segments ->
                segments.drop(directory.segments.size).joinToString(Path.DIRECTORY_SEPARATOR)
            else -> toString().removePrefix(Path.DIRECTORY_SEPARATOR)
        }

        @Blocking
        private fun File.resolveFsAndPath(): FsAndPath = if (isZipArchive) {
            FsAndPath(
                FileSystem.SYSTEM.openZip(absolutePath.toPath()),
                ZIP_ROOT_PATH,
                isCloseable = true,
            )
        } else {
            FsAndPath(FileSystem.SYSTEM, toOkioPath(), isCloseable = false)
        }

        @Blocking
        private fun Uri.resolveFsAndPath(): FsAndPath {
            val resolved = resolve()
            return when {
                resolved.isZipUri() -> FsAndPath(
                    FileSystem.SYSTEM.openZip((resolved.path ?: resolved.schemeSpecificPart).toPath()),
                    resolved.fragment.orEmpty().toZipEntryPath(),
                    isCloseable = true,
                )

                isFileUri() -> {
                    val file = toFile()
                    if (file.isZipArchive) {
                        FsAndPath(
                            FileSystem.SYSTEM.openZip(file.toOkioPath()),
                            fragment.orEmpty().toZipEntryPath(),
                            isCloseable = true,
                        )
                    } else {
                        FsAndPath(FileSystem.SYSTEM, file.toOkioPath(), isCloseable = false)
                    }
                }

                else -> throw IllegalArgumentException("Unsupported uri $resolved")
            }
        }

        private fun String.fileNameToTitle() = substringBeforeLast('.')
            .replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
    }
}
