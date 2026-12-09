package org.skepsun.kototoro.details.ui

import android.content.Context
import org.skepsun.kototoro.R
import org.skepsun.kototoro.bookmarks.domain.Bookmark
import org.skepsun.kototoro.core.ui.chapters.ChapterSection
import org.skepsun.kototoro.history.domain.ChapterOrder
import org.skepsun.kototoro.history.domain.chapterIsAfter
import org.skepsun.kototoro.history.domain.chapterReadThrough
import org.skepsun.kototoro.core.ui.chapters.missingChapterCounts
import org.skepsun.kototoro.core.ui.chapters.shouldShowVolumeHeaders
import org.skepsun.kototoro.core.ui.chapters.withVolumeSections
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.details.ui.model.ChapterGapItem
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.details.ui.model.toListItem
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.local.epub.ChapterMetadata
import org.skepsun.kototoro.local.epub.ChapterType
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.util.mapToSet
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.ui.FULLY_READ_CHAPTER_ID

/**
 * Represents a group of chapters for UI display
 *
 * @param name Display name of the group
 * @param chapters List of chapters in this group
 * @param isCollapsible Whether the group can be collapsed/expanded in the UI
 */
data class ChapterGroup(
    val name: String,
    val chapters: List<ContentChapter>,
    val isCollapsible: Boolean
)

fun ContentDetails.mapChapters(
    currentChapterId: Long,
    newCount: Int,
    branch: String?,
    bookmarks: List<Bookmark>,
    isGrid: Boolean,
    isDownloadedOnly: Boolean,
    shareProgressAcrossBranches: Boolean = false,
    furthestChapterId: Long = 0L,
    keepReadChaptersDimmed: Boolean = true,
): List<ChapterListItem> {
    val resolvedBranch = when {
        branch == null -> null
        chapters[branch].isNullOrEmpty() && local?.manga?.getChapters(branch).isNullOrEmpty() -> {
            chapters.maxByOrNull { it.value.size }?.key
        }
        else -> branch
    }
    val remoteChapters = chapters[resolvedBranch].orEmpty()
    val localChapters = local?.manga?.getChapters(resolvedBranch).orEmpty()
        .filter { it.url.isLocalChapterUrl() }
    android.util.Log.d(
        "ChaptersMapper",
        "mapChapters: requestedBranch=$branch, resolvedBranch=$resolvedBranch, remoteCount=${remoteChapters.size}, localCount=${localChapters.size}, allBranches=${chapters.mapValues { it.value.size }}",
    )

    if (remoteChapters.isEmpty() && localChapters.isEmpty()) {
        android.util.Log.w(
            "ChaptersMapper",
            "mapChapters: returning empty for mangaId=$id, requestedBranch=$branch, resolvedBranch=$resolvedBranch",
        )
        return emptyList()
    }
    val bookmarked = bookmarks.mapToSet { it.chapterId }
    val newFrom = if (newCount == 0 || remoteChapters.isEmpty()) Int.MAX_VALUE else remoteChapters.size - newCount
    val ids = buildSet(maxOf(remoteChapters.size, localChapters.size)) {
        remoteChapters.mapTo(this) { it.id }
        localChapters.mapTo(this) { it.id }
    }
    val result = ArrayList<ChapterListItem>(ids.size)

    val localMapById = if (localChapters.isNotEmpty()) {
        localChapters.associateByTo(LinkedHashMap(localChapters.size)) { it.id }
    } else {
        null
    }
    val localMapByUrl = if (localChapters.isNotEmpty()) {
        localChapters.associateByTo(LinkedHashMap(localChapters.size)) { it.url }
    } else {
        null
    }

    val contentType = toContent().source.getContentType()
    val isVideo = contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO
    val currentChapter = remoteChapters.find { it.id == currentChapterId }
        ?: localChapters.find { it.id == currentChapterId }
        ?: if (shareProgressAcrossBranches) allChapters.find { it.id == currentChapterId } else null
    val furthestChapter = furthestChapterId.takeIf { it != 0L }?.let { id ->
        remoteChapters.find { it.id == id }
            ?: localChapters.find { it.id == id }
            ?: if (shareProgressAcrossBranches) allChapters.find { it.id == id } else null
    }
    val currentOrder = currentChapter?.toOrder()
    val readUpTo = chapterReadThrough(currentOrder, furthestChapter?.toOrder())
    val dimUpTo = if (keepReadChaptersDimmed) readUpTo else currentOrder

    fun isChapterUnread(chapter: ContentChapter, cutoff: ChapterOrder?, requireKnownOrder: Boolean = false): Boolean {
        if (currentChapterId == FULLY_READ_CHAPTER_ID) return false
        if (cutoff == null) return true
        if (requireKnownOrder && (chapter.number == 0f || cutoff.number == 0f)) {
            if (chapter.id == currentChapterId || chapter.id == cutoff.id) return false
            // Imported downloads can lack numbering. Only distinct, known volumes establish order in this case.
            if (chapter.volume <= 0 || cutoff.volume <= 0 || chapter.volume == cutoff.volume) return true
        }
        return chapterIsAfter(chapter.number, chapter.volume, cutoff.number, cutoff.volume)
    }

    if (!isDownloadedOnly || (isVideo && local?.manga?.chapters == null)) {
        for (chapter in remoteChapters) {
            val localById = localMapById?.remove(chapter.id)
            val localByUrl = if (localById == null) {
                localMapByUrl?.remove(chapter.url)?.also {
                    localMapById?.remove(it.id)
                }
            } else {
                null
            }
            val local = localById ?: localByUrl
            val finalChapter = local ?: chapter
            val isUnread = isChapterUnread(chapter, readUpTo)
            val isDimmed = if (dimUpTo === readUpTo) !isUnread else !isChapterUnread(chapter, dimUpTo)

            result += finalChapter.toListItem(
                isCurrent = chapter.id == currentChapterId || finalChapter.id == currentChapterId,
                isUnread = isUnread,
                isNew = isUnread && result.size >= newFrom,
                isDownloaded = local != null,
                isBookmarked = chapter.id in bookmarked || finalChapter.id in bookmarked,
                isGrid = isGrid,
                isDimmed = isDimmed,
            )
        }
    }
    if (!localMapById.isNullOrEmpty()) {
        for (chapter in localMapById.values) {
            val isUnread = isChapterUnread(chapter, readUpTo, requireKnownOrder = true)
            val isDimmed = if (dimUpTo === readUpTo) {
                !isUnread
            } else {
                !isChapterUnread(chapter, dimUpTo, requireKnownOrder = true)
            }
            result += chapter.toListItem(
                isCurrent = chapter.id == currentChapterId,
                isUnread = isUnread,
                isNew = false,
                isDownloaded = true,
                isBookmarked = chapter.id in bookmarked,
                isGrid = isGrid,
                isDimmed = isDimmed,
            )
        }
    }
    android.util.Log.d(
        "ChaptersMapper",
        "mapChapters: resultCount=${result.size}, downloadedOnly=$isDownloadedOnly, first=${result.take(3).map { "${it.chapter.id}|${it.chapter.branch}|${it.chapter.title}" }}",
    )

    return result
}

