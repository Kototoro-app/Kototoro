package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.sourcePreferenceRowTitle
import org.skepsun.kototoro.core.source.sourcePreferenceSections
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.settings.SettingsActionRow
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsSwitchRow
import org.skepsun.kototoro.core.ui.settings.SourcePreferencesContent
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import java.net.URI

/**
 * Android's per-source settings screen (`settings/compose/SourceSettingsScreen.kt` with `ComposePreferenceAdapter`).
 * The Windows host receives the same tree as `SourcePreferenceNode`s over the source protocol, so this file only folds
 * it into Android's sections (`sourcePreferenceSections` — shared with the DTOs), hands the rows to
 * `SourcePreferencesContent` in `core-ui`, and owns what stays local: the three dialogs that edit a value and the
 * controller calls that write it back. Back is the header's arrow (`settingsBackTag`), as on every settings page.
 *
 * Two Android rows do not live in the protocol tree: the enable switch with its lock (`buildGeneralRows`) and the
 * address editor (`buildSourceAddressRows`). They are drawn here, above the tree, and the tree's own address/reset
 * rows are folded into that editor so the same address is not offered twice.
 */

@Composable
internal fun DesktopSourcePreferences(controller: DesktopController, state: DesktopAppState) {
    val screen = state.preferences ?: return
    val enabled = !state.busy
    val address = remember(screen) { sourceAddressEditor(screen.nodes) }
    val sections = remember(screen, address) {
        sourcePreferenceSections(withoutAddressNodes(screen.nodes, address), AndroidStrings["settings"])
    }
    // Dialogs survive a revision change (every update returns a fresh screen), so a multi-choice picker stays open.
    var dialog by remember(screen.source.name) { mutableStateOf<SourcePreferenceDialog?>(null) }
    val rows = remember(sections) { sections.flatMap { it.rows }.associateBy(SourcePreferenceNode::id) }
    val name = screen.source.name
    Column(
        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = LocalDesktopTopInset.current),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SourceStateSection(
            enabledNow = name !in state.disabledSources,
            locked = name in state.lockedSources,
            active = enabled,
            onEnabledChange = { controller.setSourceEnabled(name, it) },
            onToggleLock = { controller.toggleSourceLock(name) },
        )
        address?.let { editor ->
            SourceAddressSection(
                address = editor,
                active = enabled,
                onSave = { text -> controller.updatePreference(editor.node, SourcePreferenceValue.Text(text)) },
                onReset = { editor.reset?.let { controller.updatePreference(it, SourcePreferenceValue.Action()) } },
            )
        }
        SourcePreferencesContent(
            sections = sections,
            active = enabled,
            unsupportedText = desktopText("preference.unsupported"),
            onToggle = { node, checked -> controller.updatePreference(node, SourcePreferenceValue.Toggle(checked)) },
            onOpenChoice = { node -> dialog = SourcePreferenceDialog.Choice(node.id) },
            onOpenMultiChoice = { node -> dialog = SourcePreferenceDialog.MultiChoice(node.id) },
            onOpenText = { node -> dialog = SourcePreferenceDialog.Text(node.id) },
            onAction = { node -> controller.updatePreference(node, SourcePreferenceValue.Action()) },
        )
    }
    dialog?.let { active -> rows[active.nodeId]?.let { node -> SourcePreferenceDialogHost(controller, node, active) { dialog = null } } }
}

/**
 * Android's `enable` row (`buildGeneralRows`): the source's switch, with the lock that pins the switch at the value
 * it has now. A locked switch is shown as it is but cannot be moved; pressing the lock again releases it.
 */
