import KototoroShared
import Observation
import SwiftUI

/// LNReader plugins (JavaScript novel sources) that run on JavaScriptCore: the repositories saved on this device,
/// what they offer, and what is installed. Installed plugins join the browse list under their own source type.
@MainActor
@Observable
final class LNReaderPluginsModel {
    private(set) var installed: [IosLNReaderInstalled] = []
    private(set) var available: [IosLNReaderPlugin] = []
    /// The repository [available] was read from; it lags [repository] while another repository's catalog loads.
    private(set) var availableRepository = ""
    private(set) var repositories: [String] = []
    private(set) var loading = false
    private(set) var busyIDs: Set<String> = []
    var error: String?
    var status: String?
    var repository = "" {
        didSet { if oldValue != repository { reloadCatalog() } }
    }
    /// The catalog request for the current repository; a newer repository's request replaces (cancels) it.
    @ObservationIgnored private var catalogTask: Task<Void, Never>?

    @ObservationIgnored private weak var sources: SourcesModel?
    @ObservationIgnored private var plugins: IosLNReaderPlugins? { sources?.lnReaderPlugins }

    func attach(_ sources: SourcesModel) async {
        self.sources = sources
        guard let plugins else { return }
        repositories = plugins.repositories
        if repository.isEmpty || !repositories.contains(repository) {
            repository = repositories.first ?? ""
        } else {
            reloadCatalog()
        }
        await reloadInstalled()
        await catalogTask?.value
    }

    /// The list on screen belongs to a repository the user has switched away from: its buttons are off until the
    /// current repository's catalog replaces it.
    var catalogIsStale: Bool { availableRepository != repository }

    /// Starts loading the current repository's catalog, cancelling a load still running for another one. A refresh
    /// ([keepOnFailure]) keeps the list it has when the request fails.
    private func reloadCatalog(keepOnFailure: Bool = false) {
        catalogTask?.cancel()
        catalogTask = Task { await loadCatalog(keepOnFailure: keepOnFailure) }
    }

    func reloadInstalled() async {
        guard let plugins else { return }
        do { installed = try await plugins.installed() } catch { self.error = error.localizedDescription }
    }

    func loadCatalog(keepOnFailure: Bool = false) async {
        guard let plugins, !repository.isEmpty else {
            available = []
            availableRepository = repository
            loading = false
            return
        }
        let requested = repository
        loading = true
        defer { if repository == requested { loading = false } }
        do {
            let list = try await plugins.catalog(repositoryUrl: requested, mirrorId: GitHubMirror.selected)
            // A response for a repository the user has since left must not replace the current one's list.
            guard !Task.isCancelled, repository == requested else { return }
            available = list
            availableRepository = requested
            error = nil
        } catch {
            guard !Task.isCancelled, repository == requested else { return }
            if keepOnFailure && availableRepository == requested { return }
            available = []
            availableRepository = requested
            self.error = error.localizedDescription
        }
    }

    /// The catalog entry offering a newer version of an installed plugin, if any.
    func update(for plugin: IosLNReaderInstalled) -> IosLNReaderPlugin? {
        guard !catalogIsStale else { return nil }
        return available.first { $0.id == plugin.id && $0.hasUpdate }
    }

    func install(_ plugin: IosLNReaderPlugin) async {
        guard let plugins, !busyIDs.contains(plugin.id), !catalogIsStale else { return }
        busyIDs.insert(plugin.id)
        defer { busyIDs.remove(plugin.id) }
        do {
            try await plugins.install(plugin: plugin, mirrorId: GitHubMirror.selected)
            status = plugin.isInstalled ? String(localized: "已更新 \(plugin.name)") : String(localized: "已安装 \(plugin.name)")
            await changed()
        } catch {
            self.error = error.localizedDescription
        }
    }

    func install(link: String) async {
        guard let plugins else { return }
        loading = true
        defer { loading = false }
        do {
            let name = try await plugins.installFromUrl(url: link, mirrorId: GitHubMirror.selected)
            status = String(localized: "已安装 \(name)")
            await changed()
        } catch {
            self.error = error.localizedDescription
        }
    }