private fun ContentChapter.toOrder() = ChapterOrder(id, number, volume)

/** A lone "Unknown volume" header says nothing; only group when some chapter has a volume or group name. */
internal fun shouldShowVolumeHeaders(chapters: List<ContentChapter>): Boolean =
    shouldShowVolumeHeaders(chapters, ContentChapter::volume, ContentChapter::scanlator)

fun List<ChapterListItem>.withVolumeHeaders(
    context: Context,
    showMissingChapters: Boolean = true,
): MutableList<ListModel> {
    // 检查是否有EPUB章节（通过URL判断）
    val hasEpubChapters = any { it.chapter.url.startsWith("epub://") || it.chapter.url.contains("#chapter/") }

    if (hasEpubChapters) {
        // EPUB章节：按父章节（卷）分组
        return withEpubVolumeGroups(context)
    } else {
        // 普通章节：共享的 volume 分组逻辑（与 Windows 端一致）
        val gaps = if (showMissingChapters) {
            missingChapterCounts(this, { it.chapter.number }, { it.chapter.volume })
        } else {
            emptyMap()
        }
        val result = ArrayList<ListModel>((size * 1.4).toInt())
        var itemIndex = 0
        // Video sources number seasons where books number volumes.
        val isVideo = firstOrNull()?.chapter?.source?.getContentType()
            .let { it == ContentType.VIDEO || it == ContentType.HENTAI_VIDEO }
        for (section in withVolumeSections(this, { it.chapter.volume }, { it.chapter.scanlator })) {
            when (section) {
                // Volumes fold like EPUB books; a volume that comes back later in the list folds with its first run.
                is ChapterSection.Header -> result += org.skepsun.kototoro.list.ui.model.CollapsibleListHeader(
                    text = section.customName ?: if (section.volume <= 0) {
                        context.getString(if (isVideo) R.string.season_unknown else R.string.volume_unknown)
                    } else {
                        context.getString(if (isVideo) R.string.season_ else R.string.volume_, section.volume)
                    },
                    isCollapsible = true,
                    groupId = "volume_${section.volume}_${section.customName.orEmpty()}",
                )
                is ChapterSection.Item -> {
                    gaps[itemIndex]?.let { result += ChapterGapItem(it, section.chapter.chapter.id) }
                    itemIndex++
                    result += section.chapter
                }
            }
        }
        // Descending lists end with the lowest chapter, so its leading gap comes last.
        gaps[size]?.let { result += ChapterGapItem(it, -lastOrNull()?.chapter?.id.let { id -> id ?: 0L } - 1) }
        return result
    }
}

