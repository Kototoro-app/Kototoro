package org.skepsun.kototoro.desktop.runtime

import org.skepsun.kototoro.core.library.SourceLibrary
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences
import org.skepsun.kototoro.core.text.ChineseScript
import org.skepsun.kototoro.migration.data.LibraryRow
import org.skepsun.kototoro.migration.domain.DuplicateGroupingRules
import org.skepsun.kototoro.migration.domain.TitleMatchingRules
import java.text.Normalizer
import java.util.Locale

/**
 * Android's duplicate finder settings: the exact/fuzzy switch, the similarity threshold of the fuzzy mode and the
 * groups the user dismissed as "not duplicates". Same defaults as Android and iOS: exact, 80 %.
 */
data class DesktopDuplicateSettings(
    val fuzzy: Boolean = false,
    /** Minimum title similarity of the fuzzy mode, [MIN_THRESHOLD]…[MAX_THRESHOLD]. */
    val threshold: Float = DEFAULT_THRESHOLD,
    val ignored: Set<String> = emptySet(),
) {
    /** The threshold the grouping takes, or null for exact matching only. */
    val fuzzyThreshold: Double? get() = if (fuzzy) threshold.toDouble() else null

    companion object {
        const val DEFAULT_THRESHOLD = 0.8f
        const val MIN_THRESHOLD = 0.5f
        const val MAX_THRESHOLD = 0.95f

        private const val FUZZY_KEY = "duplicate_fuzzy"
        private const val THRESHOLD_KEY = "duplicate_threshold"
        private const val IGNORED_KEY = "ignored_duplicates"

        fun from(values: Map<String, SourcePreferenceValue>) = DesktopDuplicateSettings(
            fuzzy = (values[FUZZY_KEY] as? SourcePreferenceValue.Toggle)?.value ?: false,
            threshold = ((values[THRESHOLD_KEY] as? SourcePreferenceValue.FloatBits)?.let { Float.fromBits(it.bits) }
                ?: DEFAULT_THRESHOLD).coerceIn(MIN_THRESHOLD, MAX_THRESHOLD),
            ignored = (values[IGNORED_KEY] as? SourcePreferenceValue.TextSet)?.values.orEmpty(),
        )
    }

    internal fun toPreferences(): Map<String, SourcePreferenceValue> = mapOf(
        FUZZY_KEY to SourcePreferenceValue.Toggle(fuzzy),
        THRESHOLD_KEY to SourcePreferenceValue.FloatBits(threshold.toBits()),
        IGNORED_KEY to SourcePreferenceValue.TextSet(ignored),
    )
}

class DesktopDuplicatePreferences(private val preferences: SourcePreferences) {
    fun current(): DesktopDuplicateSettings = DesktopDuplicateSettings.from(preferences.snapshot())

    /** Writes [value]; false when it could only be kept in memory. */
    fun save(value: DesktopDuplicateSettings): Boolean =
        preferences.edit(SourcePreferenceEdit(changes = value.toPreferences()))
}

/** An entry of a duplicate group: the library row Android ranks by, and the work itself. */
class DesktopDuplicateEntry(val row: LibraryRow, val content: SourceContent, val sourceBroken: Boolean) {
    val id: Long get() = row.id
}

/** Favourites that look like one work; [recommendedId] is the entry Android would keep. */
class DesktopDuplicateGroup(
    val key: String,
    val entries: List<DesktopDuplicateEntry>,
    val recommendedId: Long,
    /** Joined through a fuzzy title match, so the user should check it is really one work. */
    val fuzzy: Boolean,
)

/** Android's keys: NFKC, invariant lowercase, traditional folded to simplified, letters and digits only. */
fun desktopDuplicateTitleKeys(title: String, altTitles: List<String>): Set<String> =
    (listOf(title) + altTitles).mapNotNullTo(HashSet()) { text ->
        val folded = Normalizer.normalize(ChineseScript.toSimplified(text), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        TitleMatchingRules.normalizeFoldedTitle(folded).takeIf(String::isNotEmpty)
    }

/** Works of one family can be duplicates; adult sources join their plain kind. */
fun desktopDuplicateFamily(contentType: String): String = contentType.removePrefix("HENTAI_").let { kind ->
    if (kind == "VIDEO" || kind == "NOVEL") kind else "MANGA"
}

/**
 * The library's duplicate groups under [settings], minus the ones dismissed. Entries of a source [isSourceAvailable]
 * rejects are flagged broken and ranked last.
 */
suspend fun desktopDuplicateGroups(
    library: SourceLibrary,
    settings: DesktopDuplicateSettings,
    isSourceAvailable: (String) -> Boolean,
): List<DesktopDuplicateGroup> {
    val groups = library.duplicateGroups(settings.ignored, settings.fuzzyThreshold, isSourceAvailable,
        ::desktopDuplicateTitleKeys, ::desktopDuplicateFamily)
    val contents = library.findMany(groups.flatMap { g -> g.entries.map { it.row.id } }).associateBy { it.id }
    return groups.mapNotNull { group ->
        val entries = group.entries.mapNotNull { entry ->
            contents[entry.row.id]?.let { DesktopDuplicateEntry(entry.row, it, entry.sourceBroken) }
        }
        if (entries.size < 2 || entries.none { it.id == group.recommendedId }) null
        else DesktopDuplicateGroup(group.key, entries, group.recommendedId, group.fuzzy)
    }
}

/** The duplicate whose further progress moves into [keepId]'s work, if any. */
fun desktopDuplicateProgressDonor(group: DesktopDuplicateGroup, keepId: Long): LibraryRow? {
    val keep = group.entries.firstOrNull { it.id == keepId }?.row ?: return null
    return DuplicateGroupingRules.progressDonor(keep, group.entries.filter { it.id != keepId }.map { it.row })
}
