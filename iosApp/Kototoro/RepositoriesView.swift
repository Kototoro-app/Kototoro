import KototoroShared
import SwiftUI
import UniformTypeIdentifiers
import CryptoKit
import ImageIO

struct RepositoriesView: View {
    @Environment(RepositoriesModel.self) private var model
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    // The raw values remain the same for deep links and source-management entry points.
    private enum Page: Int, CaseIterable, Identifiable {
        case extensions = 0, sources = 2, repositories = 1
        var id: Self { self }
    }

    @State private var tab: Page
    @State private var query = ""
    /// [query] once typing pauses; the lists filter on this, so a keystroke does not refilter every page.
    @State private var appliedQuery = ""
    @State private var addingRepository = false
    @State private var incomingReview: RepositoryImportResult?
    @State private var importingFile = false
    @State private var stagedImport: RepositoryImportResult?
    @State private var installOffer: RepositoryImportResult?
    @State private var incomingHandled = false
    @State private var selection: ExtensionSelection?
    @State private var removingRepository: IosRepository?
    @AppStorage("extensions.filter.languages") private var storedLanguages = Data()
    @AppStorage("extensions.filter.ecosystem") private var ecosystem = ""
    @AppStorage("extensions.filter.scope") private var scope = ExtensionScope.all
    @AppStorage("sources.showAdult") private var showAdult = false
    @State private var removingSite: IosSource?
    let incoming: String?
    /// Opens the add sheet with this repository kind preselected (the browse tab's "add site" entry uses TVBOX).
    let addKind: String?

    @State private var sourceScope = 0
    @State private var collapsedSourceGroups: Set<String> = []
    @State private var collapsedSearchGroups: Set<String> = []
    init(incoming: String? = nil, addKind: String? = nil, startTab: Int = 0) {
        self.incoming = incoming; self.addKind = addKind
        _tab = State(initialValue: Page(rawValue: startTab) ?? .extensions)
    }

    private var filter: ExtensionFilter {
        ExtensionFilter(query: appliedQuery, ecosystem: ecosystem, languages: selectedLanguages,
                        scope: scope, showAdult: showAdult)
    }
    private var visibleRows: [ExtensionSummary] { model.rows.filter(filter.matches) }

