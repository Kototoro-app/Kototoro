package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons

enum class SelectionAction {
    SELECT_ALL, SHARE, FAVOURITE, SAVE, EDIT_OVERRIDE, MIGRATE, REMOVE, PIN, MARK_AS_COMPLETED,
    MARK_AS_NSFW, MARK_AS_SAFE,

    /** Favourites only: put the selected works into a folder of the category. */
    MOVE_TO_FOLDER,

    /** Favourites only: preview tracker links for the selected works. */
    BIND_TRACKING,
}

/** Hosts resolve labels/icons and capabilities; layout and action dispatch are shared. */
data class SelectionToolbarItem(
    val action: SelectionAction,
    val label: String,
    val icon: Painter? = null,
    val enabled: Boolean = true,
    val tag: String = "selection-action:${action.name}",
)

/** Android keeps its glass/root-overlay popup and focus restoration around this shared menu content. */
class SelectionOverflowContent(
    val expanded: Boolean,
    val onDismiss: () -> Unit,
    val anchorBounds: Rect?,
    val anchorFocus: FocusRequester,
    val content: @Composable ColumnScope.() -> Unit,
)

@Composable
fun SelectionOverflowMenu(menu: SelectionOverflowContent) {
    DropdownMenu(menu.expanded, menu.onDismiss, content = menu.content)
}