@Composable
private fun SourceStateSection(
    enabledNow: Boolean,
    locked: Boolean,
    active: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onToggleLock: () -> Unit,
) {
    SettingsSectionHeader(AndroidStrings["source_lock_filter_title"])
    SettingsGroup {
        SettingsSwitchRow(
            title = AndroidStrings["source_enabled"],
            summary = if (locked) AndroidStrings["source_lock_locked"] else null,
            checked = enabledNow,
            enabled = active && !locked,
            onCheckedChange = onEnabledChange,
            testTag = "source-enabled",
        )
        SettingsRowDivider()
        SettingsActionRow(
            title = AndroidStrings["source_lock_action"],
            summary = AndroidStrings[if (locked) "source_lock_locked" else "source_lock_unlocked"],
        ) {
            IconButton(
                onClick = onToggleLock,
                enabled = active,
                modifier = Modifier.testTag("source-lock"),
            ) {
                Icon(
                    painter = rememberVectorPainter(if (locked) ReaderPanelIcons.Lock else ReaderPanelIcons.LockOpen),
                    contentDescription = AndroidStrings[if (locked) "source_lock_locked" else "source_lock_unlocked"],
                    tint = if (locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Android's `buildSourceAddressRows`: the address the source's requests go to. The host stores it under
 * `domain_override` (Mihon-family `HostDomain`) or the parser's own `domain` key, and each rejects a value that is not
 * a bare https host (`normalize`); the same rule runs here first so the error appears under the field instead of only
 * in the window's message area. The field starts on the stored override, or on the source's reported default when
 * none is stored; Reset (and a save of the default) clears the override and puts that default back in the field, so
 * resetting never leaves an empty box behind.
 */
@Composable
private fun SourceAddressSection(
    address: SourceAddressEditor,
    active: Boolean,
    onSave: (String) -> Unit,
    onReset: () -> Unit,
) {
    val stored = (address.node.value as? SourcePreferenceValue.Text)?.value.orEmpty()
    // A Mihon extension's declared base address or a parser's `ConfigKey.Domain` default; the field shows it while no
    // override is stored, so the box is never empty for a source that declares an address.
    val fallback = (address.node.defaultValue as? SourcePreferenceValue.Text)?.value.orEmpty()
    var text by remember(address.node.id, stored, fallback) { mutableStateOf(stored.ifEmpty { fallback }) }
    var error by remember(address.node.id) { mutableStateOf<String?>(null) }
    val fieldEnabled = active && address.node.enabled
    SettingsSectionHeader(AndroidStrings["settings_source_address_title"])
    SettingsGroup {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; error = null },
                modifier = Modifier.fillMaxWidth().testTag("source-address-field"),
                enabled = fieldEnabled,
                singleLine = true,
                isError = error != null,
                placeholder = {
                    Text(fallback)
                },
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                text = AndroidStrings[
                    if (address.node.enabled) "settings_source_address_summary"
                    else "settings_source_address_unsupported",
                ],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        val value = text.trim()
                        // Empty and "the same as the default" both mean "no override": restore the reported address.
                        if (value.isEmpty() || value.equals(fallback, ignoreCase = true)) {
                            error = null
                            text = fallback
                            if (address.reset != null) onReset()
                        } else {
                            val normalized = normalizeAddress(value)
                            if (normalized == null) {
                                error = AndroidStrings["settings_source_address_invalid"]
                            } else {
                                error = null
                                onSave(normalized)
                            }
                        }
                    },
                    enabled = fieldEnabled,
                    modifier = Modifier.testTag("source-address-save"),
                ) { Text(AndroidStrings["save"]) }
                TextButton(
                    onClick = {
                        text = fallback
                        error = null
                        onReset()
                    },
                    enabled = active && address.reset != null,
                    modifier = Modifier.testTag("source-address-reset"),
                ) { Text(AndroidStrings["reset"]) }
            }
        }
    }
}

/** The source's address row (`host:domain` for a Mihon-family extension, `config:domain` for a parser). */
private class SourceAddressEditor(val node: SourcePreferenceNode, val reset: SourcePreferenceNode?)

/**
 * The address node is edited by [SourceAddressSection]; keeping it in the tree would draw the same value twice. A
 * parser offers the address as a choice when it has presets, so the custom text field also covers that row.
 */
private fun sourceAddressEditor(nodes: List<SourcePreferenceNode>): SourceAddressEditor? {
    val flat = nodes.flatMap(::flattenPreferenceNodes)
    val node = flat.firstOrNull { it.id == "host:domain" }
        ?: flat.firstOrNull { it.key == "domain_override" }
        ?: flat.firstOrNull { it.id == "config:domain" }
        ?: flat.firstOrNull { it.key == "domain" && it.kind in setOf(SourcePreferenceKind.TEXT, SourcePreferenceKind.CHOICE) }
        ?: return null
    // The host names its reset row `host:domain_reset`; the parser appends `:reset` to the node id.
    val reset = flat.firstOrNull {
        it.kind == SourcePreferenceKind.ACTION && (it.id == "host:domain_reset" || it.id == "${node.id}:reset")
    }
    return SourceAddressEditor(node, reset)
}

private fun flattenPreferenceNodes(node: SourcePreferenceNode): List<SourcePreferenceNode> =
    listOf(node) + node.children.flatMap(::flattenPreferenceNodes)

private fun withoutAddressNodes(
    nodes: List<SourcePreferenceNode>,
    address: SourceAddressEditor?,
): List<SourcePreferenceNode> {
    if (address == null) return nodes
    val ids = buildSet {
        add(address.node.id)
        address.reset?.id?.let { add(it) }
    }
    fun prune(list: List<SourcePreferenceNode>): List<SourcePreferenceNode> = list.mapNotNull { node ->
        when {
            node.id in ids -> null
            node.children.isEmpty() -> node
            else -> node.copy(children = prune(node.children))
        }
    }
    return prune(nodes)
}

/**
 * The same check as Android's `MihonSourceAddressOverride.normalize` and the parser host's `isValidDomain`: an https
 * host, optionally a port, with no path, query, credentials or whitespace; a bare host is accepted and left bare.
 * The source host repeats the check before it stores the value, so this one only decides when to show the error.
 */
private fun normalizeAddress(input: String): String? {
    val value = input.trim()
    if (value.isEmpty() || value.any(Char::isWhitespace)) return null
    if ('@' in value || '?' in value || '#' in value) return null
    if ("://" in value && !value.startsWith("https://", ignoreCase = true)) return null
    val uri = runCatching { URI(if ("://" in value) value else "https://$value") }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    val host = uri.host
    if (host.isNullOrBlank() || host.any(Char::isWhitespace)) return null
    if (!uri.rawUserInfo.isNullOrEmpty()) return null
    val path = uri.rawPath.orEmpty()
    if (path.isNotEmpty() && path != "/") return null
    if (uri.rawQuery != null || uri.rawFragment != null) return null
    return value
}

private sealed interface SourcePreferenceDialog {
    val nodeId: String

    data class Choice(override val nodeId: String) : SourcePreferenceDialog
    data class MultiChoice(override val nodeId: String) : SourcePreferenceDialog
    data class Text(override val nodeId: String) : SourcePreferenceDialog
}

@Composable
private fun SourcePreferenceDialogHost(
    controller: DesktopController,
    node: SourcePreferenceNode,
    dialog: SourcePreferenceDialog,
    onDismiss: () -> Unit,
) {
    val title = sourcePreferenceRowTitle(node)
    val summary = node.summary.takeIf(String::isNotBlank)
    val options = node.choices.map { it.title to it.value }
    val bodyTag = "preference-dialog:${node.id}"
    val optionTags = "preference:${node.id}"
    when (dialog) {
        is SourcePreferenceDialog.Choice -> DesktopChoiceSettingsDialog(title, summary, bodyTag, optionTags, options,
            selected = (node.value as? SourcePreferenceValue.Text)?.value, enabled = node.enabled,
            onPick = { controller.updatePreference(node, SourcePreferenceValue.Text(it)) }, onDismiss = onDismiss)
        is SourcePreferenceDialog.MultiChoice -> DesktopMultiChoiceSettingsDialog(title, summary, bodyTag, optionTags,
            options, selected = (node.value as? SourcePreferenceValue.TextSet)?.values.orEmpty(), enabled = node.enabled,
            onValueChange = { values ->
                controller.updatePreference(node, SourcePreferenceValue.TextSet(values))
            }, onDismiss = onDismiss)
        is SourcePreferenceDialog.Text -> DesktopTextSettingsDialog(title, summary, bodyTag,
            fieldTag = "preference-field:${node.id}", saveTag = "preference-save:${node.id}",
            initial = (node.value as? SourcePreferenceValue.Text)?.value.orEmpty(), enabled = node.enabled,
            secret = node.isSecret, onSave = { text ->
                controller.updatePreference(node, SourcePreferenceValue.Text(text))
                true
            }, onDismiss = onDismiss)
    }
}
