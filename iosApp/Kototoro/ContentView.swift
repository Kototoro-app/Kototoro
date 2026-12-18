import SwiftUI
import KototoroShared

struct ContentView: View {
    private enum MainTab: Hashable { case browse, library, records, settings, search }
    var library: LibraryModel
    @State private var sources = SourcesModel.shared
    @StateObject private var storage = ReaderStorageModel()
    @StateObject private var downloads = ReaderDownloadQueue(
        file: NativeSourceTransport.downloadQueueFile
    )
    /// The shared instance, like `sources`: a `State` default is evaluated on every initialization of this view, and
    /// a new model reads and decodes the extension display metadata from disk on the main actor.
    @State private var repositories = RepositoriesModel.shared
    @Environment(\.scenePhase) private var scenePhase
    @State private var incomingLink: IncomingRepositoryLink?
    @State private var openedFileMessage: String?
    @State private var globalSearchQuery = ""
    @State private var selectedTab = MainTab.browse
    @State private var resumed: CategoryContent?
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    /// The tab bar minimizes while scrolling down and returns on scrolling up, like Apple Music's; on by default.
    @AppStorage(TabBarSettings.minimizeKey) private var minimizesTabBar = true

    private var resumeLatest: IosLibraryEntry? {
        ContentSpace.latest(in: library.history, enabled: spacesEnabled, space: space)
    }

    var body: some View {
        let latest = resumeLatest
        TabView(selection: $selectedTab) {
            // Browse leads the tab bar and is the launch tab: the tracking-site home is the app's front page.
            Tab("浏览", systemImage: "safari", value: MainTab.browse) {
                SourcesView(library: library, model: sources)
            }
            Tab("作品库", systemImage: "books.vertical", value: MainTab.library) {
                LibraryView(library: library, sources: sources)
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
        .environment(library)
        .environment(sources)
        .environmentObject(downloads)
        .environmentObject(downloads.downloaded)
        .environmentObject(storage)
        .environment(repositories)
        .task(id: library.library != nil) {
            await library.googleDrive.sync(library, trigger: .launch)
        }
        .task(id: library.mergeRevision) {
            guard library.mergeRevision > 0 else { return }
            await sources.refreshSettings()
        }
        .task(id: "\(library.recordsRevision)|\(sources.isLoading)|\(sources.catalogRevision)") {
            guard sources.runtime != nil, !sources.isLoading else { return }
            await library.refreshMissingSources(installed: sources.sources.map(\.name))
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background {
                let save = ReaderBackgroundSave()
                save.begin(name: "pause-downloads")
                Task {
                    defer { save.end() }
                    await downloads.setForeground(false)
                }
                BackgroundUpdates.shared.schedule()
                BackgroundSync.shared.schedule()
            } else if phase == .active {
                Task { await downloads.setForeground(true) }
                Task { await repositories.checkForUpdates(force: false) }
                Task { await library.googleDrive.sync(library, trigger: .launch) }
                Task { await WebDavConfig.backUpIfDue(library.library) }
            }
        }
        .onOpenURL { url in
            // ASWebAuthenticationSession owns these callbacks; they must never open the repository importer.
            guard !TrackingAccountsModel.isAuthorizationCallback(url) else { return }
            guard url.scheme != GoogleDriveOAuth.configured?.scheme else { return }
            // The home-screen widget opens a work of the history (kototoro://continue?key=…).
            if url.scheme == "kototoro", url.host == "continue" {
                let key = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "key" }?.value
                if let entry = library.history.first(where: { ContentMarks.key($0.content) == key }) {
                    resumed = CategoryContent(content: entry.content)
                }
                return
            }
            // Files shared to the app ("用 Kototoro 打开") become local works; links add repositories.
            guard url.isFileURL else { incomingLink = IncomingRepositoryLink(address: url.absoluteString); return }
            guard let runtime = sources.runtime else { return }
            Task {
                openedFileMessage = await LocalImport.run([url], runtime: runtime)
                    ?? String(localized: "已导入“\(url.deletingPathExtension().lastPathComponent)”，可在“浏览 · 本地作品”中查看")
            }
        }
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
            // A sheet on this modifier chain sits outside the injected environment; pass the models explicitly.
            .environment(library)
            .environment(sources)
            .environmentObject(downloads)
            .environmentObject(downloads.downloaded)
            .environmentObject(storage)
            .environment(repositories)
        }
        .task(id: library.library == nil) {
            guard let database = library.library else { return }
            await downloads.prepare()
            await storage.prepare(queue: downloads)
            sources.attach(database)
            repositories.attach(library: database, sources: sources)
            if let runtime = sources.runtime { downloads.attach(runtime: runtime) }
            await sources.load()
            await library.refresh()
            await storage.trimAutomatically()
            await CustomSpaceStore.shared.load(database)
            if ProcessInfo.processInfo.environment["KOTOTORO_RUN_UPDATE_REFRESH"] == "1" { await BackgroundUpdates.shared.run() }
            await repositories.checkForUpdates(force: false)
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
