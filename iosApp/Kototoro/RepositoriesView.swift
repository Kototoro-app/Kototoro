import KototoroShared
import SwiftUI
import UniformTypeIdentifiers
import CryptoKit
import ImageIO

struct RepositoriesView: View {
    @Environment(RepositoriesModel.self) private var model
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    /// The tabs, in display order. Raw values stay those of the former pages for deep links and entry points; 2,
    /// the former per-source switches, opens 扩展, where each extension's sources are now switched.
    private enum Page: Int, CaseIterable, Identifiable {
        case sources = 3, extensions = 0, repositories = 1
        var id: Self { self }
        var title: LocalizedStringKey {
            switch self {
            case .sources: "来源"
            case .extensions: "扩展"
            case .repositories: "仓库"
            }
        }
        var name: String {
            switch self {
            case .sources: String(localized: "来源")
            case .extensions: String(localized: "扩展")
            case .repositories: String(localized: "仓库")
            }
        }
        var symbol: String {
            switch self {
            case .sources: "square.stack.3d.up"
            case .extensions: "puzzlepiece.extension"
            case .repositories: "shippingbox"
            }
        }
    }

    /// `startTab` of the 来源 tab, the installed sources (the browse home's “内容源” and search's “管理来源”).
    static let sourcesTab = Page.sources.rawValue

    @State private var tab: Page
    @State private var query = ""
    /// [query] once typing pauses; the lists filter on this, so a keystroke does not refilter every page.
    @State private var appliedQuery = ""
    @State private var addingRepository = false
    /// The add sheet's preselected kind when the 来源 tab's empty state opens it.
    @State private var addingKind: String?
    @State private var incomingReview: RepositoryImportResult?
    @State private var importingFile = false
    @State private var importingLegado = false
    @State private var stagedImport: RepositoryImportResult?
    @State private var installOffer: RepositoryImportResult?
    @State private var incomingHandled = false
    @State private var selection: ExtensionSelection?
    @State private var removingRepository: IosRepository?
    @State private var uninstalling: InstalledExtension?
    @AppStorage("extensions.filter.languages") private var storedLanguages = Data()
    @AppStorage("extensions.filter.ecosystem") private var storedEcosystems = ""
    /// Stored as chosen; read through [scope], since a page left on the former 更新 segment shows 全部.
    @AppStorage("extensions.filter.scope") private var storedScope = ExtensionScope.all
    @AppStorage("sources.showAdult") private var showAdult = false
    @State private var removingSite: IosSource?
    @State private var showingLNReader = false
    @State private var showingMissingSources = false
    /// 扩展's selection mode: the providers picked for switching all their shown sources on or off at once.
    @State private var selectingExtensions = false
    @State private var selectedGroups: Set<String> = []
    /// A batch switch from the selection bar is being written; the bar's actions wait for it.
    @State private var switchingSelection = false
    let incoming: String?
    /// Opens the add sheet with this repository kind preselected (the browse tab's "add site" entry uses TVBOX).
    let addKind: String?