    var body: some View {
        content
            .task(id: library.library == nil) {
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
                await model.load(preserveMessage: incoming != nil)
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
            .confirmationDialog("删除站点？", isPresented: Binding(get: { removingSite != nil },
                                                              set: { if !$0 { removingSite = nil } }),
                                titleVisibility: .visible, presenting: removingSite) { site in
                Button("删除“\(site.title)”", role: .destructive) { Task { await sources.delete(site) } }
            } message: { _ in
                Text("站点的收藏与阅读记录会保留，重新导入后可继续使用。")
            }
    }

    /// The selected list, sharing the existing search and filter state.
    private var content: some View {
        List {
            if tab != .repositories { filterSection(for: tab) }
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
            switch tab {
            case .extensions: extensionSections
            case .sources: sourceSections
            case .repositories: repositorySections
            }
        }
        .listStyle(.insetGrouped)
        .gesture(HorizontalSwipeGesture(canMove: canSwipe, onEnded: swipe))
        .navigationTitle("仓库与扩展")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .automatic),
                    prompt: tab == .extensions ? "搜索扩展、来源或语言" : tab == .sources ? "搜索来源" : "搜索仓库")
        .safeAreaBar(edge: .top, spacing: 0) {
            // The order is the usual path: install an extension, switch its sources on, then where they came from.
            // The page opens on the first one.
            Picker("管理内容", selection: $tab.animation()) {
                Text("扩展").tag(Page.extensions)
                Text("来源").tag(Page.sources)
                Text("仓库").tag(Page.repositories)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal).padding(.vertical, 6)
            .accessibilityIdentifier("repository.tabs")
        }
        .sensoryFeedback(.selection, trigger: tab)
        .sensoryFeedback(.selection, trigger: scope)
        .sensoryFeedback(.selection, trigger: sourceScope)
        .task(id: query) {
            // Clearing applies at once; typing waits for a pause.
            if !query.isEmpty {
                do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
            }
            appliedQuery = query
        }
        .onChange(of: appliedQuery) { collapsedSearchGroups.removeAll() }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu("添加", systemImage: "plus") {
                    Button("输入仓库或站点地址…", systemImage: "link.badge.plus") { addingRepository = true }
                        .accessibilityIdentifier("repository.add")
                    Button("从文件安装扩展…", systemImage: "doc.badge.plus") { importingFile = true }
                        .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                        .accessibilityIdentifier("repository.importFile")
                    Link(destination: URL(string: "https://skepsun.github.io/kototoro-repo-hub/")!) {
                        Label("在 Repo Hub 查找仓库", systemImage: "safari")
                    }
                }.disabled(library.library == nil || model.busy)
                    .accessibilityIdentifier("repository.actions")
            }
        }
        .sheet(isPresented: $addingRepository, onDismiss: {
            installOffer = stagedImport
            stagedImport = nil
            incomingReview = nil
        }) {
            AddRepositoryView(model: model, initialAddress: incoming ?? "", initialKind: addKind ?? RepositoryLink.automatic,
                              review: incomingReview) { result in
                stagedImport = result
                // A native site lives in the repository list; show it where the user just added it.
                if case .saved(let kind, _, _) = result, kind == "TVBOX" { tab = .repositories }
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

    /// Adjacent pages move with a horizontal swipe. The first page leaves the back swipe to the navigation
    /// controller, and the last one leaves left swipes to the repository rows' delete actions.
    private func canSwipe(_ forward: Bool) -> Bool {
        if tab == .extensions && !forward { return false }
        if tab == .repositories && forward { return false }
        guard let index = Page.allCases.firstIndex(of: tab) else { return false }
        return Page.allCases.indices.contains(index + (forward ? 1 : -1))
    }

    private func swipe(_ forward: Bool) {
        guard canSwipe(forward), let index = Page.allCases.firstIndex(of: tab) else { return }
        let next = index + (forward ? 1 : -1)
        withAnimation(.snappy) { tab = Page.allCases[next] }
    }

    private func filterSection(for page: Page) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 10) {
                if page == .extensions {
                    // “可安装” no longer has a chip of its own; an older saved value falls back to 全部.
                    Picker("扩展状态", selection: Binding(
                        get: { scope == .available ? .all : scope }, set: { scope = $0 }
                    )) {
                        Text(ExtensionScope.all.title).tag(ExtensionScope.all)
                        Text(ExtensionScope.installed.title).tag(ExtensionScope.installed)
                        Text(ExtensionScope.updates.title).tag(ExtensionScope.updates)
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("extension.scope")
                } else {
                    Picker("来源状态", selection: $sourceScope) {
                        Text("全部").tag(0); Text("已开启").tag(1); Text("已关闭").tag(2)
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("source.scope")
                }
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
                                .labelStyle(.titleAndIcon)
                                .lineLimit(1)
                        }.menuActionDismissBehavior(.disabled)
                            .buttonStyle(.glass).controlSize(.small)
                            .accessibilityLabel(String(localized: "筛选语言，当前") + (selectedLanguageTitles.isEmpty
                                ? String(localized: "全部语言") : selectedLanguageTitles.joined(separator: "、")))
                            .accessibilityIdentifier("extension.language")
                        if !selectedLanguages.isEmpty {
                            Button("重置") { setLanguages([]) }
                                .font(.subheadline).accessibilityIdentifier("extension.language.reset")
                        }
                        // Every filter sits in this one row. The type choice persists, so its chip names it and
                        // a clear button sits beside it: a narrowed list never looks like missing extensions.
                        typeMenu
                        if let selected = ExtensionEcosystem(rawValue: ecosystem) {
                            Button { ecosystem = "" } label: {
                                Image(systemName: "xmark.circle.fill")
                            }
                            .buttonStyle(.glass).controlSize(.small)
                            .accessibilityLabel("仅显示\(selected.title)，点按清除")
                            .accessibilityIdentifier("extension.ecosystem.clear")
                        }
                        Spacer(minLength: 0)
                    }
                }
                // A transparent inset-grouped row still clips its bottom corners.
                // Inset only the glass controls, keeping the segmented picker full width.
                .padding(.horizontal, 10)
                .padding(.bottom, 6)
            }
            .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
            .listRowBackground(Color.clear)
        }
    }

    /// Picks one extension type, each named with what it provides, plus the adult switch, which narrows the
    /// same lists.
    private var typeMenu: some View {
        Menu {
            Picker("类型", selection: $ecosystem) {
                Text("全部类型").tag("")
                ForEach(ExtensionEcosystem.allCases) { item in
                    Text(verbatim: "\(item.title) · \(item.description)").tag(item.rawValue)
                }
            }
            .pickerStyle(.inline)
            Toggle("显示成人内容", isOn: $showAdult)
        } label: {
            let kindTitle = ExtensionEcosystem(rawValue: ecosystem)?.title ?? String(localized: "全部类型")
            Label(showAdult ? kindTitle + " · " + String(localized: "含成人") : kindTitle,
                  systemImage: "square.stack")
                .labelStyle(.titleAndIcon)
                .lineLimit(1)
        }
        .menuActionDismissBehavior(.disabled)
        .buttonStyle(.glass).controlSize(.small)
        .accessibilityIdentifier("extension.filters")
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
    private func resetFilter() {
        query = ""
        ecosystem = ""
        scope = .all
        setLanguages([])
    }

    private struct PartitionedRows {
        var updates: [ExtensionSummary] = []
        var installed: [ExtensionSummary] = []
        var availableGroups: [String: [ExtensionSummary]] = [:]
        var availableLanguages: [String] = []

        init(_ rows: [ExtensionSummary]) {
            for row in rows {
                if row.state == .update {
                    updates.append(row)
                } else if row.installed != nil {
                    installed.append(row)
                } else {
                    let lang = row.isMultilingual ? "all" : (row.languages.first ?? "")
                    availableGroups[lang, default: []].append(row)
                }
            }
            availableLanguages = availableGroups.keys.sorted { ExtensionLanguage.title($0) < ExtensionLanguage.title($1) }
        }
    }

    @ViewBuilder private var extensionSections: some View {
        let rows = visibleRows
        let partitioned = PartitionedRows(rows)
        let updates = partitioned.updates
        let installed = partitioned.installed
        let availableGroups = partitioned.availableGroups
        let availableLanguages = partitioned.availableLanguages
        if model.isRefreshing {
            Section { ProgressView("正在检查仓库…").accessibilityIdentifier("repository.refreshing") }
        }
        if !model.repositoryErrors.isEmpty {
            Section {
                Label("\(model.repositoryErrors.count) 个仓库暂时无法刷新", systemImage: "exclamationmark.arrow.triangle.2.circlepath")
                    .font(.subheadline).foregroundStyle(.orange)
                Button("查看仓库") { tab = .repositories }
            }
        }
        if rows.isEmpty && !model.isRefreshing {
            Section {
                ContentUnavailableView {
                    Label(model.rows.isEmpty ? "发现更多内容" : "没有符合条件的扩展", systemImage: "shippingbox")
                } description: {
                    Text(model.rows.isEmpty ? "添加扩展仓库，获取漫画、小说和视频来源。" : "试试其他关键词，或调整语言与类型筛选。")
                } actions: {
                    if model.rows.isEmpty {
                        Button("添加仓库") { addingRepository = true }.buttonStyle(.glassProminent)
                    } else { Button("清除筛选") { resetFilter() }.buttonStyle(.glass) }
                }.listRowBackground(Color.clear)
            }
        }
        if let progress = model.batchProgress {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        ProgressView()
                            .controlSize(.small)
                        Text("正在批量更新 (\(progress.completed + 1)/\(progress.total))：\(progress.currentTitle)")
                            .font(.subheadline.weight(.medium))
                            .lineLimit(1)
                        Spacer()
                        Button("取消") { model.cancelBatchUpdate() }
                            .font(.caption)
                            .buttonStyle(.glass)
                            .controlSize(.small)
                    }
                    ProgressView(value: Double(progress.completed), total: Double(progress.total))
                        .tint(.orange)
                }
                .padding(.vertical, 4)
            }
        }
        if !updates.isEmpty {
            Section {
                ForEach(updates) { extensionRow($0) }
            } header: {
                HStack {
                    Label("可更新 · \(updates.count)", systemImage: "arrow.triangle.2.circlepath")
                        .foregroundStyle(.orange)
                    Spacer()
                    if model.batchProgress == nil {
                        Button {
                            Task { await model.updateAll() }
                        } label: {
                            Label("全部更新", systemImage: "arrow.triangle.2.circlepath.circle.fill")
                                .font(.caption.bold())
                        }
                        .buttonStyle(.glassProminent)
                        .tint(.orange)
                        .controlSize(.small)
                        .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                        .accessibilityIdentifier("extension.updateAll")
                    }
                }
            }
        }
        if !installed.isEmpty {
            Section("已安装 · \(installed.count)") { ForEach(installed) { extensionRow($0) } }
        }
        ForEach(availableLanguages, id: \.self) { language in
            let group = availableGroups[language] ?? []
            Section("\(ExtensionLanguage.title(language)) · \(group.count) 个可安装") {
                ForEach(group) { extensionRow($0) }
            }
        }
    }

    /// Every source with its switch, grouped by the extension or plugin providing it (native sites together),
    /// filtered by the same search, language, ecosystem and adult settings as the extension list.
    @ViewBuilder private var sourceSections: some View {
        let text = appliedQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        // Installed rows carry the readable title (repository name for plugins, whose host reply has none).
        let titles = Dictionary(model.rows.filter { $0.installed != nil }.map { ($0.packageName, $0.title) },
                                uniquingKeysWith: { first, _ in first })
        // The selected languages' codes, resolved once rather than per source.
        let wantedCodes = Set(selectedLanguages.map { SourceLanguage.code(of: $0) })
        let multilingual = String(localized: "多语言")
        // Swift snapshots of the catalog: a keystroke refilters thousands of sources without bridging each one.
        let visible = sources.catalog.filter { source in
            let key = source.ecosystemKey
            let languageMatches = selectedLanguages.isEmpty || source.kind == "video" ||
                wantedCodes.contains(source.languageCode) || source.languageTitle == multilingual
            let state = sources.isEnabled(source)
            return (ecosystem.isEmpty || key == ecosystem || (ecosystem == "JAR" && key == "JAR")) &&
                (showAdult || !source.isAdult) && languageMatches &&
                (sourceScope == 0 || (sourceScope == 1) == state) &&
                (text.isEmpty || source.matches(text) || source.languageTitle.localizedCaseInsensitiveContains(text))
        }
        SharedWebsiteSection(visible: visible.map(\.source))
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
            // Lower-cased once per source, not twice per comparison.
            let members = (groups[key] ?? []).map { (facts: $0, title: $0.title.lowercased()) }
                .sorted { ($0.facts.locale, $0.title) < ($1.facts.locale, $1.title) }
                .map(\.facts)
            // Search reveals matches without changing which groups were folded in the full list.
            let collapsed = text.isEmpty ? $collapsedSourceGroups : $collapsedSearchGroups
            let expanded = Binding(
                get: { !collapsed.wrappedValue.contains(key) },
                set: { open in
                    if open { collapsed.wrappedValue.remove(key) }
                    else { collapsed.wrappedValue.insert(key) }
                }
            )
            Section {
                if expanded.wrappedValue {
                    ForEach(members, id: \.name) { SourceToggleRow(source: $0.source) }
                }
            } header: {
                SourceGroupHeader(
                    title: key == "TVBOX" ? String(localized: "苹果 CMS / TVBox 站点") : titles[key] ?? key,
                    members: members.map(\.source),
                    enabledCount: members.reduce(0) { sources.isEnabled($1) ? $0 + 1 : $0 },
                    disclosure: (key, expanded)
                )
            }
        }
    }

    private func extensionRow(_ row: ExtensionSummary) -> some View {
        ExtensionRow(row: row, status: ExtensionRow.Status(model, row)) {
            selection = ExtensionSelection(id: row.id)
        } install: {
            Task { await model.install(row) }
        }
        .equatable()
    }

    @ViewBuilder private var repositorySections: some View {
        let query = appliedQuery.trimmingCharacters(in: .whitespacesAndNewlines)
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
                            } else if let count = model.extensionCount(repository) {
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
                        Button("移除仓库", systemImage: "trash", role: .destructive) { removingRepository = repository }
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
                // A row scrolled back into view shows its icon from memory at once instead of blanking first.
                if let remembered = (cachedSource.flatMap { SourceIconStore.shared.cached($0) })
                    ?? (declaredURL.flatMap { MarketIconLoader.shared.cached($0) })
                    ?? (url.flatMap { ExtensionIconLoader.cached($0) }) {
                    image = remembered
                    return
                }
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

    func cached(_ url: URL) -> UIImage? { memory.object(forKey: url as NSURL) }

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
    /// Decoded icons by URL: without it every row scrolled back into view read, hashed and decoded its file again.
    private static let memory: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 300
        return cache
    }()
    /// One load per icon however many rows (the list, a details sheet) ask for it at once.
    private static let requests = SharedRequests<String, UIImage?>()

    private static func memoryKey(_ url: URL, declared: Bool) -> String { "\(declared)|\(url.absoluteString)" }

    static func cached(_ url: URL, declared: Bool = false) -> UIImage? {
        memory.object(forKey: memoryKey(url, declared: declared) as NSString)
    }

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
        let key = memoryKey(url, declared: declared)
        if let image = memory.object(forKey: key as NSString) { return image }
        let loaded = try? await requests.value(for: key) {
            (try? await withReaderStorage { await loadOwned(url, declared: declared) }) ?? nil
        }
        guard let image = loaded ?? nil else { return nil }
        memory.setObject(image, forKey: key as NSString)
        return image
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

