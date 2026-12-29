import KototoroShared
import SwiftUI

/// Library ordering, as offered by Android's favourites list.
enum LibrarySort: String, CaseIterable, Identifiable {
    case updated, title, progress
    var id: String { rawValue }
    var title: String {
        switch self {
        case .updated: String(localized: "最近更新")
        case .title: String(localized: "标题")
        case .progress: String(localized: "阅读进度")
        }
    }
}

struct CategoryContent: Identifiable {
    let content: IosSourceContent
    var id: String { content.id }
}

/// The library's works after category, filter and search, with why an empty list is empty.
struct LibraryResults {
    var items: [ContentItem] = []
    /// The category holds no works of this space before any filter or search.
    var categoryEmpty = false
    /// The filter alone leaves nothing (before the search applies).
    var filterEmpty = false
}

/// New category (id nil) or rename of an existing one.
private struct CategoryEditor: Identifiable {
    let id = UUID()
    var category: Int32?
    var title: String
}

/// The library tab: favourites in the shared work layouts, with categories as a compact chip bar.
struct LibraryView: View {
    var library: LibraryModel
    var sources: SourcesModel
    /// The chosen category chip, owned by the tab container.
    @Binding var category: Int32?
    /// Set for a sidebar entry, which shows this one category without chips or paging.
    var fixedCategory: IosCategory? = nil
    @AppStorage("listMode.library") private var mode = ContentListMode.grid
    @AppStorage("list.gridSize.library") private var gridSize = ContentGridSize.legacyDefault
    @AppStorage("library.sort") private var sort = LibrarySort.updated
    @AppStorage("library.kind") private var pageKind = ""
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage(AdultContentFilter.Target.favourites.rawValue) private var hideAdultFavourites = false
    /// Observed so the result count follows the same rule as the cards [ContentCollection] draws.
    @ObservedObject private var tagFilter = TagFilterStore.shared
    @ObservedObject private var customSpaces = CustomSpaceStore.shared
    private var selectedCategory: Int32? {
        get { fixedCategory?.id ?? category }
        nonmutating set { if fixedCategory == nil { category = newValue } }
    }
    @State private var query = ""
    @State private var editor: CategoryEditor?
    @State private var deleting: IosCategory?
    @State private var categoryContent: CategoryContent?
    @State private var managingCategories = false
    @State private var migrating = false
    @State private var trackingScope: LibraryTrackingScope?
    @State private var findingDuplicates = false
    @State private var filtering = false
    @State private var shelf = LibraryShelfSelection()
    @EnvironmentObject private var downloads: DownloadedContent
    /// Batch selection: keys of the works chosen, kept across searches and categories until done.
    @State private var selecting = false
    @State private var selected: Set<String> = []
    @State private var migrationSubset: [IosSourceContent]?
    @State private var confirmingUnfavourite = false
    @State private var deletingWithWorks: IosCategory?
    /// Where the next category's works come in from: the trailing edge when moving forward.
    @State private var swipeEdge: Edge = .trailing
    @State private var scrollPosition = ScrollPosition(edge: .top)
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private final class ItemCache {
        var revision = ""
        var pages: [LibraryCategoryPageID: LibraryResults] = [:]
        var recent: [LibraryCategoryPageID] = []

        func get(_ page: LibraryCategoryPageID, revision: String, compute: () -> LibraryResults) -> LibraryResults {
            if self.revision != revision {
                self.revision = revision
                pages.removeAll()
                recent.removeAll()
            }
            recent.removeAll { $0 == page }
            recent.append(page)
            let results = pages[page] ?? compute()
            pages[page] = results
            if recent.count > 5 { pages.removeValue(forKey: recent.removeFirst()) }
            return results
        }
    }
    @State private var itemCache = ItemCache()

    private var visibleCategories: [IosCategory] {
        // Keep an emptied selection reachable until the user leaves it; space changes return to All.
        library.categories.filter {
            $0.isVisibleInLibrary && (selectedKind == nil || count($0.id) > 0 || $0.id == selectedCategory)
        }
    }
    private var availableKinds: Set<String> { library.favouriteIndex.availableKinds }
    private var selectedKind: String? {
        if spacesEnabled { return ContentSpace.kind(space) }
        return ContentKindPicker.effective(pageKind, available: availableKinds)
    }
    private var collection: LibraryCollectionIndex<IosLibraryEntry>.Slice {
        library.favouriteIndex.slice(mediaKind: selectedKind)
    }