    /// 全部 · 已开启 · 已关闭 for the sources inside the 扩展 tab's groups.
    @State private var sourceScope = 0
    /// Groups opened in the full list; every group starts folded.
    @State private var expandedGroups: Set<String> = []
    /// Groups folded while searching; matches start open so they can be switched at once.
    @State private var collapsedSearchGroups: Set<String> = []
    /// Whether 扩展 or 仓库 has fetched the repositories in this page's lifetime.
    @State private var managementLoaded = false
    /// Set when an action started on 来源 moves to the tab that shows its progress and result, which the
    /// repositories' first fetch must then keep.
    @State private var keepsResult = false
    @AppStorage("sources.layout") private var sourceLayout = SourceListLayout.list
    @AppStorage("extensions.sourceQualityOrder") private var sourceSort = SourceSort.manual
    /// The list's width, measured once at the list and not by its rows; picks the grouped sources' columns.
    @State private var listWidth: CGFloat = 0
    /// The page's width, for whether the tabs' names fit in the bar.
    @State private var pageWidth: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    init(incoming: String? = nil, addKind: String? = nil, startTab: Int = 0) {
        self.incoming = incoming; self.addKind = addKind
        _tab = State(initialValue: Page(rawValue: startTab) ?? .extensions)
    }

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
                // 来源 lists installed sources only; the repositories are fetched when a tab that lists them opens.
                if incoming != nil || tab != .sources { await loadManagement(preserveMessage: incoming != nil) }
            }
            .onChange(of: tab) { _, page in
                if page != .extensions { endSelection() }
                // Not tied to the tab: switching on before the repositories arrive must not cancel the fetch.
                if page != .sources && !managementLoaded { Task { await loadManagement(preserveMessage: keepsResult) } }
            }
            .onChange(of: model.busy) { _, busy in
                // The first fetch a busy model skipped, once the work is done, if a tab that lists repositories is
                // still showing (来源 fetches when one opens). The work's result stays on screen.
                if !busy && tab != .sources && !managementLoaded { Task { await loadManagement(preserveMessage: true) } }
            }
            .refreshable {
                if tab == .sources { await sources.load() } else { await model.load() }
            }
            .onAppear { if addKind != nil && !addingRepository && model.status == nil { addingRepository = true } }
            .confirmationDialog("移除仓库？", isPresented: Binding(
                get: { removingRepository != nil }, set: { if !$0 { removingRepository = nil } }
            ), titleVisibility: .visible, presenting: removingRepository) { repository in
                Button("移除仓库", role: .destructive) { Task { await model.remove(repository) } }
            } message: { repository in
                Text("移除“\(repository.title)”的仓库记录，已安装的扩展会保留。")
            }
            .extensionUninstallDialog($uninstalling, model: model)
            .navigationDestination(isPresented: $showingLNReader) { LNReaderPluginsView(sources: sources) }
            .navigationDestination(isPresented: $showingMissingSources) { MissingSourcesView() }
            .confirmationDialog("删除站点？", isPresented: Binding(get: { removingSite != nil },
                                                              set: { if !$0 { removingSite = nil } }),
                                titleVisibility: .visible, presenting: removingSite) { site in
                Button("删除“\(site.title)”", role: .destructive) { Task { await sources.delete(site) } }
            } message: { _ in
                Text("站点的收藏与阅读记录会保留，重新导入后可继续使用。")
            }
    }

    /// The selected tab's list under one search field. The tab's own list is the page's only scroll view, which
    /// the search drawer under the title follows as it scrolls.
    private var content: some View {
        ZStack {
            if tab == .sources {
                SourceCatalogContent(library: library, model: sources, appliedQuery: appliedQuery,
                                     manage: showSwitchedOffSources, add: {
                    addingKind = NativeSourceTransport.isAvailable ? nil : "TVBOX"
                    addingRepository = true
                })
            } else {
                managementList
            }
        }
        .gesture(HorizontalSwipeGesture(edgeInset: 24, canMove: canSwipe, onEnded: swipe))
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { pageWidth = $0 }
        .navigationTitle("内容源")
        .navigationBarTitleDisplayMode(.inline)
        // On every tab alike, so a subtitle (incognito) does not move the tabs when another tab opens.
        .incognitoNavigationSubtitle()
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .automatic),
                    prompt: tab == .sources ? "搜索源" : tab == .extensions ? "搜索扩展、来源或语言" : "搜索仓库")
        // The tabs stay in the bar while searching, so a query can be carried to another tab.
        .searchPresentationToolbarBehavior(.avoidHidingContent)
        .sensoryFeedback(.selection, trigger: tab)
        .sensoryFeedback(.selection, trigger: scope)
        .sensoryFeedback(.selection, trigger: sourceScope)
        // 已开启 and 已关闭 narrow installed sources, which 可安装 does not list: choosing one clears the other.
        .onChange(of: scope) { _, value in
            if value == .available {
                sourceScope = 0
                // 可安装 lists nothing to switch.
                endSelection()
            }
        }
        .onChange(of: sourceScope) { _, value in
            if value != 0 && scope == .available { scope = .all }
        }
        .task(id: query) {
            // Clearing applies at once; typing waits for a pause.
            if !query.isEmpty {
                do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
            }
            appliedQuery = query
        }
        .onChange(of: appliedQuery) { collapsedSearchGroups.removeAll() }
        .toolbar {
            // The tabs sit in the navigation bar itself (as Phone's Recents does). A bar below it was laid out
            // against the safe area that the search drawer changes while it tucks away, so a short scroll that
            // folded the drawer moved the tabs back and forth with it.
            // Leading, after back: in the bar's middle they centered only where the trailing buttons left room, so
            // they stood elsewhere on 仓库 than on 来源 and 扩展.
            ToolbarItem(placement: .topBarLeading) { tabPicker }
                .sharedBackgroundVisibility(.hidden)
            // The tabs name the page; the title stays the bar's name (VoiceOver, the back menu) without taking the
            // room the tabs' names need.
            ToolbarItem(placement: .principal) { Color.clear.frame(width: 1, height: 1).accessibilityHidden(true) }
            ToolbarItem(placement: .topBarTrailing) { addMenu }
            // Every tab has add and one tab button on the trailing side (来源 keeps its display menu), so the tabs keep
            // their names.
            if tab == .extensions && selectingExtensions {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { endSelection() }.accessibilityIdentifier("extension.select.done")
                }
            } else if tab == .extensions {
                ToolbarItem(placement: .topBarTrailing) { extensionFilterMenu }
            } else if tab == .repositories {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("检查更新", systemImage: "arrow.clockwise") { Task { await model.checkForUpdates() } }
                        .disabled(library.library == nil || model.busy || model.isRefreshing)
                        .accessibilityIdentifier("repository.refreshAll")
                }
            }
        }
        .sheet(isPresented: $addingRepository, onDismiss: {
            installOffer = stagedImport
            stagedImport = nil
            incomingReview = nil
            addingKind = nil
        }) {
            AddRepositoryView(model: model, initialAddress: incoming ?? "",
                              initialKind: addingKind ?? addKind ?? RepositoryLink.automatic,
                              review: incomingReview) { result in
                stagedImport = result
                // A native site lives in the repository list; show it where the user just added it. Another
                // repository or a plugin link continues on 扩展, with its status and the offer to install.
                if case .saved(let kind, _, _) = result, kind == "TVBOX" {
                    keepsResult = true
                    tab = .repositories
                } else {
                    showResult()
                }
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
        .sheet(isPresented: $importingLegado) { LegadoImportView() }
        .fileImporter(isPresented: $importingFile,
                      allowedContentTypes: [UTType(filenameExtension: "apk") ?? .data,
                                            UTType(filenameExtension: "jar") ?? .archive,
                                            UTType(filenameExtension: "cs3") ?? .archive, .archive, .data]) { result in
            switch result {
            case .success(let url):
                showResult()
                Task { await model.installFile(url) }
            case .failure(let error):
                // Closing the picker is not a failure to show, nor a reason to change tabs.
                if (error as? CocoaError)?.code == .userCancelled { return }
                showResult()
                model.reportError(error.localizedDescription)
            }
        }
    }

    private func loadManagement(preserveMessage: Bool = false) async {
        // Loading skips a busy model (an install started with the switch, or a link being read): the first fetch
        // waits for `busy` to clear, see the `.onChange(of: model.busy)` in `body`.
        guard !managementLoaded, library.library != nil, !model.busy else { return }
        managementLoaded = true
        await model.load(preserveMessage: preserveMessage)
    }

    /// The add menu and its sheets are on 来源 too, whose list has no room for an install's progress, failure or
    /// result: an action started there continues on 扩展, which shows them.
    private func showResult() {
        guard tab == .sources else { return }
        keepsResult = true
        withAnimation(.snappy) { tab = .extensions }
    }

    /// Where a switched-off source is turned back on: 扩展, narrowed to switched-off sources. Every other narrowing
    /// (a search, 可更新, a type or language) goes, so none of them hides the source that was counted.
    private func showSwitchedOffSources() {
        query = ""
        appliedQuery = ""
        storedEcosystems = ""
        setLanguages([])
        if scope == .available { scope = .all }
        sourceScope = 2
        withAnimation(.snappy) { tab = .extensions }
    }

    /// 扩展 and 仓库 share one list, as before the tabs moved into the bar.
    private var managementList: some View {
        // Filtered and sorted once for this pass: 扩展's sections and the selection bar both read them.
        let groups = tab == .extensions && scope != .available
            ? visibleProviderGroups(languages: selectedLanguages,
                                    text: appliedQuery.trimmingCharacters(in: .whitespacesAndNewlines))
            : []
        let selectable = groups.filter { !$0.members.isEmpty }
        return List {
            if tab == .extensions { extensionFilterSection }
            if NativeSourceTransport.isFixtureRuntime {
                Section {
                    Label(NativeSourceTransport.fixtureInstallationMessage, systemImage: "info.circle")
                        .font(.footnote).foregroundStyle(.secondary)
                        .accessibilityIdentifier("repository.fixtureRuntime")
                }
            }
            if model.error != nil || model.status != nil || model.busy {
                Section { statusRow }
            }
            if tab == .repositories { repositorySections } else { extensionSections(groups) }
        }
        .listStyle(.insetGrouped)
        .headerProminence(.increased)
        // The filters, a result line and the installed heading are short sections of their own: the default gaps
        // and top margin pushed the first extension halfway down the screen.
        .listSectionSpacing(8)
        .contentMargins(.top, 8, for: .scrollContent)
        // The installed heading and the result line are text lines, not full-height rows.
        .environment(\.defaultMinListRowHeight, 28)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { listWidth = $0 }
        .safeAreaInset(edge: .bottom) {
            if tab == .extensions && selectingExtensions { selectionBar(selectable) }
        }
        // Only what is shown stays picked: a search, filter or reload that hides a provider drops it, so the bar
        // never switches sources the user cannot see.
        .onChange(of: Set(selectable.map(\.key))) { _, shown in selectedGroups.formIntersection(shown) }
    }

    /// Errors and work in progress keep a card; a finished result is one dismissible line on the page itself.
    @ViewBuilder private var statusRow: some View {
        if model.error != nil || model.busy {
            RepositoryStatusView(model: model)
        } else {
            HStack(spacing: 8) {
                RepositoryStatusView(model: model).frame(maxWidth: .infinity, alignment: .leading)
                Button("关闭", systemImage: "xmark") { withAnimation { model.clearMessage() } }
                    .labelStyle(.iconOnly)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .buttonStyle(.borderless)
                    .accessibilityIdentifier("repository.status.dismiss")
            }
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 0, leading: 10, bottom: 0, trailing: 10))
        }
    }

    /// The page's tabs: named where the bar has room for them (beside back and the two trailing buttons that
    /// every tab has), else as symbols that keep the names for VoiceOver, as with a larger text size or a longer
    /// language.
    @ViewBuilder private var tabPicker: some View {
        if tabNamesFit {
            tabSegments { Text($0.title) }
        } else {
            tabSegments { page in Image(systemName: page.symbol).accessibilityLabel(Text(page.title)) }
        }
    }

    /// A leading bar item is offered less than the bar's free width, so `ViewThatFits` would always pick the symbols;
    /// the names are measured against the page's width instead. Segments share the widest name's width.
    private var tabNamesFit: Bool {
        guard pageWidth > 0 else { return dynamicTypeSize <= .xLarge }
        let size = UIFont.preferredFont(forTextStyle: .subheadline).pointSize
        let font = UIFont.systemFont(ofSize: size, weight: .semibold)
        let widest = Page.allCases.map { page in
            ceil((page.name as NSString).size(withAttributes: [.font: font]).width)
        }.max() ?? 0
        // Back, the trailing add and tab buttons, the bar's margins and the gaps between them.
        let room = pageWidth - 212
        return CGFloat(Page.allCases.count) * (widest + 20) <= room
    }

    private func tabSegments<Segment: View>(@ViewBuilder _ label: @escaping (Page) -> Segment) -> some View {
        Picker("管理内容", selection: $tab.animation()) {
            ForEach(Page.allCases) { page in
                label(page).tag(page)
            }
        }
        .pickerStyle(.segmented)
        .fixedSize()
        .accessibilityIdentifier("repository.tabs")
    }

    private var addMenu: some View {
        let missing = library.missingSources.count
        return Menu {
            // Not a card on the page: the library's own notice already flags missing sources where they matter.
            if missing > 0 {
                Section {
                    Button("补齐缺失来源（\(missing)）", systemImage: "shippingbox.and.arrow.backward") {
                        showingMissingSources = true
                    }
                    .accessibilityIdentifier("repository.recovery")
                }
            }
            Button("输入仓库或站点地址…", systemImage: "link.badge.plus") { addingRepository = true }
                .accessibilityIdentifier("repository.add")
            Button("从文件安装扩展…", systemImage: "doc.badge.plus") { importingFile = true }
                .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                .accessibilityIdentifier("repository.importFile")
            if sources.legadoSources != nil {
                Button("导入阅读（Legado）书源…", systemImage: "books.vertical") { importingLegado = true }
                    .accessibilityIdentifier("repository.importLegado")
            }
            Button("LNReader 小说插件…", systemImage: "books.vertical") { showingLNReader = true }
                .accessibilityIdentifier("repository.lnreader")
            Link(destination: URL(string: "https://skepsun.github.io/kototoro-repo-hub/")!) {
                Label("在 Repo Hub 查找仓库", systemImage: "safari")
            }
        } label: {
            Label {
                Text("添加")
            } icon: {
                Image(systemName: "plus").overlay(alignment: .topTrailing) {
                    if missing > 0 {
                        Circle().fill(.orange).frame(width: 7, height: 7).offset(x: 4, y: -3)
                            .accessibilityHidden(true)
                    }
                }
            }
        }
        // In the label: a bar item does not pass a value on to VoiceOver.
        .accessibilityLabel(missing > 0 ? Text("添加，\(missing) 个来源缺失") : Text("添加"))
        .disabled(library.library == nil || model.busy)
            .accessibilityIdentifier("repository.actions")
    }

    /// Adjacent pages move with a horizontal swipe, besides the bar's tabs on every page:
    /// - 来源 swipes on to 扩展 in its grid; its list keeps horizontal swipes for the rows' pin and close actions.
    ///   A swipe back on 来源 is the navigation's, leaving the page.
    /// - 扩展 swipes both ways; a swipe from the leading edge still goes back (see `edgeInset`).
    /// - 仓库 swipes back only, leaving left swipes to its rows' delete actions.
    private func canSwipe(_ forward: Bool) -> Bool {
        if tab == .sources { return forward && sourceLayout == .grid }
        if tab == .repositories && forward { return false }
        guard let index = Page.allCases.firstIndex(of: tab) else { return false }
        return Page.allCases.indices.contains(index + (forward ? 1 : -1))
    }

    private func swipe(_ forward: Bool) {
        guard canSwipe(forward), let index = Page.allCases.firstIndex(of: tab) else { return }
        let next = index + (forward ? 1 : -1)
        withAnimation(.snappy) { tab = Page.allCases[next] }
    }

    /// Kept on the list: the status switch. Type, languages, source state and adult entries sit in the bar's
    /// filter menu; while any of them narrows the list, a chip here names them and removes them with one tap.
    /// Updates have no segment of their own: 全部 lists them in their own section first.
    private var extensionFilterSection: some View {
        Section {
            VStack(alignment: .leading, spacing: 8) {
                // 可安装 lists what is not installed yet, ahead of the installed groups that 全部 shows first.
                Picker("扩展状态", selection: Binding(get: { scope }, set: { scope = $0 })) {
                    ForEach([ExtensionScope.all, .available, .installed]) { item in
                        Text(item.title).tag(item)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("extension.scope")
                let active = activeFilterTitles
                if !active.isEmpty {
                    Button(action: clearExtensionFilters) {
                        HStack(spacing: 4) {
                            Text(verbatim: active.joined(separator: " · ")).lineLimit(1)
                            Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                        }
                        .font(.footnote)
                        .padding(.leading, 10).padding(.trailing, 6).padding(.vertical, 5)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                        .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(String(localized: "筛选：\(ListFormatter.localizedString(byJoining: active))"))
                    .accessibilityHint("清除筛选")
                    .accessibilityIdentifier("extension.filters.clear")
                }
            }
            .padding(.bottom, 2)
            .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
            .listRowBackground(Color.clear)
        }
    }

    /// The status the lists use. 更新 was a segment before; a page left on it shows 全部, whose first section is the
    /// updates, from the first frame on.
    private var scope: ExtensionScope {
        get { storedScope == .updates ? .all : storedScope }
        nonmutating set { storedScope = newValue }
    }

    /// The narrowing filters in effect, named as the menu names them.
    private var activeFilterTitles: [String] {
        var titles: [String] = []
        titles += ExtensionEcosystem.allCases.filter { selectedEcosystems.contains($0.rawValue) }.map(\.title)
        if !selectedLanguages.isEmpty { titles.append(languageSelectionTitle) }
        if sourceScope == 1 { titles.append(String(localized: "已开启")) }
        if sourceScope == 2 { titles.append(String(localized: "已关闭")) }
        return titles
    }

    private func clearExtensionFilters() {
        storedEcosystems = ""
        setLanguages([])
        sourceScope = 0
    }

    /// Type, languages, the state of the grouped sources and adult entries, which narrow (or widen) the same lists.
    /// The multiple-choice groups (adult entries, types, languages) are inline sections whose rows keep the menu
    /// open, so several can be picked in one go. They are not submenus: a choice re-renders the page, and the system
    /// then replaces an open submenu, which closes the whole menu (or drops back to its parent) after every tap.
    /// The single choice of source state stays a submenu that closes once picked.
    private var extensionFilterMenu: some View {
        Menu {
            // Always present, so choosing the first filter does not change the menu's structure.
            Button("清除筛选", systemImage: "arrow.counterclockwise") { clearExtensionFilters() }
                .disabled(activeFilterTitles.isEmpty)
                .accessibilityIdentifier("extension.filters.reset")
            Picker("来源状态", systemImage: "switch.2", selection: $sourceScope) {
                Text("全部").tag(0); Text("已开启").tag(1); Text("已关闭").tag(2)
            }
            .pickerStyle(.menu)
            .accessibilityIdentifier("source.scope")
            Picker("来源排序", systemImage: "arrow.up.arrow.down", selection: $sourceSort) {
                Text(String(localized: "默认")).tag(SourceSort.manual)
                ForEach(SourceSort.allCases.filter(\.isQuality)) { Text($0.title).tag($0) }
            }
            .pickerStyle(.menu)
            .accessibilityIdentifier("extension.sourceSort")
            Toggle("显示成人内容", isOn: $showAdult)
                .menuActionDismissBehavior(.disabled)
            Section("类型（可多选）") {
                ForEach(ExtensionEcosystem.allCases) { item in
                    Toggle(isOn: ecosystemBinding(item)) {
                        Text(verbatim: "\(item.title) · \(item.description)")
                    }
                    .menuActionDismissBehavior(.disabled)
                    .accessibilityIdentifier("extension.type.option.\(item.rawValue)")
                }
            }
            if !languages.isEmpty {
                Section("语言（可多选，匹配任一种语言）") {
                    ForEach(languages, id: \.self) { code in
                        Toggle(ExtensionLanguage.title(code), isOn: languageBinding(code))
                            .menuActionDismissBehavior(.disabled)
                            .accessibilityIdentifier("extension.language.option.\(code)")
                    }
                }
            }
        } label: {
            // One image whatever the filters: a changed label replaces the bar button, which closes its open menu after
            // each choice. The bar button's badge counts the filters and the row under the status switch names them.
            Label("筛选", systemImage: "line.3.horizontal.decrease")
        }
        .badge(activeFilterTitles.count)
        .accessibilityValue(ListFormatter.localizedString(byJoining: activeFilterTitles))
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
                        showResult()
                        Task { await model.installDirectJar(url) }
                    }.buttonStyle(.borderedProminent)
                case .saved(_, let key?, let ids):
                    ForEach((model.repositoryRows[key] ?? []).filter { ids.contains($0.id) }) { row in
                        Button("安装 \(row.title)") {
                            installOffer = nil
                            showResult()
                            Task { await model.install(row) }
                        }.buttonStyle(.borderedProminent)
                    }
                default: EmptyView()
                }
                // Native confirmation dialogs may hide the cancel action in an iOS popover.
                Button("稍后") { installOffer = nil }.buttonStyle(.bordered)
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

    private var selectedEcosystems: Set<String> {
        SourceFilterOption.decode(storedEcosystems)
    }

    private func ecosystemBinding(_ item: ExtensionEcosystem) -> Binding<Bool> {
        Binding(get: { selectedEcosystems.contains(item.rawValue) }, set: { selected in
            var values = selectedEcosystems
            if selected { values.insert(item.rawValue) }
            else { values.remove(item.rawValue) }
            storedEcosystems = SourceFilterOption.encode(values)
        })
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
        storedEcosystems = ""
        scope = .all
        sourceScope = 0
        setLanguages([])
    }

    private struct PartitionedRows {
        var updates: [ExtensionSummary] = []
        var availableGroups: [String: [ExtensionSummary]] = [:]
        var availableLanguages: [String] = []

        init(_ rows: [ExtensionSummary]) {
            for row in rows {
                if row.state == .update {
                    updates.append(row)
                } else if row.installed == nil {
                    let lang = row.isMultilingual ? "all" : (row.languages.first ?? "")
                    availableGroups[lang, default: []].append(row)
                }
            }
            availableLanguages = availableGroups.keys.sorted { ExtensionLanguage.title($0) < ExtensionLanguage.title($1) }
        }
    }

    /// The sources one extension or plugin provides (native sites together, other sources by ecosystem), with the
    /// installed package's own row when there is one.
    struct ProviderGroup {
        let key: String
        let title: String
        let row: ExtensionSummary?
        let members: [SourceFacts]
        let isCollapsible: Bool
    }

    /// Every source, so sites and sources without a package keep their switches, grouped by provider and filtered
    /// by the same search, type, language, state and adult settings as the extensions. An installed package that has
    /// no source to show here (not loaded, or all of them filtered out) keeps a group of its own, so it stays
    /// reachable. A static function of its inputs, so the rules can be checked away from the view.
    static func providerGroups(catalog: [SourceFacts], rows: [ExtensionSummary], text: String, ecosystems: Set<String>,
                               languages: Set<String>, showAdult: Bool, sourceScope: Int,
                               isEnabled: (SourceFacts) -> Bool) -> [ProviderGroup] {
        // Ecosystem and package together, as the runtime identifies a package: equal package names from two
        // ecosystems are two groups. Installed rows carry the readable title (repository name for plugins).
        var installed: [String: ExtensionSummary] = [:]
        for row in rows where row.installed != nil {
            let id = InstalledExtension.identity(ecosystem: row.ecosystem, package: row.packageName)
            if installed[id] == nil { installed[id] = row }
        }
        // The selected languages' codes, resolved once rather than per source.
        let wantedCodes = Set(languages.map { SourceLanguage.code(of: $0) })
        let multilingual = String(localized: "多语言")
        let sites = String(localized: "苹果 CMS / TVBox 站点")
        let books = String(localized: "阅读（Legado）书源")
        // The package's type, language and adult filters. The search is matched against its name below: its source
        // names would open a whole package of hundreds of sources for one of them.
        let rowFilter = ExtensionFilter(ecosystems: ecosystems, languages: languages, scope: .all, showAdult: showAdult)
        // Swift snapshots of the catalog: a keystroke refilters thousands of sources without bridging each one.
        // Sources without a package (sites, older hosts) group by ecosystem under a key no package can have.
        let byProvider = Dictionary(grouping: catalog) { source in
            source.kind == "video" ? "TVBOX"
                : InstalledExtension.identity(ecosystem: source.ecosystem, package: source.group)
        }
        func names(_ title: String, _ row: ExtensionSummary?) -> Bool {
            !text.isEmpty && ([title] + (row.map { [$0.title, $0.packageName] } ?? []))
                .contains { $0.localizedCaseInsensitiveContains(text) }
        }
        var groups: [ProviderGroup] = []
        for (key, all) in byProvider {
            let row = installed[key]
            let first = all[0]
            let title = key == "TVBOX" ? sites : row?.title ?? (first.group.isEmpty
                ? (first.ecosystem == "LEGADO" ? books
                    : ExtensionEcosystem(rawValue: first.ecosystem)?.title
                        ?? SourcesModel.ecosystems.first { $0.id == first.ecosystem }?.title ?? first.ecosystem)
                : first.group)
            // A search naming the extension shows all of its sources.
            let named = names(title, row)
            let members = all.filter { source in
                let languageMatches = languages.isEmpty || source.kind == "video" ||
                    wantedCodes.contains(source.languageCode) || source.languageTitle == multilingual
                return (ecosystems.isEmpty || ecosystems.contains(source.ecosystemKey)) && (showAdult || !source.isAdult) &&
                    languageMatches && (sourceScope == 0 || (sourceScope == 1) == isEnabled(source)) &&
                    (text.isEmpty || named || source.matches(text) || source.languageTitle.localizedCaseInsensitiveContains(text))
            }
            if members.isEmpty { continue }
            // Lower-cased once per source, not twice per comparison.
            let sorted = members.map { (facts: $0, title: $0.title.lowercased()) }
                .sorted { ($0.facts.locale, $0.title) < ($1.facts.locale, $1.title) }
                .map(\.facts)
            // A filter can leave one visible source in a multi-source package.
            groups.append(ProviderGroup(key: key, title: title, row: row, members: sorted,
                                        isCollapsible: row == nil || all.count > 1))
        }
        // An installed package with nothing shown above: its sources not loaded, or all hidden (adult ones while
        // adult content is off). Its row stays, unless the sources are narrowed by state or it is listed in 可更新.
        if sourceScope == 0 {
            let shown = Set(groups.map(\.key))
            for (key, row) in installed where !shown.contains(key) && row.state != .update && rowFilter.matches(row) &&
                (text.isEmpty || names(row.title, row)) {
                groups.append(ProviderGroup(key: key, title: row.title, row: row, members: [], isCollapsible: false))
            }
        }
        return groups.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }

    /// Whether [key]'s group shows its rows: folded by default in the full list, open by default while searching.
    private func isExpanded(_ key: String, searching: Bool) -> Bool {
        searching ? !collapsedSearchGroups.contains(key) : expandedGroups.contains(key)
    }

    private func setExpanded(_ keys: [String], _ open: Bool, searching: Bool) {
        if searching {
            if open { collapsedSearchGroups.subtract(keys) } else { collapsedSearchGroups.formUnion(keys) }
        } else {
            if open { expandedGroups.formUnion(keys) } else { expandedGroups.subtract(keys) }
        }
    }

    /// 扩展: updates first, then installed packages and source groups, then what can still be installed.
    @ViewBuilder private func extensionSections(_ groups: [ProviderGroup]) -> some View {
        // Decoded once for this pass, not once per source.
        let languages = selectedLanguages
        let ecosystems = selectedEcosystems
        let partitioned = PartitionedRows(model.rows.filter(ExtensionFilter(
            query: appliedQuery, ecosystems: ecosystems, languages: languages, scope: scope, showAdult: showAdult
        ).matches))
        // Narrowed to switched-on or switched-off sources, updates show in their groups instead: an update of a
        // package without such sources does not belong here.
        let showsUpdates = sourceScope == 0
        let updates = showsUpdates ? partitioned.updates : []
        let availableGroups = partitioned.availableGroups
        // Narrowed to switched-on or switched-off sources, the list holds installed packages only.
        let availableLanguages = sourceScope == 0 ? partitioned.availableLanguages : []
        let text = appliedQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let updatesListed = Set(updates.map(\.id))
        let flatUpdateSources = Dictionary(groups.compactMap { group -> (String, SourceFacts)? in
            guard !group.isCollapsible, let row = group.row, updatesListed.contains(row.id),
                  let member = group.members.first else { return nil }
            return (row.id, member)
        }, uniquingKeysWith: { first, _ in first })
        if selectingExtensions {
            selectionSection(groups)
        } else {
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
        if updates.isEmpty && groups.isEmpty && availableLanguages.isEmpty && !model.isRefreshing {
            Section {
                // Not a ContentUnavailableView, which closes the filter menu after the choice that emptied the list.
                let empty = model.rows.isEmpty && sources.sources.isEmpty
                FilterEmptyState(title: empty ? "发现更多内容" : "没有符合条件的扩展", systemImage: "shippingbox",
                                 message: empty ? "添加扩展仓库，获取漫画、小说和视频来源。" : "试试其他关键词，或调整语言与类型筛选。") {
                    if empty {
                        Button("添加仓库") { addingRepository = true }.buttonStyle(.borderedProminent)
                    } else { Button("清除筛选") { resetFilter() }.buttonStyle(.bordered) }
                }
                .listRowBackground(Color.clear)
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
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                    }
                    ProgressView(value: Double(progress.completed), total: Double(progress.total))
                }
                .padding(.vertical, 4)
            }
        }
        if !updates.isEmpty {
            // Updates the search, type or language filter hides that 全部更新 would install with the filters cleared:
            // said here, so the button's reach is clear. Neither adult entries nor blocked packages count.
            let hiddenUpdates = hiddenUpdateCount(shown: updates, filtering: !text.isEmpty || !ecosystems.isEmpty
                                                  || !languages.isEmpty)
            Section {
                ForEach(updates) { row in
                    extensionRow(row, source: flatUpdateSources[row.id]?.source)
                }
            } header: {
                HStack {
                    Text("可更新 · \(updates.count)")
                    Spacer()
                    if model.batchProgress == nil {
                        // Updates the rows listed here, not the ones a language or type filter hides.
                        Button("全部更新") {
                            Task { await model.updateAll(Set(updates.map(\.id))) }
                        }
                        .font(.caption.bold())
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        .disabled(model.busy || NativeSourceTransport.isFixtureRuntime)
                        .accessibilityIdentifier("extension.updateAll")
                    }
                }
            } footer: {
                if hiddenUpdates > 0 {
                    Text("另有 \(hiddenUpdates) 个更新被当前筛选隐藏")
                }
            }
        }
        if !groups.isEmpty {
            providerSections(groups, searching: !text.isEmpty, updatesListed: updatesListed)
        }
        ForEach(availableLanguages, id: \.self) { language in
            let group = availableGroups[language] ?? []
            Section("\(ExtensionLanguage.title(language)) · \(group.count) 个可安装") {
                ForEach(group) { extensionRow($0) }
            }
        }
        }
    }

    /// The installed providers under the page's search and filters, as 扩展 lists them.
    private func visibleProviderGroups(languages: Set<String>, text: String) -> [ProviderGroup] {
        let groups = Self.providerGroups(
            catalog: sources.catalog, rows: model.rows, text: text, ecosystems: selectedEcosystems, languages: languages,
            showAdult: showAdult, sourceScope: sourceScope, isEnabled: sources.isEnabled
        )
        guard sourceSort.isQuality else { return groups }
        return groups.map { group in
            guard group.members.count > 1 else { return group }
            return ProviderGroup(key: group.key, title: group.title, row: group.row,
                                 members: sources.ordered(group.members, by: sourceSort),
                                 isCollapsible: group.isCollapsible)
        }
    }

    /// One batch at a time: a second tap while the first is written would write and reload the settings again.
    private func switchSelection(_ targets: [IosSource], _ enabled: Bool) {
        guard !switchingSelection else { return }
        switchingSelection = true
        Task {
            await sources.setEnabled(targets, enabled)
            switchingSelection = false
        }
    }

    private func endSelection() {
        selectingExtensions = false
        selectedGroups.removeAll()
    }

    /// One row per provider, a single source or a whole group alike; a tap picks it instead of opening it.
    @ViewBuilder private func selectionSection(_ groups: [ProviderGroup]) -> some View {
        let selectable = groups.filter { !$0.members.isEmpty }
        if selectable.isEmpty {
            Section {
                ContentUnavailableView("没有可选择的扩展", systemImage: "checklist",
                                       description: Text("当前搜索和筛选下没有可开关来源的已安装扩展。"))
                    .accessibilityIdentifier("extension.select.empty")
            }
        } else {
        Section {
            ForEach(selectable, id: \.key) { group in
                let picked = selectedGroups.contains(group.key)
                let enabled = group.members.reduce(0) { sources.isEnabled($1) ? $0 + 1 : $0 }
                Button {
                    if picked { selectedGroups.remove(group.key) } else { selectedGroups.insert(group.key) }
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: picked ? "checkmark.circle.fill" : "circle")
                            .font(.title3)
                            .foregroundStyle(picked ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                            .accessibilityHidden(true)
                        if let row = group.row {
                            ExtensionIcon(ecosystem: row.ecosystem, title: row.title, url: row.iconURL)
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(group.title).foregroundStyle(.primary).lineLimit(1)
                            Text(group.members.count == 1
                                 ? (enabled == 1 ? String(localized: "已开启") : String(localized: "已关闭"))
                                 : String(localized: "已开启 \(enabled)/\(group.members.count) 个来源"))
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .frame(minHeight: 44)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(picked ? .isSelected : [])
                .accessibilityIdentifier("extension.select.row.\(group.key)")
            }
        } header: {
            Text("已选 \(selectedGroups.count) 个扩展")
                .accessibilityIdentifier("extension.select.count")
        } footer: {
            Text("开启或关闭所选扩展里当前显示的全部来源。")
        }
        }
    }

    /// Under the list while selecting: pick all, then switch the picked providers' shown sources on or off.
    private func selectionBar(_ groups: [ProviderGroup]) -> some View {
        let keys = Set(groups.map(\.key))
        let picked = groups.filter { selectedGroups.contains($0.key) }
        let targets = picked.flatMap { $0.members.map(\.source) }
        return HStack(spacing: 12) {
            Button(keys.isSubset(of: selectedGroups) && !keys.isEmpty ? "取消全选" : "全选") {
                if keys.isSubset(of: selectedGroups) { selectedGroups.subtract(keys) } else { selectedGroups.formUnion(keys) }
            }
            .disabled(keys.isEmpty)
            .accessibilityIdentifier("extension.select.all")
            Spacer(minLength: 0)
            // Its own entry: the shared 关闭 reads "Close" in English, beside "Turn on" here.
            Button(String(localized: "extension.select.turnOff", defaultValue: "关闭"), systemImage: "circle") {
                switchSelection(targets, false)
            }
            .disabled(targets.isEmpty || switchingSelection)
            .accessibilityIdentifier("extension.select.disable")
            Button("开启", systemImage: "checkmark.circle") { switchSelection(targets, true) }
                .buttonStyle(.glassProminent)
                .disabled(targets.isEmpty || switchingSelection)
                .accessibilityIdentifier("extension.select.enable")
        }
        .buttonStyle(.glass)
        .padding(.horizontal, 16).padding(.vertical, 8)
    }

    private func hiddenUpdateCount(shown: [ExtensionSummary], filtering: Bool) -> Int {
        guard filtering else { return 0 }
        let shownIDs = Set(shown.map(\.id))
        let unfiltered = ExtensionFilter(showAdult: showAdult)
        return model.rows.reduce(0) { count, row in
            row.state == .update && row.permitsInstallation && !shownIDs.contains(row.id) && unfiltered.matches(row)
                ? count + 1 : count
        }
    }

    /// Keep package-only rows in place. Only rows with an actual single-source switch participate.
    private func orderedSingleSources(_ groups: [ProviderGroup]) -> [ProviderGroup] {
        guard sourceSort.isQuality else { return groups }
        let rows = groups.filter { $0.members.count == 1 }
        var sorted = sources.discoveryOrder(rows, by: sourceSort) { $0.members[0].source }.makeIterator()
        return groups.map { $0.members.count == 1 ? (sorted.next() ?? $0) : $0 }
    }

    /// The installed providers. Opening or folding a group, one at a time or all together, only changes what is
    /// shown; every source keeps its own switch, and the header's menu switches the group's shown sources at once.
    @ViewBuilder private func providerSections(_ groups: [ProviderGroup], searching: Bool,
                                               updatesListed: Set<String>) -> some View {
        let collapsible = groups.filter(\.isCollapsible)
        let single = groups.filter { !$0.isCollapsible && $0.row.map { !updatesListed.contains($0.id) } == true }
        let flat = orderedSingleSources(single)
        let keys = collapsible.map(\.key)
        // A one-source package listed in 可更新 above is not listed (or counted) again here.
        let listed = collapsible.count + flat.count
        let selectable = groups.contains { !$0.members.isEmpty }
        let columns = Self.sourceColumns(listWidth: listWidth, largeText: dynamicTypeSize > .xLarge)
        SharedWebsiteSection(visible: groups.flatMap { $0.members.map(\.source) })
        // Also when the only installed packages are one-source updates listed above: 选择 still has them.
        if listed > 0 || selectable { Section {
            // A row of its own: buttons in a section header are easy to miss and leave nothing when it is empty.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    Text("已安装 · \(listed)").font(.sectionTitle).accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 0)
                    if !keys.isEmpty { expandButtons(keys, searching: searching) }
                    if selectable { selectButton }
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("已安装 · \(listed)").font(.sectionTitle).accessibilityAddTraits(.isHeader)
                    HStack(spacing: 16) {
                        if !keys.isEmpty { expandButtons(keys, searching: searching) }
                        if selectable { selectButton }
                    }
                }
            }
            .font(.footnote)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 0, leading: 10, bottom: 0, trailing: 10))
        } }
        if !flat.isEmpty {
            // One package, one source: its row and the source's switch side by side, no group to open.
            Section {
                ForEach(flat, id: \.key) { group in
                    if let row = group.row { extensionRow(row, source: group.members.first?.source) }
                }
            }
        }
        ForEach(collapsible, id: \.key) { group in
            let expanded = Binding(
                get: { isExpanded(group.key, searching: searching) },
                set: { setExpanded([group.key], $0, searching: searching) }
            )
            Section {
                if expanded.wrappedValue {
                    // An update is listed (once) in 可更新 above while that section shows.
                    if let row = group.row, !updatesListed.contains(row.id) { extensionRow(row) }
                    if columns == 2 && group.members.count >= Self.pairedGroupSize {
                        // Two sources to a list row, so a group of thousands still loads row by row as it scrolls.
                        ForEach(Self.sourcePairs(group.members), id: \.id) { pair in
                            HStack(alignment: .top, spacing: Self.sourceColumnSpacing) {
                                SourceToggleRow(source: pair.first.source, compact: true)
                                if let second = pair.second {
                                    SourceToggleRow(source: second.source, compact: true)
                                } else {
                                    // The odd last source keeps its column, at the leading side.
                                    Color.clear.frame(maxWidth: .infinity).accessibilityHidden(true)
                                }
                            }
                            .listRowInsets(EdgeInsets(top: 2, leading: Self.sourceRowInset,
                                                      bottom: 2, trailing: Self.sourceRowInset))
                        }
                    } else {
                        ForEach(group.members, id: \.name) { SourceToggleRow(source: $0.source) }
                    }
                }
            } header: {
                SourceGroupHeader(
                    title: group.title,
                    members: group.members.map(\.source),
                    enabledCount: group.members.reduce(0) { sources.isEnabled($1) ? $0 + 1 : $0 },
                    disclosure: (group.key, expanded),
                    uninstall: group.row?.isUninstallable == true && !model.busy
                        ? { uninstalling = group.row?.installed } : nil
                )
            }
            // These headers are the packages themselves, dozens in a row, so they stay the size of a row's text.
            .headerProminence(.standard)
        }
    }

    private var selectButton: some View {
        Button("选择") { withAnimation { selectingExtensions = true } }
            .buttonStyle(.borderless)
            .accessibilityIdentifier("extension.select")
    }

    @ViewBuilder private func expandButtons(_ keys: [String], searching: Bool) -> some View {
        Button("全部展开") { withAnimation { setExpanded(keys, true, searching: searching) } }
            .buttonStyle(.borderless)
            .disabled(keys.allSatisfy { isExpanded($0, searching: searching) })
            .accessibilityIdentifier("source.expandAll")
        Button("全部折叠") { withAnimation { setExpanded(keys, false, searching: searching) } }
            .buttonStyle(.borderless)
            .disabled(keys.allSatisfy { !isExpanded($0, searching: searching) })
            .accessibilityIdentifier("source.collapseAll")
    }

    /// Groups this large go in two columns where they fit; a few sources read better one to a row.
    static let pairedGroupSize = 4
    /// The narrowest a compact switch cell gets: its name and a native switch beside it.
    static let sourceCellMinWidth: CGFloat = 158
    static let sourceColumnSpacing: CGFloat = 12
    /// Side insets of a two-column row, narrower than a list row's own.
    static let sourceRowInset: CGFloat = 12

    /// 2 where two cells and their gap fit inside the list's inset-grouped margins and the rows' insets, else 1.
    /// A 390 pt phone fits two; a 375 pt one, a larger text size or an unmeasured list keeps one column.
    static func sourceColumns(listWidth: CGFloat, largeText: Bool) -> Int {
        guard !largeText else { return 1 }
        // The inset-grouped list's side margins: 16 pt on most phones, 20 pt from 414 pt wide.
        let margin: CGFloat = listWidth >= 414 ? 20 : 16
        let content = listWidth - 2 * margin - 2 * sourceRowInset
        return content >= 2 * sourceCellMinWidth + sourceColumnSpacing ? 2 : 1
    }

    struct SourcePair {
        let first: SourceFacts
        let second: SourceFacts?
        /// The first source's name: unique within the group, and the same as long as the pairing is.
        var id: String { first.name }
    }

    /// Sources two by two in the group's order; an odd count leaves the last one alone.
    static func sourcePairs(_ members: [SourceFacts]) -> [SourcePair] {
        stride(from: 0, to: members.count, by: 2).map { index in
            SourcePair(first: members[index], second: index + 1 < members.count ? members[index + 1] : nil)
        }
    }

    private func extensionRow(_ row: ExtensionSummary, source: IosSource? = nil) -> some View {
        HStack(spacing: 8) {
            ExtensionRow(row: row, status: ExtensionRow.Status(model, row)) {
                selection = ExtensionSelection(id: row.id)
            } install: {
                Task { await model.install(row) }
            } uninstall: {
                uninstalling = row.installed
            }
            .equatable()
            if let source {
                SourceToggleRow(source: source, switchOnly: true)
            }
        }
        // No row swipe here: on 扩展 a left swipe turns the page to 仓库.
        .extensionUninstallActions(row, swipe: false, disabled: model.busy) { uninstalling = row.installed }
    }

    @ViewBuilder private var repositorySections: some View {
        let query = appliedQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let repositories = model.saved.filter {
            query.isEmpty || [$0.title, $0.url, $0.kind].contains { $0.localizedCaseInsensitiveContains(query) }
        }
        let sites = sources.videoSourceList.filter {
            query.isEmpty || $0.title.localizedCaseInsensitiveContains(query) || $0.name.localizedCaseInsensitiveContains(query)
        }
        let books = sources.extensionSourceList.filter {
            $0.ecosystem == "LEGADO" && (query.isEmpty || $0.title.localizedCaseInsensitiveContains(query))
        }
        if model.saved.isEmpty && sources.videoSourceList.isEmpty && books.isEmpty {
            ContentUnavailableView {
                Label("尚未添加仓库", systemImage: "shippingbox")
            } description: { Text("添加仓库地址，或使用 Repo Hub 中的添加链接。")
            } actions: { Button("添加仓库") { addingRepository = true }.buttonStyle(.borderedProminent) }
                .listRowBackground(Color.clear)
        } else if repositories.isEmpty && sites.isEmpty && books.isEmpty {
            ContentUnavailableView.search(text: query).listRowBackground(Color.clear)
        }
        if !books.isEmpty { LegadoSourcesSection(books: books) { importingLegado = true } }
        if !repositories.isEmpty { Section("扩展仓库 · \(repositories.count)") {
            ForEach(repositories, id: \.identity) { repository in
                NavigationLink {
                    RepositoryDetailsView(model: model, repository: repository)
                } label: {
                    let title = RepositoryDisplay.title(repository.title, url: repository.url)
                    let location = RepositoryDisplay.location(repository.url)
                    HStack(spacing: 12) {
                        // The type's symbol, not the name's first letter, which the title beside it already shows.
                        ExtensionIcon(ecosystem: repository.kind)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(title).foregroundStyle(.primary)
                            Text(([ExtensionEcosystem(rawValue: repository.kind)?.title ?? repository.kind] +
                                  (location == title ? [] : [location])).joined(separator: " · "))
                                .font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                            if model.repositoryErrors[RepositoriesModel.key(repository)] != nil {
                                Label("刷新失败", systemImage: "exclamationmark.circle")
                                    .font(.footnote).foregroundStyle(.orange)
                            } else if let count = model.extensionCount(repository) {
                                Text("\(count) 个扩展").font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                        .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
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
                            Text(site.title)
                            Text("苹果 CMS / TVBox · 原生运行").font(.footnote).foregroundStyle(.secondary)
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

/// How a repository row names a repository. Its address's host alone (“raw.githubusercontent.com”) names none of
/// them, and some indexes call themselves by a commit hash.
enum RepositoryDisplay {
    /// owner/repo for a repository on GitHub (github.com, its raw files, GitHub Pages or jsDelivr's GitHub mirror),
    /// else the host, with its port when it has one (a local or intranet server).
    static func location(_ url: String) -> String {
        guard let parts = URLComponents(string: url), let host = parts.host?.lowercased(), !host.isEmpty else {
            return url
        }
        let segments = parts.path.split(separator: "/").map(String.init)
        switch host {
        case "github.com", "raw.githubusercontent.com":
            if segments.count >= 2 { return segments[0] + "/" + segments[1] }
        case "cdn.jsdelivr.net":
            // /gh/owner/repo@ref/path
            if segments.count >= 3, segments[0] == "gh" {
                let repository = segments[2].split(separator: "@", maxSplits: 1).first.map(String.init) ?? segments[2]
                return segments[1] + "/" + repository
            }
        default:
            // owner.github.io/repo/…; a file at the site's root (owner.github.io/index.min.json) is the owner's own
            // site, which the host names.
            if host.hasSuffix(".github.io"), let first = segments.first, segments.count >= 2 || !first.contains(".") {
                return String(host.dropLast(".github.io".count)) + "/" + first
            }
        }
        if let port = parts.port { return "\(host):\(port)" }
        return host
    }

    /// The index's own name, or its location when that name is a bare commit hash.
    static func title(_ title: String, url: String) -> String {
        let name = title.trimmingCharacters(in: .whitespaces)
        let isHash = (7...40).contains(name.count) && name.allSatisfy { $0.isHexDigit && !$0.isUppercase }
        return name.isEmpty || isHash ? location(url) : name
    }
}

private struct ExtensionIcon: View {
    let ecosystem: String
    var title: String = ""
    var url: URL? = nil
    var size: CGFloat = 44
    var declaredURL: URL? = nil
    var cachedSource: IosSource? = nil
    @Environment(\.colorScheme) private var colorScheme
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
        case .cloudstream: .pink
        case .ireader: .brown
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
        }.frame(width: size, height: size)
            // 0.1 all but vanished on the dark grouped background, where the type colours could not be told apart.
            .background(color.opacity(colorScheme == .dark ? 0.22 : 0.12), in: .rect(cornerRadius: size * 0.25))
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
    let uninstall: () -> Void

    nonisolated static func == (lhs: ExtensionRow, rhs: ExtensionRow) -> Bool {
        let a = lhs.row, b = rhs.row
        return lhs.status == rhs.status && a.id == b.id && a.state == b.state && a.title == b.title &&
            a.ecosystem == b.ecosystem && a.version == b.version && a.installedVersion == b.installedVersion &&
            a.available?.version == b.available?.version && (a.available == nil) == (b.available == nil) &&
            a.isAdult == b.isAdult && a.languages == b.languages && a.sourceNames.count == b.sourceNames.count &&
            a.iconURL == b.iconURL && a.isUninstallable == b.isUninstallable
    }

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    /// The line under the title: type, version, languages, and how many sources a package holds when several.
    private var facts: String {
        let several = row.sourceNames.count > 1 ? String(localized: "包含 \(row.sourceNames.count) 个来源") : ""
        return [row.ecosystemTitle, row.installedVersion ?? row.version, row.languageSummary, several]
            .filter { !$0.isEmpty }.joined(separator: " · ")
    }

    var body: some View {
        // At accessibility text sizes the action goes under the text instead of squeezing it into a narrow column.
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            Button(action: details) {
                HStack(spacing: 12) {
                    ExtensionIcon(ecosystem: row.ecosystem, title: row.title, url: row.iconURL)
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(row.title).foregroundStyle(.primary)
                            if row.isAdult { AdultBadge() }
                        }
                        Text(facts)
                            .font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                        if row.state == .update, let available = row.available {
                            Text("新版本 \(available.version)").font(.footnote).foregroundStyle(.tint)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    // Every row's separator starts under its text, whatever the row's first view is.
                    .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
                }.contentShape(.rect)
            }.buttonStyle(.plain).accessibilityIdentifier("extension.details.\(row.id)")
            if row.state == .installing {
                ProgressView().accessibilityLabel("正在安装 \(row.title)")
            } else if status.waiting && row.state == .update {
                Text("等待中")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 44, minHeight: 44)
            } else if row.state == .installed {
                Menu {
                    Button("查看详情", systemImage: "info.circle", action: details)
                    if row.permitsInstallation {
                        Button("重新安装", systemImage: "arrow.clockwise", action: install)
                            .disabled(status.busy || NativeSourceTransport.isFixtureRuntime)
                    }
                    if row.isUninstallable {
                        Divider()
                        Button("卸载扩展", systemImage: "trash", role: .destructive, action: uninstall)
                            .disabled(status.busy)
                    }
                } label: {
                    // Says the state in words; the menu behind it holds the details, a reinstall and the removal.
                    // Gray: most rows are installed, and the ones to act on are those with a button.
                    Label("已安装", systemImage: "ellipsis")
                        .labelStyle(.titleAndIcon)
                        .font(.footnote)
                        // `.secondary` in a menu's label is a lighter tint, not gray.
                        .foregroundStyle(Color.secondary)
                        .lineLimit(1)
                        .fixedSize()
                        .frame(minWidth: 44, minHeight: 44)
                }
                    .accessibilityLabel("\(row.title)，已安装")
                    .accessibilityIdentifier("extension.install.\(row.packageName)")
            } else {
                Button(row.stateTitle, action: install)
                    .buttonStyle(.bordered).controlSize(.small).frame(minHeight: 44)
                    .disabled(status.busy || NativeSourceTransport.isFixtureRuntime)
                    .accessibilityIdentifier("extension.install.\(row.packageName)")
            }
        }.padding(.vertical, 4).accessibilityElement(children: .contain)
            .accessibilityIdentifier("extension.row.\(row.id)")
    }
}

private extension View {
    /// Long press, and a swipe where the page has no horizontal swipe of its own, for an installed extension's row;
    /// [action] asks before anything is removed. The swipe button has no destructive role, which would take the row
    /// out of the list before the user confirmed.
    @ViewBuilder func extensionUninstallActions(_ row: ExtensionSummary, swipe: Bool, disabled: Bool,
                                                action: @escaping () -> Void) -> some View {
        if row.isUninstallable {
            swipeActions(edge: .trailing, allowsFullSwipe: false) {
                if swipe {
                    Button("卸载", systemImage: "trash", action: action).tint(.red).disabled(disabled)
                }
            }
            .contextMenu {
                Button("卸载扩展", systemImage: "trash", role: .destructive, action: action).disabled(disabled)
            }
        } else {
            self
        }
    }

    func extensionUninstallDialog(_ item: Binding<InstalledExtension?>, model: RepositoriesModel) -> some View {
        confirmationDialog("卸载此扩展？", isPresented: Binding(
            get: { item.wrappedValue != nil }, set: { if !$0 { item.wrappedValue = nil } }
        ), titleVisibility: .visible, presenting: item.wrappedValue) { installed in
            Button("卸载", role: .destructive) { Task { await model.uninstall(installed) } }
        } message: { installed in
            let name = installed.displayName.flatMap { $0.isEmpty ? nil : $0 } ?? installed.packageName
            Text(verbatim: name + "\n" + String(localized: "卸载后，此扩展提供的来源将不可用；收藏和阅读记录会保留。"))
        }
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
    @State private var uninstalling: InstalledExtension?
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
                    } uninstall: {
                        uninstalling = row.installed
                    }
                    .equatable()
                    .extensionUninstallActions(row, swipe: true, disabled: model.busy) { uninstalling = row.installed }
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
        }
            .headerProminence(.increased)
            .navigationTitle(repository.title).navigationBarTitleDisplayMode(.inline)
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
            .extensionUninstallDialog($uninstalling, model: model)
            .searchable(text: $query, prompt: "搜索此仓库的扩展")
            .refreshable { await model.open(repository) }
            .sheet(item: $selection) {
                ExtensionDetailsView(model: model, extensionID: $0.id, repositoryID: $0.repositoryID)
            }
    }
}

private struct ExtensionDetailsView: View {
    @AppStorage("extensions.sourceQualityOrder") private var sourceSort = SourceSort.manual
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
                        if row.isAdult {
                            LabeledContent("成人内容") { AdultBadge().accessibilityHidden(true) }
                        }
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
                    // Above the sources, which can be hundreds of rows.
                    if row.isUninstallable {
                        Section {
                            Button("卸载扩展", systemImage: "trash", role: .destructive) { confirmingUninstall = true }
                                .disabled(model.busy || enabling)
                                .accessibilityIdentifier("extension.uninstall")
                        } footer: { Text("卸载后，此扩展提供的来源将不可用；收藏和阅读记录会保留。") }
                    } else if row.installed != nil {
                        Section {} footer: { Text("此扩展随应用提供，无法卸载；可以关闭它的来源。") }
                    }
                    let provides = row.installed?.providedSourceMatcher()
                    let restrictToPublicSites = preferredRuntimeKey != nil && !showAdult
                    let provided = sources.sources.filter {
                        provides?($0.name, $0.ecosystem, $0.group) == true && (!restrictToPublicSites || !$0.isAdult)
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
                            let baseline = provided.sorted { ($0.locale, $0.title) < ($1.locale, $1.title) }
                            let ordered = sourceSort.isQuality ? sources.ordered(baseline, by: sourceSort) : baseline
                            ForEach(ordered, id: \.name) {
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
    @AppStorage("extensions.sourceQualityOrder") private var sourceSort = SourceSort.manual
    @Environment(SourcesModel.self) private var sources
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
                            let ordered = sourceSort.isQuality ? sources.ordered(members, by: sourceSort) : members
                            ForEach(ordered, id: \.name) { source in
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
