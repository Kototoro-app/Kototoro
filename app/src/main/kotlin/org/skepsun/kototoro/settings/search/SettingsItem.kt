package org.skepsun.kototoro.settings.search

import org.skepsun.kototoro.core.ui.settings.SettingsSearchTarget
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.settings.SettingsDestination

data class SettingsItem(
    val key: String,
    val title: CharSequence,
    val breadcrumbs: List<String>,
    val destination: SettingsDestination,
    /** Wording this preference used before it was renamed; searched but never displayed. */
    val aliases: List<String> = emptyList(),
    /** False when the result stands for the [destination] page as a whole, which then has no row to look for. */
    val locatesRow: Boolean = true,
) : ListModel {

    /** The row [destination] should reveal, or null when the result only opens the page. */
    fun searchTarget(requestId: Int): SettingsSearchTarget? =
        if (locatesRow) SettingsSearchTarget(key, requestId, title.toString()) else null

    override fun areItemsTheSame(other: ListModel): Boolean {
        return other is SettingsItem && other.key == key && other.destination == destination
    }
}
