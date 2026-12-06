package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import org.skepsun.kototoro.core.source.groups.SOURCE_GROUP_MAX_BYTES
import org.skepsun.kototoro.core.source.groups.SourceGroup
import org.skepsun.kototoro.core.source.groups.SourceGroupJson
import org.skepsun.kototoro.core.source.groups.SourceGroupPackage
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.settings.SettingsActionRow
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider

@Composable
fun DesktopSourceGroupsTab(controller: DesktopController, modifier: Modifier = Modifier) {
	val store = remember { DesktopSourceGroupStore(controller.session.storage.paths.root.resolve("source-groups.json")) }
	var groups by remember { mutableStateOf(store.load()) }
	var selected by remember { mutableStateOf<String?>(null) }
	var error by remember { mutableStateOf<String?>(null) }
	Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Button(onClick = {
				val group = SourceGroup(
					id = java.util.UUID.randomUUID().toString().replace("-", ""),
					name = "Group " + java.time.LocalDateTime.now().format(
						java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
					),
					createdAt = System.currentTimeMillis(),
					packages = controller.state.value.installedEntries.map {
						SourceGroupPackage(
							pkg = it.id,
							kind = it.kind.name.lowercase(),
							versionName = it.version,
							versionCode = it.versionCode ?: 0L,
						)
					},
				)
				val next = store.upsert(groups, group)
				runCatching { store.save(next) }
					.onSuccess { groups = next; error = null }
					.onFailure { error = it.message ?: it.javaClass.simpleName }
			}) {
				Text("Save current")
			}
			Button(onClick = {
				val dialog = FileDialog(null as Frame?, "Import", FileDialog.LOAD)
				dialog.isVisible = true
				val directory = dialog.directory
				val file = dialog.file
				if (directory != null && file != null) {
					val input = File(directory, file)
					if (input.length() > SOURCE_GROUP_MAX_BYTES) {
						error = "Source group file is too large"
					} else {
						try {
							val group = SourceGroupJson.json.decodeFromString(
								SourceGroup.serializer(),
								input.readText(),
							)
							val next = store.upsert(groups, group)
							runCatching { store.save(next) }
								.onSuccess { groups = next; error = null }
								.onFailure { error = it.message ?: it.javaClass.simpleName }
						} catch (e: Exception) {
							error = e.message
						}
					}
				}
			}) {
				Text("Import")
			}
			Button(
				enabled = selected != null,
				onClick = {
					val group = groups.firstOrNull { it.id == selected } ?: return@Button
					val dialog = FileDialog(null as Frame?, "Export", FileDialog.SAVE)
					dialog.isVisible = true
					val directory = dialog.directory
					val file = dialog.file
					if (directory != null && file != null) {
						val text = SourceGroupJson.json.encodeToString(SourceGroup.serializer(), group)
						runCatching { File(directory, file).writeText(text) }
							.onSuccess { error = null }
							.onFailure { error = it.message ?: it.javaClass.simpleName }
					}
				},
			) {
				Text("Export")
			}
		}
		val currentError = error
		if (currentError != null) {
			Text(currentError, color = MaterialTheme.colorScheme.error)
		}
		SettingsGroup(Modifier.weight(1f).fillMaxWidth()) {
			LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
				itemsIndexed(groups, key = { _, group -> group.id }) { index, group ->
					if (index > 0) SettingsRowDivider()
					SettingsActionRow(
						title = group.name,
						summary = "${group.packages.size} packages",
					) {
						TextButton(onClick = { selected = group.id }, enabled = selected != group.id) {
							Text("Select")
						}
						TextButton(onClick = {
							val next = groups.filterNot { it.id == group.id }
							runCatching { store.save(next) }
								.onSuccess {
									groups = next
									if (selected == group.id) {
										selected = null
									}
								}
								.onFailure { error = it.message ?: it.javaClass.simpleName }
						}) {
							Text("Delete")
						}
					}
				}
			}
		}
	}
}