    /// Favourites of the content space (or this page's switch); categories count and list only these.
    private var kindFavourites: [IosLibraryEntry] {
        collection.entries
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                // A pinned header, as the day headings on 记录: it scrolls with the page up to the bar and stays there.
                // As a `safeAreaBar` the row changed the page's insets while the large title and the search field were
                // changing them too, and the three pulled each other out of place.
                LazyVStack(alignment: .leading, spacing: AppSpacing.group, pinnedViews: [.sectionHeaders]) {
                    Section {
                        VStack(alignment: .leading, spacing: AppSpacing.item) {
                            categoryBody(selectedCategory)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    } header: {
                        filterRow(selectedCategory)
                    }
                }
                .padding(.bottom, 24)
                // The app-wide soft top edge again for what is inside this page or pushed from it.
                .scrollEdgeEffectStyle(.soft, for: .top)
            }
            // The soft edge reaches past the bar and would blur the row pinned under it.
            .scrollEdgeEffectStyle(.hard, for: .top)
            .scrollPosition($scrollPosition)
            .refreshable { await library.refresh() }
            // Swiping sideways over the works moves to the previous / next category, like the chips do.
            .gesture(HorizontalSwipeGesture(canMove: canSwipe, onEnded: swipe))
            // The selection's actions take the bottom bar; the tabs come back when it ends.
            .batchSelectionChrome(selecting)
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle(selecting ? String(localized: "已选择 \(selected.count) 部")
                             : fixedCategory?.title ?? String(localized: "作品库"))
            // As on the other tabs. A category opened from the sidebar is a page of its own and keeps the small title.
            .navigationBarTitleDisplayMode(fixedCategory == nil ? .large : .inline)
            .incognitoNavigationSubtitle()
            // The system search field under the title; the search tab stays the app-wide search.
            .pageSearch(text: $query, prompt: String(localized: "搜索作品库"))
            .toolbar {
                if selecting {
                    selectionToolbar
                } else {
                    ToolbarItem(placement: .topBarLeading) {
                        if spacesEnabled { SpaceMenu(allTitle: String(localized: "全部媒体")) }
                    }
                    ToolbarItemGroup(placement: .topBarTrailing) {
                        Button { filtering = true } label: {
                            Label(shelf.count > 0 ? "筛选 \(shelf.count)" : "筛选",
                                  systemImage: shelf.count > 0 ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease")
                        }
                        .accessibilityIdentifier("library.filter")
                        ContentListModeMenu(mode: $mode, gridSize: $gridSize) {
                            VStack(alignment: .leading, spacing: 6) {
                                Text("排序").font(.subheadline)
                                Picker("排序", selection: $sort) {
                                    ForEach(LibrarySort.allCases) { Text($0.title).tag($0) }
                                }
                                .pickerStyle(.segmented)
                                .accessibilityIdentifier("library.sort")
                            }
                        }
                        Menu {
                            Section("分类") {
                                Button("新建分类", systemImage: "folder.badge.plus") {
                                    editor = CategoryEditor(title: "")
                                }
                                .disabled(library.isLoading)
                                .accessibilityIdentifier("category.add")
                                Button("管理分类", systemImage: "slider.horizontal.3") {
                                    managingCategories = true
                                }
                                .disabled(library.isLoading)
                                .accessibilityIdentifier("category.manage")
                            }
                            Section("整理") {
                                Button("选择", systemImage: "checkmark.circle") {
                                    selected.removeAll()
                                    selecting = true
                                }
                                .disabled(visibleItems(selectedCategory).isEmpty)
                                .accessibilityIdentifier("library.select")
                                Button("换源 / 迁移", systemImage: "arrow.triangle.swap") {
                                    migrationSubset = nil
                                    migrating = true
                                }
                                .accessibilityIdentifier("library.migrate")
                                Button("批量关联追踪网站", systemImage: "link") {
                                    trackingScope = LibraryTrackingScope(works: visibleItems(selectedCategory).map(\.content))
                                }
                                .disabled(visibleItems(selectedCategory).isEmpty || library.library == nil)
                                .accessibilityIdentifier("library.linkTracker")
                                Button("查找重复", systemImage: "square.on.square") { findingDuplicates = true }
                                    .accessibilityIdentifier("library.duplicates")
                            }
                        } label: {
                            Label("更多", systemImage: "ellipsis")
                        }
                        .accessibilityIdentifier("library.more")
                    }
                }
            }
            .navigationDestination(isPresented: $findingDuplicates) { LibraryDuplicatesView() }
            .navigationDestination(isPresented: $migrating) {
                LibraryMigrationView(favourites: migrationSubset ?? kindFavourites.map(\.content))
            }
            .sheet(item: $trackingScope) { scope in
                if let tracking = library.library?.tracking {
                    LibraryTrackingSheet(works: scope.works, tracking: tracking, accounts: library.trackingAccounts)
                }
            }
            .sheet(item: $editor) { CategoryEditorSheet(editor: $0) }
            .sheet(isPresented: $filtering) { LibraryFilterSheet(selection: $shelf, entries: kindFavourites) }
            .sheet(item: $categoryContent) { FavouriteCategoriesView(content: $0.content) }
            .sheet(isPresented: $managingCategories) { CategoryManagementSheet() }
            .onChange(of: library.categories) { _, _ in
                if let selectedCategory, !visibleCategories.contains(where: { $0.id == selectedCategory }) {
                    self.selectedCategory = nil
                }
            }
            .onChange(of: selectedKind) { _, _ in selectedCategory = nil }
            .sensoryFeedback(.selection, trigger: selectedCategory)
            .sensoryFeedback(.selection, trigger: selecting)
            .confirmationDialog("删除分类？", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                                titleVisibility: .visible, presenting: deleting) { category in
                Button("仅删除分类", role: .destructive) {
                    Task {
                        if await library.removeCategory(category.id), selectedCategory == category.id { selectedCategory = nil }
                    }
                }
                Button("删除分类并取消收藏其中作品", role: .destructive) { deletingWithWorks = category }
            } message: { category in
                let shared = sharedWorkCount(category.id)
                Text(String(localized: "仅删除分类：作品从这个分类移除，只在此分类中的作品将取消收藏。")
                     + (shared > 0 ? String(localized: "其中 \(shared) 部还在其他分类，会保留。") : ""))
            }
            .confirmationDialog("取消收藏分类中的全部作品？",
                                isPresented: Binding(get: { deletingWithWorks != nil }, set: { if !$0 { deletingWithWorks = nil } }),
                                titleVisibility: .visible, presenting: deletingWithWorks) { category in
                Button("删除“\(category.title)”及 \(count(category.id)) 部作品", role: .destructive) {
                    Task {
                        if await library.removeCategoryWithWorks(category.id), selectedCategory == category.id { selectedCategory = nil }
                    }
                }
            } message: { category in
                let shared = sharedWorkCount(category.id)
                Text(String(localized: "这些作品会从所有分类取消收藏") + (shared > 0 ? String(localized: "，包括其中 \(shared) 部也在其他分类的作品") : "")
                     + String(localized: "。阅读历史不受影响；删除会同步到 Google Drive。"))
            }
            .confirmationDialog("取消收藏所选作品？", isPresented: $confirmingUnfavourite, titleVisibility: .visible) {
                Button("取消收藏 \(selected.count) 部作品", role: .destructive) {
                    let contents = selectedContents
                    Task { if await library.removeFavourites(contents) { endSelection() } }
                }
            } message: {
                Text("作品会从所有分类移除，阅读历史不受影响；删除会同步到 Google Drive。")
            }
        }
    }