/// Built from values, not the model: observing `RepositoriesModel` redrew every visible row on each status line,
/// progress step or install of another package. `Equatable` over what the row draws lets SwiftUI skip the rest.
private struct ExtensionRow: View, Equatable {
    /// The model state a row shows.
    struct Status: Equatable {
        let busy: Bool
        /// A batch update is running and this row is not the package in progress.
        let waiting: Bool

        @MainActor init(_ model: RepositoriesModel, _ row: ExtensionSummary) {
            busy = model.busy
            waiting = model.batchProgress != nil && model.activeID != row.id
        }
    }

    let row: ExtensionSummary
    let status: Status
    let details: () -> Void
    let install: () -> Void

    nonisolated static func == (lhs: ExtensionRow, rhs: ExtensionRow) -> Bool {
        let a = lhs.row, b = rhs.row
        return lhs.status == rhs.status && a.id == b.id && a.state == b.state && a.title == b.title &&
            a.ecosystem == b.ecosystem && a.version == b.version && a.installedVersion == b.installedVersion &&
            a.available?.version == b.available?.version && (a.available == nil) == (b.available == nil) &&
            a.isAdult == b.isAdult && a.languages == b.languages && a.sourceNames.count == b.sourceNames.count &&
            a.iconURL == b.iconURL
    }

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
            } else if status.waiting && row.state == .update {
                Text("等待中")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 44, minHeight: 44)
            } else if row.state == .installed {
                Menu {
                    Button("查看详情", systemImage: "info.circle", action: details)
                    if row.permitsInstallation {
                        Button("重新安装", systemImage: "arrow.clockwise", action: install)
                            .disabled(status.busy || NativeSourceTransport.isFixtureRuntime)
                    }
                } label: {
                    // Says the state in words; the menu behind it holds the details and a reinstall.
                    Label("已安装", systemImage: "checkmark.circle.fill")
                        .labelStyle(.titleAndIcon)
                        .font(.caption)
                        .foregroundStyle(.green)
                        .lineLimit(1)
                        .fixedSize()
                        .frame(minWidth: 44, minHeight: 44)
                }
                    .accessibilityLabel("\(row.title)，已安装")
                    .accessibilityIdentifier("extension.install.\(row.packageName)")
            } else {
                Button(row.stateTitle, action: install)
                    .buttonStyle(.glass).controlSize(.small).frame(minHeight: 44)
                    .disabled(status.busy || NativeSourceTransport.isFixtureRuntime)
                    .accessibilityIdentifier("extension.install.\(row.packageName)")
            }
        }.padding(.vertical, 4).accessibilityElement(children: .contain)
            .accessibilityIdentifier("extension.row.\(row.id)")
    }
}

