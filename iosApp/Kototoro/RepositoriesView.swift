import KototoroShared
import SwiftUI
import UniformTypeIdentifiers
import CryptoKit
import ImageIO

struct RepositoriesView: View {
    @EnvironmentObject private var model: RepositoriesModel
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var sources: SourcesModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var marketTransition
    @State private var showingManagement = false
    @State private var stagedImport: RepositoryImportResult?
    @State private var installOffer: RepositoryImportResult?
    @State private var incomingHandled = false
    @State private var tab = 0
    @State private var query = ""
    @State private var searching = false
    @State private var addingRepository = false
    @State private var incomingReview: RepositoryImportResult?
    @State private var importingFile = false
    @State private var selection: ExtensionSelection?
    @State private var removingRepository: IosRepository?
    @AppStorage("extensions.filter.languages") private var storedLanguages = Data()
    @AppStorage("extensions.filter.ecosystem") private var ecosystem = ""
    @AppStorage("sources.showAdult") private var showAdult = false
    @State private var removingSite: IosSource?
    let incoming: String?
    private let management: Bool
    private var isMarket: Bool { tab == 0 && !management }
    /// Opens the add sheet with this repository kind preselected (the browse tab's "add site" entry uses TVBOX).
    let addKind: String?

    @State private var sourceScope = 0
    init(incoming: String? = nil, addKind: String? = nil, startTab: Int = 0, management: Bool = false) {
        self.incoming = incoming; self.addKind = addKind; self.management = management
        _tab = State(initialValue: startTab)
    }

