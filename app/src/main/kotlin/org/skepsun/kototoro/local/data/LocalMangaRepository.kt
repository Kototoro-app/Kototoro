package org.skepsun.kototoro.local.data

import android.net.Uri
import androidx.core.net.toFile
import androidx.core.net.toUri
import com.github.tvbox.osc.base.App
import com.hippo.unifile.UniFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.toContent
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.parsers.model.NovelChapterContent
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.AlphanumComparator
import org.skepsun.kototoro.core.util.ext.deleteAwait
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.takeIfWriteable
import org.skepsun.kototoro.core.util.ext.toFileNameSafe
import org.skepsun.kototoro.core.util.ext.toUriOrNull
import org.skepsun.kototoro.core.util.ext.withChildren
import org.skepsun.kototoro.local.data.index.LocalContentIndex
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.local.data.importer.LocalImportKind
import org.skepsun.kototoro.local.data.importer.LocalImportSupport
import org.skepsun.kototoro.local.data.output.LocalContentOutput
import org.skepsun.kototoro.local.data.output.LocalContentOutput.Companion.ENTRY_NAME_INDEX
import org.skepsun.kototoro.local.data.output.LocalContentUtil
import org.skepsun.kototoro.local.domain.ContentLock
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.parsers.util.levenshteinDistance
import org.skepsun.kototoro.parsers.util.mapToSet
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import java.util.EnumSet
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrRuntime
import org.skepsun.kototoro.reader.domain.prepared.PreparedSrOriginalDeletion
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

private const val MAX_PARALLELISM = 4
private const val FILENAME_SKIP = ".notamanga"
private const val BACKUP_SUFFIX = ".bk"

private const val LOCAL_PAGE_SIZE = 128