/** Android's close/count/action-group toolbar, with overflow determined by the space actually available. */
@Composable
fun ContentSelectionToolbar(
    countLabel: String,
    items: List<SelectionToolbarItem>,
    preferredInline: List<SelectionAction>,
    onClear: () -> Unit,
    onAction: (SelectionAction) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tagPrefix: String = "selection",
    surface: @Composable (Boolean, @Composable BoxScope.() -> Unit) -> Unit = { _, body ->
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) { Box(content = body) }
    },
    renderOverflow: @Composable (SelectionOverflowContent) -> Unit = { SelectionOverflowMenu(it) },
) {
    val tokens = LocalInterfaceStyleTokens.current
    val buttonSize = tokens.topBarButtonSize
    val iconSize = tokens.topBarIconSize
    var expanded by remember { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }
    val anchorFocus = remember { FocusRequester() }
    Row(modifier.fillMaxWidth().height(tokens.mainTopBarHeight).testTag("$tagPrefix-bar"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        surface(true) {
            IconButton(onClear, modifier = Modifier.size(buttonSize).tvIconButtonRing().testTag("$tagPrefix-cancel")) {
                Icon(ReaderPanelIcons.TtsClose, uiString("close"), modifier = Modifier.size(iconSize))
            }
        }
        Text(countLabel, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, modifier = Modifier.testTag("$tagPrefix-count"))
        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            val capacity = ((maxWidth - 4.dp).value / (buttonSize + 2.dp).value).toInt().coerceAtLeast(0)
            val preferred = preferredInline.distinct().mapNotNull { action -> items.find { it.action == action } }
            val needsMenu = preferred.size < items.size || preferred.size > capacity
            val inline = preferred.take((capacity - if (needsMenu) 1 else 0).coerceAtLeast(0))
            val overflow = items.filter { item -> inline.none { it.action == item.action } }
            LaunchedEffect(overflow.isEmpty()) { if (overflow.isEmpty()) expanded = false }
            surface(false) {
                Row(Modifier.padding(horizontal = 2.dp).height(buttonSize),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    inline.forEach { item ->
                        IconButton({ onAction(item.action) }, enabled = enabled && item.enabled,
                            modifier = Modifier.size(buttonSize).tvIconButtonRing().testTag(item.tag)) {
                            if (item.icon != null) Icon(item.icon, item.label, modifier = Modifier.size(iconSize))
                            else Text(item.label, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (overflow.isNotEmpty()) Box(Modifier.onGloballyPositioned { anchorBounds = it.boundsInRoot() }) {
                        IconButton({ expanded = true }, modifier = Modifier.focusRequester(anchorFocus)
                            .size(buttonSize).tvIconButtonRing().testTag("$tagPrefix-more")) {
                            Icon(ReaderPanelIcons.MoreVert, uiString("more"), modifier = Modifier.size(iconSize))
                        }
                        renderOverflow(SelectionOverflowContent(expanded, { expanded = false }, anchorBounds, anchorFocus) {
                            SelectionMenuItems(overflow, enabled) { expanded = false; onAction(it) }
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionMenuItems(
    overflow: List<SelectionToolbarItem>,
    enabled: Boolean,
    showIcons: Boolean = false,
    onAction: (SelectionAction) -> Unit,
) {
    overflow.forEach { item ->
        val destructive = showIcons && item.action == SelectionAction.REMOVE
        if (destructive && item != overflow.first()) HorizontalDivider(Modifier.padding(vertical = 4.dp))
        val tint = if (destructive) MaterialTheme.colorScheme.error else LocalContentColor.current
        DropdownMenuItem(
            text = { Text(item.label, color = if (destructive) tint else LocalContentColor.current) },
            leadingIcon = if (showIcons && item.icon != null) {
                { Icon(item.icon, null, Modifier.size(20.dp), tint = tint) }
            } else null,
            enabled = enabled && item.enabled,
            onClick = { onAction(item.action) },
            modifier = Modifier.testTag(item.tag).tvFocusable(enabled = enabled && item.enabled,
                shape = RoundedCornerShape(10.dp), addFocusTarget = false))
    }
}

/** Keep the actions in the same order in the compact dock and the expanded selection. */
@Composable
fun FloatingSelectionActions(
    items: List<SelectionToolbarItem>,
    enabled: Boolean,
    onAction: (SelectionAction) -> Unit,
    showLabels: Boolean,
    enabledFraction: Float,
    vertical: Boolean = false,
    renderOverflow: @Composable (SelectionOverflowContent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val focus = remember { FocusRequester() }
    val layout = if (vertical) Modifier.fillMaxSize().padding(vertical = 6.dp)
        else Modifier.fillMaxWidth().height(if (showLabels) 68.dp else 60.dp).padding(horizontal = 6.dp)
    BoxWithConstraints(layout) {
        val length = if (vertical) maxHeight else maxWidth
        val slots = (length / 48.dp).toInt().coerceIn(1, if (showLabels) 4 else 3)
        // Keep More in a consistent slot for three-action sources, including extension browse.
        // A destructive third action (e.g. Delete) then also retains its explicit menu label.
        val inline = items.filter { it.icon != null && it.action != SelectionAction.SELECT_ALL }
            .take(if (items.size == 1) 1 else slots - 1)
        val overflow = items - inline.toSet()
        val number = (inline.size + if (overflow.isEmpty()) 0 else 1).coerceAtLeast(1)
        val labels = !vertical && showLabels && maxWidth / number >= 74.dp * LocalDensity.current.fontScale
        LaunchedEffect(enabled, overflow.isEmpty()) {
            if (!enabled || overflow.isEmpty()) expanded = false
        }
        val buttons: @Composable (Modifier) -> Unit = { slot ->
            inline.forEach { item ->
                FloatingAction(item.label, enabled && item.enabled, if (item.enabled) enabledFraction else 0f, labels,
                    slot.testTag(item.tag), { onAction(item.action) }) {
                    Icon(requireNotNull(item.icon), null, Modifier.size(24.dp))
                }
            }
            if (overflow.isNotEmpty()) {
                Box(slot.onGloballyPositioned { bounds = it.boundsInRoot() }, propagateMinConstraints = true) {
                    FloatingAction(uiString("more"), enabled, enabledFraction, labels,
                        Modifier.fillMaxWidth().testTag("selection-more").focusRequester(focus),
                        { expanded = !expanded }) {
                        Icon(ReaderPanelIcons.MoreVert, null, Modifier.size(24.dp).rotate(90f))
                    }
                    renderOverflow(SelectionOverflowContent(expanded, { expanded = false }, bounds, focus) {
                        SelectionMenuItems(overflow, enabled, showIcons = true) { expanded = false; onAction(it) }
                    })
                }
            }
        }
        if (vertical) {
            Column(Modifier.fillMaxSize()) { buttons(Modifier.weight(1f).fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                buttons(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FloatingAction(
    label: String,
    enabled: Boolean,
    enabledFraction: Float,
    labels: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val color = MaterialTheme.colorScheme.onSurface
    // Tint follows the dock motion. Clicks and accessibility follow the selection immediately.
    val tint = color.copy(alpha = .38f + .62f * enabledFraction)
    Column(modifier.height(56.dp).clip(RoundedCornerShape(24.dp))
        .semantics { if (!labels) contentDescription = label }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides tint) { icon() }
        }
        if (labels) Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold,
            overflow = TextOverflow.Ellipsis, color = tint)
    }
}
