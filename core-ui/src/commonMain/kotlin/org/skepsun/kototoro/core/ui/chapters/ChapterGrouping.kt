package org.skepsun.kototoro.core.ui.chapters

/*
 * Android's chapter branch and volume grouping rules, generic over the platform chapter model so the
 * Android details screen and the Windows host build the same list.
 */

/** A locale the user reads, as Android matches it against branch names. */
data class ChapterBranchLocale(val displayLanguage: String, val displayName: String)

/**
 * The branch to open: the one holding the history chapter, the only branch, the largest branch whose name
 * mentions a preferred locale (in preference order), else the largest branch.
 */
fun <T> resolvePreferredChapterBranch(
    chapters: List<T>,
    branch: (T) -> String?,
    id: (T) -> Long,
    historyChapterId: Long?,
    locales: List<ChapterBranchLocale>,
): String? {
    if (chapters.isEmpty()) return null
    if (historyChapterId != null) {
        chapters.firstOrNull { id(it) == historyChapterId }?.let { return branch(it) }
    }
    val groups = chapters.groupBy(branch)
    if (groups.size == 1) return groups.keys.first()
    for (locale in locales) {
        val matched = groups.filterKeys { name ->
            name != null && (
                name.contains(locale.displayLanguage, ignoreCase = true) ||
                    name.contains(locale.displayName, ignoreCase = true)
                )
        }
        if (matched.isNotEmpty()) return matched.maxBy { it.value.size }.key
    }
    return groups.maxByOrNull { it.value.size }?.key
}

data class ChapterBranchOption(val name: String?, val chaptersCount: Int)

/** Android searches titles and the chapter/volume labels, including unnamed chapters. */
fun chapterMatchesQuery(query: String, title: String?, number: String?, volume: String?): Boolean =
    title?.contains(query, ignoreCase = true) == true ||
        number?.contains(query) == true || volume?.contains(query) == true

/** A known volume takes precedence over chapter numbers, which may restart in the next volume. */
fun chapterIsAfter(number: Float, volume: Int, currentNumber: Float, currentVolume: Int): Boolean =
    org.skepsun.kototoro.history.domain.chapterIsAfter(number, volume, currentNumber, currentVolume)

/**
 * Branch chips are offered only when a work has more than one branch, sorted by [comparator]; an inconsistent
 * locale comparator keeps the source order instead of failing, as Android's `sortedWithSafe` does in release.
 */
fun <T> chapterBranchOptions(
    chapters: List<T>,
    branch: (T) -> String?,
    comparator: Comparator<String?> = nullsFirst(naturalOrder()),
): List<ChapterBranchOption> {
    val groups = chapters.groupBy(branch)
    if (groups.size <= 1) return emptyList()
    val entries = groups.entries.toList()
    val sorted = try {
        entries.sortedWith(compareBy(comparator) { it.key })
    } catch (_: IllegalArgumentException) {
        entries
    }
    return sorted.map { ChapterBranchOption(it.key, it.value.size) }
}

/** The selected branch's chapters, falling back to the largest branch if the selection no longer exists. */
fun <T> chaptersOfBranch(chapters: List<T>, branch: (T) -> String?, selected: String?): List<T> {
    val groups = chapters.groupBy(branch)
    if (groups.size <= 1) return chapters
    return groups[selected] ?: groups.maxBy { it.value.size }.value
}

sealed interface ChapterSection<out T> {
    /** A volume header: [customName] (the chapter group) wins; [volume] <= 0 means an unknown volume. */
    data class Header(val volume: Int, val customName: String?) : ChapterSection<Nothing>
    data class Item<T>(val chapter: T) : ChapterSection<T>
}

/** A lone "Unknown volume" header says nothing; only group when some chapter has a volume or group name. */
fun <T> shouldShowVolumeHeaders(chapters: List<T>, volume: (T) -> Int, scanlator: (T) -> String?): Boolean =
    chapters.any { volume(it) > 0 || !scanlator(it).isNullOrBlank() }

/** Inserts a header whenever the volume changes or a new group name starts, in list order. */
fun <T> withVolumeSections(
    chapters: List<T>,
    volume: (T) -> Int,
    scanlator: (T) -> String?,
): List<ChapterSection<T>> {
    if (!shouldShowVolumeHeaders(chapters, volume, scanlator)) return chapters.map { ChapterSection.Item(it) }
    var previousVolume = -1
    var previousCustom: String? = null
    val result = ArrayList<ChapterSection<T>>((chapters.size * 1.4).toInt())
    for (chapter in chapters) {
        val custom = scanlator(chapter)?.takeIf { it.isNotBlank() }
        val chapterVolume = volume(chapter)
        if (chapterVolume != previousVolume || (custom != null && custom != previousCustom)) {
            result += ChapterSection.Header(chapterVolume, custom)
            previousVolume = chapterVolume
            previousCustom = custom
        }
        result += ChapterSection.Item(chapter)
    }
    return result
}

