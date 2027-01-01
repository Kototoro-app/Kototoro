package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.ui.chips.CompactChoicePill
import org.skepsun.kototoro.core.ui.source.SourceQualityBadges
import org.skepsun.kototoro.sourcescore.domain.SourceQuality
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.extensions.ExtensionManagementTab

import org.skepsun.kototoro.core.ui.extensions.ExtensionManagementTabs
import kotlinx.coroutines.launch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.extensions.SelectedSourcesDeletePlan
import org.skepsun.kototoro.core.extensions.SelectedSourcesNsfwAction
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.desktop.runtime.DesktopInstallPhase
import org.skepsun.kototoro.desktop.runtime.DesktopRepositoryCatalog
import org.skepsun.kototoro.extensions.repo.ExtensionStoreIndex
import org.skepsun.kototoro.core.ui.settings.SettingsActionRow
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsInfoRow
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsSplitSwitchRow
import org.skepsun.kototoro.core.ui.settings.SettingsSwitchRow
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow
import org.skepsun.kototoro.settings.compose.SettingsMaterialIcons

/** The Android source/repository/package structure, using the same CMP tabs and repository cards. */
@Composable
internal fun DesktopExtensionsPanel(controller: DesktopController, closing: Boolean, inline: Boolean = false) {
    val state by controller.state.collectAsState()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    // The folded source packages outlive the tab switch: the picked tab's content leaves composition, so keeping the
    // set inside ManagedSources folded every group again on the way back. Empty means every group is open.
    var collapsedSourcePackages by remember { mutableStateOf(emptySet<String>()) }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    // The add dialog leaves composition whenever it closes, so its drafts live here; a local rememberSaveable inside
    // it cannot come back without a SaveableStateHolder around the conditional block.
    var importAddress by rememberSaveable { mutableStateOf("") }
    var importName by rememberSaveable { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var available by remember { mutableStateOf(false) }
    val enabled = !state.busy && !closing && !importing
    fun submit(job: kotlinx.coroutines.Job, onSuccess: () -> Unit) {
        importing = true
        addError = null
        scope.launch {
            job.join()
            importing = false
            addError = controller.state.value.error
            if (addError == null) {
                adding = false
                importAddress = ""
                importName = ""
                onSuccess()
            }
        }
    }
    val importedRepositories = remember(state.jsonSources) { importedSourceRepositories(state.jsonSources) }
    // The More shell draws this page in place, so the saved repositories have not been read into the state yet.
    androidx.compose.runtime.LaunchedEffect(Unit) { controller.refreshExtensionState() }
    androidx.compose.runtime.LaunchedEffect(state.extensionCatalog) {
        if (state.extensionCatalog != null) { tab = 2; available = true }
    }
    // "All" lists every saved repository, as Android's packages tab does; read the ones not read yet. The key also
    // watches the repository list, because the panel opens before the saved repositories reach the state above.
    androidx.compose.runtime.LaunchedEffect(tab, available, state.repositories) {
        if (tab == 2 && available && controller.state.value.extensionCatalog == null &&
            controller.state.value.repositories.isNotEmpty()) controller.selectExtensionCatalog(null)
    }
    Column(Modifier.fillMaxSize().testTag("extensions-page"),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // The page already stops clear of the floating rail (the full page through the host's page inset, the More
        // shell through its own pane), so this row takes the pane's content width and nothing more. Bleeding it into
        // the rail pushed the Settings/Add actions into the reserved strip and left the tabs wider than every row
        // under them, which is what made the right edges disagree.
        Row(Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // The tab strip owns the space left of the actions: as a weighted box it shrinks instead of pushing the
            // Settings/Add actions past the pane's right edge. In the inline More pane that slot is narrow enough to
            // clip the last tab, so the strip wraps there instead of scrolling a label out of sight.
            Box(Modifier.weight(1f)) {
                ExtensionManagementTabs(
                    tabs = listOf(
                        ExtensionManagementTab(
                            AndroidStrings.format("sources_tab_title", state.sources.size), state.sources.size),
                        ExtensionManagementTab(
                            AndroidStrings.format("repositories_tab_title", state.repositories.size + importedRepositories.size),
                            state.repositories.size + importedRepositories.size),
                        ExtensionManagementTab(
                            AndroidStrings.format("packages_tab_title", state.installedEntries.size), state.installedEntries.size,
                            state.extensionUpdates.size),
                    ),
                    selectedTab = tab,
                    onTabClick = { tab = it },
                    wrap = inline,
                )
            }
            // Android keeps this in the top bar's overflow menu, reachable from every tab; same here, next to 添加.
            TextButton({ controller.showExtensionSettings() }, enabled = enabled,
                modifier = Modifier.testTag("extension-settings-open")) { Text(AndroidStrings["extension_settings"]) }
            Button({ addError = null; adding = true }, enabled = enabled, modifier = Modifier.testTag("extension-add")) {
                Text(desktopText("extensions.add"))
            }
        }
        when (tab) {
            0 -> ManagedSources(controller, state, enabled, collapsedSourcePackages) { packageId ->
                collapsedSourcePackages = if (packageId in collapsedSourcePackages) collapsedSourcePackages - packageId
                else collapsedSourcePackages + packageId
            }
            1 -> DesktopExtensionRepositories(controller, state, importedRepositories, enabled, { adding = true })
            2 -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompactChoicePill(
                        selected = !available,
                        onClick = { available = false },
                        label = { Text(desktopText("extensions.installed")) },
                        modifier = Modifier.testTag("extensions-installed-tab"),
                    )
                    CompactChoicePill(
                        selected = available,
                        onClick = { available = true },
                        label = { Text(desktopText("extensions.available")) },
                        modifier = Modifier.testTag("extensions-available-tab"),
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    TextButton({ controller.checkExtensionUpdates() }, enabled = enabled,
                        modifier = Modifier.testTag("extension-check-updates")) { Text(desktopText("extensions.checkUpdates")) }
                    if (state.extensionUpdates.isNotEmpty()) {
                        Button({ controller.applyUpdates() }, enabled = enabled,
                            modifier = Modifier.testTag("extension-update-all")) {
                            Text(desktopText("extensions.updateAll", state.extensionUpdates.size))
                        }
                    }
                }
                if (available) {
                    ExtensionCatalog(controller, state, query, { query = it }, enabled, { tab = 1 },
                        Modifier.weight(1f))
                } else {
                    InstalledExtensions(controller, state, enabled, { tab = 1 },
                        Modifier.weight(1f))
                }
            }
        }
    }
    state.installPrompt?.let { request ->
        DesktopInstallPromptDialog(request, { enable, remember -> controller.resolveInstallPrompt(enable, remember) },
            { controller.dismissInstallPrompt() })
    }
    if (adding) DesktopExtensionImportDialog(
        enabled = enabled,
        error = addError,
        address = importAddress,
        onAddressChange = { importAddress = it },
        name = importName,
        onNameChange = { importName = it },
        onDismiss = { adding = false },
        onRepository = { address -> submit(controller.fetchRepository(address)) { tab = 2; available = true } },
        onSource = { address, name -> submit(controller.importJsonSource(address, name)) { tab = 0 } },
        onFile = { path -> submit(controller.importExtensionFile(path)) {
            tab = if (path.fileName.toString().endsWith(".json", ignoreCase = true)) 0 else 2
            available = false
        } },
    )
}

