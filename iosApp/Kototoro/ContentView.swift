import CoreSpotlight
import SwiftUI
import KototoroShared

// MARK: - Launch and selection rules (pure)

/// The tab selection, stored per window by its raw value; an unknown value falls back to the default.
enum MainTab: Hashable, RawRepresentable {
    case browse, library, records, settings, search
    /// A favourites category listed in the iPad sidebar.
    case category(Int32)

    private static let categoryPrefix = "category:"

    init?(rawValue: String) {
        switch rawValue {
        case "browse": self = .browse
        case "library": self = .library
        case "records": self = .records
        case "settings": self = .settings
        case "search": self = .search
        default:
            guard rawValue.hasPrefix(Self.categoryPrefix),
                  let id = Int32(rawValue.dropFirst(Self.categoryPrefix.count)) else { return nil }
            self = .category(id)
        }
    }

    var rawValue: String {
        switch self {
        case .browse: "browse"
        case .library: "library"
        case .records: "records"
        case .settings: "settings"
        case .search: "search"
        case .category(let id): Self.categoryPrefix + String(id)
        }
    }

    /// A category that is not listed (deleted, hidden, or in a compact window) shows the library's "all" instead.
    func shown(sidebarCategories: [Int32]) -> MainTab {
        if case .category(let id) = self, !sidebarCategories.contains(id) { return .library }
        return self
    }
}

/// A work to reopen once the app can: from the widget's link, a Spotlight result, a shortcut or Control Center,
/// or this window's last reading.
enum ResumeRequest: Equatable {
    /// `kototoro://continue` without a key: the content space's latest history entry.
    case latest
    case work(String)
    /// A cold start of a window that was reading; it gives way to any link.
    case restore(String)

    static func link(_ url: URL) -> ResumeRequest? {
        guard url.scheme == "kototoro", url.host == "continue" else { return nil }
        let key = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "key" }?.value
        guard let key, !key.isEmpty else { return .latest }
        return .work(key)
    }

    static func spotlight(_ identifier: String?) -> ResumeRequest? {
        identifier.flatMap(SystemEntryRules.workKey(fromIdentifier:)).map(ResumeRequest.work)
    }

    /// Links match the history first, then the favourites; a restore only the history.
    func match<Entry>(history: [Entry], favourites: [Entry], latest: Entry?, key: (Entry) -> String) -> Entry? {
        switch self {
        case .latest: latest
        case .work(let wanted): history.first { key($0) == wanted } ?? favourites.first { key($0) == wanted }
        case .restore(let wanted): history.first { key($0) == wanted }
        }
    }
}

// MARK: -

/// Whether the app lock is open, as [AppLockGate] says; nil outside it.
private struct AppUnlockedKey: EnvironmentKey {
    static let defaultValue: Bool? = nil
}

extension EnvironmentValues {
    var appUnlocked: Bool? {
        get { self[AppUnlockedKey.self] }
        set { self[AppUnlockedKey.self] = newValue }
    }
}

struct ContentView: View {
    /// Not observed: see [AppSession].
    let session: AppSession
    private var library: LibraryModel { session.library }
    @State private var sources = SourcesModel.shared
    /// The shared instance, like `sources`: a `State` default is evaluated on every initialization of this view, and
    /// a new model reads and decodes the extension display metadata from disk on the main actor.
    @State private var repositories = RepositoriesModel.shared
    @State private var incomingLink: IncomingRepositoryLink?
    @State private var openedFileMessage: String?
    @State private var globalSearchQuery = ""
    @SceneStorage("main.tab") private var selectedTab = MainTab.browse
    /// The work this window is reading outside incognito; empty otherwise. A cold start reopens it.
    @SceneStorage("main.reading") private var lastReadingKey = ""
    @AppStorage("main.tabCustomization") private var tabCustomization: TabViewCustomization
    /// The category chip of the library tab.
    @State private var libraryCategory: Int32?
    @State private var resumed: CategoryContent?
    @State private var launched = false
    @State private var pendingResume: ResumeRequest?
    @State private var readingSince: Date?
    @Environment(\.appUnlocked) private var appUnlocked
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage(AppLock.key) private var lockEnabled = false
    @AppStorage("library.kind") private var libraryKind = ""
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    /// The tab bar minimizes while scrolling down and returns on scrolling up, like Apple Music's; on by default.
    @AppStorage(TabBarSettings.minimizeKey) private var minimizesTabBar = true