    private var mainContent: some View {
        Group {
            if isMarket {
                PluginMarketContent(rows: model.rows, repositoriesEmpty: model.saved.isEmpty,
                                    resuming: !showingManagement && !addingRepository && !shouldPresentOffer && selection == nil,
                                    onAdd: { addingRepository = true },
                                    onInspect: { row, key in selection = ExtensionSelection(id: row.id, runtimeKey: key) })
            } else {
                maintenanceList
            }
        }
        .navigationTitle(isMarket ? "插件市场" : management ? "插件管理" : tab == 1 ? "仓库管理" : "管理来源")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(management)
        .toolbar {
            if isMarket {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showingManagement = true
                    } label: {
                        Image(systemName: "shippingbox")
                            .overlay(alignment: .topTrailing) {
                                if model.updatesCount > 0 {
                                    Text(model.updatesCount > 99 ? "99+" : String(model.updatesCount))
                                        .font(.caption2.bold()).foregroundStyle(.white)
                                        .padding(.horizontal, 4).padding(.vertical, 2)
                                        .background(Color.accentColor, in: .capsule)
                                        .offset(x: 9, y: -7)
                                }
                            }
                    }
                    .accessibilityLabel("插件管理")
                    .accessibilityValue(model.updatesCount > 0 ? "\(model.updatesCount) 项更新" : "")
                    .accessibilityIdentifier("market.management")
                    .matchedTransitionSource(id: "market.management", in: marketTransition)
                }
            } else if management {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭", systemImage: "xmark", action: { dismiss() })
                        .labelStyle(.iconOnly).accessibilityIdentifier("market.management.close")
                }
            }
        }
        .navigationDestination(isPresented: $showingManagement) {
            if reduceMotion {
                RepositoriesView(management: true)
            } else {
                RepositoriesView(management: true)
                    .navigationTransition(.zoom(sourceID: "market.management", in: marketTransition))
            }
        }
    }

    private var presentedContent: some View {
        mainContent.sheet(isPresented: $addingRepository, onDismiss: {
            installOffer = stagedImport
            stagedImport = nil
            incomingReview = nil
        }) {
            AddRepositoryView(model: model, initialAddress: incoming ?? "", initialKind: addKind ?? RepositoryLink.automatic,
                              review: incomingReview) { result in
                stagedImport = result
            }
        }
        .sheet(isPresented: Binding(
            get: { shouldPresentOffer }, set: { if !$0 { installOffer = nil } }
        )) {
            installOfferView
        }
        .sheet(item: $selection) { selected in
            ExtensionDetailsView(model: model, extensionID: selected.id, preferredRuntimeKey: selected.runtimeKey)
        }
        .fileImporter(isPresented: $importingFile,
                      allowedContentTypes: [UTType(filenameExtension: "apk") ?? .data,
                                            UTType(filenameExtension: "jar") ?? .archive, .archive, .data]) { result in
            switch result {
            case .success(let url): Task { await model.installFile(url) }
            case .failure(let error): model.reportError(error.localizedDescription)
            }
        }
    }

    var body: some View {
        presentedContent.task(id: library.library == nil) {
            guard library.library != nil else { return }
            model.attach(library: library.library, sources: sources)
            if !incomingHandled, let incoming {
                incomingHandled = true
                let result = await model.importLink(incoming, kind: RepositoryLink.automatic)
                switch result {
                case .confirmVideo, .chooseKind:
                    incomingReview = result
                    addingRepository = true
                default: installOffer = result
                }
            }
            if !management { await model.load(preserveMessage: incoming != nil) }
        }
        .refreshable { await model.load() }
        .onAppear { if addKind != nil && !addingRepository && model.status == nil { addingRepository = true } }
        .confirmationDialog("移除仓库？", isPresented: Binding(
            get: { removingRepository != nil }, set: { if !$0 { removingRepository = nil } }
        ), titleVisibility: .visible, presenting: removingRepository) { repository in
            Button("移除仓库", role: .destructive) { Task { await model.remove(repository) } }
        } message: { repository in
            Text("移除“\(repository.title)”的仓库记录，已安装的扩展会保留。")
        }
        .confirmationDialog("删除站点？", isPresented: Binding(get: { removingSite != nil }, set: { if !$0 { removingSite = nil } }),
                            titleVisibility: .visible, presenting: removingSite) { site in
            Button("删除“\(site.title)”", role: .destructive) { Task { await sources.delete(site) } }
        } message: { _ in
            Text("站点的收藏与阅读记录会保留，重新导入后可继续使用。")
        }
    }

    private var installOfferView: some View {
        ScrollView {
            VStack(spacing: 16) {
                Image(systemName: "shippingbox.circle")
                    .font(.system(size: 36)).foregroundStyle(Color.accentColor)
                    .accessibilityHidden(true)
                Text("安装解析器包？").font(.title2.bold())
                Text("安装后可查看并启用包内的网站。")
                    .font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
                switch installOffer {
                case .directJar(let url):
                    Button("安装 \(url.lastPathComponent)") {
                        installOffer = nil
                        Task { await model.installDirectJar(url) }
                    }.buttonStyle(.glassProminent)
                case .saved(_, let key?, let ids):
                    ForEach((model.repositoryRows[key] ?? []).filter { ids.contains($0.id) }) { row in
                        Button("安装 \(row.title)") {
                            installOffer = nil
                            Task { await model.install(row) }
                        }.buttonStyle(.glassProminent)
                    }
                default: EmptyView()
                }
                // Native confirmation dialogs may hide the cancel action in an iOS popover.
                Button("稍后") { installOffer = nil }.buttonStyle(.glass)
                    .accessibilityIdentifier("market.installLater")
            }.frame(maxWidth: .infinity)
                .padding(24)
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private var shouldPresentOffer: Bool {
        guard !NativeSourceTransport.isFixtureRuntime else { return false }
        switch installOffer {
        case .directJar: return true
        case .saved(_, _, let ids): return !ids.isEmpty
        case .chooseKind, .confirmVideo, nil: return false
        }
    }

    private var maintenanceList: some View {
        List {
            if !management && tab == 2 {
                Section {
                    VStack(alignment: .leading, spacing: 10) {
                        Picker("来源状态", selection: $sourceScope) {
                            Text("全部").tag(0); Text("已启用").tag(1); Text("未启用").tag(2)
                        }
                        .pickerStyle(.segmented)
                        .accessibilityIdentifier("source.scope")
                        GlassEffectContainer(spacing: 8) {
                            HStack(spacing: 8) {
                                Menu {
                                    Button("全部语言") { setLanguages([]) }
                                        .accessibilityIdentifier("extension.language.all")
                                    Section("可多选，匹配任一种语言") {
                                        ForEach(languages, id: \.self) { code in
                                            Toggle(ExtensionLanguage.title(code), isOn: languageBinding(code))
                                                .accessibilityIdentifier("extension.language.option.\(code)")
                                        }
                                    }
                                } label: {
                                    Label(languageSelectionTitle, systemImage: "globe")
                                }.menuActionDismissBehavior(.disabled)
                                    .buttonStyle(.glass).controlSize(.small)
                                    .accessibilityLabel(String(localized: "筛选语言，当前") + (selectedLanguageTitles.isEmpty
                                        ? String(localized: "全部语言") : selectedLanguageTitles.joined(separator: "、")))
                                    .accessibilityIdentifier("extension.language")
                                if !selectedLanguages.isEmpty {
                                    Button("重置") { setLanguages([]) }
                                        .font(.subheadline).accessibilityIdentifier("extension.language.reset")
                                }
                                // The ecosystem choice lives in the toolbar menu and persists; show it here so a list
                                // narrowed to one ecosystem never looks like missing extensions.
                                if let selected = ExtensionEcosystem(rawValue: ecosystem) {
                                    Button { ecosystem = "" } label: {
                                        Label(selected.title, systemImage: "xmark.circle.fill")
                                    }
                                    .buttonStyle(.glass).controlSize(.small)
                                    .accessibilityLabel("仅显示\(selected.title)，点按清除")
                                    .accessibilityIdentifier("extension.ecosystem.clear")
                                }
                                Spacer()
                            }
                        }
                    }
                    .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                    .listRowBackground(Color.clear)
                }
            }
            if !library.missingSources.isEmpty {
                Section {
                    NavigationLink { MissingSourcesView() } label: {
                        Label("补齐缺失来源（\(library.missingSources.count)）", systemImage: "shippingbox.and.arrow.backward")
                    }.accessibilityIdentifier("repository.recovery")
                }
            }
            if NativeSourceTransport.isFixtureRuntime {
                Section {
                    Label(NativeSourceTransport.fixtureInstallationMessage, systemImage: "info.circle")
                        .font(.footnote).foregroundStyle(.secondary)
                        .accessibilityIdentifier("repository.fixtureRuntime")
                }
            }
            if model.error != nil || model.status != nil || model.busy {
                Section { RepositoryStatusView(model: model) }
            }
            if management {
                managementSections
            } else if tab == 2 {
                sourceSections
            } else {
                repositorySections
            }
        }
        .listStyle(.insetGrouped)
        .searchable(text: $query, isPresented: $searching, placement: .navigationBarDrawer(displayMode: .automatic),
                    prompt: management ? "搜索已安装插件" : tab == 2 ? "搜索来源" : "搜索仓库")
    }

    @ViewBuilder private var managementSections: some View {
        let installedRows = model.rows.filter {
            $0.installed != nil && (query.isEmpty || $0.title.localizedCaseInsensitiveContains(query))
        }
        let updates = installedRows.filter { $0.state == .update }
        let other = installedRows.filter { $0.state != .update }
        if let progress = model.batchProgress {
            Section {
                Text("正在批量更新（\(progress.completed)/\(progress.total)）")
                ProgressView(value: Double(progress.completed), total: Double(progress.total))
                Button("取消") { model.cancelBatchUpdate() }
            }
        }
        if !updates.isEmpty {
            Section {
                ForEach(updates) { extensionRow($0) }
            } header: {
                HStack {
                    Text("可更新 · \(updates.count)")
                    Spacer()
                    if query.isEmpty && model.batchProgress == nil {
                        Button("全部更新") { Task { await model.updateAll() } }
                            .disabled(model.busy || model.isRefreshing || NativeSourceTransport.isFixtureRuntime)
                    }
                }
            }
        }
        if !other.isEmpty {
            Section(updates.isEmpty ? "已安装" : "其他已安装") {
                ForEach(other) { extensionRow($0) }
            }
        }
        if query.isEmpty {
            Section {
                Button("添加仓库", systemImage: "link.badge.plus") { addingRepository = true }
                    .disabled(library.library == nil || model.busy)
                    .accessibilityIdentifier("repository.add")
                Button("从文件安装", systemImage: "doc.badge.plus") { importingFile = true }
                    .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                    .accessibilityIdentifier("repository.importFile")
                NavigationLink { RepositoriesView(startTab: 1) } label: {
                    Label("仓库管理", systemImage: "square.stack")
                }.accessibilityIdentifier("market.repositories")
                NavigationLink { RepositoriesView(startTab: 2) } label: {
                    Label("管理来源", systemImage: "list.bullet")
                }.accessibilityIdentifier("market.sources")
                Toggle("显示成人内容", isOn: $showAdult)
            }
        }
    }

    private var selectedLanguages: Set<String> {
        (try? JSONDecoder().decode(Set<String>.self, from: storedLanguages)) ?? []
    }
    private func setLanguages(_ codes: Set<String>) {
        if let data = try? JSONEncoder().encode(codes.sorted()) { storedLanguages = data }
    }
    private var selectedLanguageTitles: [String] {
        selectedLanguages.sorted().map(ExtensionLanguage.title)
    }
    private var languageSelectionTitle: String {
        if selectedLanguages.isEmpty { return String(localized: "全部语言") }
        if selectedLanguages.count > 2 { return String(localized: "已选 \(selectedLanguages.count) 种语言") }
        return selectedLanguageTitles.joined(separator: "、")
    }
    private func languageBinding(_ code: String) -> Binding<Bool> {
        Binding(get: { selectedLanguages.contains(code) }, set: { selected in
            var codes = selectedLanguages
            if selected { codes.insert(code) }
            else { codes.remove(code) }
            setLanguages(codes)
        })
    }
    private var languages: [String] {
        let codes = Set(model.availableLanguages).union(selectedLanguages)
        let preferred = ["zh", "en", "ja", "ko", "all"]
        return preferred.filter(codes.contains) + codes.subtracting(preferred).sorted {
            ExtensionLanguage.title($0).localizedStandardCompare(ExtensionLanguage.title($1)) == .orderedAscending
        }
    }
    /// Every source with its switch, grouped by the extension or plugin providing it (native sites together),
    /// filtered by the same search, language, ecosystem and adult settings as the extension list.
    @ViewBuilder private var sourceSections: some View {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        // Installed rows carry the readable title (repository name for plugins, whose host reply has none).
        let titles = Dictionary(model.rows.filter { $0.installed != nil }.map { ($0.packageName, $0.title) },
                                uniquingKeysWith: { first, _ in first })
        let visible = sources.sources.filter { source in
            let key = SourceFilterOption.ecosystemKey(source)
            let languageMatches = selectedLanguages.isEmpty || source.kind == "video" ||
                selectedLanguages.contains { SourceLanguage.code(of: $0) == SourceLanguage.code(of: source.locale) } ||
                SourceLanguage.title(source.locale) == String(localized: "多语言")
            let state = sources.isEnabled(source)
            return (ecosystem.isEmpty || key == ecosystem || (ecosystem == "JAR" && key == "JAR")) &&
                (showAdult || !source.isAdult) && languageMatches &&
                (sourceScope == 0 || (sourceScope == 1) == state) &&
                (text.isEmpty || source.title.localizedCaseInsensitiveContains(text) ||
                 source.name.localizedCaseInsensitiveContains(text) ||
                 SourceLanguage.title(source.locale).localizedCaseInsensitiveContains(text))
        }
        let groups = Dictionary(grouping: visible) { source in
            source.kind == "video" ? "TVBOX" : source.group.isEmpty ? source.ecosystem : source.group
        }
        let keys = groups.keys.sorted { lhs, rhs in
            let left = lhs == "TVBOX" ? String(localized: "苹果 CMS / TVBox 站点") : titles[lhs] ?? lhs
            let right = rhs == "TVBOX" ? String(localized: "苹果 CMS / TVBox 站点") : titles[rhs] ?? rhs
            return left.localizedStandardCompare(right) == .orderedAscending
        }
        if sources.sources.isEmpty {
            ContentUnavailableView("还没有来源", systemImage: "list.bullet.rectangle",
                                   description: Text("安装扩展或添加影视站点后，可在这里逐个开启或关闭来源。"))
                .listRowBackground(Color.clear)
        } else if keys.isEmpty {
            ContentUnavailableView.search(text: text).listRowBackground(Color.clear)
        }
        ForEach(keys, id: \.self) { key in
            let members = (groups[key] ?? []).sorted {
                ($0.locale, $0.title.lowercased()) < ($1.locale, $1.title.lowercased())
            }
            Section {
                ForEach(members, id: \.name) { SourceToggleRow(source: $0) }
            } header: {
                SourceGroupHeader(title: key == "TVBOX" ? String(localized: "苹果 CMS / TVBox 站点") : titles[key] ?? key, members: members)
            }
        }
    }

    private func extensionRow(_ row: ExtensionSummary) -> some View {
        ExtensionRow(row: row, model: model) { selection = ExtensionSelection(id: row.id) }
    }

    @ViewBuilder private var repositorySections: some View {
        let query = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let repositories = model.saved.filter {
            query.isEmpty || [$0.title, $0.url, $0.kind].contains { $0.localizedCaseInsensitiveContains(query) }
        }
        let sites = sources.videoSourceList.filter {
            query.isEmpty || $0.title.localizedCaseInsensitiveContains(query) || $0.name.localizedCaseInsensitiveContains(query)
        }
        if model.saved.isEmpty && sources.videoSourceList.isEmpty {
            ContentUnavailableView {
                Label("尚未添加仓库", systemImage: "shippingbox")
            } description: { Text("添加仓库地址，或使用 Repo Hub 中的添加链接。")
            } actions: { Button("添加仓库") { addingRepository = true }.buttonStyle(.glassProminent) }
                .listRowBackground(Color.clear)
        } else if repositories.isEmpty && sites.isEmpty {
            ContentUnavailableView.search(text: query).listRowBackground(Color.clear)
        }
        if !repositories.isEmpty { Section("扩展仓库 · \(repositories.count)") {
            ForEach(repositories, id: \.identity) { repository in
                NavigationLink {
                    RepositoryDetailsView(model: model, repository: repository)
                } label: {
                    HStack(spacing: 12) {
                        ExtensionIcon(ecosystem: repository.kind, title: repository.title)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(repository.title).font(.headline).foregroundStyle(.primary)
                            Text([ExtensionEcosystem(rawValue: repository.kind)?.title ?? repository.kind,
                                  URL(string: repository.url)?.host ?? repository.url].joined(separator: " · "))
                                .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            if model.repositoryErrors[RepositoriesModel.key(repository)] != nil {
                                Label("刷新失败", systemImage: "exclamationmark.circle").font(.caption).foregroundStyle(.orange)
                            } else if let count = model.catalogs[RepositoriesModel.key(repository)]?.extensions.count {
                                Text("\(count) 个扩展").font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }.padding(.vertical, 4)
                }.accessibilityIdentifier("repository.row.\(repository.kind).\(repository.url)")
                    .swipeActions {
                        Button("移除", systemImage: "trash", role: .destructive) { removingRepository = repository }
                            .disabled(model.busy || model.isRefreshing)
                    }
                    .contextMenu {
                        Button("刷新", systemImage: "arrow.clockwise") { Task { await model.open(repository) } }
                            .disabled(model.busy || model.isRefreshing)
                    }
            }
        } }
        if !sites.isEmpty {
            Section {
                ForEach(sites, id: \.name) { site in
                    HStack(spacing: 12) {
                        ExtensionIcon(ecosystem: "TVBOX", title: site.title)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(site.title).font(.headline)
                            Text("苹果 CMS / TVBox · 原生运行").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)
                    .accessibilityIdentifier("site.\(site.name)")
                    .swipeActions {
                        Button("删除", systemImage: "trash", role: .destructive) { removingSite = site }
                    }
                    .contextMenu {
                        Button("删除站点", systemImage: "trash", role: .destructive) { removingSite = site }
                    }
                }
            } header: {
                Text("影视站点 · \(sites.count)")
            } footer: {
                Text("苹果 CMS（JSON/XML）接口与 TVBox 配置中的 type 0/1 站点，无需扩展运行时。")
            }
        }
    }
}

private struct ExtensionSelection: Identifiable {
    let id: String
    var repositoryID: String? = nil
    var runtimeKey: String? = nil
}

private extension IosRepository {
    var identity: String { kind + ":" + url }
}

private struct ExtensionIcon: View {
    let ecosystem: String
    var title: String = ""
    var url: URL? = nil
    var size: CGFloat = 44
    var declaredURL: URL? = nil
    var cachedSource: IosSource? = nil
    @State private var image: UIImage?
    private struct ArtworkID: Equatable {
        let package: URL?
        let declared: URL?
        let source: String?
    }
    private var color: Color {
        switch ExtensionEcosystem(rawValue: ecosystem) {
        case .mihon: .blue
        case .aniyomi: .purple
        case .tsundoku: .orange
        case .jar, nil: .teal
        }
    }
    var body: some View {
        ZStack {
            if let image { Image(uiImage: image).resizable().scaledToFit().padding(4) }
            else if let initial = title.first {
                Text(String(initial).uppercased()).font(.system(size: size * 0.43, weight: .semibold))
                    .foregroundStyle(color)
            } else {
                Image(systemName: ExtensionEcosystem(rawValue: ecosystem)?.symbol ?? "shippingbox")
                    .font(.system(size: size * 0.43, weight: .medium)).foregroundStyle(color)
            }
        }.frame(width: size, height: size).background(color.opacity(0.1), in: .rect(cornerRadius: size * 0.25))
            .accessibilityHidden(true)
            .task(id: ArtworkID(package: url, declared: declaredURL, source: cachedSource?.name)) {
                image = nil
                var loaded: UIImage?
                if let cachedSource { loaded = await SourceIconStore.shared.cachedOnly(cachedSource) }
                if loaded == nil, let declaredURL, !Task.isCancelled {
                    loaded = await MarketIconLoader.shared.load(declaredURL)
                }
                if loaded == nil, let url, !Task.isCancelled {
                    loaded = await ExtensionIconLoader.load(url)
                }
                if !Task.isCancelled { image = loaded }
            }
    }
}

/// Repeated rail copies and the list share one bounded request per declared image.
@MainActor
private final class MarketIconLoader {
    static let shared = MarketIconLoader()
    private let memory = NSCache<NSURL, UIImage>()
    private let failures = NSCache<NSURL, NSDate>()
    private var active: [URL: Task<UIImage?, Never>] = [:]

    private init() {
        memory.countLimit = 160
        failures.countLimit = 160
    }

    func load(_ url: URL) async -> UIImage? {
        let key = url as NSURL
        if let image = memory.object(forKey: key) { return image }
        if let due = failures.object(forKey: key), Date() < (due as Date) { return nil }
        if let task = active[url] { return await task.value }
        let task = Task { await ExtensionIconLoader.load(url, declared: true) }
        active[url] = task
        let image = await task.value
        active[url] = nil
        if let image { memory.setObject(image, forKey: key) }
        else { failures.setObject(Date().addingTimeInterval(3600) as NSDate, forKey: key) }
        return image
    }
}

private final class NoIconRedirect: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private enum ExtensionIconLoader {
    private static let declaredSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.timeoutIntervalForRequest = 8
        config.timeoutIntervalForResource = 12
        return URLSession(configuration: config, delegate: NoIconRedirect(), delegateQueue: nil)
    }()

    static func load(_ url: URL, declared: Bool = false) async -> UIImage? {
        try? await withReaderStorage { await loadOwned(url, declared: declared) }
    }

    private static func loadOwned(_ url: URL, declared: Bool) async -> UIImage? {
        let key = SHA256.hash(data: Data(url.absoluteString.utf8)).map { String(format: "%02x", $0) }.joined()
        let directory = URL.cachesDirectory.appendingPathComponent(declared ? "market-site-icons" : "extension-icons",
                                                                   isDirectory: true)
        let file = directory.appendingPathComponent(key)
        if let data = try? Data(contentsOf: file), let image = thumbnail(data) { return image }
        do {
            let data: Data
            if declared {
                guard await RequestGate.icons.enter() else { return nil }
                defer { Task { await RequestGate.icons.leave() } }
                guard let bytes = try await readDeclared(url) else { return nil }
                data = bytes
            } else {
                let (body, response) = try await URLSession.shared.data(from: url)
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                      body.count <= 4 * 1024 * 1024 else { return nil }
                data = body
            }
            try Task.checkCancellation()
            guard let image = thumbnail(data) else { return nil }
            try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try? data.write(to: file, options: .atomic)
            return image
        } catch { return nil }
    }
    private static func readDeclared(_ url: URL) async throws -> Data? {
        let limit = 128 * 1024
        var request = URLRequest(url: url)
        request.setValue("image/png,image/x-icon,image/vnd.microsoft.icon,image/webp,image/jpeg", forHTTPHeaderField: "Accept")
        request.setValue(SourceIconStore.siteImageUserAgent, forHTTPHeaderField: "User-Agent")
        let (bytes, response) = try await declaredSession.bytes(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              response.mimeType?.hasPrefix("image/") == true,
              response.expectedContentLength <= limit else { return nil }
        var body = Data()
        for try await byte in bytes {
            if body.count == limit { return nil }
            body.append(byte)
        }
        return body
    }

    private static func thumbnail(_ data: Data) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceThumbnailMaxPixelSize: 192,
                kCGImageSourceCreateThumbnailWithTransform: true,
              ] as CFDictionary) else { return nil }
        return UIImage(cgImage: image)
    }
}