    @ViewBuilder
    private func categoryBody(_ category: Int32?) -> some View {
        MissingSourcesNotice().padding(.horizontal)
        if !spacesEnabled && ContentKindPicker.isShown(availableKinds) {
            ContentKindPicker(selection: $pageKind, available: availableKinds).padding(.horizontal)
        }
        if selecting {
            let scope = LibrarySelectionScope.summary(visible: visibleItems(category), selected: selected) {
                ContentMarks.key($0.content)
            }
            if scope.other > 0 {
                Text("本页 \(scope.selected) 部，其他范围已选 \(scope.other) 部")
                    .font(.footnote.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 15)
                    .accessibilityIdentifier("library.selection.scope")
            }
        }
        if let error = library.error, !library.favourites.isEmpty {
            Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.red)
                .padding(.horizontal)
        }
        if showsConditions {
            Text("\(visibleCount(category)) 部结果")
                .font(.footnote.monospacedDigit())
                .foregroundStyle(.secondary)
                .padding(.horizontal, AppSpacing.page)
                .accessibilityIdentifier("library.resultCount")
        }
        content(category)
            .id(category)
            .transition(reduceMotion ? .opacity : .asymmetric(insertion: .move(edge: swipeEdge), removal: .opacity))
    }

    // MARK: Batch selection

    private var selectedContents: [IosSourceContent] {
        kindFavourites.map(\.content).filter { selected.contains(ContentMarks.key($0)) }
    }

    private func endSelection() {
        selecting = false
        selected.removeAll()
    }

    /// Works in the category that also belong to another one, which a works-deleting removal takes out of those too.
    private func sharedWorkCount(_ category: Int32) -> Int {
        (collection.byCategory[category] ?? []).filter { $0.categoryIds.contains { $0.int32Value != category } }.count
    }

    /// Selection temporarily replaces the top bar's buttons, as a source's list does.
    @ToolbarContentBuilder
    private var selectionToolbar: some ToolbarContent {
        let visibleKeys = LibrarySelectionScope.keys(visibleItems(selectedCategory)) {
            ContentMarks.key($0.content)
        }
        let allSelected = !visibleKeys.isEmpty && visibleKeys.isSubset(of: selected)
        ToolbarItem(placement: .topBarLeading) {
            Button("退出多选", systemImage: "xmark") { endSelection() }
                .accessibilityIdentifier("library.selectDone")
        }
        ToolbarItemGroup(placement: .topBarTrailing) {
            Button(allSelected ? String(localized: "取消全选") : String(localized: "全选")) {
                selected = BatchSelection.toggling(visible: visibleKeys, in: selected)
            }
            .disabled(visibleKeys.isEmpty)
            .accessibilityIdentifier("library.selectAll")
        }
        // Batch actions sit at the bottom, under the thumb, as in Photos and Files; the top keeps exit and select all.
        ToolbarItemGroup(placement: .bottomBar) {
            Button("换源", systemImage: "arrow.triangle.swap") {
                migrationSubset = selectedContents
                migrating = true
            }
            .disabled(selected.isEmpty)
            .accessibilityIdentifier("library.selection.migrate")
            Button("关联追踪") {
                trackingScope = LibraryTrackingScope(works: selectedContents)
            }
            .accessibilityLabel("批量关联追踪网站")
            .disabled(selected.isEmpty || library.library == nil)
            .accessibilityIdentifier("library.selection.linkTracker")
            if let category = selectedCategory {
                Button("移出分类", systemImage: "folder.badge.minus") {
                    let contents = selectedContents
                    Task {
                        try? await library.updateCategories(contents, changes: [category: false])
                        endSelection()
                    }
                }
                .disabled(selected.isEmpty)
                .accessibilityIdentifier("library.selection.removeFromCategory")
            }
            Spacer()
            Button("取消收藏", systemImage: "heart.slash", role: .destructive) { confirmingUnfavourite = true }
                .disabled(selected.isEmpty)
                .accessibilityIdentifier("library.selection.unfavourite")
        }
    }

    // MARK: Categories

    /// All followed by the visible categories, in chip order.
    private var categoryOrder: [Int32?] {
        if let fixedCategory { return [Optional(fixedCategory.id)] }
        return [nil] + visibleCategories.map { Optional($0.id) }
    }

    private func canSwipe(_ forward: Bool) -> Bool {
        guard fixedCategory == nil, categoryOrder.count > 1,
              let index = categoryOrder.firstIndex(of: selectedCategory) else { return false }
        return categoryOrder.indices.contains(index + (forward ? 1 : -1))
    }

    private func swipe(_ forward: Bool) {
        guard canSwipe(forward), let index = categoryOrder.firstIndex(of: selectedCategory) else { return }
        let next = index + (forward ? 1 : -1)
        withAnimation(.snappy) { select(categoryOrder[next]) }
    }

    /// Works slide in from the side the category lies on, so chips and swipes read the same way.
    private func select(_ category: Int32?) {
        guard fixedCategory == nil else { return }
        let from = categoryOrder.firstIndex(of: selectedCategory) ?? 0
        let to = categoryOrder.firstIndex(of: category) ?? 0
        swipeEdge = to >= from ? .trailing : .leading
        selectedCategory = category
    }

    /// A chip opens its category from the top: the row is at hand far down the page, where another category's works
    /// would start in the middle.
    private func show(_ category: Int32?) {
        guard category != selectedCategory else { return }
        select(category)
        // Not animated: the page's height changes with the works, and an animated scroll cut short by that stopped a
        // little below the top, with the first works under the pinned row.
        var jump = Transaction()
        jump.disablesAnimations = true
        withTransaction(jump) { scrollPosition.scrollTo(edge: .top) }
        Task { @MainActor in
            // Once more when the new works are laid out and the title is back to its size, unless the reader scrolls.
            try? await Task.sleep(for: .milliseconds(450))
            guard selectedCategory == category, !scrollPosition.isPositionedByUser else { return }
            withTransaction(jump) { scrollPosition.scrollTo(edge: .top) }
        }
    }

    private var showsCategories: Bool { library.schemaVersion != nil && fixedCategory == nil }
    private var showsConditions: Bool { isNarrowed && !library.favourites.isEmpty && !kindFavourites.isEmpty }

    /// Visible categories in one scrollable row with counts; long-press a chip to rename or delete it. The conditions
    /// in effect follow the category they narrow, so both take a single row.
    @ViewBuilder
    private func filterRow(_ categoryID: Int32?) -> some View {
        if showsCategories || showsConditions {
            ScrollViewReader { chips in
                FilterBar {
                    if showsCategories {
                        chip(String(localized: "全部收藏"), count: kindFavourites.count,
                             selected: categoryID == nil) { show(nil) }
                            .accessibilityIdentifier("category.all")
                            .id(Int32?.none)
                        if categoryID == nil { conditionChips }
                        ForEach(visibleCategories, id: \.id) { category in
                            categoryChip(category, selected: categoryID == category.id)
                            if categoryID == category.id { conditionChips }
                        }
                    } else {
                        conditionChips
                    }
                }
                .onAppear { chips.scrollTo(categoryID, anchor: .center) }
                .onChange(of: categoryID) { _, selected in
                    withAnimation(.snappy) { chips.scrollTo(selected, anchor: .center) }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func categoryChip(_ category: IosCategory, selected: Bool) -> some View {
        chip(category.title, count: count(category.id), selected: selected) {
            show(selected ? nil : category.id)
        }
        .accessibilityIdentifier("category.\(category.id)")
        .id(Optional(category.id))
        .contextMenu {
            Button("重命名", systemImage: "pencil") {
                editor = CategoryEditor(category: category.id, title: category.title)
            }
            Button("删除分类", systemImage: "trash", role: .destructive) { deleting = category }
        }
    }

    /// The active conditions as removable chips, bound to the same selection as the filter sheet.
    @ViewBuilder
    private var conditionChips: some View {
        if showsConditions {
            if !trimmedQuery.isEmpty {
                removableChip(String(localized: "搜索“\(trimmedQuery)”"), id: "search") { query = "" }
            }
            ForEach(shelf.chips(sourceTitle: { sources.source(named: $0)?.title ?? $0 })) { chip in
                removableChip(chip.title, id: chip.id) { shelf = shelf.removing(chip.id) }
            }
        }
    }

    private func chip(_ title: String, count: Int, selected: Bool, action: @escaping () -> Void) -> some View {
        FilterChip(title, count: count, selected: selected) { withAnimation(.snappy) { action() } }
    }

    private func count(_ category: Int32) -> Int {
        collection.categoryCounts[category] ?? 0
    }

    // MARK: Works

    /// Cache the current and nearby pages without retaining a full projection for
    /// every category. The closure is evaluated only for a page SwiftUI lays out.
    private func results(for category: Int32?) -> LibraryResults {
        let revision = "\(library.recordsRevision)|\(selectedKind ?? "")|\(sort.rawValue)|\(query)|\(shelf.hashValue)|\(downloads.revision)"
        return itemCache.get(LibraryCategoryPageID(category), revision: revision) {
            computeResults(for: category)
        }
    }

    private func computeResults(for category: Int32?) -> LibraryResults {
        let text = query.trimmingCharacters(in: .whitespaces)
        let categoryEntries = collection.entries(in: category)
        var baseEntries = categoryEntries
        let updates = library.updateChapterCounts
        if shelf.count > 0 {
            // Android's filter groups (shared rule): progress, downloads, chips, state, source, tags.
            let filter = shelf.filter
            let downloaded = downloads.keys
            baseEntries = baseEntries.filter { entry in
                let key = ContentMarks.key(entry.content)
                return IosShelf.shared.accepts(filter: filter, content: entry.content,
                                               progress: entry.hasProgress ? KotlinFloat(value: entry.progress) : nil,
                                               onDevice: downloaded.contains(key), newChapters: Int32(updates[key] ?? 0))
            }
        }
        let entries: [IosLibraryEntry]
        if text.isEmpty {
            entries = baseEntries
        } else {
            entries = baseEntries.filter { entry in
                entry.content.title.localizedCaseInsensitiveContains(text) ||
                entry.content.authors.contains { $0.localizedCaseInsensitiveContains(text) }
            }
        }
        let sorted: [IosLibraryEntry] = switch sort {
        case .updated: entries.sorted { $0.updatedAt > $1.updatedAt }
        case .title: entries.sorted { $0.content.title.localizedStandardCompare($1.content.title) == .orderedAscending }
        case .progress: entries.sorted { ($0.hasProgress ? $0.progress : -1) > ($1.hasProgress ? $1.progress : -1) }
        }
        let filtering = shelf.count > 0
        let computed = sorted.map { entry in
            var item = ContentItem(content: entry.content, progress: entry.hasProgress ? entry.progress : nil)
            // Filtered results spell out the new chapters under the title; the cover keeps its counter.
            if filtering, let count = updates[item.identity], count > 0 {
                item.updateNote = Self.updateNote(count, kind: entry.content.mediaKind)
            }
            return item
        }
        return LibraryResults(items: computed, categoryEmpty: categoryEntries.isEmpty,
                              filterEmpty: filtering && baseEntries.isEmpty)
    }

    private var items: [ContentItem] { results(for: selectedCategory).items }

    /// New chapters as a reader of the kind counts them: episodes for videos, chapters for novels, 话 for comics.
    static func updateNote(_ count: Int, kind: String) -> String {
        switch kind {
        case "VIDEO": String(localized: "\(count) 集更新")
        case "NOVEL": String(localized: "\(count) 章更新")
        default: String(localized: "\(count) 话更新")
        }
    }

    private var trimmedQuery: String { query.trimmingCharacters(in: .whitespaces) }
    private var isNarrowed: Bool { shelf.count > 0 || !trimmedQuery.isEmpty }

    /// The cards the collection will actually draw, by its own visibility rule (tag blacklist, the favourites' adult
    /// target and a custom Space's sources), so "N results" never disagrees with the grid.
    private func visibleCount(_ category: Int32?) -> Int {
        visibleItems(category).count
    }

    private func visibleItems(_ category: Int32?) -> [ContentItem] {
        let custom = ContentSpace.isCustom(space) ? ContentSpace.activeCustom() : nil
        return ContentVisibility.shown(results(for: category).items, hideAdult: hideAdultFavourites,
                                       tagFilter: tagFilter, custom: custom, sources: sources)
    }

    private func removableChip(_ title: String, id: String, remove: @escaping () -> Void) -> some View {
        RemovableFilterChip(title: title) { withAnimation(.snappy) { remove() } }
            .accessibilityIdentifier("library.filter.chip.\(id)")
    }

    @ViewBuilder
    private func clearFilterButton(prominent: Bool) -> some View {
        let button = Button("清除筛选") { withAnimation(.snappy) { shelf = LibraryShelfSelection() } }
            .accessibilityIdentifier("library.empty.clearFilter")
        if prominent { button.buttonStyle(.borderedProminent) } else { button.buttonStyle(.bordered) }
    }

    private func clearSearchButton() -> some View {
        Button("清除搜索") { withAnimation(.snappy) { query = "" } }
            .buttonStyle(.bordered)
            .accessibilityIdentifier("library.empty.clearSearch")
    }

    @ViewBuilder
    private func content(_ category: Int32?) -> some View {
        if library.isLoading && library.favourites.isEmpty {
            ProgressView("正在读取作品库…").frame(maxWidth: .infinity).padding(.top, 80)
        } else if let error = library.error, library.favourites.isEmpty {
            ContentUnavailableView {
                Label("作品库暂时不可用", systemImage: "exclamationmark.triangle")
            } description: {
                Text(error)
            } actions: {
                Button("重试") { Task { await library.load() } }
            }
        } else if library.favourites.isEmpty {
            ContentUnavailableView("作品库是空的", systemImage: "books.vertical",
                                   description: Text("在作品详情页点击收藏，作品会出现在这里；可以在右上角菜单中新建分类来整理。"))
                .padding(.top, 60)
                .accessibilityIdentifier("library.empty")
        } else if let runtime = sources.runtime {
            let results = self.results(for: category)
            let shown = results.items
            if shown.isEmpty {
                if kindFavourites.isEmpty {
                    SpaceEmptyView(what: String(localized: "收藏")).padding(.top, 40)
                } else if results.categoryEmpty {
                    ContentUnavailableView("这个分类还没有作品", systemImage: "folder",
                                           description: Text("在来源列表长按作品，或在详情页点收藏时选择分类。"))
                        .padding(.top, 40)
                        .accessibilityIdentifier("library.empty.category")
                } else if results.filterEmpty {
                    ContentUnavailableView {
                        Label("当前筛选没有匹配作品", systemImage: "line.3.horizontal.decrease.circle")
                    } description: {
                        Text("移除部分条件，或清除筛选后查看这个分类的全部作品。")
                    } actions: {
                        clearFilterButton(prominent: true)
                        if !trimmedQuery.isEmpty { clearSearchButton() }
                    }
                    .padding(.top, 40)
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier("library.empty.filter")
                } else {
                    ContentUnavailableView {
                        Label("没有找到“\(trimmedQuery)”", systemImage: "magnifyingglass")
                    } description: {
                        Text("检查拼写，或换个关键词再试。")
                    } actions: {
                        clearSearchButton()
                        if shelf.count > 0 { clearFilterButton(prominent: false) }
                    }
                    .padding(.top, 40)
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier("library.empty.search")
                }
            } else {
                ContentCollection(runtime: runtime, items: shown, mode: mode, identifierPrefix: "favourite.", gridSize: gridSize,
                                  marksFavourites: false, selectedKeys: selecting ? selected : nil,
                                  onSelect: { item in
                                      let key = ContentMarks.key(item.content)
                                      if !selected.insert(key).inserted { selected.remove(key) }
                                  }, gridInset: 15, gridSpacing: 9) { item in
                    SourceDetailsView(runtime: runtime, content: item.content)
                } actions: { item in
                    Button("整理分类", systemImage: "folder") { categoryContent = CategoryContent(content: item.content) }
                    Button("选择多个", systemImage: "checkmark.circle") {
                        selected = [ContentMarks.key(item.content)]
                        selecting = true
                    }
                    .accessibilityIdentifier("library.select")
                    Button("取消收藏", systemImage: "heart.slash", role: .destructive) {
                        Task { try? await library.setFavourite(item.content, favourite: false) }
                    }
                }
            }
        } else {
            ProgressView().frame(maxWidth: .infinity).padding(.top, 80)
        }
    }
}

/// Edit a local snapshot so cancelling never writes ordering or visibility changes.
private struct CategoryManagementSheet: View {
    @Environment(LibraryModel.self) private var library
    @Environment(\.dismiss) private var dismiss
    @State private var ordered: [IosCategory] = []
    @State private var visible: Set<Int32> = []
    @State private var saving = false
    @State private var reordering = false
    @State private var deleting: IosCategory?
    @State private var deletingWithWorks: IosCategory?

    /// Active favourites of a category in every space; deleting acts on all of them.
    private func works(in category: Int32) -> [IosLibraryEntry] {
        library.favourites.filter { $0.categoryIds.contains { $0.int32Value == category } }
    }
    private func sharedCount(_ category: Int32) -> Int {
        works(in: category).filter { $0.categoryIds.contains { $0.int32Value != category } }.count
    }
    private func forget(_ category: Int32) {
        ordered.removeAll { $0.id == category }
        visible.remove(category)
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(ordered, id: \.id) { category in
                        HStack(spacing: 12) {
                        Button { deleting = category } label: {
                            Image(systemName: "minus.circle.fill").foregroundStyle(.red).imageScale(.large)
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel("删除分类 \(category.title)")
                        .accessibilityIdentifier("category.delete.\(category.id)")
                        Toggle(isOn: Binding(get: { visible.contains(category.id) }, set: { shown in
                            if shown { visible.insert(category.id) } else { visible.remove(category.id) }
                        })) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(category.title)
                                Text("在书架显示").font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        .accessibilityIdentifier("category.visibility.\(category.id)")
                        }
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            Button("删除", systemImage: "trash", role: .destructive) { deleting = category }
                        }
                    }
                    .onMove { ordered.move(fromOffsets: $0, toOffset: $1) }
                } header: {
                    HStack {
                        Text("分类")
                        Spacer()
                        Button(reordering ? "完成排序" : "调整顺序") { withAnimation { reordering.toggle() } }
                            .font(.subheadline).textCase(nil)
                            .accessibilityIdentifier("category.reorder")
                    }
                } footer: {
                    Text("点左侧红色按钮或左滑分类可删除；点“调整顺序”后拖动右侧手柄排序。隐藏的分类仍可在整理分类中使用，作品仍出现在“全部”中。")
                }
                if ordered.isEmpty { Text("还没有分类，请先添加分类。").foregroundStyle(.secondary) }
                if let error = library.error { Text(error).foregroundStyle(.red) }
            }
            .environment(\.editMode, .constant(reordering ? .active : .inactive))
            .disabled(saving)
            .navigationTitle("管理分类")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }.disabled(saving)
                        .accessibilityIdentifier("category.manage.cancel")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        saving = true
                        Task {
                            let saved = await library.saveCategoryLayout(ordered, visible: visible)
                            saving = false
                            if saved { dismiss() }
                        }
                    }
                    .disabled(saving)
                    .accessibilityIdentifier("category.manage.save")
                }
            }
            .onAppear {
                ordered = library.categories
                visible = Set(ordered.filter(\.isVisibleInLibrary).map(\.id))
            }
            .interactiveDismissDisabled(saving)
            .confirmationDialog("删除分类？", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                                titleVisibility: .visible, presenting: deleting) { category in
                Button("仅删除分类", role: .destructive) {
                    Task { if await library.removeCategory(category.id) { forget(category.id) } }
                }
                Button("删除分类并取消收藏其中作品", role: .destructive) { deletingWithWorks = category }
            } message: { category in
                let shared = sharedCount(category.id)
                Text(String(localized: "仅删除分类：作品从这个分类移除，只在此分类中的作品将取消收藏。")
                     + (shared > 0 ? String(localized: "其中 \(shared) 部还在其他分类，会保留。") : "")
                     + String(localized: "删除会立即生效，不受“取消”影响。"))
            }
            .confirmationDialog("取消收藏分类中的全部作品？",
                                isPresented: Binding(get: { deletingWithWorks != nil }, set: { if !$0 { deletingWithWorks = nil } }),
                                titleVisibility: .visible, presenting: deletingWithWorks) { category in
                Button("删除“\(category.title)”及 \(works(in: category.id).count) 部作品", role: .destructive) {
                    Task { if await library.removeCategoryWithWorks(category.id) { forget(category.id) } }
                }
            } message: { category in
                let shared = sharedCount(category.id)
                Text(String(localized: "这些作品会从所有分类取消收藏") + (shared > 0 ? String(localized: "，包括其中 \(shared) 部也在其他分类的作品") : "")
                     + String(localized: "。阅读历史不受影响；删除会同步到 Google Drive。"))
            }
        }
    }
}

