package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.ui.backups.BackupRestoreSection
import org.skepsun.kototoro.core.ui.backups.BackupRestoreSectionList
import org.skepsun.kototoro.core.ui.settings.SettingsActionRow
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsGroupRow
import org.skepsun.kototoro.core.ui.settings.SettingsInfoRow
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow
import java.util.Date
import java.text.DateFormat
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton

@Composable
internal fun DesktopBackupsPanel(controller: DesktopController, closing: Boolean, inline: Boolean = false) {
    val state by controller.state.collectAsState()
    val preview by controller.backupPreview.collectAsState()
    val webDav by controller.webDavUi.collectAsState()
    val drive by controller.googleDriveUi.collectAsState()
    val enabled = !state.busy && !closing
    // Inside the More shell the pane already clears the window's header and draws the breadcrumb, so the page must not
    // inset a second time.
    val topInset = if (inline) 0.dp else LocalDesktopTopInset.current
    Column(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(top = topInset),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The screen header already names the page, so the body starts with its first section instead of a title.
        SettingsSectionHeader(AndroidStrings["backup_restore"])
        SettingsGroup {
            SettingsActionRow(
                title = desktopText("backups.title"),
                summary = desktopText("backups.exportDetail"),
            ) {
                Button(onClick = {
                    val chooser = JFileChooser().apply {
                        fileFilter = FileNameExtensionFilter(desktopText("backups.filterName"), "zip")
                        selectedFile = java.io.File("kototoro-library-${System.currentTimeMillis()}.zip")
                    }
                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                        controller.exportLibraryBackup(chooser.selectedFile.toPath())
                    }
                }, enabled = enabled, modifier = Modifier.testTag("backup-export")) { Text(desktopText("backups.export")) }
            }
            SettingsRowDivider()
            SettingsInfoRow(desktopText("backups.excluded"), null)
            SettingsRowDivider()
            SettingsValueRow(
                title = AndroidStrings["restore_backup"],
                summary = desktopText("backups.choose"),
                value = null,
                enabled = enabled,
                onClick = {
                    val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter(desktopText("backups.filterNameBoth"), "zip") }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        controller.previewLibraryBackup(chooser.selectedFile.toPath())
                    }
                },
                testTag = "backup-open",
            )
        }
        preview?.let { archive ->
            SettingsSectionHeader(desktopText("backups.preview"), Modifier.testTag("backup-preview"))
            SettingsGroup {
                SettingsInfoRow(desktopText("backups.file", archive.filename), null)
                SettingsRowDivider()
                SettingsInfoRow(desktopText("backups.time", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT,
                    DesktopStrings.locale).format(Date(archive.index.createdAt))), null)
                SettingsRowDivider()
                // Android's restore preview rows, with this host's entry counts under each section name. The rows are
                // read only here: Windows restores the whole archive, so it must not offer a selection it cannot honour.
                SettingsGroupRow {
                    BackupRestoreSectionList(
                        sections = archive.counts.map { (section, count) ->
                            BackupRestoreSection(
                                id = section.name,
                                title = desktopText("backups.sectionCount", label(section), count),
                                checked = true,
                            )
                        },
                        enabled = enabled,
                        interactive = false,
                        onToggle = {},
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                if (archive.otherEntries.isNotEmpty()) {
                    SettingsRowDivider()
                    SettingsInfoRow(desktopText("backups.otherEntries", archive.otherEntries.size),
                        archive.otherEntries.joinToString { label(BackupSection.of(it)) })
                }
                SettingsRowDivider()
                SettingsGroupRow {
                    Text(desktopText("backups.mergeDetail"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
                }
                SettingsRowDivider()
                SettingsGroupRow {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button({ controller.restoreLibraryBackup(archive) }, enabled = enabled,
                            modifier = Modifier.testTag("backup-confirm")) { Text(desktopText("backups.merge")) }
                        OutlinedButton({ controller.dismissLibraryBackup() }, enabled = enabled,
                            modifier = Modifier.testTag("backup-cancel")) { Text(desktopText("common.cancel")) }
                    }
                }
            }
        }
        DesktopGoogleDriveSection(controller, drive, webDav.settings.configured, enabled)
        DesktopWebDavSection(controller, webDav, enabled && !drive.enabled)
    }
}

private fun label(section: BackupSection?): String = when (section) {
    BackupSection.CATEGORIES -> desktopText("backups.section.CATEGORIES")
    BackupSection.CONTENTS -> desktopText("backups.section.CONTENTS")
    BackupSection.FAVOURITES, BackupSection.WORK_FAVOURITES -> desktopText("backups.section.FAVOURITES")
    BackupSection.HISTORY, BackupSection.WORK_HISTORY -> desktopText("backups.section.HISTORY")
    BackupSection.SOURCES -> desktopText("backups.section.SOURCES")
    BackupSection.SETTINGS -> desktopText("backups.section.SETTINGS")
    BackupSection.SETTINGS_READER_GRID -> desktopText("backups.section.SETTINGS_READER_GRID")
    BackupSection.AUTH -> desktopText("backups.section.AUTH")
    BackupSection.BOOKMARKS -> desktopText("backups.section.BOOKMARKS")
    BackupSection.STATS, BackupSection.WORK_STATS -> desktopText("backups.section.STATS")
    BackupSection.SCROBBLING -> desktopText("backups.section.SCROBBLING")
    BackupSection.TRACKS, BackupSection.TRACK_LOGS -> desktopText("backups.section.TRACKS")
    BackupSection.EXTENSION_REPOS -> desktopText("backups.section.EXTENSION_REPOS")
    BackupSection.EXTENSION_GROUPS -> desktopText("backups.section.EXTENSION_GROUPS")
    BackupSection.SOURCE_ORIGINS -> desktopText("backups.section.SOURCE_ORIGINS")
    BackupSection.SAVED_FILTERS -> desktopText("backups.section.SAVED_FILTERS")
    BackupSection.ENTITY_GRAPH_ENTITIES, BackupSection.ENTITY_GRAPH_BINDINGS,
    BackupSection.ENTITY_GRAPH_RELATIONS, BackupSection.ENTITY_GRAPH_PREFS -> desktopText("backups.section.LEGACY")
    else -> desktopText("backups.section.OTHER")
}