/** Android's per-row stage line; the percentage appears only when the server declared the download's length. */
private fun installSummary(install: DesktopExtensionInstall): String {
    val stage = when (install.phase) {
        DesktopInstallPhase.DOWNLOADING -> desktopText("downloads.status.DOWNLOADING")
        DesktopInstallPhase.CONVERTING -> desktopText("extensions.converting")
        DesktopInstallPhase.INSTALLING -> desktopText("extensions.installing")
    }
    val fraction = install.fraction ?: return stage
    return "$stage · ${desktopText("extensions.installingPercent", (fraction * 100).toInt())}"
}

@Composable
private fun ExtensionCatalog(
    controller: DesktopController,
    state: DesktopAppState,
    query: String,
    onQueryChange: (String) -> Unit,
    enabled: Boolean,
    onOpenRepositories: () -> Unit,
    modifier: Modifier,
) {
    val filter = state.extensionCatalog
    val catalogs = filter?.let(::listOf) ?: state.extensionCatalogs
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsSectionHeader(
                if (catalogs.isEmpty()) desktopText("extensions.catalog")
                else desktopText("extensions.catalogCount", filter?.repository?.name ?: AndroidStrings["all"],
                    catalogs.sumOf { it.extensions.size }),
                Modifier.weight(1f),
            )
            TextButton({ controller.refreshExtensionCatalog() }, enabled = enabled,
                modifier = Modifier.testTag("packages-refresh")) { Text(desktopText("common.refresh")) }
        }
        // Android's repository chips: "all" and one per saved repository; a picked one is left with "all" again.
        if (state.repositories.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(
            Modifier.fillMaxWidth().testTag("extension-repository-filter"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "all") {
                CompactChoicePill(
                    selected = filter == null,
                    onClick = { controller.selectExtensionCatalog(null) },
                    label = { Text(AndroidStrings["all"]) },
                    enabled = enabled,
                    modifier = Modifier.testTag("extension-repository-filter:all"),
                )
            }
            items(state.repositories, key = { it.indexUrl }) { repository ->
                val selected = filter?.repository?.indexUrl == repository.indexUrl
                CompactChoicePill(
                    selected = selected,
                    onClick = { controller.selectExtensionCatalog(if (selected) null else repository) },
                    label = { Text(repository.name) },
                    enabled = enabled,
                    modifier = Modifier.testTag("extension-repository-filter:${repository.indexUrl}"),
                )
            }
        }
        DesktopSearchField(query, onQueryChange, desktopText("extensions.search"),
            modifier = Modifier.fillMaxWidth(), enabled = catalogs.isNotEmpty(), tag = "extension-search")
        SettingsGroup(Modifier.weight(1f)) {
            val extensions = catalogs.flatMap { catalog -> catalog.extensions.map { catalog to it } }.filter { (_, extension) ->
                query.isBlank() || extension.name.contains(query, true) ||
                    extension.packageName.contains(query, true) ||
                    extension.sources.any { it.name.contains(query, true) || it.language.contains(query, true) }
            }
            if (extensions.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp).testTag("packages-empty"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when {
                            query.isNotBlank() -> desktopText("extensions.noResults")
                            state.repositories.isEmpty() -> desktopText("extensions.repositoriesEmpty")
                            else -> desktopText("extensions.catalogEmpty")
                        },
                    )
                    // Nothing can be read before a repository is saved; send the user to the tab that adds one.
                    if (query.isBlank() && state.repositories.isEmpty()) {
                        Button(onOpenRepositories, enabled = enabled) { Text(desktopText("extensions.add")) }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("extension-list")) {
                    itemsIndexed(extensions, key = { _, (catalog, extension) ->
                        "${catalog.repository.indexUrl}\u0000${extension.packageName}"
                    }) { index, (repository, extension) ->
                        if (index > 0) SettingsRowDivider()
                        CatalogExtensionRow(controller, state, repository, extension, enabled)
                    }
                }
            }
        }
    }
}