struct RepositoryStatusView: View {
    var model: RepositoriesModel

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
    var model: RepositoriesModel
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
    var model: RepositoriesModel
    let repository: IosRepository
    @State private var query = ""
    @State private var selection: ExtensionSelection?
    @State private var confirmingRemoval = false
    @Environment(\.dismiss) private var dismiss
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
                    ExtensionRow(row: row, status: ExtensionRow.Status(model, row)) {
                        selection = ExtensionSelection(id: row.id, repositoryID: repositoryID)
                    } install: {
                        Task { await model.install(row) }
                    }
                    .equatable()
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
            // Removal sits on the repository's own page, where people look for it, as well as behind the swipe.
            Section {
                Button("移除仓库", systemImage: "trash", role: .destructive) { confirmingRemoval = true }
                    .disabled(model.busy || model.isRefreshing)
                    .accessibilityIdentifier("repository.remove")
            } footer: {
                Text("已安装的扩展会保留。")
            }
        }.navigationTitle(repository.title).navigationBarTitleDisplayMode(.inline)
            .confirmationDialog("移除仓库？", isPresented: $confirmingRemoval, titleVisibility: .visible) {
                Button("移除仓库", role: .destructive) {
                    Task {
                        await model.remove(repository)
                        dismiss()
                    }
                }
            } message: {
                Text("移除“\(repository.title)”的仓库记录，已安装的扩展会保留。")
            }
            .searchable(text: $query, prompt: "搜索此仓库的扩展")
            .refreshable { await model.open(repository) }
            .sheet(item: $selection) {
                ExtensionDetailsView(model: model, extensionID: $0.id, repositoryID: $0.repositoryID)
            }
    }
}