private struct ExtensionRow: View {
    let row: ExtensionSummary
    @ObservedObject var model: RepositoriesModel
    let details: () -> Void
    var body: some View {
        HStack(spacing: 12) {
            Button(action: details) {
                HStack(spacing: 12) {
                    ExtensionIcon(ecosystem: row.ecosystem, title: row.title, url: row.iconURL)
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(row.title).font(.headline).foregroundStyle(.primary)
                            if row.isAdult { Text("18+").font(.caption2.bold()).foregroundStyle(.orange) }
                        }
                        Text([row.ecosystemTitle, row.installedVersion ?? row.version,
                              row.languageDescription].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.caption).foregroundStyle(.secondary).lineLimit(2)
                        if row.state == .update, let available = row.available {
                            Text("新版本 \(available.version)").font(.caption).foregroundStyle(.orange)
                        } else if row.sourceNames.count > 1 {
                            Text("包含 \(row.sourceNames.count) 个来源").font(.caption).foregroundStyle(.secondary)
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }.contentShape(.rect)
            }.buttonStyle(.plain).accessibilityIdentifier("extension.details.\(row.id)")
            if row.state == .installing {
                ProgressView().accessibilityLabel("正在安装 \(row.title)")
            } else if model.batchProgress != nil && row.state == .update && model.activeID != row.id {
                Text("等待中")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 44, minHeight: 44)
            } else if row.state == .installed {
                Menu {
                    Button("查看详情", systemImage: "info.circle", action: details)
                    if row.permitsInstallation {
                        Button("重新安装", systemImage: "arrow.clockwise") { Task { await model.install(row) } }
                            .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                    }
                } label: { Image(systemName: "checkmark.circle.fill").foregroundStyle(.green).frame(minWidth: 44, minHeight: 44) }
                    .accessibilityLabel("\(row.title)，已安装")
                    .accessibilityIdentifier("extension.install.\(row.packageName)")
            } else {
                Button(row.stateTitle) { Task { await model.install(row) } }
                    .buttonStyle(.glass).controlSize(.small).frame(minHeight: 44)
                    .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                    .accessibilityIdentifier("extension.install.\(row.packageName)")
            }
        }.padding(.vertical, 4).accessibilityElement(children: .contain)
            .accessibilityIdentifier("extension.row.\(row.id)")
    }
}