private struct CategoryEditorSheet: View {
    @State var editor: CategoryEditor
    @Environment(LibraryModel.self) private var library
    @Environment(\.dismiss) private var dismiss
    @State private var saving = false

    var body: some View {
        NavigationStack {
            Form {
                TextField("分类名称", text: $editor.title)
                    .accessibilityIdentifier("category.title")
                if let error = library.error { Text(error).foregroundStyle(.red) }
            }
            .navigationTitle(editor.category == nil ? "新建分类" : "重命名分类")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        saving = true
                        Task {
                            let saved = if let id = editor.category { await library.renameCategory(id, to: editor.title) }
                                else { await library.addCategory(editor.title) }
                            saving = false
                            if saved { dismiss() }
                        }
                    }
                    .disabled(editor.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || saving)
                    .accessibilityIdentifier("category.save")
                }
            }
            .interactiveDismissDisabled(saving)
        }
        .presentationDetents([.medium])
    }
}

/// A non-optional tag keeps All distinct from SwiftUI's "no selection".
private enum LibraryCategoryPageID: Hashable, Identifiable {
    case all
    case category(Int32)

    init(_ categoryID: Int32?) { self = categoryID.map(Self.category) ?? .all }
    var id: Self { self }
    var categoryID: Int32? {
        if case .category(let id) = self { return id }
        return nil
    }
}