    private var resumeLatest: IosLibraryEntry? {
        ContentSpace.latest(in: library.history, enabled: spacesEnabled, space: space)
    }

    /// Only a regular-width iPad window has a sidebar; the iPhone's tab bar keeps its five tabs in any orientation.
    private var showsSidebarCategories: Bool {
        sizeClass == .regular && UIDevice.current.userInterfaceIdiom != .phone
    }

    /// The library's category chips, by the same rule, as sidebar entries.
    private var sidebarCategories: [IosCategory] {
        guard showsSidebarCategories else { return [] }
        let index = library.favouriteIndex
        let kind = spacesEnabled ? ContentSpace.kind(space)
            : ContentKindPicker.effective(libraryKind, available: index.availableKinds)
        let counts = index.slice(mediaKind: kind).categoryCounts
        return library.categories.filter {
            $0.isVisibleInLibrary && (kind == nil || counts[$0.id, default: 0] > 0 || selectedTab == .category($0.id))
        }
    }

    private var recordsLoaded: Bool { library.schemaVersion != nil && !library.isLoading }

    private func tabSelection(_ categories: [IosCategory]) -> Binding<MainTab> {
        Binding(get: { selectedTab.shown(sidebarCategories: categories.map(\.id)) }, set: { selectedTab = $0 })
    }

