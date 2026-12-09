package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.ReorderEditorDialog
import org.skepsun.kototoro.core.ui.compose.ReorderItem
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.core.ui.topbar.TopBarIconAction
import org.skepsun.kototoro.favourites.ui.compose.FavouriteFolderRenameDialog
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuText

internal fun folderWorksText(count: Int): String = desktopText("library.folderWorks", count)

@Composable
private fun desktopFolderSortLabel(order: ListSortOrder): String = when (order) {
    ListSortOrder.NEWEST -> uiString("order_added")
    ListSortOrder.OLDEST -> uiString("order_oldest")
    ListSortOrder.ALPHABETIC -> uiString("by_name")
    ListSortOrder.ALPHABETIC_REVERSE -> uiString("by_name_reverse")
    ListSortOrder.RATING -> uiString("by_rating")
    ListSortOrder.LAST_READ -> uiString("last_read")
    ListSortOrder.LONG_AGO_READ -> uiString("long_ago_read")
    ListSortOrder.PROGRESS -> uiString("progress")
    ListSortOrder.UNREAD -> uiString("unread")
    ListSortOrder.MANUAL -> uiString("order_manual")
    else -> order.name
}

/**
 * Android's favourites folder window: the folder's works as the shelf's own cards, each opening its details. The
 * header sorts, renames or ungroups the folder; a long press on a card offers to take that work out of the folder.
 */
@Composable
internal fun DesktopFolderWindow(
    name: String,
    works: List<SourceContent>,
    sortOrder: ListSortOrder?,
    covers: DesktopCovers,
    enabled: Boolean,
    onOpen: (SourceContent) -> Unit,
    onSortOrder: (ListSortOrder?) -> Unit,
    onSaveManualOrder: (List<Long>) -> Unit,
    onRemoveFromFolder: (SourceContent) -> Unit,
    onRename: (String) -> Unit,
    onUngroup: () -> Unit,
    onDismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var ungrouping by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SourceContent?>(null) }
    var more by remember { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    var reordering by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.width(760.dp).height(600.dp).testTag("library-folder-window"),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource("icons/ic_folder.svg"), null, tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("library-folder-title"))
                        Text(folderWorksText(works.size), color = Muted, fontSize = 12.sp)
                    }
                    Box {
                        TextButton({ sortOpen = true }, enabled = enabled, modifier = Modifier.testTag("library-folder-sort")) {
                            Text(uiString("sort_by"))
                        }
                        DropdownMenu(sortOpen, { sortOpen = false }) {
                            CompactDropdownMenuItem(
                                { CompactDropdownMenuText(uiString("default_s", uiString("favourites"))) },
                                { sortOpen = false; onSortOrder(null) },
                                enabled = enabled,
                                trailingIcon = { RadioButton(selected = sortOrder == null, onClick = null) },
                            )
                            DesktopFolderSortOrders.forEach { order ->
                                CompactDropdownMenuItem(
                                    { CompactDropdownMenuText(desktopFolderSortLabel(order)) },
                                    {
                                        sortOpen = false
                                        onSortOrder(order)
                                        if (order == ListSortOrder.MANUAL) reordering = true
                                    },
                                    enabled = enabled,
                                    trailingIcon = { RadioButton(selected = sortOrder == order, onClick = null) },
                                )
                            }
                        }
                    }
                    Box {
                        TopBarIconAction(painterResource("icons/ic_more_vert.svg"), desktopText("common.more"),
                            { more = true }, inactiveTint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("library-folder-more"))
                        DropdownMenu(more, { more = false }) {
                            if (sortOrder == ListSortOrder.MANUAL) {
                                CompactDropdownMenuItem({ CompactDropdownMenuText(uiString("reorder")) },
                                    { more = false; reordering = true }, enabled = enabled,
                                    modifier = Modifier.testTag("library-folder-reorder"))
                            }
                            CompactDropdownMenuItem({ CompactDropdownMenuText(uiString("favourites_folder_rename")) },
                                { more = false; renaming = true }, enabled = enabled,
                                modifier = Modifier.testTag("library-folder-rename"))
                            CompactDropdownMenuItem({ CompactDropdownMenuText(uiString("favourites_folder_dissolve")) },
                                { more = false; ungrouping = true }, enabled = enabled,
                                modifier = Modifier.testTag("library-folder-ungroup"))
                        }
                    }
                    TextButton(onDismiss, modifier = Modifier.testTag("library-folder-close")) {
                        Text(desktopText("common.close"))
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    ContentGrid(works, enabled, covers, onOpen, onToggleSelection = { removing = it })
                }
            }
        }
    }
    if (renaming) FavouriteFolderRenameDialog(
        name = name,
        onConfirm = { newName -> renaming = false; if (newName != name) onRename(newName) },
        onDismiss = { renaming = false },
    )
    if (ungrouping) AlertDialog(
        onDismissRequest = { ungrouping = false },
        text = { Text(uiString("favourites_folder_dissolve_confirm", name)) },
        confirmButton = {
            TextButton({ ungrouping = false; onUngroup() }, modifier = Modifier.testTag("library-folder-ungroup-confirm")) {
                Text(uiString("favourites_folder_dissolve"))
            }
        },
        dismissButton = { TextButton({ ungrouping = false }) { Text(uiString("cancel")) } },
    )
    removing?.let { work ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(work.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton({ removing = null; onRemoveFromFolder(work) },
                    modifier = Modifier.testTag("library-folder-remove-confirm")) {
                    Text(uiString("favourites_folder_remove"))
                }
            },
            dismissButton = { TextButton({ removing = null }) { Text(uiString("cancel")) } },
        )
    }
    if (reordering) {
        ReorderEditorDialog(
            items = remember(works) { works.map { ReorderItem(it.id.toString(), it.title) } },
            onDismissRequest = { reordering = false },
            onSave = { ids -> onSaveManualOrder(ids.map(String::toLong)) },
            showMoveButtons = true,
        )
    }
}