private struct LibraryTrackingScope: Identifiable {
    let id = UUID()
    let works: [IosSourceContent]
}

private struct CatalogueProgress {
    let site: String
    let index: Int
    let count: Int
    var completed = 0
    var total: Int?
    var matched = 0
    var failed = 0
}

private final class CatalogueListener: IosFavouriteSearchListener {
    private let update: @MainActor (Int, Int, Int, Int) -> Void

    init(_ update: @escaping @MainActor (Int, Int, Int, Int) -> Void) { self.update = update }

    func onProgress(completed: Int32, total: Int32, matched: Int32, failed: Int32) {
        DispatchQueue.main.async {
            MainActor.assumeIsolated { self.update(Int(completed), Int(total), Int(matched), Int(failed)) }
        }
    }
}

private struct LibraryTrackingSheet: View {
    let works: [IosSourceContent]
    let tracking: IosTracking
    @ObservedObject var accounts: TrackingAccountsModel
    @Environment(\.dismiss) private var dismiss
    @State private var review: IosFavouriteReview?
    @State private var cancellation: IosCancellation?
    @State private var progress: CatalogueProgress?
    @State private var chosenSites: Set<Int32> = []
    @State private var personalPreview: IosPersonalFavouritePreview?
    @State private var personalMode = false
    @State private var personalSite: Int32?
    @State private var selected: Set<String> = []
    @State private var request: Task<Void, Never>?
    @State private var applying = false
    @State private var linked: Int?
    @State private var failure: String?