struct RepositoryStatusView: View {
    @ObservedObject var model: RepositoriesModel

    /// Host install failures arrive as "…SourceJarException: Source JAR failure: NAME"; explain the known ones.
    static func readable(_ message: String) -> String {
        guard let range = message.range(of: "Source JAR failure: ") else { return message }
        let code = message[range.upperBound...].prefix { $0.isLetter || $0 == "_" }
        let reason: String? = switch code {
        case "UNSUPPORTED_LIBRARY": String(localized: "扩展的库版本不受支持（Mihon/Tsundoku 支持 1.4–1.6，Aniyomi 支持 12–16）")
        case "UNSUPPORTED_BYTECODE": String(localized: "扩展的字节码版本过新，当前运行时无法加载")
        case "INVALID_ARCHIVE": String(localized: "安装包已损坏或不是有效的扩展文件")
        case "INVALID_MANIFEST": String(localized: "扩展清单无法识别")
        case "AMBIGUOUS_ECOSYSTEM": String(localized: "扩展同时声明了多种类型，无法确定由哪个运行时加载")
        case "HASH_MISMATCH": String(localized: "下载的文件校验失败，请重试")
        case "PACKAGE_MISMATCH", "VERSION_MISMATCH": String(localized: "安装包与仓库记录的包名或版本不一致")
        case "API_UNAVAILABLE": String(localized: "扩展依赖的接口在 iOS 兼容层中不可用")
        case "CONSTRUCTION_FAILED": String(localized: "扩展初始化失败")
        case "NO_SOURCES": String(localized: "扩展没有提供任何来源")
        case "DUPLICATE_SOURCE", "ALREADY_LOADED": String(localized: "已存在相同 ID 的来源")
        default: nil
        }
        return reason.map { "\($0)（\(code)）" } ?? message
    }
    var body: some View {
        if let error = model.error {
            let message = Self.readable(error)
            Label(message, systemImage: "exclamationmark.triangle").foregroundStyle(.red)
                .accessibilityIdentifier("repository.error")
            if message != error {
                DisclosureGroup("错误详情") {
                    Text(error).font(.caption).textSelection(.enabled)
                        .accessibilityIdentifier("repository.error.details")
                }
            }
        } else if model.busy {
            ProgressView(model.status ?? String(localized: "正在处理…")).accessibilityIdentifier("repository.progress")
        } else if let status = model.status {
            Label(status, systemImage: "checkmark.circle").font(.subheadline).foregroundStyle(.secondary)
                .accessibilityIdentifier("repository.status")
        }
    }
}