/**
 * One catalogue package. The "available" list and the packages tab draw the same row, so an installable package
 * behaves the same in both: same compatibility checks, same install action, same progress bar and cancel button.
 * [tagPrefix] keeps their test tags apart.
 */
@Composable
private fun CatalogExtensionRow(
    controller: DesktopController,
    state: DesktopAppState,
    repository: DesktopRepositoryCatalog,
    extension: ExtensionStoreIndex.Extension,
    enabled: Boolean,
    tagPrefix: String = "extension-install",
) {
    val parserPlugin = repository.isParserPlugin(extension)
    val cloudstreamPlugin = repository.isCloudstreamPlugin(extension)
    val installed = state.installedExtensions[extension.packageName]
    val anime = !parserPlugin && extension.packageName.contains(".animeextension.")
    val compatible = parserPlugin || cloudstreamPlugin || extension.extensionLib.matches(
        // Mihon 1.4-1.6, Tsundoku 1.4/1.6 (checked again on install), Aniyomi generations 12-16.
        if (anime) Regex("1[2-6](?:\\.\\d+)*") else Regex("1\\.[456](?:\\.\\d+)*"),
    )
    val hasPackage = extension.resources.jarUrl.isNotBlank() ||
        extension.resources.apkUrl.isNotBlank()
    val ecosystem = when {
        cloudstreamPlugin -> "Cloudstream"
        parserPlugin -> desktopText("extensions.kind.parser")
        anime -> "Aniyomi"
        extension.packageName.contains(".novelextension.") -> "Tsundoku"
        else -> "Mihon"
    }
    val label = when {
        !hasPackage -> desktopText("extensions.noPackage")
        !compatible -> desktopText("extensions.unsupportedApi")
        installed != null && installed > extension.versionCode ->
            desktopText("extensions.newerLocal")
        installed == extension.versionCode -> desktopText("extensions.installed")
        installed != null -> desktopText("extensions.update")
        extension.resources.jarUrl.isBlank() && !parserPlugin && !cloudstreamPlugin ->
            desktopText("extensions.installConvert")
        else -> desktopText("extensions.install")
    }
    val install = state.extensionInstalls[extension.packageName]
    SettingsActionRow(
        title = "${extension.name} · ${extension.versionName} · $ecosystem",
        summary = install?.let(::installSummary) ?: extension.sources.takeIf { it.isNotEmpty() }
            ?.let { all -> all.take(6).joinToString { "${it.name} (${it.language})" } +
                if (all.size > 6) " +${all.size - 6}" else "" }
            ?: desktopText("extensions.sourcesAfterInstall"),
        verticalPadding = 10.dp,
    ) {
        if (install != null) {
            // Android draws the same determinate bar when it knows the size, and an indeterminate
            // one when it does not; the row keeps its own cancel button instead of a disabled one.
            val fraction = install.fraction
            if (fraction == null) {
                LinearProgressIndicator(Modifier.weight(1f)
                    .testTag("$tagPrefix-progress:${extension.packageName}"))
            } else {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.weight(1f)
                    .testTag("$tagPrefix-progress:${extension.packageName}"))
            }
            if (install.cancellable) {
                IconButton(
                    onClick = { controller.cancelExtensionInstall(install.id) },
                    modifier = Modifier.testTag("$tagPrefix-cancel:${extension.packageName}"),
                ) {
                    Icon(SettingsMaterialIcons.Close,
                        contentDescription = desktopText("common.cancel"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Button(
                onClick = { controller.installExtension(extension, repository) },
                enabled = enabled && hasPackage && compatible &&
                    (installed == null || installed < extension.versionCode),
                modifier = Modifier.testTag("$tagPrefix:${extension.packageName}"),
            ) { Text(label) }
        }
    }
}

/** Installed extensions and plugins: updates from the saved repositories, automatic updates, and removal. */
@Composable
private fun InstalledExtensions(
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    onOpenRepositories: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quality = rememberSourceQuality(controller, state)
    val byName = remember(state.sources) { state.sources.associateBy { it.source.name } }
    var confirm by remember { mutableStateOf<DesktopInstalledEntry?>(null) }
    // Android's UnifiedPackageList keeps its expanded packages in the screen's own state; the same here, keyed by id.
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    // The package row carries package-level facts only; the sources a package declares are the Sources tab's list.
    var query by remember { mutableStateOf("") }
    val entries = state.installedEntries.filter {
        query.isBlank() || it.label.contains(query, true) || it.id.contains(query, true) ||
            it.sourceNames.any { name -> name.contains(query, true) }
    }
    // Android's package tab lists what a repository offers next to what is installed. A package that belongs to two
    // catalogues is drawn once, from the catalogue with the highest version; installed packages leave this list.
    val installable = state.extensionCatalogs
        .flatMap { catalog -> catalog.extensions.map { catalog to it } }
        .filter { (_, extension) -> extension.packageName !in state.installedExtensions }
        .groupBy { (_, extension) -> extension.packageName }
        .values.map { group -> group.maxBy { (_, extension) -> extension.versionCode } }
        .filter { (_, extension) ->
            query.isBlank() || extension.name.contains(query, true) ||
                extension.packageName.contains(query, true) ||
                extension.sources.any { it.name.contains(query, true) || it.language.contains(query, true) }
        }
    val updates = state.extensionUpdates.associateBy { it.extension.packageName }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsSectionHeader(desktopText("extensions.installedCount", state.installedEntries.size),
                Modifier.weight(1f))
            TextButton({ controller.refreshExtensionCatalog() }, enabled = enabled,
                modifier = Modifier.testTag("packages-refresh")) { Text(desktopText("common.refresh")) }
        }
        DesktopSearchField(query, { query = it }, desktopText("extensions.search"),
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), tag = "installed-extension-search")
        SettingsGroup {
            SettingsSwitchRow(
                title = desktopText("extensions.autoUpdate"),
                summary = null,
                checked = state.autoUpdateExtensions,
                enabled = enabled,
                onCheckedChange = { controller.setAutoUpdateExtensions(it) },
                testTag = "extension-auto-update",
            )
            SettingsRowDivider()
            // Android's "test all" button for the enabled sources (plan §184): one row, its own page, since six steps
            // per source need far more room than a dialog row has here.
            SettingsValueRow(
                title = AndroidStrings["source_test_title"],
                summary = desktopText("extensions.testSourcesSummary"),
                value = null,
                enabled = enabled,
                onClick = { controller.showSourceTest() },
                testTag = "extension-test-sources",
            )
        }
        // Composed on demand rather than in a nested lazy list: a second scroll viewport inside a page this short left the
        // removal buttons clipped and unreachable, and the installed set is small enough to lay out row by row.
        SettingsGroup(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag("installed-list")) {
            if (entries.isEmpty() && installable.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(32.dp).testTag("packages-empty"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when {
                            query.isNotBlank() -> desktopText("extensions.noResults")
                            state.repositories.isEmpty() -> desktopText("extensions.repositoriesEmpty")
                            else -> desktopText("extensions.catalogEmpty")
                        },
                    )
                    // Nothing can be read before a repository is saved; send the user to the tab that adds one.
                    if (query.isBlank() && state.repositories.isEmpty()) {
                        Button(onOpenRepositories, enabled = enabled) { Text(desktopText("extensions.add")) }
                    }
                }
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) SettingsRowDivider()
                    val update = updates[entry.id]
                    val install = state.extensionInstalls[entry.id]
                    SettingsActionRow(
                        title = entry.label,
                        summary = install?.let(::installSummary) ?: (desktopText(
                            "extensions.entrySummary",
                            DesktopSourceLabels.ecosystem(entry.ecosystem),
                            entry.version,
                            entry.sources,
                        ) + (
                            update?.let {
                                " · " + desktopText("extensions.updateAvailable", it.extension.versionName)
                            } ?: ""
                            )),
                        verticalPadding = 6.dp,
                    ) {
                        if (install != null) {
                            // The update started here too; its stage is already in the row's summary.
                            if (install.cancellable) {
                                IconButton(
                                    onClick = { controller.cancelExtensionInstall(install.id) },
                                    modifier = Modifier.testTag("extension-install-cancel:${entry.id}"),
                                ) {
                                    Icon(SettingsMaterialIcons.Close,
                                        contentDescription = desktopText("common.cancel"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else if (update != null) {
                            TextButton(
                                onClick = { controller.applyUpdates(listOf(update)) },
                                enabled = enabled,
                                modifier = Modifier.testTag("extension-update:${entry.id}"),
                            ) { Text(desktopText("extensions.update")) }
                        }
                        TextButton(
                            onClick = { confirm = entry },
                            enabled = enabled,
                            modifier = Modifier.testTag("extension-uninstall:${entry.id}"),
                        ) { Text(desktopText("extensions.uninstall")) }
                    }
                    if (entry.id in expanded) {
                        val names = state.sourceSettings.discoveryOrder(entry.sourceNames.toList(), { it }) {
                            byName[it]?.let(quality)
                        }
                        names.forEach { name ->
                            val listing = byName[name]
                            SettingsRowDivider()
                            // Android's source row: the label opens that source's settings, the switch only enables it.
                            SettingsSplitSwitchRow(
                                title = listing?.displayName ?: name,
                                badge = { SourceQualityBadges(listing?.let(quality), Modifier.padding(end = 8.dp)) },
                                summary = listing?.let {
                                    listOf(
                                        DesktopSourceLabels.contentType(it.source.contentType),
                                        DesktopSourceLabels.ecosystem(it.ecosystem),
                                        it.source.locale,
                                    ).joinToString(" · ")
                                },
                                checked = name !in state.disabledSources,
                                enabled = enabled && name !in state.lockedSources,
                                onClick = { controller.sourceSettings(name) },
                                onCheckedChange = { controller.setSourceEnabled(name, it) },
                                modifier = Modifier.padding(start = SourceRowIndent),
                                testTag = "extension-source-open:$name",
                                switchTag = "extension-source:$name",
                            )
                        }
                    }
                }
                // Android's package tab continues with what the repositories offer; these rows install in place.
                installable.forEachIndexed { index, (repository, extension) ->
                    if (entries.isNotEmpty() || index > 0) SettingsRowDivider()
                    CatalogExtensionRow(controller, state, repository, extension, enabled,
                        tagPrefix = "packages-installable")
                }
            }
        }
    }
    confirm?.let { entry ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(desktopText("extensions.uninstallTitle", entry.label)) },
            text = { Text(desktopText("extensions.uninstallDetail", entry.sources)) },
            confirmButton = { Button({ confirm = null; controller.uninstall(entry) },
                modifier = Modifier.testTag("extension-uninstall-confirm")) {
                Text(desktopText("extensions.uninstall"))
            } },
            dismissButton = { TextButton({ confirm = null }) { Text(desktopText("common.cancel")) } })
    }
}