@Singleton
class LocalMangaRepository @Inject constructor(
    private val storageManager: LocalStorageManager,
    private val db: MangaDatabase,
    private val localContentIndex: LocalContentIndex,
    @LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalContent?>,
    private val settings: AppSettings,
    private val lock: ContentLock,
    private val repositoryFactory: Provider<ContentRepository.Factory>,
    private val preparedRuntime: Provider<PreparedSrRuntime>,
) : ContentRepository {

    override val source = LocalMangaSource

    override val filterCapabilities: ContentListFilterCapabilities
        get() = ContentListFilterCapabilities(
            isMultipleTagsSupported = true,
            isTagsExclusionSupported = true,
            isSearchSupported = true,
            isSearchWithFiltersSupported = true,
        )

    override val sortOrders: Set<SortOrder> = EnumSet.of(
        SortOrder.ALPHABETICAL,
        SortOrder.RATING,
        SortOrder.NEWEST,
        SortOrder.RELEVANCE,
    )

    override var defaultSortOrder: SortOrder
        get() = settings.localListOrder
        set(value) {
            settings.localListOrder = value
        }

    override suspend fun getFilterOptions() = ContentListFilterOptions(
        availableTags = if (EditionProfile.isPure) {
            getFilteredAndSortedList(order = null, filter = null)
                .flatMap { item -> item.manga.tags.map { it.title } }
                .mapToSet { ContentTag(title = it, key = it, source = source) }
        } else {
            localContentIndex.getAvailableTags(
                skipNsfw = settings.isNsfwContentDisabled,
            ).mapToSet { ContentTag(title = it, key = it, source = source) }
        },
        availableContentRating = if (!settings.isNsfwContentDisabled) {
            EnumSet.of(ContentRating.SAFE, ContentRating.ADULT)
        } else {
            emptySet()
        },
        availableContentTypes = if (EditionProfile.isPure) {
            emptySet()
        } else {
            EnumSet.of(ContentType.MANGA, ContentType.NOVEL, ContentType.VIDEO)
        },
    )

    override suspend fun getList(offset: Int, order: SortOrder?, filter: ContentListFilter?): List<Content> {
        val list = getFilteredAndSortedList(order, filter)
        if (!filter?.query.isNullOrBlank()) {
            // 搜索/实体匹配需要完整结果集（与远程源一致），不分页。
            return list.unwrap()
        }
        val from = offset.coerceAtLeast(0)
        if (from >= list.size) {
            return emptyList()
        }
        val until = minOf(from + LOCAL_PAGE_SIZE, list.size)
        return list.subList(from, until).unwrap()
    }

    /**
     * 完整本地列表（分页之外的批量消费方：删除、清空已读章节等）。
     * 与 [getList] 一样从数据库读取，不触发文件系统扫描（仅索引过期时修复）。
     */
    suspend fun getAll(order: SortOrder? = null, filter: ContentListFilter? = null): List<Content> {
        return getFilteredAndSortedList(order, filter).unwrap()
    }

    private suspend fun getFilteredAndSortedList(order: SortOrder?, filter: ContentListFilter?): ArrayList<LocalContent> {
        localContentIndex.updateIfRequired()
        val list = getIndexedList()
        if (EditionProfile.isPure) {
            list.removeAll { !PureBrowseHomePolicy.isAllowedLocalManga(it.manga) }
        }
        if (settings.isNsfwContentDisabled) {
            list.removeAll { it.manga.isNsfw() }
        }
        if (filter != null) {
            val query = filter.query
            if (!query.isNullOrEmpty()) {
                list.retainAll { x -> x.isMatchesQuery(query) }
            }
            if (filter.tags.isNotEmpty()) {
                list.retainAll { x -> x.containsTags(filter.tags.mapToSet { it.title }) }
            }
            if (filter.types.isNotEmpty()) {
                list.retainAll { x -> (x.manga.source?.contentType ?: ContentType.MANGA) in filter.types }
            }
            if (filter.tagsExclude.isNotEmpty()) {
                list.removeAll { x -> x.containsAnyTag(filter.tagsExclude.mapToSet { it.title }) }
            }
            filter.contentRating.singleOrNull()?.let { contentRating ->
                val isNsfw = contentRating == ContentRating.ADULT
                list.retainAll { it.manga.isNsfw() == isNsfw }
            }
            if (!query.isNullOrEmpty() && order == SortOrder.RELEVANCE) {
                list.sortBy { it.manga.title.levenshteinDistance(query) }
            }
        }
        when (order) {
            SortOrder.ALPHABETICAL -> list.sortWith(compareBy(AlphanumComparator()) { x -> x.manga.title })
            SortOrder.RATING -> list.sortByDescending { it.manga.rating }
            SortOrder.NEWEST,
            SortOrder.UPDATED -> list.sortWith(compareBy({ -it.createdAt }, { it.manga.id }))

            else -> Unit
        }
        return list
    }

    /** Exact registered download root only: persistent preparation must not scan unrelated
     * providers, materialize their files, or rematch a different work by title. */
    internal suspend fun indexedPersistentPreparationChapters(workId: Long): List<ContentChapter> {
        val path = db.getLocalContentIndexDao().findPath(workId) ?: return emptyList()
        val raw = path.toUri()
        val uri = if (raw.scheme == null) File(path).toUri() else raw
        return LocalContentParser(uri).getPersistentPreparationCatalogue()
    }

    override suspend fun getDetails(manga: Content): Content = when {
        !manga.isLocal -> {
            findSavedContent(manga, withDetails = true)?.manga
                ?: throw IllegalArgumentException("Content is not local or saved")
        }

        else -> {
            val uri = manga.url.toUri()
            val parsed = getLinkedVideoDirectoryContent(uri, withDetails = true)?.manga
                ?: LocalContentParser(uri).getContent(withDetails = true).manga
            if (parsed.id != manga.id) parsed.copy(id = manga.id) else parsed
        }
    }

    internal suspend fun getLinkedVideoDirectoryContent(uri: Uri, withDetails: Boolean): LocalContent? {
        if (uri !in storageManager.linkedVideoDirectoryUris) return null
        return runInterruptible(Dispatchers.IO) {
            val root = LocalStorageRoot.fromUri(App.getInstance(), uri)?.takeIf(LocalStorageRoot::isReadable)
                ?: return@runInterruptible null
            val episodes = root.file.listFiles().orEmpty().asIterable().linkedVideoEpisodes()
            if (episodes.isEmpty()) return@runInterruptible null
            LocalContentParser(root.file, App.getInstance().cacheDir)
                .getLinkedVideoDirectoryContent(episodes, withDetails)
        }
    }

    override suspend fun getPages(chapter: ContentChapter, nextChapterUrl: String?): List<ContentPage> {
        if (!chapter.source.isLocal) {
            android.util.Log.d("LocalMangaRepository", "Delegating getPages to original source: ${chapter.source.name}")
            return repositoryFactory.get().create(chapter.source).getPages(chapter, nextChapterUrl)
        }

        android.util.Log.d("LocalMangaRepository", "getPages: chapter.url=${chapter.url}, title=${chapter.title}")

        // EPUB chapters from every persisted format are handled by NovelContentLoader.
        if (chapter.url.startsWith("epub://") ||
            org.skepsun.kototoro.local.epub.parseEpubChapterReference(chapter.url) != null
        ) {
            android.util.Log.d("LocalMangaRepository", "EPUB chapter detected")
            // Return a special page that will be handled by NovelContentLoader
            return listOf(
                ContentPage(
                    id = 0,
                    url = chapter.url,
                    preview = null,
                    source = LocalMangaSource,
                )
            )
        }

        // 普通章节，使用LocalContentParser
        android.util.Log.d("LocalMangaRepository", "Using LocalContentParser for regular chapter")
        return LocalContentParser(chapter.url.toUri()).getPages(chapter)
    }

    override suspend fun getChapterContent(chapter: ContentChapter, nextChapterUrl: String?): NovelChapterContent? {
        if (!chapter.source.isLocal) {
            android.util.Log.d("LocalMangaRepository", "Delegating getChapterContent to original source: ${chapter.source.name}")
            return repositoryFactory.get().create(chapter.source).getChapterContent(chapter, nextChapterUrl)
        }
        return super.getChapterContent(chapter, nextChapterUrl)
    }

    private fun deletionStore() = try {
        if (PreparedSrRuntime.hasOriginalDeletionStore(App.getInstance())) preparedRuntime.get().originalDeletionStore() else null
    } catch (_: Exception) { null }

    suspend fun delete(manga: Content): Boolean {
        val uri = if (manga.isLocal) {
            manga.url.toUri()
        } else {
            findSavedContent(manga, withDetails = false)?.toUri() ?: return false
        }
        // Linked roots contain the user's original files. Unlink them in the directory settings.
        if (uri in storageManager.linkedVideoDirectoryUris) return false
        val receipt = withContext(Dispatchers.IO) {
            val store = deletionStore() ?: return@withContext null
            try {
                UniFile.fromUri(App.getInstance(), uri)?.let { PreparedSrOriginalDeletion.capture(store, it, tree = true) }
            } catch (_: Exception) { null }
        }
        val result = if (uri.scheme == "content") {
            UniFile.fromUri(App.getInstance(), uri)?.delete() == true
        } else {
            val file = if (uri.scheme == "file") {
                File(requireNotNull(uri.path) { "File uri path is null: $uri" })
            } else {
                File(uri.schemeSpecificPart)
            }
            file.deleteAwait()
        }
        if (result) {
            if (receipt != null) withContext(Dispatchers.IO) { receipt.commit(whole = true) }
            LocalPdfPages.evictPdfRenderersUnder(uri)
            localContentIndex.delete(manga.id)
            localStorageChanges.emit(null)
        }
        return result
    }

    suspend fun deleteChapters(manga: Content, ids: Set<Long>) = lock.withLock(manga) {
        val subject = if (manga.isLocal) {
            LocalContent(manga)
        } else {
            checkNotNull(findSavedContent(manga, withDetails = false)) {
                "Content is not stored on local storage"
            }
        }
        val uri = subject.toUri()
        if (uri in storageManager.linkedVideoDirectoryUris) {
            throw AccessDeniedException(File(uri.toString()), reason = "Linked video directory")
        }
        val root = checkNotNull(UniFile.fromUri(App.getInstance(), uri)) {
            "Cannot resolve local content URI: $uri"
        }
        var updated: LocalContent? = null
        try {
            withContext(Dispatchers.IO) {
                val store = deletionStore()
                LocalContentUtil(subject.manga, root, App.getInstance().cacheDir).deleteChapters(ids) { file ->
                    PreparedSrOriginalDeletion.capture(store, file, tree = false)
                }
            }
            updated = readLocalContent(subject)
            if (updated == null) {
                try {
                    runInterruptible(Dispatchers.IO) { root.deleteEmptyContentRoot() }
                } finally {
                    localContentIndex.delete(manga.id)
                }
            }
        } finally {
            // A failed batch can still remove files. Revalidate the current root on invalidation.
            localStorageChanges.emit(updated)
        }
    }

    /** Re-read the exact storage location, including downloads whose title has since changed. */
    suspend fun readLocalContent(content: LocalContent): LocalContent? = withContext(Dispatchers.IO) {
        val uri = content.toUri()
        val root = checkNotNull(UniFile.fromUri(App.getInstance(), uri)) { "Cannot resolve local content URI: $uri" }
        if (!root.exists()) return@withContext null
        val parsed = LocalContentParser(root, App.getInstance().cacheDir)
            .getContent(withDetails = true, forceRefresh = true)
        parsed.takeIf { it.manga.hasDownloadedChapters() }?.copy(storageUri = uri)
    }

    suspend fun getRemoteContent(localContent: Content): Content? {
        return runCatchingCancellable {
            LocalContentParser(localContent.url.toUri()).getContentInfo()?.takeUnless { it.isLocal }
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()
    }

    suspend fun findSavedContent(remoteContent: Content, withDetails: Boolean = true): LocalContent? = runCatchingCancellable {
        // very fast path: already indexed, so nothing is written back. Re-indexing the hit stored it
        // under the remote row (the File parse keeps the remote url), adding a duplicate library entry.
        localContentIndex.get(remoteContent.id, withDetails)?.let { cached ->
            return cached
        }
        // fast path
        findParser(remoteContent)?.let {
            return it.getContent(withDetails)
        }
        // slow path
        val files = getAllStorageFiles()
        return channelFlow {
            for (file in files) {
                launch {
                val mangaInput = LocalContentParser.getOrNull(file, App.getInstance().cacheDir)
                    runCatchingCancellable {
                        val mangaInfo = mangaInput?.getContentInfo()
                        if (mangaInfo != null && mangaInfo.id == remoteContent.id) {
                            send(mangaInput)
                        }
                    }.onFailure {
                        it.printStackTraceDebug()
                    }
                }
            }
        }.firstOrNull()?.getContent(withDetails)
    }.onSuccess { x: LocalContent? ->
        if (x != null) {
            localContentIndex.put(x)
        }
    }.onFailure {
        it.printStackTraceDebug()
    }.getOrNull()

    /**
     * The downloads of [remoteContent] that are already indexed. Unlike [findSavedContent] this never scans the
     * storage, so it is cheap for the many titles without downloads.
     */
    suspend fun findIndexedContent(remoteContent: Content): LocalContent? = runCatchingCancellable {
        localContentIndex.getIndexed(remoteContent.id, withDetails = true)
    }.onFailure {
        it.printStackTraceDebug()
    }.getOrNull()

    override suspend fun getPageUrl(page: ContentPage) = page.url

    override suspend fun getRelated(seed: Content): List<Content> = emptyList()

    suspend fun getOutputDir(manga: Content, fallback: Uri?): LocalStorageRoot? {
        val candidates = getOutputDirCandidates(manga, fallback)
        val defaultDir = candidates.firstOrNull()
        if (defaultDir != null && LocalContentOutput.get(defaultDir, manga, App.getInstance().cacheDir) != null) {
            return defaultDir
        }
        return candidates
            .drop(1)
            .firstOrNull {
                LocalContentOutput.get(it, manga, App.getInstance().cacheDir) != null
            } ?: defaultDir
    }

    /**
     * 有序的下载根目录候选：首个是首选（fallback / 用户配置的下载目录），其余是同类型下
     * 其余可写根。
     *
     * 注意 `LocalStorageRoot.isWriteable()` 对 SAF 树 URI 只查元数据标志位，授权被系统回收后
     * 它仍可能返回 true；真正的判定只能靠实际创建文件（UniFile 失败时返回 null，见
     * StorageWriteException）。下载侧应遍历候选逐个尝试，见 DownloadWorker。
     */
    suspend fun getOutputDirCandidates(manga: Content, fallback: Uri?): List<LocalStorageRoot> {
        val contentType = manga.source?.getContentType()
        val isVideo = contentType == ContentType.VIDEO
        val isNovel = contentType == ContentType.NOVEL

        val defaultDir = fallback?.let { storageManager.resolveRoot(it) }?.takeIf(LocalStorageRoot::isWriteable) ?: when {
            isVideo -> storageManager.getDefaultVideoWriteableRoot()
            isNovel -> storageManager.getDefaultNovelWriteableRoot()
            else -> storageManager.getDefaultWriteableRoot()
        }

        val writeableDirs = when {
            isVideo -> storageManager.getVideoWriteableRoots()
            isNovel -> storageManager.getNovelWriteableRoots()
            else -> storageManager.getWriteableRoots()
        }
        return buildList {
            if (defaultDir != null) {
                add(defaultDir)
            }
            addAll(writeableDirs.filterNot { it == defaultDir })
        }
    }

    suspend fun cleanup(): Boolean {
        if (lock.isNotEmpty()) {
            return false
        }
        val dirs = storageManager.getAllWriteableDirs()
        runInterruptible(Dispatchers.IO) {
            val filter = TempFileFilter()
            dirs.forEach { dir ->
                dir.withChildren { children ->
                    children.forEach { child ->
                        if (filter.accept(child)) {
                            child.deleteRecursively()
                        }
                    }
                }
            }
        }
        return true
    }

    fun getRawListAsFlow(): Flow<LocalContent> = channelFlow {
        val dispatcher = Dispatchers.IO.limitedParallelism(MAX_PARALLELISM)
        val files = getAllStorageFiles { send(it) }
        for (file in files) {
            launch(dispatcher) {
                runCatchingCancellable {
                    val parser = LocalContentParser.getOrNull(file, App.getInstance().cacheDir)
                    val indexedDirectory = file.isDirectory && file.findFile(ENTRY_NAME_INDEX) != null
                    parser?.getContent(withDetails = indexedDirectory)?.takeIf {
                        !indexedDirectory || it.manga.hasDownloadedChapters()
                    }
                }.onFailure { e ->
                    e.printStackTraceDebug()
                }.onSuccess { m ->
                    if (m != null) send(m)
                }
            }
        }
    }

    private suspend fun getAllStorageFiles(
        onLinkedVideoDirectory: (suspend (LocalContent) -> Unit)? = null,
    ): List<UniFile> = withContext(Dispatchers.IO) {
        val linkedVideoDirs = storageManager.linkedVideoDirectoryUris
        storageManager.getAllReadableRoots().flatMap { root ->
            val children = root.file.listFiles().orEmpty().asIterable()
            val episodes = if (root.uri in linkedVideoDirs) children.linkedVideoEpisodes() else emptyList()
            val episodeUris = episodes.mapToSet { (_, episode) -> episode.uri }
            if (episodes.isNotEmpty() && onLinkedVideoDirectory != null) {
                runCatchingCancellable {
                    LocalContentParser(root.file, App.getInstance().cacheDir)
                        .getLinkedVideoDirectoryContent(episodes, withDetails = false)
                }.onFailure { it.printStackTraceDebug() }.onSuccess { onLinkedVideoDirectory(it) }
            }
            children.filterNot { child ->
                child.uri in episodeUris ||
                    child.name?.endsWith(BACKUP_SUFFIX, ignoreCase = true) == true ||
                    child.name?.startsWith(LocalImportSupport.IMPORT_STAGING_PREFIX) == true ||
                    child.isDirectory && child.findFile(FILENAME_SKIP) != null
            }
        }
    }

    /**
     * 从数据库读取本地内容清单（local_index 为主路径）。
     * 只读 manga/local_index 表，不解析文件系统；索引过期时由
     * [LocalContentIndex.updateIfRequired] 触发一次全量扫描修复。
     * 结果以 local_index 中存在的记录为准，避免把已删除的本地文件继续展示。
     * 注意：local_index 表也可能包含 source 为远程源的已下载漫画（下载完成时
     * 写入本地 path，但 manga 行保留远程 source），因此不能按 LOCAL source 过滤。
     * file 定位/详情页使用 local_index 表中的 path 作为 storageUri：
     * 下载到自定义目录（SAF）时是 content://，直接按 manga.url 拼 File 会得到无效
     * 根路径，导致 createdAt 抛 NoSuchFileException（已由 LocalContent.createdAt 兜底）。
     */
    private suspend fun getIndexedList(): ArrayList<LocalContent> {
        val dao = db.getMangaDao()
        val entities = db.getLocalContentIndexDao().findAllPaths()
        if (entities.isEmpty()) {
            return ArrayList()
        }
        val pathByMangaId = entities.associateBy { it.mangaId }
        return dao.findWithTagsByIds(pathByMangaId.keys)
            .asSequence()
            .mapNotNull { mwt ->
                val path = pathByMangaId[mwt.manga.id]?.path ?: return@mapNotNull null
                val storageUri = path.toUriOrNull()
                LocalContent(mwt.toContent(), storageUri = storageUri)
            }
            .toCollection(ArrayList())
    }

    private fun Iterable<UniFile>.linkedVideoEpisodes(): List<Pair<String, UniFile>> = mapNotNull { child ->
        val name = child.name?.takeUnless { it.startsWith('.') } ?: return@mapNotNull null
        if (LocalImportSupport.classifyFileName(name) != LocalImportKind.VIDEO || !child.isFile) return@mapNotNull null
        name to child
    }.sortedWith(compareBy(AlphanumComparator()) { it.first })

    private suspend fun findParser(manga: Content): LocalContentParser? {
        val baseName = manga.title.toFileNameSafe()
        val candidates = setOf(baseName, "$baseName.cbz", "${manga.id}_$baseName", "${manga.id}_$baseName.cbz")
        return storageManager.getAllReadableRoots().firstNotNullOfOrNull { root ->
            candidates.firstNotNullOfOrNull { name ->
                root.file.findFile(name)?.let { file ->
                    LocalContentParser.getOrNull(file, App.getInstance().cacheDir)?.takeIf { parser ->
                        runCatchingCancellable { parser.getContentInfo()?.id == manga.id }.getOrDefault(false)
                    }
                }
                }
            }
    }

    private fun Collection<LocalContent>.unwrap(): List<Content> = map { it.manga }

}

private fun Content.hasDownloadedChapters(): Boolean = chapters.orEmpty().any { it.url.isLocalChapterUrl() }

private fun UniFile.deleteEmptyContentRoot() {
    if (!exists()) return
    if (isDirectory) {
        val children = listFiles() ?: return
        val coverEntry = findFile(ENTRY_NAME_INDEX)?.openInputStream()?.bufferedReader()?.use {
            ContentIndex(it.readText()).getCoverEntry()
        }
        if (children.any { !it.isFile || (it.name != ENTRY_NAME_INDEX && it.name != coverEntry) }) return
    }
    check(delete()) { "Cannot remove empty local content at $uri" }
}