private struct AddRepositoryView: View {
    @ObservedObject var model: RepositoriesModel
    @Environment(\.dismiss) private var dismiss
    @State private var address: String
    @State private var kind: String
    @State private var title = ""
    let onAdded: (RepositoryImportResult) -> Void
    @State private var chooseKind = false
    init(model: RepositoriesModel, initialAddress: String, initialKind: String,
         review: RepositoryImportResult?, onAdded: @escaping (RepositoryImportResult) -> Void) {
        self.model = model
        self.onAdded = onAdded
        switch review {
        case .confirmVideo(let url):
            _address = State(initialValue: url.absoluteString); _kind = State(initialValue: "TVBOX")
        case .chooseKind(let url):
            _address = State(initialValue: url.absoluteString); _kind = State(initialValue: RepositoryLink.automatic)
            _chooseKind = State(initialValue: true)
        default:
            _address = State(initialValue: initialAddress); _kind = State(initialValue: initialKind)
        }
    }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("仓库地址或添加链接", text: $address)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .accessibilityIdentifier("repository.address")
                    Picker("仓库类型", selection: $kind) {
                        Text("自动识别").tag(RepositoryLink.automatic)
                        ForEach(ExtensionEcosystem.allCases) { Text($0.title).tag($0.rawValue) }
                        Text("苹果 CMS / TVBox").tag("TVBOX")
                    }
                    .accessibilityIdentifier("repository.kind")
                    if chooseKind {
                        Text("无法确定仓库类型，请手动选择后再添加。").foregroundStyle(.secondary)
                            .accessibilityIdentifier("repository.chooseKind")
                    }
                    if kind == "TVBOX" {
                        TextField("站点名称（可选）", text: $title)
                            .accessibilityIdentifier("repository.title")
                    }
                } header: { Text("仓库信息") } footer: {
                    Text(kind == "TVBOX"
                         ? "支持苹果 CMS 接口（如 …/api.php/provide/vod/）、TVBox 配置或多仓地址；站点名称只用于单个苹果 CMS 接口。"
                         : "粘贴仓库地址或添加链接即可。若无法识别，可手动选择仓库类型。")
                }
                .disabled(model.busy)
                .onChange(of: address) { chooseKind = false }
                .onChange(of: kind) { chooseKind = false }
                if model.error != nil || model.busy { Section { RepositoryStatusView(model: model) } }
                Section {
                    Link("在 Repo Hub 查找仓库", destination: URL(string: "https://skepsun.github.io/kototoro-repo-hub/")!)
                }
            }.navigationTitle("添加仓库").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() }.disabled(model.busy) }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("添加") {
                            Task {
                                if let result = await model.importLink(address, kind: kind, title: title) {
                                    switch result {
                                    case .chooseKind:
                                        chooseKind = true
                                    case .confirmVideo(let url):
                                        address = url.absoluteString
                                        kind = "TVBOX"
                                    default:
                                        onAdded(result)
                                        dismiss()
                                    }
                                }
                            }
                        }.disabled(model.busy || chooseKind || address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                            .accessibilityIdentifier("repository.import")
                    }
                }.interactiveDismissDisabled(model.busy)
                .onAppear { model.clearMessage() }
        }.presentationDetents([.medium, .large])
    }
}

private struct RepositoryDetailsView: View {
    @ObservedObject var model: RepositoriesModel
    let repository: IosRepository
    @State private var query = ""
    @State private var selection: ExtensionSelection?
    @AppStorage("sources.showAdult") private var showAdult = false
    private var repositoryID: String { RepositoriesModel.key(repository) }
    var body: some View {
        List {
            Section {
                HStack(spacing: 12) {
                    ExtensionIcon(ecosystem: repository.kind, size: 56)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(repository.title).font(.headline)
                        Text(ExtensionEcosystem(rawValue: repository.kind)?.description ?? repository.kind)
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                }.padding(.vertical, 6)
                if let url = URL(string: repository.url) {
                    Link(destination: url) { Label(url.host ?? repository.url, systemImage: "link") }
                }
            }
            if model.busy || model.error != nil || model.status != nil { Section { RepositoryStatusView(model: model) } }
            if let error = model.repositoryErrors[repositoryID] {
                Section {
                    Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
                        .accessibilityIdentifier("repository.error")
                    Button("重新刷新") { Task { await model.open(repository) } }.disabled(model.isRefreshing)
                }
            }
            if model.isRefreshing { ProgressView("正在刷新仓库…") }
            let filter = ExtensionFilter(query: query, showAdult: showAdult)
            let rows = (model.repositoryRows[repositoryID] ?? []).filter(filter.matches)
            let hiddenAdult = showAdult ? 0 : (model.repositoryRows[repositoryID] ?? [])
                .filter { $0.isAdult && $0.installed == nil && ExtensionFilter(query: query, showAdult: true).matches($0) }.count
            Section {
                ForEach(rows) { row in
                    ExtensionRow(row: row, model: model) {
                        selection = ExtensionSelection(id: row.id, repositoryID: repositoryID)
                    }
                }
            } header: {
                Text("扩展 · \(rows.count)")
            } footer: {
                // Hidden adult extensions would otherwise make a repository look as if it had nothing to install.
                if hiddenAdult > 0 {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("另有 \(hiddenAdult) 个成人内容扩展已隐藏。")
                        Button("显示成人内容扩展") { showAdult = true }
                            .font(.footnote.weight(.semibold))
                            .accessibilityIdentifier("repository.showAdult")
                    }
                }
            }
        }.navigationTitle(repository.title).navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "搜索此仓库的扩展")
            .refreshable { await model.open(repository) }
            .sheet(item: $selection) {
                ExtensionDetailsView(model: model, extensionID: $0.id, repositoryID: $0.repositoryID)
            }
    }
}

private struct ExtensionDetailsView: View {
    @ObservedObject var model: RepositoriesModel
    @EnvironmentObject private var sources: SourcesModel
    @AppStorage("sources.showAdult") private var showAdult = false
    let extensionID: String
    var repositoryID: String? = nil
    var preferredRuntimeKey: String? = nil
    @Environment(\.dismiss) private var dismiss
    @State private var confirmingUninstall = false
    @State private var opened: SourceRoute?
    @State private var enabling = false
    @State private var enableError: String?

    private var row: ExtensionSummary? {
        let rows = repositoryID.map { model.repositoryRows[$0] ?? [] } ?? model.rows
        return rows.first { $0.id == extensionID }
    }
    private func siteAction(key: String, installed: InstalledExtension) -> MarketSiteAction {
        let source = sources.runtime == nil ? nil : sources.source(named: key)
        return MarketSiteAction.resolve(key: key, installed: installed, source: source.map {
            ($0.name, $0.group, $0.ecosystem, $0.isAdult, sources.isEnabled($0))
        }, showAdult: showAdult)
    }