/** Indent of a source row that belongs to a package header, shared by the installed and unified source lists. */
private val SourceRowIndent = 24.dp

/**
 * One source row of the unified list: the label opens the source's settings, the switch only enables it, and a JSON
 * source keeps its remove button on the same line.
 *
 * The host cell owns the horizontal weight instead of the split row: [SettingsSplitSwitchRow] wraps its content in the
 * settings tile's column, so a weight passed to it is read there as a *vertical* weight. That column is measured with an
 * unbounded height inside the list's scroll, where a weighted child resolves to zero height — every source row then laid
 * out invisibly under its package header.
 */
@Composable
internal fun ManagedSourceSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    testTag: String,
    switchTag: String,
    indented: Boolean = true,
    jsonSourceId: String? = null,
    quality: SourceQuality? = null,
    onRemoveJson: (String) -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            SettingsSplitSwitchRow(
                title = title,
                summary = summary,
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
                onClick = onClick,
                modifier = if (indented) Modifier.padding(start = SourceRowIndent) else Modifier,
                testTag = testTag,
                switchTag = switchTag,
                badge = { SourceQualityBadges(quality, Modifier.padding(end = 8.dp)) },
            )
        }
        if (jsonSourceId != null) {
            IconButton({ onRemoveJson(jsonSourceId) },
                enabled = enabled, modifier = Modifier.testTag("json-source-remove:$jsonSourceId")) {
                androidx.compose.material3.Icon(
                    org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons.Delete,
                    contentDescription = desktopText("jsonSources.remove"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The picked ids as a plain list, so the selection survives the tab switch in the same file's page. */
private val selectedSourceIdsSaver = listSaver<Set<String>, String>(
    save = { selected -> selected.toList() },
    restore = { saved -> saved.toSet() },
)

/**
 * Android's unified source list, reduced to what Windows can honour: one switch per source, the enabled/disabled
 * filter and the "apply to everything in the current filter" buttons. A disabled source stays installed (its works,
 * downloads and preference store are untouched) and simply leaves browsing, search, the source filters,
 * recommendations and change-source targets, exactly like Android's enabled-only source list.
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManagedSources(
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    collapsedPackageIds: Set<String>,
    onTogglePackage: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(DesktopSourceEnabledFilter.ALL) }
    var pendingBatch by remember { mutableStateOf<Boolean?>(null) }
    // Android's `SetSelectedSourcesNsfw` dialog: only a mixed selection needs it, a uniform one toggles immediately.
    var pendingNsfw by remember { mutableStateOf(false) }
    // Android's `DeleteSelectedSources` dialog, opened with the plan the current selection folds into.
    var pendingDelete by remember { mutableStateOf<SelectedSourcesDeletePlan?>(null) }
    // Android's `selectedSourceIds` with its own lifetime: a tap on a source in selection mode joins or leaves the set,
    // an empty set ends the mode, and the rows are switches again — exactly Android's `isSelectionMode`.
    var selected by rememberSaveable(stateSaver = selectedSourceIdsSaver) {
        mutableStateOf(emptySet<String>())
    }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    val selecting = selectMode || selected.isNotEmpty()
    var facets by remember { mutableStateOf(DesktopSourceFacets()) }
    val facetOptions = remember(state.sources) { sourceFacetOptions(state.sources) }
    val activeFacets = remember(facets, facetOptions) { facets.retainedIn(facetOptions) }
    val quality = rememberSourceQuality(controller, state)
    val entries = remember(state.sources, state.disabledSources, query, filter, activeFacets, state.sourceSettings, quality) {
        val matches = filterSourceSwitchEntries(state.sources, query, filter, state.disabledSources, activeFacets)
        state.sourceSettings.discoveryOrder(matches, { it.source.name }, quality)
    }
    // Android's package grouping: an installed package that ships several sources is one collapsible header. The
    // package a source belongs to comes from the installed package list, which declares the sources it provides.
    val packagesBySource = remember(state.installedEntries) { sourcePackagesByName(state.installedEntries) }
    // The fold state lives in the host panel (collapsedPackageIds/onTogglePackage), so a tab switch keeps it.
    val rows = remember(entries, packagesBySource, collapsedPackageIds) {
        buildSourceListRows(entries, packagesBySource, collapsedPackageIds)
    }
    // Android's per-selection bulk primitive: one write for the whole selection and the mode ends with it. The filter
    // follows the side the rows moved to, the same rule the confirmation below follows, so the result stays on screen
    // instead of vanishing right after the user pressed the button.
    fun applySelection(enable: Boolean, names: Set<String>) {
        controller.setSourcesEnabled(names, enable)
        selected = emptySet(); selectMode = false
        filter = if (enable) DesktopSourceEnabledFilter.ENABLED else DesktopSourceEnabledFilter.DISABLED
    }
    // Android's NSFW chip writes the per-source override and ends the mode without touching the enabled filter, because
    // an adult flag does not move a row out of any side of the list.
    fun applyNsfwSelection(isNsfw: Boolean, names: Set<String>) {
        controller.setSourcesNsfw(names, isNsfw)
        selected = emptySet(); selectMode = false
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DesktopSearchField(query, { query = it }, desktopText("sourceList.search"),
            modifier = Modifier.fillMaxWidth(), tag = "source-list-query")
        // Filtering and bulk controls share one toolbar; the source list owns the remaining viewport. The flow wraps
        // the trailing bulk actions onto a second line when the details pane is narrow (the inline More pane), so the
        // enable/disable all pair is never clipped at the right edge.
        FlowRow(Modifier.fillMaxWidth().testTag("source-toolbar"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            DesktopSourceEnabledFilter.entries.forEach { option ->
                CompactChoicePill(
                    selected = option == filter,
                    onClick = { filter = option },
                    label = { Text(AndroidStrings[option.stringName()]) },
                    modifier = Modifier.testTag("source-enabled-filter:${option.name}"),
                )
            }
            if (!selecting) {
                TextButton({ selectMode = true }, enabled = enabled && entries.isNotEmpty(),
                    modifier = Modifier.testTag("source-selection-start")) { Text(desktopText("sourceList.select")) }
            }
            TextButton({ selected = toggleVisibleSourceSelection(selected, entries) },
                enabled = enabled && entries.isNotEmpty(), modifier = Modifier.testTag("source-selection-all")) {
                Text(AndroidStrings[if (everyVisibleSourceSelected(selected, entries)) "deselect_all" else "select_all"])
            }
            if (selecting) {
                Text(AndroidStrings.format("selected_count", selected.size),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("source-selection-count"))
            } else {
                TextButton({ pendingBatch = true },
                    enabled = enabled && entries.any { it.source.name in state.disabledSources },
                    modifier = Modifier.testTag("source-switches-enable-all")) {
                    Text(AndroidStrings["unified_sources_enable_all"])
                }
                TextButton({ pendingBatch = false },
                    enabled = enabled && entries.any { it.source.name !in state.disabledSources },
                    modifier = Modifier.testTag("source-switches-disable-all")) {
                    Text(AndroidStrings["unified_sources_disable_all"])
                }
            }
        }
        SourceFacetBar(activeFacets, facetOptions, enabled) { facets = it }
        if (selecting) {
            // Android's `onEnableSelectedSources`/`onDisableSelectedSources`/`onToggleSelectedSourcesNsfw`/
            // `onTestSelectedSources`: one write for the whole selection, and the mode ends with it.
            val nsfwAction = selectedSourcesNsfwAction(selected, state.sources, state.sourceNsfwOverrides)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = { applySelection(true, selected) },
                    enabled = enabled && selected.isNotEmpty(),
                    modifier = Modifier.testTag("source-selection-enable"),
                ) { Text(AndroidStrings["enable"]) }
                TextButton(
                    onClick = { applySelection(false, selected) },
                    enabled = enabled && selected.isNotEmpty(),
                    modifier = Modifier.testTag("source-selection-disable"),
                ) { Text(AndroidStrings["disable"]) }
                TextButton(
                    onClick = {
                        when (nsfwAction) {
                            SelectedSourcesNsfwAction.SET_NSFW -> applyNsfwSelection(true, selected)
                            SelectedSourcesNsfwAction.SET_SFW -> applyNsfwSelection(false, selected)
                            SelectedSourcesNsfwAction.CHOOSE -> pendingNsfw = true
                            SelectedSourcesNsfwAction.NONE -> Unit
                        }
                    },
                    enabled = enabled && selected.isNotEmpty() && nsfwAction != SelectedSourcesNsfwAction.NONE,
                    modifier = Modifier.testTag("source-selection-nsfw"),
                ) { Text(AndroidStrings[selectedSourcesNsfwLabel(nsfwAction)]) }
                TextButton(
                    onClick = {
                        val names = selected.toList()
                        selected = emptySet(); selectMode = false
                        // The tester owns its own page and forgets a stale run on entry, so navigate first
                        // and start the run over the selection (Android's `testSources(ids)`).
                        controller.showSourceTest()
                        controller.startSourceTest(names)
                    },
                    enabled = enabled && selected.isNotEmpty(),
                    modifier = Modifier.testTag("source-selection-test"),
                ) { Text(AndroidStrings["source_test_action"]) }
                // Android's 删除 asks first, with the package count and the JAR packages it refuses to touch.
                TextButton(
                    onClick = { pendingDelete = sourceDeletePlan(selected, state.installedEntries) },
                    enabled = enabled && selected.isNotEmpty(),
                    modifier = Modifier.testTag("source-selection-delete"),
                ) { Text(AndroidStrings["delete"]) }
                TextButton(
                    onClick = { selected = emptySet(); selectMode = false },
                    enabled = enabled,
                    modifier = Modifier.testTag("source-selection-close"),
                ) { Text(desktopText("common.cancel")) }
            }
        }
        // Composed on demand like the installed list above: a lazy viewport nested in this page left the rows under a
        // package header out of the layout, so the header drew an open arrow over an empty group.
        SettingsGroup(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            .testTag("source-enable-list")) {
            if (entries.isEmpty()) {
                SettingsInfoRow(if (state.sources.isEmpty()) desktopText("extensions.sourcesEmpty")
                    else desktopText("sourceList.empty"), null)
            } else {
                rows.forEachIndexed { index, row ->
                    if (index > 0) SettingsRowDivider()
                    when (row) {
                        is DesktopSourceListRow.PackageHeader -> {
                            val members = row.members
                            val memberNames = members.mapTo(LinkedHashSet(members.size)) { it.source.name }
                            val allMembersSelected = memberNames.all { it in selected }
                            if (selecting) {
                                // Selection mode needs the group checkbox, which the value row has no slot for, so the
                                // action row keeps it; the checkbox follows the action gate while a tap on the row
                                // joins or leaves the whole group. The arrow keeps its own tap so a group can still be
                                // folded to select a single member.
                                SettingsActionRow(
                                    title = row.packageInfo.label,
                                    summary = AndroidStrings.format("extension_source_count", row.sourceCount),
                                    modifier = Modifier
                                        .toggleable(
                                            value = allMembersSelected,
                                            enabled = enabled,
                                            role = Role.Checkbox,
                                        ) {
                                            selected = if (allMembersSelected) selected - memberNames
                                            else selected + memberNames
                                        }
                                        .testTag("source-package-selected:${row.packageInfo.id}"),
                                ) {
                                    Checkbox(checked = allMembersSelected, onCheckedChange = null, enabled = enabled)
                                    IconButton(
                                        onClick = { onTogglePackage(row.packageInfo.id) },
                                        modifier = Modifier.testTag("source-package-toggle:${row.packageInfo.id}"),
                                    ) {
                                        Icon(
                                            imageVector = SettingsMaterialIcons.KeyboardArrowDown,
                                            contentDescription = AndroidStrings[if (row.collapsed) "expand" else "collapse"],
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.rotate(if (row.collapsed) -90f else 0f),
                                        )
                                    }
                                }
                            } else {
                                // The group header is a settings row like the sources under it: title, the package's
                                // source count underneath, and the fold arrow at the right edge. The arrow replaces
                                // the row's chevron in the trailing slot so it can turn with the fold.
                                SettingsValueRow(
                                    title = row.packageInfo.label,
                                    summary = AndroidStrings.format("extension_source_count", row.sourceCount),
                                    value = null,
                                    // Folding a group only changes this screen's view, so a running action never
                                    // leaves its header dead.
                                    enabled = true,
                                    onClick = { onTogglePackage(row.packageInfo.id) },
                                    testTag = "source-package:${row.packageInfo.id}",
                                    trailing = {
                                        Icon(
                                            imageVector = SettingsMaterialIcons.KeyboardArrowDown,
                                            contentDescription = AndroidStrings[if (row.collapsed) "expand" else "collapse"],
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.rotate(if (row.collapsed) -90f else 0f),
                                        )
                                    },
                                )
                            }
                        }
                        is DesktopSourceListRow.SourceRow -> {
                            val listing = row.listing
                            val name = listing.source.name
                            val summary = listOf(
                                DesktopSourceLabels.contentType(listing.source.contentType),
                                DesktopSourceLabels.ecosystem(listing.ecosystem),
                                listing.source.locale,
                            ).joinToString(" · ")
                            val indent = if (row.packageId != null) Modifier.padding(start = SourceRowIndent) else Modifier
                            if (selecting) {
                                // Android shares one row for both modes: in selection mode the whole row is the
                                // checkbox, so a tap joins or leaves the selection instead of flipping the switch.
                                val isSelected = name in selected
                                SettingsActionRow(
                                    title = listing.displayName,
                                    summary = summary,
                                    modifier = indent
                                        .toggleable(
                                            value = isSelected,
                                            enabled = enabled,
                                            role = Role.Checkbox,
                                        ) { selected = toggleSourceSelection(selected, name) }
                                        .testTag("source-selected:$name"),
                                ) {
                                    SourceQualityBadges(quality(listing), Modifier.padding(end = 8.dp))
                                    Checkbox(checked = isSelected, onCheckedChange = null, enabled = enabled)
                                }
                            } else {
                                ManagedSourceSwitchRow(
                                    title = listing.displayName,
                                    quality = quality(listing),
                                    summary = summary,
                                    checked = name !in state.disabledSources,
                                    enabled = enabled && name !in state.lockedSources,
                                    onCheckedChange = { controller.setSourceEnabled(name, it) },
                                    onClick = { controller.sourceSettings(name) },
                                    testTag = "source-settings:$name",
                                    switchTag = "source-enabled:$name",
                                    indented = row.packageId != null,
                                    jsonSourceId = state.jsonSources.firstOrNull { it.id == name }?.id,
                                    onRemoveJson = { controller.removeJsonSource(it) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    pendingBatch?.let { enable ->
        val names = entries.map { it.source.name }
        val key = if (enable) "enable" else "disable"
        AlertDialog(
            onDismissRequest = { pendingBatch = null },
            modifier = Modifier.testTag("source-switch-batch-confirm"),
            title = { Text(AndroidStrings["unified_sources_${key}_all"]) },
            text = { Text(AndroidStrings.format("unified_sources_${key}_all_confirmation", names.size)) },
            confirmButton = {
                Button(
                    onClick = {
                        controller.setSourcesEnabled(names, enable)
                        // Follow the batch to the side it moved the rows to: otherwise the confirmation empties the
                        // list right after the user pressed it (Android lets the rows drop out of the filter).
                        filter = if (enable) DesktopSourceEnabledFilter.ENABLED else DesktopSourceEnabledFilter.DISABLED
                        pendingBatch = null
                    },
                    modifier = Modifier.testTag("source-switch-batch-ok"),
                ) { Text(AndroidStrings[key]) }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatch = null }) { Text(desktopText("common.cancel")) }
            },
        )
    }
    if (pendingNsfw) {
        // Android's `SetSelectedSourcesNsfw`: only a mixed selection asks, and the answer applies to all of it.
        val names = selected
        AlertDialog(
            onDismissRequest = { pendingNsfw = false },
            modifier = Modifier.testTag("source-switch-nsfw-dialog"),
            title = { Text(AndroidStrings["unified_sources_set_nsfw_title"]) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { pendingNsfw = false; applyNsfwSelection(true, names) },
                        modifier = Modifier.testTag("source-switch-nsfw-mark"),
                    ) { Text(AndroidStrings["unified_sources_mark_as_nsfw"]) }
                    TextButton(
                        onClick = { pendingNsfw = false; applyNsfwSelection(false, names) },
                        modifier = Modifier.testTag("source-switch-nsfw-unmark"),
                    ) { Text(AndroidStrings["unified_sources_mark_as_sfw"]) }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingNsfw = false }) { Text(desktopText("common.cancel")) }
            },
        )
    }
    val deletePlan = pendingDelete
    if (deletePlan != null) {
        // Android's `UnifiedDeleteSelectedSourcesDialog`: the count of packages, and the JAR plugins it left alone.
        // A plan with nothing removable only tells the user so, so its single button just closes.
        val skipped = deletePlan.skippedNames.joinToString(", ")
        val message = when {
            deletePlan.hasPackages && deletePlan.skippedNames.isNotEmpty() ->
                AndroidStrings.format("unified_sources_delete_selected_with_skipped_jars",
                    deletePlan.packageIds.size, skipped)
            deletePlan.hasPackages ->
                AndroidStrings.format("unified_sources_delete_selected_message", deletePlan.packageIds.size)
            deletePlan.skippedNames.isNotEmpty() ->
                AndroidStrings.format("unified_sources_delete_selected_only_skipped_jars", skipped)
            else -> AndroidStrings["unified_sources_delete_selected_no_packages"]
        }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            modifier = Modifier.testTag("source-switch-delete-dialog"),
            title = { Text(AndroidStrings["delete"]) },
            text = { Text(message) },
            confirmButton = {
                if (deletePlan.hasPackages) {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            selected = emptySet(); selectMode = false
                            controller.uninstallPackages(deletePlan.packageIds)
                        },
                        modifier = Modifier.testTag("source-switch-delete-confirm"),
                    ) { Text(AndroidStrings["delete"]) }
                } else {
                    TextButton(onClick = { pendingDelete = null },
                        modifier = Modifier.testTag("source-switch-delete-close"),
                    ) { Text(desktopText("common.ok")) }
                }
            },
            dismissButton = {
                if (deletePlan.hasPackages) {
                    TextButton(onClick = { pendingDelete = null },
                        modifier = Modifier.testTag("source-switch-delete-cancel"),
                    ) { Text(desktopText("common.cancel")) }
                }
            },
        )
    }
}

/** The Android string naming this filter chip (`all` / `enabled` / `disabled`). */
private fun DesktopSourceEnabledFilter.stringName(): String = when (this) {
    DesktopSourceEnabledFilter.ALL -> "all"
    DesktopSourceEnabledFilter.ENABLED -> "enabled"
    DesktopSourceEnabledFilter.DISABLED -> "disabled"
}

/**
 * Source type, content type and language filters of the source list: one menu pill per group, each a multi-select
 * (nothing ticked means every value). A pill shows how many values it holds so an active filter is visible at a glance.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceFacetBar(
    facets: DesktopSourceFacets,
    options: DesktopSourceFacetOptions,
    enabled: Boolean,
    onChange: (DesktopSourceFacets) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth().testTag("source-facets"), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        FacetMenu("source-facet-ecosystem", AndroidStrings["source_type_filter"], options.ecosystems, facets.ecosystems,
            DesktopSourceLabels::ecosystem, enabled) { onChange(facets.copy(ecosystems = it)) }
        FacetMenu("source-facet-content-type", AndroidStrings["content_type_filter"], options.contentTypes, facets.contentTypes,
            DesktopSourceLabels::contentType, enabled) { onChange(facets.copy(contentTypes = it)) }
        FacetMenu("source-facet-language", AndroidStrings["language"], options.locales, facets.locales,
            ::sourceLocaleLabel, enabled) { onChange(facets.copy(locales = it)) }
        if (!facets.isEmpty) {
            TextButton({ onChange(DesktopSourceFacets()) }, enabled = enabled,
                modifier = Modifier.testTag("source-facet-clear")) { Text(AndroidStrings["clear"]) }
        }
    }
}

@Composable
private fun <T> FacetMenu(
    tag: String,
    title: String,
    values: List<T>,
    selected: Set<T>,
    label: (T) -> String,
    enabled: Boolean,
    onChange: (Set<T>) -> Unit,
) {
    if (values.size < 2 && selected.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        CompactChoicePill(
            selected = selected.isNotEmpty(),
            onClick = { open = true },
            label = { Text(if (selected.isEmpty()) title else "$title · ${selected.size}") },
            modifier = Modifier.testTag(tag),
        )
        DropdownMenu(open && enabled, { open = false }, modifier = Modifier.testTag("$tag-menu")) {
            values.forEach { value ->
                val checked = value in selected
                DropdownMenuItem(
                    text = { Text(label(value)) },
                    leadingIcon = { Checkbox(checked = checked, onCheckedChange = null) },
                    onClick = { onChange(if (checked) selected - value else selected + value) },
                    modifier = Modifier.testTag("$tag:${label(value)}"),
                )
            }
        }
    }
}

/** A source's language as its own tag names it in the app language; sources without one read "Other". */
private fun sourceLocaleLabel(locale: String): String {
    if (locale.isBlank()) return AndroidStrings["content_type_other"]
    val parsed = java.util.Locale.forLanguageTag(locale.replace('_', '-'))
    return parsed.getDisplayName(DesktopStrings.locale).takeIf { it.isNotBlank() && it != locale } ?: locale
}