    private let publicSites: [IosTrackingSite]
    private let eligibleCounts: [Int32: Int]

    init(works: [IosSourceContent], tracking: IosTracking, accounts: TrackingAccountsModel) {
        self.works = works
        self.tracking = tracking
        self.accounts = accounts
        let kinds = works.reduce(into: [String: Int]()) { $0[$1.mediaKind, default: 0] += 1 }
        let counts = Dictionary(uniqueKeysWithValues: tracking.sites.map { site in
            (site.id, kinds.reduce(0) { $0 + (site.supports(mediaKind: $1.key) ? $1.value : 0) })
        })
        eligibleCounts = counts
        publicSites = tracking.sites.filter { counts[$0.id, default: 0] > 0 }
    }

    private func siteLabel(_ site: IosTrackingSite, batchSearch: Bool) -> some View {
        let count = eligibleCounts[site.id, default: 0]
        let scope = count == works.count ? "" : " · " + String(localized: "适用 \(count)/\(works.count) 部")
        return VStack(alignment: .leading, spacing: 3) {
            Text(site.title)
            Text(site.catalogLabel(batchSearch: batchSearch) + scope)
                .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
        }
    }

    private var personalSites: [IosTrackingSite] {
        publicSites.filter { $0.supportsAccount && accounts.accounts[$0.id] != nil }
    }