private struct ExtensionDetailsView: View {
    var model: RepositoriesModel
    @Environment(SourcesModel.self) private var sources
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

/// Alternate view of the current filtered sources. No separate tab or bulk changes.
private struct SharedWebsiteSection: View {
    let visible: [IosSource]
    @Environment(RepositoriesModel.self) private var model
    @State private var expanded = false

    var body: some View {
        let groups = model.siteIndex.groups(visible) { source in
            let id = InstalledExtension.identity(ecosystem: source.ecosystem, package: source.group)
            return (InstalledSiteIndex.Provider(packageID: id, key: source.name), source.mediaKind)
        }
        if !groups.isEmpty {
            Section {
                DisclosureGroup(isExpanded: $expanded) {
                    ForEach(groups, id: \.0) { site, members in
                        DisclosureGroup {
                            ForEach(members, id: \.name) { source in
                                let ecosystem = ExtensionEcosystem(rawValue: source.ecosystem)?.title ?? source.ecosystem
                                SourceToggleRow(provider: ecosystem + " · " + source.group, source: source)
                            }
                        } label: {
                            VStack(alignment: .leading) {
                                Text(site.address).lineLimit(2)
                                Text(SourcesView.kindName(site.media)).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                } label: {
                    HStack {
                        Label("同一网站的多个来源", systemImage: "square.stack.3d.up")
                        Spacer()
                        Text(groups.count, format: .number).foregroundStyle(.secondary)
                    }
                }
                .accessibilityIdentifier("source.sharedSites")
            } footer: {
                Text("这些网站由多个扩展同时提供，通常只需开启其中一个，避免搜索结果重复。")
            }
        }
    }
}