/** Chapters missing across every gap in a list built by [withVolumeHeaders]. */
fun List<ListModel>.missingChapterTotal(): Int = sumOf { (it as? ChapterGapItem)?.missingCount ?: 0 }

/**
 * 为EPUB章节添加卷分组（使用CollapsibleListHeader）
 *
 * EPUB章节的特点：
 * - URL格式：epub://{manga_id}/chapter/{index}
 * - 需要按EPUB文件（通过epubFileName）分组显示
 *
 * 分组策略：
 * - 使用chapter.scanlator作为卷名（DownloadWorker保存时设置为父章节标题）
 * - 如果scanlator为空或为"EPUB下载"，使用chapter.branch作为卷名
 * - 最后fallback到"Volume {number}"
 */
private fun List<ChapterListItem>.withEpubVolumeGroups(context: Context): MutableList<ListModel> {
    android.util.Log.d("ChaptersMapper", "=== withEpubVolumeGroups START ===")
    android.util.Log.d("ChaptersMapper", "Total chapters: ${this.size}")

    val result = ArrayList<ListModel>((size * 1.5).toInt())

    // 按原始顺序遍历，保持章节顺序不变
    var currentVolumeName: String? = null
    var volumeCounter = 0  // 用于生成唯一的groupId

    for ((index, item) in this.withIndex()) {
        val chapter = item.chapter
        android.util.Log.d("ChaptersMapper", "Chapter[$index]: id=${chapter.id}, title=${chapter.name}, url=${chapter.url.takeLast(50)}")

        // 从URL提取章节索引来判断是否是内部章节
        val isInternalChapter = chapter.url.contains("#chapter/") ||
                                (chapter.url.startsWith("epub://") && chapter.url.contains("/chapter/"))

        android.util.Log.d("ChaptersMapper", "  isInternalChapter=$isInternalChapter")

        if (isInternalChapter) {
            // 确定卷名：优先使用scanlator（LocalEpubSource设置的epubFileName）
            val volumeName: String = when {
                !chapter.scanlator.isNullOrBlank() && chapter.scanlator != "EPUB下载" -> chapter.scanlator!!
                !chapter.branch.isNullOrBlank() -> chapter.branch!!
                else -> {
                    // Fallback: 从URL提取manga ID和chapter index
                    val urlParts = chapter.url.split("/")
                    val mangaId = urlParts.getOrNull(2) ?: "unknown"
                    "Volume ${mangaId.takeLast(4)}"
                }
            }

            // 如果是新的卷，添加卷标题
            if (volumeName != currentVolumeName) {
                volumeCounter++
                result.add(
                    org.skepsun.kototoro.list.ui.model.CollapsibleListHeader(
                        text = volumeName,
                        isCollapsible = true,
                        isExpanded = true,
                        groupId = "epub_volume_${volumeCounter}"  // 使用计数器确保唯一性
                    )
                )
                currentVolumeName = volumeName
            }

            // 添加章节
            result.add(item)
        } else {
            // 非内部章节（可能是下载链接或普通章节）：直接添加
            // 不重置currentVolumeName，避免同一EPUB被分割
            android.util.Log.d("ChaptersMapper", "  Adding non-internal chapter: ${chapter.name}")
            result.add(item)
        }
    }

    android.util.Log.d("ChaptersMapper", "=== withEpubVolumeGroups END: ${result.size} items ===")
    return result
}