    var body: some View {
        let latest = resumeLatest
        let categories = sidebarCategories
        TabView(selection: tabSelection(categories)) {
            // Browse leads the tab bar and is the launch tab: the tracking-site home is the app's front page.
            Tab("浏览", systemImage: "safari", value: MainTab.browse) {
                SourcesView(library: library, model: sources)
            }
            Tab("作品库", systemImage: "books.vertical", value: MainTab.library) {
                LibraryView(library: library, sources: sources, category: $libraryCategory)
            }
            Tab("记录", systemImage: "clock.arrow.circlepath", value: MainTab.records) {
                LibraryRecordsView()
            }
            .badge(library.unreadUpdatesCount)
            Tab("设置", systemImage: "gearshape", value: MainTab.settings) {
            NavigationStack {
                SettingsView(library: library, extensionUpdates: repositories.updatesCount)
            }
            }
            .badge(repositories.updatesCount)
            if !categories.isEmpty {
                TabSection("作品库") {
                    ForEach(categories, id: \.id) { category in
                        Tab(category.title, systemImage: "folder", value: MainTab.category(category.id)) {
                            LibraryView(library: library, sources: sources, category: $libraryCategory,
                                        fixedCategory: category)
                        }
                        .customizationID("main.category.\(category.id)")
                    }
                }
                .customizationID("main.section.library")
                .tabPlacement(.sidebarOnly)
            }
            // The system's separate search button at the trailing end of the tab bar (iOS 26).
            Tab(value: MainTab.search, role: .search) {
                GlobalSearchView(query: $globalSearchQuery)
            }
        }
        // Scrolling down folds the tab bar into a compact control and the continue-reading accessory moves inline
        // beside it (`tabViewBottomAccessoryPlacement == .inline`); scrolling up restores both.
        .tabBarMinimizeBehavior(minimizesTabBar ? .onScrollDown : .never)
        // The global search belongs to its own tab: `.searchable` on the TabView is inherited by every tab's
        // navigation bar and showed a second search field under the library and browse titles.
        .tabViewSearchActivation(.searchTabSelection)
        .tabViewStyle(.sidebarAdaptable)
        .tabViewCustomization($tabCustomization)
        .modifier(MainTabPlacement())
        .continueReadingAccessory(
            enabled: !ReaderPresence.shared.shouldSuppressAccessory && latest != nil
        )
        .spaceSwitcherPresentation { resumed = $0 }
        .continueReadingPresentation(opened: $resumed)
        .environment(\.openContinueReading) { resumed = $0 }
        // The browse home's “接下来 · 全部” opens the full reading and update records.
        .environment(\.openRecords) { selectedTab = .records }
        .task(id: "\(library.recordsRevision)|\(library.history.count)|\(sources.runtime != nil)") {
            await WidgetSnapshot.write(history: library.history, runtime: sources.runtime)
        }
        .task(id: "\(latest?.content.sourceName ?? "")|\(latest?.content.id ?? "")|\(sources.runtime != nil)") {
            ContinueReadingCover.shared.image = nil
            guard let latest, let runtime = sources.runtime else { return }
            ContinueReadingCover.shared.image = try? await CoverImage.image(runtime: runtime, content: latest.content)
        }
        .task(id: library.mergeRevision) {
            guard library.mergeRevision > 0 else { return }
            await sources.refreshSettings()
        }
        .task(id: "\(library.recordsRevision)|\(sources.isLoading)|\(sources.catalogRevision)") {
            guard sources.runtime != nil, !sources.isLoading else { return }
            await library.refreshMissingSources(installed: sources.sources.map(\.name))
        }
        .onOpenURL { url in
            // ASWebAuthenticationSession owns these callbacks; they must never open the repository importer.
            guard !TrackingAccountsModel.isAuthorizationCallback(url) else { return }
            guard url.scheme != GoogleDriveOAuth.configured?.scheme else { return }
            // The home-screen widget opens a work (kototoro://continue?key=…), or the latest one without a key.
            if let request = ResumeRequest.link(url) {
                pendingResume = request
                return
            }
            // Any other link wins over reopening the last reading.
            if case .restore(_)? = pendingResume { dropRestore() }
            // Files shared to the app ("用 Kototoro 打开") become local works; links add repositories.
            guard url.isFileURL else { incomingLink = IncomingRepositoryLink(address: url.absoluteString); return }
            guard let runtime = sources.runtime else { return }
            Task {
                openedFileMessage = await LocalImport.run([url], runtime: runtime)
                    ?? String(localized: "已导入“\(url.deletingPathExtension().lastPathComponent)”，可在“浏览 · 本地作品”中查看")
            }
        }
        .onContinueUserActivity(CSSearchableItemActionType) { activity in
            let identifier = activity.userInfo?[CSSearchableItemActivityIdentifier] as? String
            if let request = ResumeRequest.spotlight(identifier) { pendingResume = request }
        }
        // Shortcuts and Control Center ask through a shared channel; the first window to see a request takes it.
        .onChange(of: ContinueReadingRequest.shared.pending, initial: true) { _, _ in takeRequestedResume() }
        .onAppear(perform: restoreWindow)
        .onChange(of: resumeSignature, initial: true) { _, _ in performPendingResume() }
        .onChange(of: showsSidebarCategories, initial: true) { _, shown in
            if !shown, case .category = selectedTab { leaveCategory() }
        }
        .onChange(of: categories.map(\.id)) { _, ids in
            if recordsLoaded, selectedTab.shown(sidebarCategories: ids) != selectedTab { leaveCategory() }
        }
        .onChange(of: recordsLoaded) { _, loaded in
            if loaded, selectedTab.shown(sidebarCategories: categories.map(\.id)) != selectedTab { leaveCategory() }
        }
        .onChange(of: space) { _, _ in
            if case .category = selectedTab { leaveCategory() }
        }
        .onChange(of: resumed?.id) { _, _ in
            guard let content = resumed?.content else { lastReadingKey = ""; return }
            lastReadingKey = !content.isNsfw && ReadingIncognito.choice(for: content) == .disabled
                ? ContentMarks.key(content) : ""
        }
        .onChange(of: ReaderPresence.shared.isReading) { _, reading in
            readingSince = reading ? Date() : nil
            if !reading { lastReadingKey = "" }
        }
        // Also on leaving the foreground, the last chance to note the work before the system may end the app.
        .task(id: "\(readingSince?.timeIntervalSince1970 ?? 0)|\(scenePhase == .active)") { await noteReading() }
        .alert("导入本地文件", isPresented: Binding(get: { openedFileMessage != nil },
                                                   set: { if !$0 { openedFileMessage = nil } })) {
            Button("好") { openedFileMessage = nil }
        } message: {
            Text(openedFileMessage ?? "")
        }
        .sheet(item: $incomingLink) { link in
            NavigationStack {
                RepositoriesView(incoming: link.address)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button("完成") { incomingLink = nil } } }
            }
        }
        .task(id: library.library == nil) { await session.start() }
        // Outermost, so the tabs, sheets and covers above all see the same models.
        .environment(library)
        .environment(sources)
        .environmentObject(session.downloads)
        .environmentObject(session.downloads.downloaded)
        .environmentObject(session.storage)
        .environment(repositories)
    }

    // MARK: Restore and resume

    private var unlocked: Bool { !lockEnabled || appUnlocked == true }

    private var resumeDataReady: Bool {
        library.library != nil && recordsLoaded && sources.runtime != nil && !sources.isLoading
    }

    private var resumeSignature: String {
        "\(String(describing: pendingResume))|\(resumeDataReady)|\(unlocked)"
    }

    private func restoreWindow() {
        guard !launched else { return }
        launched = true
        if AutomatedRun.isActive {
            selectedTab = .browse
            lastReadingKey = ""
        } else if !lastReadingKey.isEmpty && pendingResume == nil {
            pendingResume = .restore(lastReadingKey)
        }
    }

    private func takeRequestedResume() {
        guard ContinueReadingRequest.shared.pending else { return }
        ContinueReadingRequest.shared.pending = false
        pendingResume = .latest
    }

    private func leaveCategory() {
        libraryCategory = nil
        selectedTab = .library
    }

    private func dropRestore() {
        pendingResume = nil
        lastReadingKey = ""
    }

    private func resumeTarget(_ request: ResumeRequest) -> IosSourceContent? {
        let content = request.match(history: library.history, favourites: library.favourites, latest: resumeLatest) {
            ContentMarks.key($0.content)
        }?.content
        guard case .restore = request else { return content }
        // Reopening on its own never enters an adult work or one now read incognito, nor covers what is open.
        guard let content, !content.isNsfw, resumed == nil, !ReaderPresence.shared.isReading,
              ReadingIncognito.choice(for: content) == .disabled else { return nil }
        return content
    }

    private func performPendingResume() {
        guard let request = pendingResume, resumeDataReady else { return }
        guard let content = resumeTarget(request) else {
            if case .restore = request { dropRestore() } else { pendingResume = nil }
            return
        }
        guard unlocked else { return }
        pendingResume = nil
        present(content)
    }

    /// An open cover does not follow a new item, so another work closes it first and is presented a step later.
    private func present(_ content: IosSourceContent) {
        let target = CategoryContent(content: content)
        guard let current = resumed, ContentMarks.key(current.content) != ContentMarks.key(content) else {
            resumed = target
            return
        }
        resumed = nil
        Task {
            await Task.yield()
            // Something opened or asked for in between wins.
            if resumed == nil && pendingResume == nil { resumed = target }
        }
    }

    /// Readers save history as they open and incognito ones never do, so an entry written since this reader
    /// appeared names the work being read without ever naming an incognito one.
    private func noteReading() async {
        guard !AutomatedRun.isActive, let since = readingSince, let database = library.library else { return }
        let start = Int64(since.timeIntervalSince1970 * 1000) - 1000
        for delay in [0, 2, 5, 15] {
            try? await Task.sleep(for: .seconds(delay))
            guard !Task.isCancelled, readingSince == since else { return }
            guard let history = try? await database.history(), !Task.isCancelled, readingSince == since else { continue }
            if let entry = history.filter({ $0.updatedAt >= start }).max(by: { $0.updatedAt < $1.updatedAt }) {
                // Adult works are never reopened on a cold start.
                lastReadingKey = entry.content.isNsfw ? "" : ContentMarks.key(entry.content)
                return
            }
        }
    }
}

