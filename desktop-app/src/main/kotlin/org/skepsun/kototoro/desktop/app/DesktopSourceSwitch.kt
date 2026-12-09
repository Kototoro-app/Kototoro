package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.extensions.SelectedSourcesDeletePlan
import org.skepsun.kototoro.core.extensions.SelectedSourcesNsfwAction
import org.skepsun.kototoro.core.extensions.SourceDeletionCandidate
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.extensions.resolveSelectedSourcesNsfwAction
import org.skepsun.kototoro.core.extensions.selectedSourcesDeletePlan
import org.skepsun.kototoro.core.source.SourceEcosystem
import org.skepsun.kototoro.core.source.SourceListing
import org.skepsun.kototoro.desktop.runtime.isNsfwSource

/** Android's `UnifiedEnabledFilter`: which side of the per-source switch a row has to be on to be listed. */
enum class DesktopSourceEnabledFilter { ALL, ENABLED, DISABLED }

/**
 * The three facet filters of the source list: source type (ecosystem), content type and language. Each is a multi-select
 * where an empty set means "any", and the groups combine with AND, the same rule the library filter sheet uses.
 */
data class DesktopSourceFacets(
    val ecosystems: Set<SourceEcosystem> = emptySet(),
    val contentTypes: Set<String> = emptySet(),
    val locales: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = ecosystems.isEmpty() && contentTypes.isEmpty() && locales.isEmpty()
    val activeCount: Int get() = ecosystems.size + contentTypes.size + locales.size

    fun accepts(listing: SourceListing): Boolean =
        (ecosystems.isEmpty() || listing.ecosystem in ecosystems) &&
            (contentTypes.isEmpty() || listing.source.contentType in contentTypes) &&
            (locales.isEmpty() || listing.source.locale in locales)
}

/** The values each facet can take over [sources], in a stable display order. */
data class DesktopSourceFacetOptions(
    val ecosystems: List<SourceEcosystem>,
    val contentTypes: List<String>,
    val locales: List<String>,
)

fun sourceFacetOptions(sources: List<SourceListing>): DesktopSourceFacetOptions = DesktopSourceFacetOptions(
    ecosystems = sources.map { it.ecosystem }.distinct().sortedBy { it.ordinal },
    contentTypes = sources.map { it.source.contentType }.distinct().sorted(),
    locales = sources.map { it.source.locale }.distinct().sorted(),
)

/** A facet left selected after its last source went away would hide everything, so selections are trimmed to what exists. */
fun DesktopSourceFacets.retainedIn(options: DesktopSourceFacetOptions): DesktopSourceFacets = copy(
    ecosystems = ecosystems.filterTo(LinkedHashSet()) { it in options.ecosystems },
    contentTypes = contentTypes.filterTo(LinkedHashSet()) { it in options.contentTypes },
    locales = locales.filterTo(LinkedHashSet()) { it in options.locales },
)

/**
 * The source-switch dialog's visible rows: Android's search (title or source name, case-insensitive) and its enabled
 * filter, plus the [facets], combined with AND and kept in the host's own order. The bulk enable/disable buttons act on
 * exactly this list, which is what Android's "enable/disable all in the current filter" confirmation counts.
 */
fun filterSourceSwitchEntries(
    sources: List<SourceListing>,
    query: String,
    filter: DesktopSourceEnabledFilter,
    disabled: Set<String>,
    facets: DesktopSourceFacets = DesktopSourceFacets(),
): List<SourceListing> {
    val needle = query.trim()
    if (needle.isEmpty() && filter == DesktopSourceEnabledFilter.ALL && facets.isEmpty) return sources
    return sources.filter { listing ->
        val matchesQuery = needle.isEmpty() ||
            listing.displayName.contains(needle, ignoreCase = true) ||
            listing.source.name.contains(needle, ignoreCase = true)
        if (!matchesQuery || !facets.accepts(listing)) return@filter false
        when (filter) {
            DesktopSourceEnabledFilter.ALL -> true
            DesktopSourceEnabledFilter.ENABLED -> listing.source.name !in disabled
            DesktopSourceEnabledFilter.DISABLED -> listing.source.name in disabled
        }
    }
}

/**
 * Android's selection state, which both hosts keep outside the model: a tapped source joins or leaves the set, and an
 * empty set is what ends selection mode (the bar disappears and the rows are switches again).
 */
fun toggleSourceSelection(selected: Set<String>, sourceName: String): Set<String> =
    if (sourceName in selected) selected - sourceName else selected + sourceName

/**
 * Android's 全选 chip, which reads 取消全选 once the whole visible list is in the selection. Only the rows the search
 * and the enabled filter left on screen take part, exactly like the bulk enable/disable pair above them.
 */
fun toggleVisibleSourceSelection(selected: Set<String>, entries: List<SourceListing>): Set<String> {
    val visible = entries.mapTo(LinkedHashSet(entries.size)) { it.source.name }
    if (visible.isEmpty()) return selected
    return if (visible.all { it in selected }) selected - visible else selected + visible
}