    var body: some View {
        NavigationStack {
            List {
                if progress == nil, let failure { Text(failure).foregroundStyle(.secondary) }
                if let progress {
                    Section {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(verbatim: "\(progress.site) · \(progress.index)/\(progress.count)")
                                .font(.headline)
                            if let total = progress.total {
                                if total > 0 {
                                    ProgressView(value: Double(progress.completed), total: Double(total))
                                }
                                Text("本批已查询 \(progress.completed)/\(total) · 匹配 \(progress.matched) · 失败 \(progress.failed)")
                                    .font(.subheadline).foregroundStyle(.secondary).monospacedDigit()
                            } else {
                                ProgressView()
                            }
                        }
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier("library.catalogProgress")
                        Button("取消查询", role: .cancel) { cancelSearch() }
                            .accessibilityIdentifier("library.cancelCatalogSearch")
                    }
                } else if request != nil {
                    ProgressView()
                } else if let review {
                    catalogueResults(review)
                } else if let linked {
                    Text("已关联 \(linked) 部作品")
                } else if let personalPreview {
                    if personalPreview.matches.isEmpty {
                        Text("个人追踪列表中没有找到唯一匹配。")
                    } else {
                        selectAll(personalPreview.matches)
                        ForEach(personalPreview.matches, id: \.key) { match in matchRow(match, showSite: false) }
                    }
                } else if personalMode {
                    Section {
                        ForEach(personalSites, id: \.id) { site in
                            Button { searchPersonal(site.id) } label: { siteLabel(site, batchSearch: false) }
                        }
                    } header: {
                        Text("仅匹配你已加入个人追踪列表的条目，不会修改网站上的状态或进度。")
                    }
                } else {
                    Section {
                        if publicSites.isEmpty {
                            Text("暂无可关联所选作品的追踪网站。").foregroundStyle(.secondary)
                        }
                        ForEach(publicSites, id: \.id) { site in
                            Button {
                                if !chosenSites.insert(site.id).inserted { chosenSites.remove(site.id) }
                            } label: {
                                Label {
                                    siteLabel(site, batchSearch: true)
                                } icon: {
                                    Image(systemName: chosenSites.contains(site.id) ? "checkmark.circle.fill" : "circle")
                                }
                            }
                            .accessibilityAddTraits(chosenSites.contains(site.id) ? .isSelected : [])
                            .accessibilityIdentifier("library.catalogSite.\(site.id)")
                        }
                    } header: {
                        Text("可选择多个网站，无需登录。每站每批最多查询 12 部作品，只在本机保存勾选的关联。")
                    }
                    if !personalSites.isEmpty {
                        Section {
                            Button("从我的追踪列表匹配", systemImage: "person.crop.circle") { personalMode = true }
                                .accessibilityIdentifier("library.personalTrackerList")
                        }
                    }
                }
                if request == nil, personalMode, let personalSite, linked == nil {
                    Button("刷新作品库") { searchPersonal(personalSite) }
                }
            }
            .navigationTitle(personalMode ? String(localized: "从我的追踪列表匹配") : String(localized: "批量关联追踪网站"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    if personalMode {
                        Button("返回") { backFromPersonal() }.disabled(request != nil)
                    } else {
                        Button("关闭") { dismiss() }.disabled(applying)
                    }
                }
                if !personalMode && review == nil {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("搜索所选网站") { search(publicSites.map(\.id).filter(chosenSites.contains), after: nil) }
                            .disabled(chosenSites.isEmpty || request != nil)
                            .accessibilityIdentifier("library.searchTrackerSites")
                    }
                } else if !selected.isEmpty {
                    ToolbarItem(placement: .confirmationAction) {
                        if personalMode {
                            Button("关联 \(selected.count) 部") { apply() }.disabled(request != nil)
                        } else {
                            Button("保存 \(selected.count) 项关联") { apply() }.disabled(request != nil)
                        }
                    }
                }
            }
        }
        .task { await accounts.prepare(tracking) }
        .interactiveDismissDisabled(applying)
        .onDisappear {
            if cancellation != nil { cancelSearch() } else { request?.cancel() }
        }
    }

    @ViewBuilder
    private func catalogueResults(_ review: IosFavouriteReview) -> some View {
        if let linked { Text("已保存 \(linked) 项关联") }
        if review.matches.isEmpty {
            if linked == nil { Text("本批没有唯一匹配的结果。") }
        } else {
            let groups = Dictionary(grouping: review.matches, by: \.workKey)
            let order = orderedWorks(review.matches)
            Section {
                selectAll(review.matches)
            }
            ForEach(order, id: \.self) { key in
                if let rows = groups[key], let first = rows.first {
                    Section {
                        ForEach(rows, id: \.key) { match in
                            matchRow(match, showSite: true)
                        }
                    } header: {
                        Text(first.title)
                    }
                }
            }
        }
        ForEach(review.sites, id: \.service) { page in
            let title = page.title
            Section {
                Text("已查询 \(Int(page.searched)) · 失败 \(Int(page.failed)) · 剩余 \(Int(page.remaining))")
                if page.remaining > 0 {
                    Button("查询 \(title) 下一批") { search([page.service], after: review) }
                }
            } header: {
                Text(title)
            }
        }
    }

    private func orderedWorks(_ rows: [IosFavouriteMatch]) -> [String] {
        var seen = Set<String>()
        return rows.map(\.workKey).filter { seen.insert($0).inserted }
    }

    private func selectAll(_ rows: [IosFavouriteMatch]) -> some View {
        let keys = Set(rows.map(\.key))
        let all = keys.isSubset(of: selected)
        return Button(all ? String(localized: "取消全选") : String(localized: "全选")) {
            selected = all ? [] : keys
        }
    }

    private func matchRow(_ match: IosFavouriteMatch, showSite: Bool) -> some View {
        Button {
            if !selected.insert(match.key).inserted { selected.remove(match.key) }
        } label: {
            HStack {
                Image(systemName: selected.contains(match.key) ? "checkmark.circle.fill" : "circle")
                VStack(alignment: .leading) {
                    Text(showSite ? match.siteTitle : match.title)
                    Text("\(match.source) → \(match.remoteTitle) (#\(match.remoteId))")
                        .font(.caption).foregroundStyle(.secondary)
                    if match.viaSiteLink {
                        Text("已在详情页关联到此条目").font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .accessibilityAddTraits(selected.contains(match.key) ? .isSelected : [])
    }

    private func backFromPersonal() {
        failure = nil
        linked = nil
        selected.removeAll()
        if personalSite != nil {
            personalSite = nil
            personalPreview = nil
        } else {
            personalMode = false
        }
    }

    private func cancelSearch() {
        request?.cancel()
        cancellation?.cancel()
        cancellation = nil
        progress = nil
        request = nil
    }

    private func search(_ sites: [Int32], after previous: IosFavouriteReview?) {
        guard request == nil, !sites.isEmpty else { return }
        let token = IosCancellation()
        cancellation = token
        request = Task { @MainActor in
            defer {
                if cancellation === token {
                    cancellation = nil
                    progress = nil
                    request = nil
                }
            }
            // Leave the previous review and its notices intact until the whole search finishes.
            var joined = previous
            var searchFailure: String?
            for (offset, site) in sites.enumerated() {
                guard !Task.isCancelled, let provider = tracking.sites.first(where: { $0.id == site }) else { return }
                let index = offset + 1
                progress = CatalogueProgress(site: provider.title, index: index, count: sites.count)
                let listener = CatalogueListener { completed, total, matched, failed in
                    guard cancellation === token, progress?.index == index else { return }
                    progress = CatalogueProgress(site: provider.title, index: index, count: sites.count,
                                                 completed: completed, total: total, matched: matched, failed: failed)
                }
                do {
                    joined = try await tracking.previewFavouriteSite(service: site, contents: works, previous: joined,
                                                                     cancellation: token, listener: listener)
                } catch {
                    guard !Task.isCancelled else { return }
                    searchFailure = error.localizedDescription
                }
            }
            guard !Task.isCancelled, cancellation === token else { return }
            review = joined
            failure = searchFailure
            linked = nil
        }
    }

    private func searchPersonal(_ service: Int32) {
        personalSite = service
        personalPreview = nil
        failure = nil
        linked = nil
        selected.removeAll()
        request = Task {
            defer { request = nil }
            do {
                let result = try await accounts.previewPersonalFavourites(service: service, works: works)
                guard !Task.isCancelled else { return }
                selected = Set(result.matches.filter(\.viaSiteLink).map(\.key))
                personalPreview = result
            } catch {
                if !Task.isCancelled { failure = error.localizedDescription }
            }
        }
    }

    private func apply() {
        applying = true
        failure = nil
        let keys = Array(selected)
        request = Task {
            defer { applying = false; request = nil }
            do {
                if let personalPreview {
                    linked = try await accounts.applyPersonalFavourites(preview: personalPreview, keys: keys)
                } else if let review {
                    linked = try await tracking.applyFavouriteLinks(review: review, keys: keys).intValue
                    self.review = review.without(keys: keys)
                }
                selected.removeAll()
            } catch {
                failure = error.localizedDescription
            }
        }
    }
}

/// A horizontal page swipe that wins over the cells' taps. A SwiftUI drag runs beside the cells' navigation links,
/// so lifting the finger at the end of a swipe still opened the work under it; a UIKit pan cancels the touches it
/// takes, so the links never see that touch end. Vertical drags, the chip bar's horizontal scroll and segmented
/// controls are left alone.
struct HorizontalSwipeGesture: UIGestureRecognizerRepresentable {
    /// A swipe back that starts this close to the window's leading edge is left to the navigation's back swipe.
    var edgeInset: CGFloat = 0
    let canMove: (_ forward: Bool) -> Bool
    let onEnded: (_ forward: Bool) -> Void

    init(edgeInset: CGFloat = 0, canMove: @escaping (_ forward: Bool) -> Bool = { _ in true },
         onEnded: @escaping (_ forward: Bool) -> Void) {
        self.edgeInset = edgeInset
        self.canMove = canMove
        self.onEnded = onEnded
    }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        context.coordinator.canMove = canMove
        context.coordinator.onEnded = onEnded
        context.coordinator.edgeInset = edgeInset
        pan.delegate = context.coordinator
        pan.cancelsTouchesInView = true
        return pan
    }

    func updateUIGestureRecognizer(_ recognizer: UIPanGestureRecognizer, context: Context) {
        let coordinator = context.coordinator
        coordinator.canMove = canMove
        coordinator.onEnded = onEnded
        coordinator.edgeInset = edgeInset
        coordinator.rightToLeft = recognizer.view.map { $0.effectiveUserInterfaceLayoutDirection == .rightToLeft } ?? false
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        guard recognizer.state == .ended else { return }
        let dx = recognizer.translation(in: recognizer.view).x
        guard abs(dx) > 60 else { return }
        let coordinator = context.coordinator
        let rightToLeft = recognizer.view.map { $0.effectiveUserInterfaceLayoutDirection == .rightToLeft }
            ?? coordinator.rightToLeft
        let forward = rightToLeft ? dx > 0 : dx < 0
        guard coordinator.canMove(forward) else { return }
        coordinator.onEnded(forward)
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var canMove: (_ forward: Bool) -> Bool = { _ in true }
        var onEnded: (_ forward: Bool) -> Void = { _ in }
        var rightToLeft = false
        var edgeInset: CGFloat = 0

        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard let pan = recognizer as? UIPanGestureRecognizer else { return false }
            // The pan begins after a few points of movement; that movement says more than an instantaneous velocity.
            var motion = pan.translation(in: pan.view)
            if motion == .zero { motion = pan.velocity(in: pan.view) }
            guard abs(motion.x) > abs(motion.y) * 1.5 else { return false }
            let rightToLeft = pan.view.map { $0.effectiveUserInterfaceLayoutDirection == .rightToLeft }
                ?? self.rightToLeft
            self.rightToLeft = rightToLeft
            let forward = rightToLeft ? motion.x > 0 : motion.x < 0
            if !forward, edgeInset > 0, let window = pan.view?.window {
                let start = pan.location(in: window).x - pan.translation(in: window).x
                let fromEdge = rightToLeft ? window.bounds.width - start : start
                if fromEdge < edgeInset { return false }
            }
            return canMove(forward)
        }

        /// Touches in a horizontally scrolling view (the category chips), a segmented control or a switch use that
        /// control: dragging a switch's knob does not turn the page.
        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            var view = touch.view
            while let current = view {
                if current is UISegmentedControl || current is UISwitch { return false }
                if let scroll = current as? UIScrollView,
                   scroll.contentSize.width > scroll.bounds.width + 1 { return false }
                view = current.superview
            }
            return true
        }

        /// The page's vertical scroll keeps running; any other gesture (a cell's tap) gives way.
        func gestureRecognizer(_ recognizer: UIGestureRecognizer,
                               shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            // Only the scroll view's own scrolling pan; other pans attached to a scroll view keep their exclusivity.
            guard let scroll = other.view as? UIScrollView else { return false }
            return other === scroll.panGestureRecognizer
        }

        /// When a previous page exists, the edge back swipe waits for this page swipe and moves to that page.
        /// On the first page the back swipe is left to the navigation controller.
        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                               shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            guard canMove(false), let navigation = Self.navigationController(for: gestureRecognizer.view) else {
                return false
            }
            return other === navigation.interactivePopGestureRecognizer ||
                other === navigation.interactiveContentPopGestureRecognizer
        }

        private static func navigationController(for view: UIView?) -> UINavigationController? {
            var responder: UIResponder? = view
            while let current = responder {
                if let navigation = current as? UINavigationController { return navigation }
                if let controller = current as? UIViewController,
                   let navigation = controller.navigationController { return navigation }
                responder = current.next
            }
            return nil
        }
    }
}