private struct MainTabPlacement: ViewModifier {
    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 27.0, *) {
            content.defaultTabBarPlacement(.sidebar)
        } else {
            content.defaultAdaptableTabBarPlacement(.sidebar)
        }
    }
}

struct FavouriteCategoryRequest: Identifiable {
    let id = UUID()
    let contents: [IosSourceContent]
}

struct FavouriteCategoriesView: View {
    let contents: [IosSourceContent]
    let onSaved: (() -> Void)?
    @Environment(LibraryModel.self) private var library
    @Environment(\.dismiss) private var dismiss
    @State private var memberships: [String: Set<Int32>] = [:]
    @State private var changes: [Int32: Bool] = [:]
    @State private var loading = true
    @State private var error: String?
    @State private var saving = false
    @State private var addingCategory = false
    @State private var categoryTitle = ""

    init(content: IosSourceContent) { contents = [content]; onSaved = nil }
    init(contents: [IosSourceContent], onSaved: (() -> Void)? = nil) {
        self.contents = contents
        self.onSaved = onSaved
    }

    private enum CheckState { case none, partial, all }

    private func checkState(_ id: Int32) -> CheckState {
        if let changed = changes[id] { return changed ? .all : .none }
        let count = contents.filter { memberships[ContentMarks.key($0)]?.contains(id) == true }.count
        return count == 0 ? .none : count == contents.count ? .all : .partial
    }

