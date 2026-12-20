package org.skepsun.kototoro.list.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.paging.LoadState
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ErrorState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState

// An initial placeholder or failed refresh says nothing about whether restored keys
// still exist. A successful empty result, on the other hand, must clear them.
internal fun canReconcileSelection(
    hasCards: Boolean,
    items: List<ListModel>,
    refresh: LoadState? = null,
): Boolean = hasCards || (refresh == null || refresh is LoadState.NotLoading) &&
    items.none { it is LoadingState || it is ErrorState }

// History rows can represent grouped works. A lazy layout key is never a database lookup key.
internal fun Iterable<ContentListModel>.storedContentIds(): LongArray =
    mapTo(linkedSetOf()) { it.manga.id }.toLongArray()

@Composable
internal fun selectionIsRemote(cards: Map<Long, ContentListModel>, ids: Set<Long>): Boolean {
    val localIds = remember(cards) { cards.values.filter { it.manga.isLocal }.mapTo(hashSetOf()) { it.id } }
    return hasOnlyRemoteTargets(cards.size, localIds, ids)
}

internal fun hasOnlyRemoteTargets(total: Int, localIds: Set<Long>, ids: Set<Long>): Boolean {
    if (ids.isEmpty()) return total > localIds.size
    return localIds.isEmpty() || ids.none(localIds::contains)
}