/** The one-tap fold action appears once a list has this many foldable groups. */
const val MIN_FOLDABLE_CHAPTER_GROUPS = 2

/**
 * Drops the rows under collapsed groups; [groupKey] names a foldable header's group and is null for every other row.
 * A row that is neither (a plain header) ends the folded group before it.
 */
fun <T> collapseChapterGroups(
    items: List<T>,
    groupKey: (T) -> String?,
    isHeader: (T) -> Boolean,
    collapsed: Set<String>,
): List<T> {
    if (collapsed.isEmpty()) return items
    var hiding = false
    return items.filter { item ->
        if (isHeader(item)) {
            hiding = groupKey(item)?.let { it in collapsed } ?: false
            true
        } else {
            !hiding
        }
    }
}

/** The foldable group holding the first row matching [isTarget], so locating a chapter can open its volume. */
fun <T> chapterGroupOf(
    items: List<T>,
    groupKey: (T) -> String?,
    isHeader: (T) -> Boolean,
    isTarget: (T) -> Boolean,
): String? {
    var group: String? = null
    for (item in items) {
        if (isHeader(item)) group = groupKey(item) else if (isTarget(item)) return group
    }
    return null
}

/**
 * The state of the "expand/collapse all" action over [groups]: null hides it (fewer than
 * [MIN_FOLDABLE_CHAPTER_GROUPS]), true when every group is collapsed, so the action expands them.
 */
fun allChapterGroupsCollapsed(groups: Collection<String>, collapsed: Set<String>): Boolean? =
    if (groups.size < MIN_FOLDABLE_CHAPTER_GROUPS) null else groups.all { it in collapsed }

/** What the "expand/collapse all" action leaves collapsed: nothing when all were collapsed, otherwise every group. */
fun toggledChapterGroups(groups: Collection<String>, collapsed: Set<String>): Set<String> =
    if (groups.all { it in collapsed }) collapsed - groups.toSet() else collapsed + groups

/** A gap larger than this is a numbering scheme (dates, ids), not missing chapters. */
const val MAX_REPORTED_MISSING_CHAPTERS = 500

/**
 * For each list index, how many whole chapters are missing between the previous chapter and this one, e.g. 5 then 10
 * misses four. Only steps in the list's overall direction count, and chapters in different or unknown-vs-known
 * volumes are skipped because numbering may restart per volume. Unnumbered chapters never report a gap.
 */
fun <T> missingChapterCounts(
    chapters: List<T>,
    number: (T) -> Float,
    volume: (T) -> Int,
): Map<Int, Int> {
    if (chapters.size < 2) return emptyMap()
    val firstNumber = chapters.map(number).firstOrNull { it > 0f } ?: return emptyMap()
    val lastNumber = chapters.map(number).lastOrNull { it > 0f } ?: return emptyMap()
    if (firstNumber == lastNumber) return emptyMap()
    val ascending = lastNumber > firstNumber
    val result = HashMap<Int, Int>()
    val lowestIndex = if (ascending) chapters.indexOfFirst { number(it) > 0f } else chapters.indexOfLast { number(it) > 0f }
    val lowest = chapters[lowestIndex]
    val leading = kotlin.math.floor(number(lowest).toDouble()).toInt() - 1
    val atEnd = lowestIndex == if (ascending) 0 else chapters.lastIndex
    if (atEnd && volume(lowest) <= 1 && leading in 1..MAX_REPORTED_MISSING_CHAPTERS) {
        result[if (ascending) 0 else chapters.size] = leading
    }
    for (index in 1 until chapters.size) {
        val previous = chapters[index - 1]
        val current = chapters[index]
        val previousNumber = number(previous)
        val currentNumber = number(current)
        if (previousNumber <= 0f || currentNumber <= 0f) continue
        if (volume(previous) != volume(current)) continue
        val low = if (ascending) previousNumber else currentNumber
        val high = if (ascending) currentNumber else previousNumber
        if (low >= high) continue
        val missing = kotlin.math.floor(high.toDouble()).toInt() - kotlin.math.floor(low.toDouble()).toInt() - 1
        if (missing in 1..MAX_REPORTED_MISSING_CHAPTERS) result[index] = missing
    }
    return result
}