    /// Turns an installed plugin on or off; off keeps it installed but out of the source list.
    func setEnabled(_ plugin: IosLNReaderInstalled, _ enabled: Bool) async {
        guard let plugins, !busyIDs.contains(plugin.id) else { return }
        busyIDs.insert(plugin.id)
        defer { busyIDs.remove(plugin.id) }
        do {
            try await plugins.setEnabled(id: plugin.id, enabled: enabled)
            status = enabled ? String(localized: "已启用 \(plugin.name)") : String(localized: "已停用 \(plugin.name)")
            await reloadInstalled()
            await sources?.pluginsChanged()
        } catch {
            self.error = error.localizedDescription
        }
    }

    func remove(_ plugin: IosLNReaderInstalled) async {
        guard let plugins else { return }
        do {
            try await plugins.delete(id: plugin.id)
            status = String(localized: "已移除 \(plugin.name)")
            await changed()
        } catch {
            self.error = error.localizedDescription
        }
    }

    func addRepository(_ url: String) async {
        guard let plugins else { return }
        do {
            try plugins.addRepository(url: url.trimmingCharacters(in: .whitespacesAndNewlines))
            repositories = plugins.repositories
            repository = repositories.last ?? repository
        } catch {
            self.error = error.localizedDescription
        }
    }

    func removeRepository(_ url: String) {
        guard let plugins else { return }
        plugins.removeRepository(url: url)
        repositories = plugins.repositories
        if !repositories.contains(repository) { repository = repositories.first ?? "" }
    }

    func isOfficial(_ url: String) -> Bool { url == plugins?.officialRepository }

    private func changed() async {
        await reloadInstalled()
        // Marks installed versions on the catalog through the same task as a repository switch, so a switch made
        // meanwhile cancels this refresh instead of having the old repository's list land on the new one.
        reloadCatalog(keepOnFailure: true)
        await catalogTask?.value
        await sources?.pluginsChanged()
    }
}

struct LNReaderPluginsView: View {
    let sources: SourcesModel
    @State private var model = LNReaderPluginsModel()
    @State private var query = ""
    @State private var addingRepository = false
    @State private var installingLink = false
    @State private var link = ""
    @State private var removing: IosLNReaderInstalled?
    @State private var managingRepositories = false

    private var filtered: [IosLNReaderPlugin] {
        let text = query.trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { return model.available }
        return model.available.filter {
            $0.name.localizedCaseInsensitiveContains(text) || $0.language.localizedCaseInsensitiveContains(text) ||
                $0.site.localizedCaseInsensitiveContains(text)
        }
    }

