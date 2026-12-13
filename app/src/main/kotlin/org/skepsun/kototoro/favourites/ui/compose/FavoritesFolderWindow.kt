package org.skepsun.kototoro.favourites.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.ReorderDialog
import org.skepsun.kototoro.core.ui.compose.ReorderItem
import org.skepsun.kototoro.favourites.ui.list.FavouritesListHost
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.ui.compose.sortTitleResId
import org.skepsun.kototoro.list.ui.compose.KototoroContentCardGrid
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.parsers.model.Content

/**
 * The window a favourites folder opens to: its works as a grid of ordinary cards, each opening its own details. The
 * header renames or ungroups the folder; long-pressing a card takes that work out of it. It closes on its own once
 * the folder is gone (ungrouped, renamed elsewhere, or emptied).
 */
@Composable
internal fun FavoritesFolderWindow(
    listHost: FavouritesListHost,
    folder: String,
    onOpenDetails: (Content) -> Unit,
    onDismiss: () -> Unit,
) {
    val videoSortLabels by listHost.isVideoContent.collectAsStateWithLifecycle()
    val cards by remember(listHost, folder) { listHost.observeFolderCards(folder) }
        .collectAsStateWithLifecycle(initialValue = null)
    val currentSortOrder by remember(listHost, folder) { listHost.observeFolderSortOrder(folder) }
        .collectAsStateWithLifecycle(initialValue = listHost.folderSortOrder(folder))
    var renaming by remember { mutableStateOf(false) }
    var confirmingUngroup by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var reorderItems by remember { mutableStateOf<List<ReorderItem>?>(null) }
    LaunchedEffect(cards) {
        if (cards?.isEmpty() == true) onDismiss()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 48.dp).widthIn(max = 640.dp),
        ) {
            Column(Modifier.padding(top = 12.dp, bottom = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            text = folder,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val count = cards?.size ?: 0
                        Text(
                            text = pluralStringResource(R.plurals.favourites_folder_works, count, count),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        IconButton(onClick = { sortMenuOpen = true }) {
                            Icon(painterResource(R.drawable.ic_sort), contentDescription = stringResource(R.string.sort_by))
                        }
                        DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.default_s, stringResource(R.string.favourites))) },
                                trailingIcon = { RadioButton(selected = currentSortOrder == null, onClick = null) },
                                onClick = {
                                    sortMenuOpen = false
                                    listHost.setFolderSortOrder(folder, null)
                                },
                            )
                            ListSortOrder.FAVORITES.sortedBy { it.ordinal }.forEach { order ->
                                DropdownMenuItem(
                                    text = {
                                        val label = stringResource(order.sortTitleResId(videoSortLabels))
                                        val direction = order.remainingCountDirection()
                                        Text(if (direction == null) label else "$label · ${stringResource(direction)}")
                                    },
                                    trailingIcon = { RadioButton(selected = currentSortOrder == order, onClick = null) },
                                    onClick = {
                                        sortMenuOpen = false
                                        listHost.setFolderSortOrder(folder, order)
                                        if (order == ListSortOrder.MANUAL) {
                                            reorderItems = listHost.folderOrderItems(folder)
                                        }
                                    },
                                )
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (currentSortOrder == ListSortOrder.MANUAL) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.reorder)) },
                                    onClick = {
                                        menuOpen = false
                                        reorderItems = listHost.folderOrderItems(folder)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.favourites_folder_rename)) },
                                onClick = { menuOpen = false; renaming = true },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.favourites_folder_dissolve)) },
                                onClick = { menuOpen = false; confirmingUngroup = true },
                            )
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.heightIn(max = 560.dp),
                ) {
                    items(cards.orEmpty(), key = { it.id }) { card ->
                        FolderWorkCell(
                            card = card,
                            onOpen = { onOpenDetails(card.toContentWithOverride()) },
                            onRemoveFromFolder = { listHost.moveToFolder(setOf(card.id), null) },
                        )
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(end = 12.dp)) {
                    Text(stringResource(R.string.close))
                }
            }
        }
    }
    if (renaming) {
        FavouriteFolderRenameDialog(
            name = folder,
            onConfirm = { name ->
                renaming = false
                if (name != folder) {
                    listHost.renameFolder(folder, name)
                    onDismiss()
                }
            },
            onDismiss = { renaming = false },
        )
    }
    if (confirmingUngroup) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmingUngroup = false },
            text = { Text(stringResource(R.string.favourites_folder_dissolve_confirm, folder)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingUngroup = false
                    listHost.dissolveFolder(folder)
                    onDismiss()
                }) { Text(stringResource(R.string.favourites_folder_dissolve)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingUngroup = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    reorderItems?.let { items ->
        ReorderDialog(
            items = items,
            onDismissRequest = { reorderItems = null },
            onSave = { ids -> listHost.saveFolderOrder(folder, ids) },
        )
    }
}

@Composable
private fun FolderWorkCell(card: ContentGridModel, onOpen: () -> Unit, onRemoveFromFolder: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        KototoroContentCardGrid(
            item = card,
            sharedTransitionEnabled = false,
            cellContentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
            onClick = { onOpen() },
            onLongClick = { menuOpen = true },
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.favourites_folder_remove)) },
                onClick = { menuOpen = false; onRemoveFromFolder() },
            )
        }
    }
}

// The folder menu exposes each order directly, unlike the shelf's grouped direction control.
internal fun ListSortOrder.remainingCountDirection(): Int? = when (this) {
    ListSortOrder.UNREAD_CHAPTERS -> R.string.sort_order_desc
    ListSortOrder.UNREAD_CHAPTERS_ASC -> R.string.sort_order_asc
    else -> null
}