    private func toggle(_ id: Int32) {
        let checked = checkState(id) != .all
        let count = contents.filter { memberships[ContentMarks.key($0)]?.contains(id) == true }.count
        if (checked && count == contents.count) || (!checked && count == 0) { changes.removeValue(forKey: id) }
        else { changes[id] = checked }
    }

    @State private var duplicate: IosSourceContent?
    @State private var confirmingDuplicate = false

    private func save(checkDuplicates: Bool) {
        saving = true
        Task {
            defer { saving = false }
            // Recheck at save time, including adds from browse and suggestions. Never block on a failed lookup.
            if checkDuplicates, changes.values.contains(true),
               let match = try? await library.library?.duplicates.savedElsewhere(contents: contents) {
                duplicate = match
                confirmingDuplicate = true
                return
            }
            do {
                try await library.updateCategories(contents, changes: changes)
                onSaved?()
                dismiss()
            } catch { self.error = error.localizedDescription }
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(contents.count == 1 ? contents[0].title : String(localized: "已选择 \(contents.count) 部作品"))
                        .font(.headline)
                    if loading { ProgressView("正在读取分类…") }
                    else {
                        if library.categories.isEmpty { Text("暂无分类，请先新建分类。") .foregroundStyle(.secondary) }
                        ForEach(library.categories, id: \.id) { category in
                            let state = checkState(category.id)
                            Button { toggle(category.id) } label: {
                                HStack {
                                    Text(category.title).foregroundStyle(.primary)
                                    Spacer()
                                    Image(systemName: state == .all ? "checkmark.circle.fill"
                                          : state == .partial ? "minus.circle.fill" : "circle")
                                        .foregroundStyle(state == .none ? Color.secondary : Color.accentColor)
                                        .accessibilityHidden(true)
                                }
                                .contentShape(Rectangle())
                            }
                            .accessibilityIdentifier("favourite.category.\(category.id)")
                            .accessibilityValue(state == .all ? "已选中" : state == .partial ? "部分选中" : "未选中")
                            .accessibilityAddTraits(state == .all ? .isSelected : [])
                        }
                    }
                }
                Button("新建分类", systemImage: "folder.badge.plus") { categoryTitle = ""; addingCategory = true }
                    .accessibilityIdentifier("favourite.category.add")
                    .disabled(loading || saving)
                if let error { Text(error).foregroundStyle(.red) }
                Text("可选择多个分类。未操作的分类保持原样；移除作品的全部分类会取消收藏。")
                    .font(.caption).foregroundStyle(.secondary)
            }
            .disabled(saving)
            .navigationTitle("收藏分类")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }.disabled(saving).accessibilityIdentifier("favourite.cancel")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save(checkDuplicates: true) }
                        .disabled(saving || loading || changes.isEmpty)
                        .accessibilityIdentifier("favourite.save")
                }
            }
            .task {
                do {
                    guard let database = library.library else { throw CancellationError() }
                    let entries = try await database.favourites()
                    memberships = Dictionary(entries.map { (ContentMarks.key($0.content), Set($0.categoryIds.map(\.int32Value))) },
                                             uniquingKeysWith: { first, _ in first })
                    loading = false
                }
                catch { self.error = error.localizedDescription }
            }
            .interactiveDismissDisabled(saving)
            .alert("可能重复收藏", isPresented: $confirmingDuplicate, presenting: duplicate) { _ in
                Button("取消", role: .cancel) {}
                Button("仍然收藏") { save(checkDuplicates: false) }
                    .accessibilityIdentifier("favourite.keepBoth")
            } message: { match in
                let source = SourcesModel.shared.favouriteSourceTitle(for: match, missing: library.missingSources)
                Text("收藏中已有「\(match.title)」（\(source)）。继续保存会保留不同来源的版本。")
            }
            .alert("新建分类", isPresented: $addingCategory) {
                TextField("分类名称", text: $categoryTitle).accessibilityIdentifier("favourite.category.title")
                Button("取消", role: .cancel) {}
                Button("创建") {
                    saving = true
                    Task {
                        let known = Set(library.categories.map(\.id))
                        if await library.addCategory(categoryTitle) {
                            if let category = library.categories.first(where: { !known.contains($0.id) }) {
                                changes[category.id] = true
                            }
                        } else { error = library.error }
                        saving = false
                    }
                }.disabled(categoryTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
    }
}

private struct IncomingRepositoryLink: Identifiable {
    let id = UUID()
    let address: String
}