    var body: some View {
        List {
            if let status = model.status {
                Section {
                    Label(status, systemImage: "checkmark.circle")
                        .foregroundStyle(.secondary)
                        .accessibilityIdentifier("lnreader.status")
                }
            }
            if let error = model.error {
                Section { Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(.red) }
            }
            installedSection
            catalogSection
        }
        .navigationTitle("LNReader 插件")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, prompt: "搜索插件、语言或网站")
        .refreshable {
            await model.loadCatalog()
            await model.reloadInstalled()
        }
        .task { await model.attach(sources) }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu("添加", systemImage: "plus") {
                    Button("添加插件仓库…", systemImage: "link.badge.plus") { link = ""; addingRepository = true }
                        .accessibilityIdentifier("lnreader.addRepository")
                    Button("从链接安装插件…", systemImage: "doc.badge.plus") { link = ""; installingLink = true }
                        .accessibilityIdentifier("lnreader.installLink")
                    Button("管理仓库", systemImage: "list.bullet") { managingRepositories = true }
                        .accessibilityIdentifier("lnreader.manageRepositories")
                }
                .accessibilityIdentifier("lnreader.add")
            }
        }
        .alert("添加插件仓库", isPresented: $addingRepository) {
            TextField("plugins.min.json 地址", text: $link)
                .textInputAutocapitalization(.never)
                .keyboardType(.URL)
                .autocorrectionDisabled()
            Button("添加") { Task { await model.addRepository(link) } }
            Button("取消", role: .cancel) {}
        } message: {
            Text("LNReader 仓库的插件索引地址，例如官方仓库的 plugins.min.json。")
        }
        .alert("从链接安装插件", isPresented: $installingLink) {
            TextField("插件 .js 地址", text: $link)
                .textInputAutocapitalization(.never)
                .keyboardType(.URL)
                .autocorrectionDisabled()
            Button("安装") { Task { await model.install(link: link) } }
            Button("取消", role: .cancel) {}
        }
        .confirmationDialog("移除插件？", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
                            titleVisibility: .visible, presenting: removing) { plugin in
            Button("移除“\(plugin.name)”", role: .destructive) { Task { await model.remove(plugin) } }
        } message: { _ in
            Text("作品的收藏与阅读记录会保留，重新安装后可继续使用。")
        }
        .sheet(isPresented: $managingRepositories) {
            NavigationStack { repositoryList }
        }
    }

    @ViewBuilder
    private var installedSection: some View {
        if !model.installed.isEmpty {
            Section("已安装") {
                ForEach(model.installed, id: \.id) { plugin in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(plugin.name)
                            Text(verbatim: [plugin.version.isEmpty ? nil : "v\(plugin.version)",
                                            plugin.language.isEmpty ? nil : plugin.language]
                                .compactMap { $0 }.joined(separator: " · "))
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            if !plugin.enabled {
                                Text("已停用").font(.footnote).foregroundStyle(.orange)
                            }
                        }
                        Spacer()
                        if let update = model.update(for: plugin) {
                            Button("更新") { Task { await model.install(update) } }
                                .buttonStyle(.bordered)
                                .disabled(model.busyIDs.contains(plugin.id))
                        }
                        Toggle("启用", isOn: Binding(
                            get: { plugin.enabled },
                            set: { enabled in Task { await model.setEnabled(plugin, enabled) } }
                        ))
                        .labelsHidden()
                        .disabled(model.busyIDs.contains(plugin.id))
                        .accessibilityIdentifier("lnreader.enabled.\(plugin.id)")
                    }
                    .swipeActions {
                        Button("移除", systemImage: "trash", role: .destructive) { removing = plugin }
                    }
                    .contextMenu {
                        Button("移除", systemImage: "trash", role: .destructive) { removing = plugin }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var catalogSection: some View {
        Section {
            if model.repositories.count > 1 {
                Picker("仓库", selection: $model.repository) {
                    ForEach(model.repositories, id: \.self) { url in
                        Text(verbatim: repositoryTitle(url)).tag(url)
                    }
                }
            }
            if model.loading && (model.available.isEmpty || model.catalogIsStale) {
                HStack { Spacer(); ProgressView(); Spacer() }
            } else if model.available.isEmpty {
                Text(model.repositories.isEmpty ? "还没有插件仓库，可从右上角添加。" : "这个仓库没有可安装的插件。")
                    .foregroundStyle(.secondary)
            }
            ForEach(filtered, id: \.id) { plugin in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(plugin.name)
                        Text(verbatim: ["v\(plugin.version)", plugin.language, URL(string: plugin.site)?.host() ?? plugin.site]
                            .filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    if model.busyIDs.contains(plugin.id) {
                        ProgressView()
                    } else if plugin.hasUpdate {
                        Button("更新") { Task { await model.install(plugin) } }
                            .buttonStyle(.bordered)
                            .disabled(model.catalogIsStale)
                    } else if plugin.isInstalled {
                        Text("已安装").font(.footnote).foregroundStyle(.secondary)
                    } else {
                        Button("安装") { Task { await model.install(plugin) } }
                            .buttonStyle(.bordered)
                            .disabled(model.catalogIsStale)
                            .accessibilityIdentifier("lnreader.install.\(plugin.id)")
                    }
                }
                .accessibilityElement(children: .contain)
            }
        } header: {
            Text("可安装")
        } footer: {
            Text("插件在设备上运行，不需要扩展运行时。插件的网站可能要求网页验证。")
        }
    }

    private var repositoryList: some View {
        List {
            ForEach(model.repositories, id: \.self) { url in
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: repositoryTitle(url))
                    Text(verbatim: url).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                }
                .swipeActions {
                    Button("移除", systemImage: "trash", role: .destructive) { model.removeRepository(url) }
                }
            }
        }
        .overlay {
            if model.repositories.isEmpty {
                ContentUnavailableView("没有插件仓库", systemImage: "tray")
            }
        }
        .navigationTitle("插件仓库")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) { Button("完成") { managingRepositories = false } }
        }
    }

    private func repositoryTitle(_ url: String) -> String {
        if model.isOfficial(url) { return String(localized: "LNReader 官方仓库") }
        return URL(string: url)?.host() ?? url
    }
}