/** Whether the 全选 chip reads 取消全选: an empty list is not "all selected". */
fun everyVisibleSourceSelected(selected: Set<String>, entries: List<SourceListing>): Boolean =
    entries.isNotEmpty() && entries.all { it.source.name in selected }

/**
 * Android's NSFW chip: one button that means 标记为 NSFW / 取消 NSFW / 设置 NSFW depending on the selection. The counts
 * come from the same effective flag the rail and the adult-content targets use, so a source the user already forced
 * one way is counted on that side rather than by its content type.
 */
fun selectedSourcesNsfwAction(
    selected: Set<String>,
    sources: List<SourceListing>,
    overrides: SourceNsfwOverrideSet,
): SelectedSourcesNsfwAction {
    val chosen = sources.filter { it.source.name in selected }
    return resolveSelectedSourcesNsfwAction(chosen.count { it.isNsfwSource(overrides) }, chosen.size)
}

/** Which Android string the chip shows for [action]; NONE never renders, so it borrows the mark label. */
fun selectedSourcesNsfwLabel(action: SelectedSourcesNsfwAction): String = when (action) {
    SelectedSourcesNsfwAction.SET_NSFW -> "unified_sources_mark_nsfw"
    SelectedSourcesNsfwAction.SET_SFW -> "unified_sources_unmark_nsfw"
    SelectedSourcesNsfwAction.CHOOSE -> "unified_sources_set_nsfw"
    SelectedSourcesNsfwAction.NONE -> "unified_sources_mark_nsfw"
}

/**
 * Android's `UnifiedSelectedSourceDeletePlan` on Windows: each installed package declares the sources it provides, so a
 * selection folds into the packages to uninstall. A parser plugin is a single-file JAR — deleting one because one of
 * its sources was selected would take the whole plugin, which is why Android only reports those, and so does this.
 */
fun sourceDeletePlan(
    selected: Set<String>,
    entries: List<DesktopInstalledEntry>,
): SelectedSourcesDeletePlan = selectedSourcesDeletePlan(
    selectedSourceNames = selected,
    candidates = entries.flatMap { entry ->
        entry.sourceNames.map { name ->
            SourceDeletionCandidate(
                sourceName = name,
                packageId = entry.id,
                packageName = entry.label,
                uninstallable = entry.kind != DesktopInstalledKind.PARSER,
            )
        }
    },
)

/** The installed package a source came from, Android's `packageId`/`packageName` pair on a unified source row. */
data class DesktopSourcePackage(val id: String, val label: String)

/** Source name → the package that ships it; Android resolves the same mapping from its installed package list. */
fun sourcePackagesByName(entries: List<DesktopInstalledEntry>): Map<String, DesktopSourcePackage> =
    entries.flatMap { entry ->
        val packageInfo = DesktopSourcePackage(entry.id, entry.label)
        entry.sourceNames.map { name -> name to packageInfo }
    }.toMap()

/** A display row of the managed source list: a package header, or one source. */
sealed interface DesktopSourceListRow {
    val key: String

    data class PackageHeader(
        val packageInfo: DesktopSourcePackage,
        val members: List<SourceListing>,
        val collapsed: Boolean,
    ) : DesktopSourceListRow {
        /** Every count shown for the group derives from the rows the list actually contains. */
        val sourceCount: Int get() = members.size
        override val key: String get() = "pkg:${packageInfo.id}"
    }

    data class SourceRow(val listing: SourceListing, val packageId: String? = null) : DesktopSourceListRow {
        override val key: String get() = listing.source.name
    }
}

/**
 * Android's `buildGroupedUnifiedSourceRows`: a package that provides more than one of the given sources collapses into
 * a single header at the position of its first source, with its members right below when expanded. Packages with a
 * single source and sources no installed package claims stay flat rows. Because [entries] is already filtered, a
 * package whose sources were all filtered out disappears with them.
 */
fun buildSourceListRows(
    entries: List<SourceListing>,
    packages: Map<String, DesktopSourcePackage>,
    collapsedPackageIds: Set<String>,
): List<DesktopSourceListRow> {
    val byPackage = LinkedHashMap<String, MutableList<SourceListing>>()
    entries.forEach { listing ->
        packages[listing.source.name]?.let { byPackage.getOrPut(it.id) { mutableListOf() }.add(listing) }
    }
    val groupable = byPackage.filterValues { it.size > 1 }.keys
    if (groupable.isEmpty()) return entries.map { DesktopSourceListRow.SourceRow(it) }
    val placed = HashSet<String>()
    return buildList {
        entries.forEach { listing ->
            val packageId = packages[listing.source.name]?.id
            if (packageId != null && packageId in groupable) {
                if (placed.add(packageId)) {
                    val members = byPackage.getValue(packageId)
                    add(
                        DesktopSourceListRow.PackageHeader(
                            packageInfo = packages.getValue(listing.source.name),
                            members = members,
                            collapsed = packageId in collapsedPackageIds,
                        ),
                    )
                    if (packageId !in collapsedPackageIds) {
                        members.forEach { add(DesktopSourceListRow.SourceRow(it, packageId)) }
                    }
                }
            } else {
                add(DesktopSourceListRow.SourceRow(listing))
            }
        }
    }
}