    private func installButton(_ row: ExtensionSummary) -> some View {
        let title = switch row.state {
        case .installed: String(localized: "重新安装")
        case .available where preferredRuntimeKey != nil: String(localized: "安装插件")
        default: row.stateTitle
        }
        return Button(title,
               systemImage: row.state == .update ? "arrow.triangle.2.circlepath" : "arrow.down.circle") {
            enableError = nil
            Task { await model.install(row) }
        }
        .disabled(model.busy || enabling || NativeSourceTransport.isFixtureRuntime)
    }

    @ViewBuilder private func siteButton(key: String, installed: InstalledExtension) -> some View {
        if model.busy || sources.isLoading {
            ProgressView()
        } else {
            let action = siteAction(key: key, installed: installed)
            if action == .otherProvider {
                Text("此网站当前由另一插件提供。").foregroundStyle(.secondary)
            } else if action == .unavailable {
                Text("插件已安装，但当前找不到可用的目标网站。请在内容源中刷新后重试。")
                    .foregroundStyle(.secondary)
            } else if let source = sources.source(named: key) {
                Button {
                    guard !enabling else { return }
                    enableError = nil
                    if action == .open {
                        opened = SourceRoute(source: source)
                    } else {
                        enabling = true
                        Task {
                            defer { enabling = false }
                            await sources.setEnabled([source], true)
                            // A reload can change the owner while the settings write is suspended.
                            guard let current = row?.installed, !model.busy, !sources.isLoading,
                                  siteAction(key: key, installed: current) == .open,
                                  let enabled = sources.source(named: key) else {
                                enableError = sources.error ?? String(localized: "未能启用此网站，请重试。")
                                return
                            }
                            opened = SourceRoute(source: enabled)
                        }
                    }
                } label: {
                    if action == .open {
                        Label("打开 \(source.title)", systemImage: "arrow.up.right.square")
                    } else {
                        Label("启用并打开 \(source.title)", systemImage: "checkmark.circle")
                    }
                }
                .disabled(enabling)
                .accessibilityIdentifier("market.openSelectedSite")
                if let enableError { Text(enableError).foregroundStyle(.red) }
            }
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                if let row {
                    Section {
                        HStack(spacing: 16) {
                            ExtensionIcon(ecosystem: row.ecosystem, title: row.title, url: row.iconURL, size: 64)
                            VStack(alignment: .leading, spacing: 6) {
                                Text(row.title).font(.title3.bold())
                                Text(row.ecosystemTitle).font(.subheadline).foregroundStyle(.secondary)
                                if row.installed?.bundled == true { Label("随应用提供", systemImage: "shippingbox.fill").font(.caption).foregroundStyle(.secondary) }
                            }
                        }.padding(.vertical, 8)
                        LabeledContent("版本", value: row.installedVersion ?? row.version)
                        if !row.languageDescription.isEmpty { LabeledContent("语言", value: row.languageDescription) }
                        if row.isAdult { Label("成人内容", systemImage: "18.circle").foregroundStyle(.orange) }
                        if let available = row.available {
                            LabeledContent("仓库", value: available.repositoryTitle)
                                .accessibilityIdentifier("extension.repository")
                        }
                    }
                    if let key = preferredRuntimeKey, let installed = row.installed {
                        Section { siteButton(key: key, installed: installed) }
                    }
                    if let available = row.available, preferredRuntimeKey == nil || row.state != .installed {
                        Section {
                            if row.state == .update { LabeledContent("可更新至", value: available.version) }
                            installButton(row)
                        } footer: {
                            if let key = preferredRuntimeKey, row.installed == nil,
                               let site = available.sites.first(where: { $0.runtimeKey == key }),
                               showAdult || !MarketSiteSafety.isAdult(site, in: available, packageWarning: row.isAdult) {
                                Text("将安装整个插件，安装后可在这里打开 \(site.title)。")
                            }
                        }
                    }
                    if model.busy || model.error != nil || model.status != nil { Section { RepositoryStatusView(model: model) } }
                    let ids = Set(row.installed?.sourceIds ?? [])
                    let restrictToPublicSites = preferredRuntimeKey != nil && !showAdult
                    let provided = sources.sources.filter {
                        ids.contains($0.name) && $0.group == row.packageName &&
                            (!restrictToPublicSites || !$0.isAdult)
                    }
                    let sourceNames = if restrictToPublicSites, let package = row.available {
                        package.sites.filter { !MarketSiteSafety.isAdult($0, in: package, packageWarning: row.isAdult) }
                            .map(\.title)
                    } else {
                        row.sourceNames
                    }
                    if !provided.isEmpty {
                        // Installed extensions: switch each language / site on or off, as Android's source settings.
                        Section {
                            ForEach(provided.sorted { ($0.locale, $0.title) < ($1.locale, $1.title) }, id: \.name) {
                                SourceToggleRow(source: $0)
                            }
                        } header: {
                            SourceGroupHeader(title: String(localized: "来源"), members: provided)
                        } footer: {
                            Text("关闭的来源不会出现在浏览页；多语言扩展默认只开启系统语言的来源。")
                        }
                    } else if !sourceNames.isEmpty {
                        Section("包含的来源 · \(sourceNames.count)") {
                            ForEach(Array(sourceNames.enumerated()), id: \.offset) { _, name in
                                Label(name, systemImage: row.symbol)
                            }
                        }
                    }
                    if let installed = row.installed, !installed.bundled {
                        Section {
                            Button("卸载扩展", systemImage: "trash", role: .destructive) { confirmingUninstall = true }
                                .disabled(model.busy || enabling)
                                .accessibilityIdentifier("extension.uninstall")
                        } footer: { Text("卸载后，此扩展提供的来源将不可用；收藏和阅读记录会保留。") }
                    }
                    Section {
                        DisclosureGroup("扩展信息") {
                            if preferredRuntimeKey != nil, row.state == .installed, row.permitsInstallation {
                                installButton(row)
                            }
                            LabeledContent("包名") { Text(row.packageName).font(.caption.monospaced()).textSelection(.enabled) }
                            if let installed = row.installed {
                                LabeledContent("版本代码", value: String(installed.versionCode))
                                Text(installed.sha256).font(.caption2.monospaced()).textSelection(.enabled)
                            }
                        }
                    }
                } else { ContentUnavailableView("扩展已移除", systemImage: "shippingbox") }
            }.navigationTitle("扩展详情").navigationBarTitleDisplayMode(.inline)
                .navigationDestination(item: $opened) { route in
                    if let runtime = sources.runtime { SourceBrowseView(runtime: runtime, source: route.source) }
                }
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() }.accessibilityIdentifier("extension.close") } }
                .confirmationDialog("卸载此扩展？", isPresented: $confirmingUninstall, titleVisibility: .visible) {
                    if let installed = row?.installed {
                        Button("卸载", role: .destructive) {
                            Task { await model.uninstall(installed); if model.error == nil { dismiss() } }
                        }
                    }
                }
        }.presentationDetents([.large])
            .onAppear { model.clearMessage() }
    }
}

private struct PluginMarketSite: Identifiable {
    let id: String
    let title: String
    let locale: String
    let media: String
    let active: IosSource?
    let packages: [ExtensionSummary]
    let runtimeKeys: [String: String]
    let recommendation: MarketRecommendationEvidence?
    let isAdult: Bool
    var declaredIcon: URL? = nil

