package org.skepsun.kototoro.core.prefs

import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.list.ui.ListDisplaySection

/**
 * The list layouts one edition offers. This is the only place that knows about the difference: pages ask
 * [AppSettings.listModeOf] for the layout and the display-options sheet asks [modes] for the choices.
 */
internal enum class ListModePolicy(
    /** Layouts the user can choose, in the order they are shown. */
    val modes: List<ListMode>,
    private val defaultMode: ListMode,
    /** Whether the general layout exists; without it a page the user has not touched keeps [defaultMode]. */
    private val hasGeneralMode: Boolean,
    /** Whether a list layout hides the grid-size slider, which would do nothing there. */
    private val hidesGridSizeInLists: Boolean,
    /** Page whose options the tracking-site category lists use; null keeps them on the general ones. */
    val discoverCategorySection: ListDisplaySection?,
) {
    STANDARD(
        modes = ListMode.entries,
        defaultMode = ListMode.GRID,
        hasGeneralMode = true,
        hidesGridSizeInLists = false,
        discoverCategorySection = null,
    ),

    /**
     * Manga covers only, so no movie posters. Nothing in this edition edits the general layout, so a value left
     * over from elsewhere must not leak into pages that offer no choice (browse rails, pickers).
     */
    PURE(
        modes = listOf(ListMode.LIST, ListMode.DETAILED_LIST, ListMode.GRID, ListMode.COMPACT_GRID),
        defaultMode = ListMode.COMPACT_GRID,
        hasGeneralMode = false,
        hidesGridSizeInLists = true,
        discoverCategorySection = ListDisplaySection.BROWSE,
    ),
    ;

    /** Maps a stored layout this edition does not offer to the closest one it does. */
    fun normalize(mode: ListMode): ListMode = when {
        mode in modes -> mode
        mode == ListMode.MOVIE_GRID -> ListMode.GRID
        mode == ListMode.COMPACT_MOVIE_GRID -> ListMode.COMPACT_GRID
        else -> defaultMode
    }

    /** Layout of a page from its [own] stored value and the [general] one; null means never set. */
    fun resolve(section: ListDisplaySection?, own: ListMode?, general: ListMode?): ListMode {
        // Browse has never followed the general layout.
        val inherited = general.takeIf { hasGeneralMode && section != ListDisplaySection.BROWSE }
        return normalize(own ?: inherited ?: defaultMode)
    }

    /** Whether the grid-size slider does anything on a page that lets the user pick [mode]. */
    fun showsGridSize(supportsModes: Boolean, mode: ListMode): Boolean =
        !hidesGridSizeInLists || !supportsModes || mode.isGrid

    companion object {
        fun of(isPure: Boolean): ListModePolicy = if (isPure) PURE else STANDARD

        val current: ListModePolicy get() = of(EditionProfile.isPure)
    }
}