/**
 * Maps chapters to groups based on chapter type and EPUB filename
 *
 * This function implements the chapter grouping logic according to requirements:
 * - EPUB_DOWNLOAD chapters are grouped under "下载链接" (Download Links)
 * - EPUB_INTERNAL chapters are grouped by their EPUB filename
 * - NORMAL chapters are grouped under "在线章节" (Online Chapters)
 *
 * @param chapters List of all chapters
 * @param metadataMap Map of chapter ID to ChapterMetadata
 * @return List of chapter groups for UI display
 */
fun mapChaptersToGroups(
    chapters: List<ContentChapter>,
    metadataMap: Map<Long, ChapterMetadata>
): List<ChapterGroup> {
    if (chapters.isEmpty()) {
        return emptyList()
    }

    val result = mutableListOf<ChapterGroup>()

    // Group chapters by type
    val downloadChapters = mutableListOf<ContentChapter>()
    val normalChapters = mutableListOf<ContentChapter>()
    val epubInternalByFile = mutableMapOf<String, MutableList<ContentChapter>>()

    for (chapter in chapters) {
        val metadata = metadataMap[chapter.id]
        val chapterType = metadata?.chapterType ?: ChapterType.NORMAL

        when (chapterType) {
            ChapterType.EPUB_DOWNLOAD -> {
                downloadChapters.add(chapter)
            }
            ChapterType.EPUB_INTERNAL -> {
                val epubFileName = metadata?.epubFileName ?: "Unknown EPUB"
                epubInternalByFile.getOrPut(epubFileName) { mutableListOf() }.add(chapter)
            }
            ChapterType.NORMAL -> {
                normalChapters.add(chapter)
            }
        }
    }

    // Add download links group if present
    if (downloadChapters.isNotEmpty()) {
        result.add(
            ChapterGroup(
                name = "下载链接",
                chapters = downloadChapters,
                isCollapsible = true
            )
        )
    }

    // Add EPUB file groups if present (sorted by filename for consistency)
    for ((epubFileName, epubChapters) in epubInternalByFile.entries.sortedBy { it.key }) {
        result.add(
            ChapterGroup(
                name = epubFileName,
                chapters = epubChapters,
                isCollapsible = true
            )
        )
    }

    // Add normal chapters group if present
    if (normalChapters.isNotEmpty()) {
        result.add(
            ChapterGroup(
                name = "在线章节",
                chapters = normalChapters,
                isCollapsible = false
            )
        )
    }

    return result
}

/**
 * Converts chapter groups into a flat list with collapsible headers
 *
 * @param groups List of chapter groups
 * @param currentChapterId ID of the currently reading chapter
 * @param newCount Number of new chapters
 * @param bookmarks List of bookmarked chapters
 * @param isGrid Whether to display in grid mode
 * @return Flat list of ListModel items including headers and chapters
 */
fun List<ChapterGroup>.toListModelsWithHeaders(
    currentChapterId: Long,
    newCount: Int,
    bookmarks: List<Bookmark>,
    isGrid: Boolean,
): List<ListModel> {
    if (isEmpty()) {
        return emptyList()
    }

    val result = mutableListOf<ListModel>()
    val bookmarked = bookmarks.mapToSet { it.chapterId }
    var isUnread = true
    var newFrom = Int.MAX_VALUE

    // Calculate newFrom for the first group with new chapters
    for (group in this) {
        if (newCount > 0 && group.chapters.isNotEmpty()) {
            newFrom = group.chapters.size - newCount
            break
        }
    }

    for (group in this) {
        // Add collapsible header
        result.add(
            org.skepsun.kototoro.list.ui.model.CollapsibleListHeader(
                text = group.name,
                isCollapsible = group.isCollapsible,
                isExpanded = true,
                groupId = group.name
            )
        )

        // Add chapters in this group
        for ((index, chapter) in group.chapters.withIndex()) {
            if (chapter.id == currentChapterId) {
                isUnread = true
            }
            result.add(
                chapter.toListItem(
                    isCurrent = chapter.id == currentChapterId,
                    isUnread = isUnread,
                    isNew = isUnread && index >= newFrom,
                    isDownloaded = false, // Will be determined by the caller
                    isBookmarked = chapter.id in bookmarked,
                    isGrid = isGrid,
                )
            )
        }
    }

    return result
}