    static func catalog(_ sources: [IosSource], _ rows: [ExtensionSummary], showAdult: Bool) -> [Self] {
        let active = Dictionary(sources.filter { $0.kind != "local" && (showAdult || !$0.isAdult) }
            .map { ($0.name, $0) }, uniquingKeysWith: { first, _ in first })
        let owners = Dictionary(grouping: rows.filter { $0.installed != nil }, by: \.packageName)
        var entries = [String: Self]()
        var represented = Set<String>()
        for row in rows {
            guard let catalog = row.available else { continue }
            for site in catalog.sites {
                let type = site.contentType ?? (row.ecosystem == "ANIYOMI" ? "VIDEO" :
                    row.ecosystem == "TSUNDOKU" ? "NOVEL" : row.ecosystem == "MIHON" ? "MANGA" : "")
                let siteIsAdult = MarketSiteSafety.isAdult(site, in: catalog, packageWarning: row.isAdult)
                if !showAdult && siteIsAdult { continue }
                let media = type.replacingOccurrences(of: "HENTAI_", with: "", options: .anchored)
                let running = site.runtimeKey.flatMap { active[$0] }
                // A provider shadowed by a different JAR is installed, but is not safe to open as this provider.
                let owned = running.flatMap { source -> IosSource? in
                    guard row.installed != nil, source.group == row.packageName else { return nil }
                    return source
                }
                let candidate = URLComponents(string: site.homeURL)
                let publicHost = candidate.flatMap { url -> String? in
                    guard ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
                          url.user == nil, url.password == nil, let host = url.host, !host.isEmpty else { return nil }
                    return host.lowercased()
                }
                let key = publicHost.map { "host:\($0)|\(media)|\(site.locale)|\(candidate?.path ?? "")" }
                    ?? (owned.map { "runtime:\($0.name)" }
                        ?? "provider:\(row.id)|\(site.runtimeKey ?? site.title)|\(site.locale)|\(media)")
                let previous = entries[key]
                let providers = previous?.packages ?? []
                var runtimeKeys = previous?.runtimeKeys ?? [:]
                if let runtimeKey = site.runtimeKey { runtimeKeys[row.id] = runtimeKey }
                let recommendation = siteIsAdult ? nil : MarketRecommendationEvidence.match(homeURL: site.homeURL,
                    package: catalog, key: site.runtimeKey, media: media)
                entries[key] = Self(id: key, title: previous?.title ?? site.title,
                    locale: site.locale, media: media, active: previous?.active ?? owned,
                    packages: providers.contains(where: { $0.id == row.id }) ? providers : providers + [row],
                    runtimeKeys: runtimeKeys, recommendation: previous?.recommendation ?? recommendation,
                    isAdult: previous?.isAdult == true || siteIsAdult,
                    declaredIcon: previous?.declaredIcon ?? site.iconURL)
                if let owned { represented.insert(owned.name) }
            }
        }
        for source in active.values where !represented.contains(source.name) {
            let id = "runtime:\(source.name)"
            entries[id] = Self(id: id, title: source.title, locale: source.locale, media: source.mediaKind,
                               active: source, packages: (owners[source.group] ?? []).filter { $0.ecosystem == source.ecosystem },
                               runtimeKeys: [:], recommendation: nil, isAdult: source.isAdult)
        }
        return entries.values.sorted {
            let order = $0.title.localizedStandardCompare($1.title)
            return order == .orderedSame ? $0.id < $1.id : order == .orderedAscending
        }
    }

    var icon: (ecosystem: String, url: URL?) {
        let package = packages.first
        // A multi-source package icon is not a website icon. In particular, a JAR index may not ship an icon.
        let individualIcon = package.flatMap { row in
            row.ecosystem != "JAR" && row.available?.sites.count == 1 ? row.iconURL : nil
        }
        return (package?.ecosystem ?? active?.ecosystem ?? "", individualIcon)
    }
}

private struct PluginMarketContent: View {
    @EnvironmentObject private var sources: SourcesModel
    @EnvironmentObject private var model: RepositoriesModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage("sources.showAdult") private var showAdult = false
    @State private var catalog = [PluginMarketSite]()
    @State private var query = ""
    @State private var media = ""
    @State private var paused = false
    @State private var railVisible = false
    @State private var lastRandom: String?
    @State private var selected: PluginMarketSite?
    @State private var opened: SourceRoute?
    @FocusState private var searching: Bool
    let rows: [ExtensionSummary]
    let repositoriesEmpty: Bool
    let resuming: Bool
    let onAdd: () -> Void
    let onInspect: (ExtensionSummary, String?) -> Void

    private var visible: [PluginMarketSite] {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return catalog.filter {
            (media.isEmpty || $0.media == media) &&
            (text.isEmpty ? $0.active.map { !sources.isEnabled($0) } != false :
                $0.title.localizedCaseInsensitiveContains(text) || $0.locale.localizedCaseInsensitiveContains(text))
        }
    }

    private var featured: [PluginMarketSite] {
        let eligible = catalog.filter { site in
            guard site.recommendation != nil, (media.isEmpty || site.media == media),
                  !site.isAdult, site.active?.isAdult != true else { return false }
            if let active = site.active { return !sources.isEnabled(active) }
            // An installed, inactive provider belongs in management, not a discovery rail.
            return site.packages.contains { $0.installed == nil && $0.permitsInstallation }
        }
        return MarketRecommendationEvidence.ranked(eligible,
            language: Locale.preferredLanguages.first ?? "", id: \.id, locale: \.locale, evidence: \.recommendation)
    }

    var body: some View {
        List {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
                TextField("搜索网站", text: $query)
                    .focused($searching).submitLabel(.search).onSubmit { searching = false }
                    .accessibilityIdentifier("market.search")
                    .accessibilityAddTraits(.isSearchField)
                if !query.isEmpty {
                    Button("清除", systemImage: "xmark.circle.fill") { query = "" }
                        .labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 12).frame(minHeight: 40)
            .background(Color(uiColor: .secondarySystemBackground), in: .capsule)
            .listRowSeparator(.hidden)
            if model.error != nil || model.busy || model.status != nil {
                Section { RepositoryStatusView(model: model) }
            }
            if repositoriesEmpty && catalog.isEmpty && !model.isRefreshing {
                ContentUnavailableView {
                    Label("添加你的第一个仓库", systemImage: "globe")
                } description: {
                    Text("导入仓库后，就能查找其中的网站。不会自动安装扩展。")
                } actions: {
                    Button("粘贴仓库链接", action: onAdd).buttonStyle(.glassProminent)
                        .accessibilityIdentifier("repository.add")
                    Link("查找仓库", destination: URL(string: "https://skepsun.github.io/kototoro-repo-hub/")!)
                }
                .listRowBackground(Color.clear)
            } else {
                if query.isEmpty && !searching && !featured.isEmpty {
                    Section {
                        hero
                    }
                    .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                }
                let types = ["MANGA", "NOVEL", "VIDEO"].filter { value in catalog.contains { $0.media == value } }
                if types.count > 1 {
                    Picker("内容类型", selection: $media) {
                        Text("全部").tag("")
                        ForEach(types, id: \.self) { Text(SourcesView.kindName($0)).tag($0) }
                    }.pickerStyle(.segmented)
                    .listRowBackground(Color.clear)
                }
                if !visible.isEmpty {
                    Section("网站") {
                        ForEach(visible) { site in
                            Button { open(site) } label: {
                                HStack(spacing: 12) {
                                    ExtensionIcon(ecosystem: site.icon.ecosystem, title: site.title, url: site.icon.url,
                                                  declaredURL: site.declaredIcon, cachedSource: site.active)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(site.title).font(.headline)
                                        let text = [site.media.isEmpty ? "" : SourcesView.kindName(site.media),
                                                    site.locale.isEmpty ? "" : ExtensionLanguage.title(site.locale)]
                                            .filter { !$0.isEmpty }.joined(separator: " · ")
                                        if !text.isEmpty { Text(text).font(.caption).foregroundStyle(.secondary) }
                                        if let source = site.active, sources.isEnabled(source) {
                                            Text("已在内容源").font(.caption).foregroundStyle(.secondary)
                                        }
                                    }
                                    Spacer()
                                    action(site).font(.subheadline).foregroundStyle(Color.accentColor)
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain).accessibilityIdentifier("market.site.\(site.id)")
                        }
                    }
                } else if !query.isEmpty {
                    ContentUnavailableView.search(text: query)
                }
                if query.isEmpty && media.isEmpty {
                    let opaque = rows.filter { $0.available?.sites.isEmpty == true && $0.installed == nil && (showAdult || !$0.isAdult) }
                    if !opaque.isEmpty {
                        Section("安装后查看网站") {
                            ForEach(opaque) { row in
                                ExtensionRow(row: row, model: model) { onInspect(row, nil) }
                            }
                        }
                    }
                }
            }
        }
        .listStyle(.plain)
        .navigationDestination(item: $opened) { source in
            if let runtime = sources.runtime { SourceBrowseView(runtime: runtime, source: source.source) }
        }
        .confirmationDialog("选择版本", isPresented: Binding(
            get: { selected != nil }, set: { if !$0 { selected = nil } }
        ), titleVisibility: .visible, presenting: selected) { site in
            ForEach(site.packages) { row in
                Button("\(row.ecosystemTitle) · \(row.available?.repositoryTitle ?? row.title)") {
                    onInspect(row, site.runtimeKeys[row.id])
                }
            }
        } message: { site in
            Text(site.title)
        }
        .onAppear(perform: rebuild)
                .onReceive(model.$rows) { updated in rebuild(updated) }
        .onChange(of: sources.catalogRevision) { rebuild() }
        .onChange(of: showAdult) { rebuild() }
    }

    private func rebuild() { rebuild(rows) }

    private func rebuild(_ updatedRows: [ExtensionSummary]) {
        catalog = PluginMarketSite.catalog(sources.sources, updatedRows, showAdult: showAdult)
        if !media.isEmpty && !catalog.contains(where: { $0.media == media }) { media = "" }
    }

    private var hero: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("找网站").font(.largeTitle.bold())
                    Text("\(catalog.count) 个网站").font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer()
                HStack(spacing: 4) {
                    if !reduceMotion && !voiceOver && featured.count >= 9 {
                        Button { paused.toggle() } label: {
                            Image(systemName: paused ? "play.fill" : "pause.fill").frame(width: 44, height: 44)
                        }.accessibilityLabel(paused ? "继续动画" : "暂停动画")
                    }
                    Button {
                        let pool = featured.filter { $0.id != lastRandom }
                        if let next = (pool.isEmpty ? featured : pool).randomElement() {
                            lastRandom = next.id
                            open(next)
                        }
                    } label: {
                        Image(systemName: "shuffle").frame(width: 44, height: 44)
                    }.accessibilityLabel("随机发现")
                }.buttonStyle(.plain)
                    .background(.background, in: .capsule)
                    .overlay { Capsule().strokeBorder(.quaternary, lineWidth: 1).allowsHitTesting(false) }
            }.padding(.horizontal, 16)
            if featured.count >= 9 {
                ForEach(0..<3, id: \.self) { row in
                    let sites = featured.enumerated().filter { $0.offset % 3 == row }.map(\.element)
                    PluginMarketRail(sites: sites, right: row != 1,
                                     moving: resuming && railVisible && !paused && !reduceMotion && !voiceOver &&
                                        selected == nil && opened == nil && scenePhase == .active,
                                     staticLayout: reduceMotion || voiceOver, onOpen: open)
                }
            } else {
                PluginMarketRail(sites: featured, right: true, moving: false, staticLayout: true, onOpen: open)
            }
        }
        .onScrollVisibilityChange(threshold: 0.25) { railVisible = $0 }
    }

    @ViewBuilder private func action(_ site: PluginMarketSite) -> some View {
        if let source = site.active {
            Text(sources.isEnabled(source) ? "打开" : "启用")
        } else if site.packages.count > 1 {
            Label("选择版本", systemImage: "chevron.right").labelStyle(.titleAndIcon)
        } else if site.packages.first?.installed != nil {
            Text("查看插件")
        } else {
            Text("安装")
        }
    }

    private func open(_ site: PluginMarketSite) {
        if let source = site.active {
            if sources.isEnabled(source) { opened = SourceRoute(source: source) }
            else {
                Task {
                    await sources.setEnabled([source], true)
                    if sources.isEnabled(source) { opened = SourceRoute(source: source) }
                }
            }
        } else if site.packages.count == 1, let row = site.packages.first {
            onInspect(row, site.runtimeKeys[row.id])
        } else if !site.packages.isEmpty {
            selected = site
        }
    }
}

private struct PluginMarketRail: View {
    let sites: [PluginMarketSite]
    let right: Bool
    let moving: Bool
    let staticLayout: Bool
    let onOpen: (PluginMarketSite) -> Void
    @State private var width = CGFloat.zero
    @State private var offsetSeconds = 0.0
    @State private var startedAt: Date?

    var body: some View {
        Group {
            if staticLayout {
                ScrollView(.horizontal) { strip.padding(.horizontal, 16) }.scrollIndicators(.hidden)
            } else {
                TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !moving)) { context in
                    let time = offsetSeconds + (moving ? startedAt.map { context.date.timeIntervalSince($0) } ?? 0 : 0)
                    let phase = width > 0 ? CGFloat(max(0, time)) * 19 : 0
                    let position = width > 0 ? phase.truncatingRemainder(dividingBy: width) : 0
                    GeometryReader { viewport in
                        // Fill wide iPad viewports without guessing chip sizes. Repeated copies are only visual.
                        let copies = width > 0 ? max(2, Int(ceil(viewport.size.width / width)) + 1) : 2
                        HStack(spacing: 0) {
                            strip.padding(.trailing, 8).onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
                            ForEach(1..<copies, id: \.self) { _ in
                                strip.padding(.trailing, 8).accessibilityHidden(true)
                            }
                        }.fixedSize(horizontal: true, vertical: false)
                            .offset(x: right ? position - width : -position)
                    }
                }.frame(height: 44).clipped()
            }
        }
        .onChange(of: moving, initial: true) {
            let now = Date.now
            if moving { startedAt = now }
            else if let start = startedAt {
                offsetSeconds += max(0, now.timeIntervalSince(start))
                startedAt = nil
            }
        }
    }

    private var strip: some View {
        HStack(spacing: 8) {
            ForEach(sites) { site in
                Button { onOpen(site) } label: {
                    HStack(spacing: 6) {
                        ExtensionIcon(ecosystem: site.icon.ecosystem, title: site.title, size: 22,
                                      declaredURL: site.declaredIcon, cachedSource: site.active)
                        Text(site.title).font(.subheadline.weight(.medium)).lineLimit(1)
                    }.padding(.horizontal, 12).frame(minHeight: 40)
                        .background(.background, in: .capsule)
                        .overlay { Capsule().strokeBorder(.quaternary, lineWidth: 1).allowsHitTesting(false) }
                }.buttonStyle(.plain)
            }
        }.fixedSize(horizontal: true, vertical: false)
    }
}
