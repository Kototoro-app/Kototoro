import KototoroShared
import SwiftUI

/// Android's multi-source search: every enabled source (pinned first, then the manual order) is queried with at most
/// bounded requests in flight; each source keeps its own row, state and retry, and the library and history are searched
/// locally first.
@MainActor
final class GlobalSearchModel: ObservableObject {
    enum Status {
        case loading
        case done([IosSourceContent])
        case failed(String)
    }

    struct Row: Identifiable {
        let source: IosSource
        var status: Status
        var id: String { source.name }
    }

    @Published private(set) var rows: [Row] = []
    /// Sources that answered with works, in the order they answered. Results are shown in this order so a source
    /// finishing later only adds below what is on screen; rows never move or collapse under the reader.
    @Published private(set) var arrived: [Row] = []
    @Published private(set) var completed = 0
    @Published private(set) var isSearching = false
    @Published private(set) var submitted = ""
    private var task: Task<Void, Never>?
    private static let parallelism = 6
    private var rowIndex: [String: Int] = [:]
    /// Invalidates in-flight work so a cancelled or replaced search can never write into the current results.
    private var generation = 0

    func search(_ query: String, sources: [IosSource], runtime: IosSources) {
        task?.cancel()
        generation += 1
        let token = generation
        submitted = query
        rows = sources.map { Row(source: $0, status: .loading) }
        arrived = []
        rowIndex = Dictionary(uniqueKeysWithValues: sources.enumerated().map { ($0.element.name, $0.offset) })
        completed = 0
        isSearching = !sources.isEmpty
        task = Task { await run(query, sources: sources, runtime: runtime, token: token) }
    }

    func retryFailed(runtime: IosSources) {
        let failed = rows.filter { if case .failed = $0.status { true } else { false } }.map(\.source)
        guard !failed.isEmpty, !isSearching else { return }
        task?.cancel()
        generation += 1
        let token = generation
        for source in failed { update(source.name, .loading) }
        completed -= failed.count
        isSearching = true
        let query = submitted
        task = Task { await run(query, sources: failed, runtime: runtime, token: token) }
    }

    func cancel() {
        task?.cancel()
        task = nil
        generation += 1
        submitted = ""
        rows = []
        arrived = []
        rowIndex = [:]
        completed = 0
        isSearching = false
    }

    private func run(_ query: String, sources: [IosSource], runtime: IosSources, token: Int) async {
        await withTaskGroup(of: (String, Status).self) { group in
            var pending = sources[...]
            func startNext() {
                guard !Task.isCancelled, let source = pending.popFirst() else { return }
                group.addTask {
                    do {
                        try Task.checkCancellation()
                        let found = try await runtime.filteredPage(sourceName: source.name, page: 0, loadedCount: 0,
                                                                   query: query, selection: nil)
                        try Task.checkCancellation()
                        var seen = Set<String>()
                        return (source.name, .done(found.filter { seen.insert(ContentMarks.key($0)).inserted }))
                    } catch is CancellationError {
                        return (source.name, .failed(""))
                    } catch {
                        return (source.name, .failed(SourceErrorText.describe(error)))
                    }
                }
            }
            for _ in 0..<min(Self.parallelism, sources.count) {
                startNext()
            }
            var buffer: [(String, Status)] = []
            var lastFlush = Date()
            var firstHitDelivered = false
            for await (name, status) in group {
                guard !Task.isCancelled, token == generation else {
                    group.cancelAll()
                    break
                }
                buffer.append((name, status))
                let hit: Bool
                if case .done(let works) = status {
                    hit = !works.isEmpty
                } else {
                    hit = false
                }
                let now = Date()
                // The first non-empty hit is shown at once instead of waiting for another response or the batch timer;
                // later arrivals still batch up to four results or 0.15 s, and every batch keeps browse order.
                if (hit && !firstHitDelivered) || buffer.count >= 4 || now.timeIntervalSince(lastFlush) >= 0.15 {
                    applyBatch(buffer, token: token)
                    if hit { firstHitDelivered = true }
                    buffer.removeAll(keepingCapacity: true)
                    lastFlush = now
                }
                startNext()
            }
            if !Task.isCancelled, token == generation, !buffer.isEmpty {
                applyBatch(buffer, token: token)
                buffer.removeAll()
            }
        }
        if !Task.isCancelled, token == generation { isSearching = false }
    }

    private func applyBatch(_ batch: [(String, Status)], token: Int) {
        guard token == generation else { return }
        var found: [(index: Int, row: Row)] = []
        for (name, status) in batch {
            if let index = rowIndex[name] {
                rows[index].status = status
                if case .done(let works) = status, !works.isEmpty { found.append((index, rows[index])) }
            }
        }
        // One batch keeps the browse order (pinned first) among the sources that arrived together.
        arrived.append(contentsOf: found.sorted { $0.index < $1.index }.map(\.row))
        completed += batch.count
    }

    private func update(_ name: String, _ status: Status) {
        guard let index = rowIndex[name] else { return }
        rows[index].status = status
    }
}

struct GlobalSearchView: View {
    /// What the results show: everything grouped by where it was found, or one place as a full grid.
    private enum Scope: Hashable {
        case all, library, history
        case source(String)
    }

    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @EnvironmentObject private var downloads: DownloadedContent
    @StateObject private var model = GlobalSearchModel()
    @Binding var query: String
    var selectionMediaKind: String? = nil
    var onSelect: ((IosSourceContent) -> Void)? = nil
    /// Searches `query` as soon as the sources are ready, for a sheet opened on a known title.
    var autoSubmit = false
    /// Pushed inside an existing navigation stack (author search): no nested stack and no dismiss button.
    var embedded = false
    @Environment(\.dismiss) private var dismiss
    @State private var libraryMatches: [IosSourceContent] = []
    @State private var historyMatches: [IosSourceContent] = []
    @State private var scope = Scope.all
    @State private var problemsExpanded = false
    @State private var didAutoSubmit = false
    @AppStorage("search.recent") private var storedRecent = ""
    @AppStorage("search.kinds") private var hiddenKinds = ""
    @AppStorage("search.pinnedOnly") private var pinnedOnly = false
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage(ContentSpace.key) private var space = ""
    @ObservedObject private var customSpaces = CustomSpaceStore.shared

    private var recent: [String] { storedRecent.split(separator: "\n").map(String.init) }

    var body: some View {
        Group {
            if onSelect == nil && !embedded { NavigationStack { page } }
            else { page }
        }
        .onSubmit(of: .search) { submit(query) }
        .task(id: "\(sources.isLoading)|\(sources.catalogRevision)|\(sources.runtime != nil)") {
            guard onSelect != nil || autoSubmit, !sources.isLoading, sources.runtime != nil,
                  model.submitted.isEmpty else { return }
            if embedded {
                guard !didAutoSubmit else { return }
                didAutoSubmit = true
            }
            submit(query)
        }
        .onChange(of: searchPlan.signature) { _, _ in
            if !model.submitted.isEmpty { submit(model.submitted) }
        }
        .onDisappear { if onSelect != nil || (autoSubmit && !embedded) { model.cancel() } }
        .onChange(of: query) { _, value in
            if value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                model.cancel()
                libraryMatches = []
                historyMatches = []
            }
        }
    }

    private var page: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: AppSpacing.section) {
                if model.submitted.isEmpty { idle } else { results }
            }
            .padding(.vertical, 12)
            .animation(.snappy(duration: 0.25), value: scope)
        }
        .scrollDismissesKeyboard(.immediately)
        .background(Color(uiColor: .systemGroupedBackground))
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "搜索全部来源中的作品")
        // The filters stay in the navigation bar while the field is active instead of being hidden with it.
        .searchPresentationToolbarBehavior(.avoidHidingContent)
        // While typing, earlier searches that start the same way are offered, as in Music and App Store; one tap searches.
        .searchSuggestions {
            let typed = query.trimmingCharacters(in: .whitespaces)
            if !typed.isEmpty, model.submitted != typed {
                ForEach(recent.filter { $0 != typed && $0.localizedStandardRange(of: typed)?.lowerBound == $0.startIndex }
                    .prefix(5), id: \.self) { text in
                    Button { submit(text) } label: { Label(text, systemImage: "clock.arrow.circlepath") }
                        .accessibilityIdentifier("search.suggestion.\(text)")
                }
            }
        }
        .navigationTitle(onSelect == nil ? "搜索" : "搜索并选择作品")
        .incognitoNavigationSubtitle(searchSubtitle)
        .navigationBarTitleDisplayMode(onSelect == nil && !autoSubmit ? .large : .inline)
        .toolbar {
            if onSelect != nil {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
            } else if autoSubmit && !embedded {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
            ToolbarItem(placement: .topBarTrailing) { filterMenu }
        }
    }

    private var activeCustomSpace: IosCustomSpace? {
        ContentSpace.activeCustom()
    }

    private var searchSubtitle: String {
        if let selectionMediaKind { return ContentSpace.title(selectionMediaKind) }
        if let custom = activeCustomSpace { return custom.title }
        return ""
    }

    /// Enabled sources in browse order (pinned first, then manual order), cached on the inputs that can change the list.
    private var searchPlan: SourcesModel.SearchPlan {
        sources.searchPlan(hiddenKinds: hiddenKinds, selectionMediaKind: selectionMediaKind,
                           pinnedOnly: pinnedOnly, showAdult: showAdult, customSpace: activeCustomSpace)
    }

    private var targets: [IosSource] { searchPlan.sources }

    private func submit(_ text: String) {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, let runtime = sources.runtime else { return }
        query = value
        // Association searches are transient: broadcasting recent-search defaults can recreate the sheet host.
        if onSelect == nil {
            storedRecent = ([value] + recent.filter { $0 != value }).prefix(12).joined(separator: "\n")
        }
        let plan = searchPlan
        let kinds = SourceFilterOption.decode(hiddenKinds)
        let pinned = plan.allPinnedNames
        func matches(_ item: IosSourceContent) -> Bool {
            (selectionMediaKind.map { item.mediaKind == $0 } ?? !kinds.contains(item.mediaKind)) &&
                (showAdult || !item.isNsfw) &&
                (!pinnedOnly || pinned.contains(item.sourceName)) &&
                (item.title.localizedCaseInsensitiveContains(value) ||
                    item.altTitles.contains { $0.localizedCaseInsensitiveContains(value) })
        }
        libraryMatches = library.favourites.map(\.content).filter {
            matches($0)
        }
        historyMatches = library.history.map(\.content).filter {
            matches($0)
        }
        // Every fresh search restarts at the combined view and folds the problem card; retrying failed sources does not.
        scope = .all
        problemsExpanded = false
        model.search(value, sources: plan.sources, runtime: runtime)
    }

    // MARK: Before searching

    /// Pinned sources first, then the most recently used: the places a search here most often continues into.
    private var featuredSources: [IosSource] { sources.featuredSources(of: searchPlan) }

    @ViewBuilder
    private var idle: some View {
        let featured = featuredSources
        if !recent.isEmpty {
            VStack(alignment: .leading, spacing: AppSpacing.group) {
                sectionTitle(String(localized: "最近搜索")) {
                    Button("清除") { storedRecent = "" }.font(.subheadline)
                        .accessibilityIdentifier("search.recent.clear")
                }
                FlowLayout(spacing: 8) {
                    ForEach(recent, id: \.self) { text in
                        Button { submit(text) } label: {
                            Label(text, systemImage: "clock.arrow.circlepath").lineLimit(1)
                        }
                        .buttonStyle(.glass)
                        .contextMenu {
                            Button("删除", systemImage: "trash", role: .destructive) {
                                storedRecent = recent.filter { $0 != text }.joined(separator: "\n")
                            }
                        }
                        .accessibilityIdentifier("search.recent.\(text)")
                    }
                }
                .padding(.horizontal, AppSpacing.page)
            }
        }
        if let runtime = sources.runtime, !featured.isEmpty {
            VStack(alignment: .leading, spacing: AppSpacing.group) {
                sectionTitle(String(localized: "浏览来源")) { EmptyView() }
                Text(activeCustomSpace.map { "当前空间「\($0.title)」：搜索会同时查找作品库、历史和 \(targets.count) 个已启用的来源。" }
                     ?? "搜索会同时查找作品库、历史和 \(targets.count) 个已启用的来源。")
                    .font(.footnote).foregroundStyle(.secondary)
                    .padding(.horizontal, AppSpacing.page)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 160), spacing: AppSpacing.item)],
                          spacing: AppSpacing.item) {
                    ForEach(featured, id: \.name) { source in sourceTile(source, runtime: runtime) }
                }
                .padding(.horizontal, AppSpacing.page)
            }
        }
        if recent.isEmpty && featured.isEmpty {
            ContentUnavailableView("搜索作品", systemImage: "magnifyingglass",
                                   description: Text("同时搜索作品库、历史和所有已启用的来源（\(targets.count) 个）。"))
                .padding(.top, 60)
        }
    }

    /// A source as a tile: its artwork, blurred, tints the card the way category tiles in Music carry their art.
    private func sourceTile(_ source: IosSource, runtime: IosSources) -> some View {
        let shape = RoundedRectangle(cornerRadius: AppShape.card, style: .continuous)
        return NavigationLink {
            SourceBrowseView(runtime: runtime, source: source, onPick: onSelect)
        } label: {
            HStack(spacing: 10) {
                SourceIcon(runtime: runtime, source: source, size: 38)
                    .shadow(color: .black.opacity(0.15), radius: 3, y: 1)
                VStack(alignment: .leading, spacing: 2) {
                    Text(source.title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary).lineLimit(1)
                    Text(SourcesView.kindName(source.mediaKind)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 0)
                if sources.isPinned(source) {
                    Image(systemName: "pin.fill").font(.caption2).foregroundStyle(.secondary)
                        .accessibilityLabel("已置顶")
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: 66, alignment: .leading)
            .background {
                SourceIcon(runtime: runtime, source: source, size: 120)
                    .scaleEffect(1.6)
                    .blur(radius: 30)
                    .opacity(0.4)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .allowsHitTesting(false)
            }
            .background(.background.secondary)
            .clipShape(shape)
            .overlay { shape.strokeBorder(.primary.opacity(0.08), lineWidth: 0.5) }
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .contentShape(.hoverEffect, shape)
        .hoverEffect(.highlight)
        .accessibilityIdentifier("search.browse.\(source.name)")
    }

    // MARK: Results

    private var failedRows: [(source: IosSource, message: String)] {
        model.rows.compactMap { if case .failed(let message) = $0.status { ($0.source, message) } else { nil } }
    }

    private var emptySourceCount: Int {
        model.rows.filter { if case .done(let found) = $0.status { found.isEmpty } else { false } }.count
    }

    private func found(_ row: GlobalSearchModel.Row) -> [IosSourceContent] {
        if case .done(let works) = row.status { works } else { [] }
    }

    private var totalFound: Int {
        libraryMatches.count + historyMatches.count + model.arrived.reduce(0) { $0 + found($1).count }
    }

    @ViewBuilder
    private var results: some View {
        if let runtime = sources.runtime {
            if totalFound > 0 { scopeBar(runtime: runtime) }
            statusLine
            switch scope {
            case .all: overview(runtime: runtime)
            case .library: grid(libraryMatches, runtime: runtime)
            case .history: grid(historyMatches, runtime: runtime)
            case .source(let name):
                if let row = model.arrived.first(where: { $0.source.name == name }) {
                    sourceHeader(row.source, count: nil, runtime: runtime)
                    grid(found(row), runtime: runtime)
                }
            }
        }
    }

    private var statusLine: some View {
        HStack(spacing: 8) {
            if model.isSearching {
                ProgressView(value: Double(model.completed), total: Double(max(model.rows.count, 1)))
                    .progressViewStyle(.circular).controlSize(.small)
            }
            Text(model.isSearching ? "正在搜索 \(model.completed)/\(model.rows.count) 个来源"
                 : "已搜索 \(model.rows.count) 个来源，找到 \(totalFound) 部")
                .font(.footnote).foregroundStyle(.secondary)
                .contentTransition(.numericText())
                .accessibilityIdentifier("search.progress")
            Spacer()
        }
        .padding(.horizontal, AppSpacing.page)
    }

    /// Where the works were found, as one row of chips: "All" groups everything, any other chip shows that place alone.
    private func scopeBar(runtime: IosSources) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    scopeChip(.all, title: String(localized: "全部"), count: totalFound, identifier: "search.scope.all") {
                        EmptyView()
                    }
                    if !libraryMatches.isEmpty {
                        scopeChip(.library, title: String(localized: "作品库"), count: libraryMatches.count,
                                  identifier: "search.scope.library") { Image(systemName: "books.vertical") }
                    }
                    if !historyMatches.isEmpty {
                        scopeChip(.history, title: String(localized: "历史"), count: historyMatches.count,
                                  identifier: "search.scope.history") { Image(systemName: "clock") }
                    }
                    ForEach(model.arrived) { row in
                        scopeChip(.source(row.source.name), title: row.source.title, count: found(row).count,
                                  identifier: "search.scope.\(row.source.name)") {
                            SourceIcon(runtime: runtime, source: row.source, size: 20)
                        }
                    }
                }
                .padding(.horizontal, AppSpacing.page)
                .padding(.vertical, 2)
            }
        }
        .scrollClipDisabled()
    }

    @ViewBuilder
    private func scopeChip(_ value: Scope, title: String, count: Int, identifier: String,
                           @ViewBuilder icon: () -> some View) -> some View {
        let button = Button { scope = value } label: {
            HStack(spacing: 6) {
                icon()
                Text(title).lineLimit(1)
                Text("\(count)").monospacedDigit().opacity(0.7)
            }
            .font(.subheadline.weight(.medium))
        }
        .accessibilityIdentifier(identifier)
        .accessibilityAddTraits(scope == value ? .isSelected : [])
        // Not `.searchScopes`: the sources' chips arrive while searching, with icons and counts.
        Group {
            if scope == value { button.buttonStyle(.glassProminent) } else { button.buttonStyle(.glass) }
        }
        .contentShape(.hoverEffect, .capsule)
        .hoverEffect(.highlight)
    }

    @ViewBuilder
    private func overview(runtime: IosSources) -> some View {
        localSection(String(localized: "作品库"), scope: .library, identifier: "search.library", icon: "books.vertical",
                     matches: libraryMatches, runtime: runtime)
        localSection(String(localized: "历史"), scope: .history, identifier: "search.history", icon: "clock",
                     matches: historyMatches, runtime: runtime)
        // Results append in arrival order, so a source answering later only adds below what is on screen.
        ForEach(model.arrived) { row in
            let works = found(row)
            VStack(alignment: .leading, spacing: AppSpacing.group) {
                sourceHeader(row.source, count: works.count, runtime: runtime)
                carousel(works, runtime: runtime)
            }
        }
        if model.isSearching && totalFound == 0 {
            ProgressView().frame(maxWidth: .infinity, minHeight: 120)
        } else if !model.isSearching && totalFound == 0 {
            ContentUnavailableView {
                Label("没有找到作品", systemImage: "magnifyingglass")
            } description: {
                Text("没有找到“\(model.submitted)”。可以调整筛选、重试搜索或管理来源。")
            } actions: {
                HStack(spacing: 12) {
                    Menu {
                        filterOptions
                    } label: {
                        Label("筛选", systemImage: "line.3.horizontal.decrease")
                    }
                    .accessibilityIdentifier("search.noResults.filter")
                    Button("重试", systemImage: "arrow.clockwise") {
                        if failedRows.isEmpty {
                            submit(model.submitted)
                        } else {
                            model.retryFailed(runtime: runtime)
                        }
                    }
                    .accessibilityIdentifier("search.noResults.retry")
                    NavigationLink {
                        RepositoriesView(startTab: RepositoriesView.sourcesTab)
                    } label: {
                        Label("管理来源", systemImage: "square.grid.2x2")
                    }
                    .accessibilityIdentifier("search.noResults.sources")
                }
            }
                .padding(.top, 24)
                // A container of its own: the identifier set on the whole view replaced the filter, retry and
                // sources buttons' own identifiers.
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("search.noResults")
        }
        problems
    }

    /// Failed and empty sources, folded into one card below the results instead of a row each.
    @ViewBuilder
    private var problems: some View {
        let failed = failedRows
        let empty = emptySourceCount
        if !failed.isEmpty || empty > 0 {
            VStack(alignment: .leading, spacing: 0) {
                if !failed.isEmpty {
                    DisclosureGroup(isExpanded: $problemsExpanded) {
                        VStack(alignment: .leading, spacing: 10) {
                            ForEach(failed, id: \.source.name) { item in
                                HStack(alignment: .top, spacing: 10) {
                                    SourceIcon(runtime: sources.runtime, source: item.source, size: 22)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(item.source.title).font(.subheadline.weight(.medium))
                                            .accessibilityIdentifier("search.failed.\(item.source.name)")
                                        Text(item.message).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                                    }
                                }
                            }
                        }
                        .padding(.top, 10)
                    } label: {
                        HStack {
                            Label("\(failed.count) 个来源搜索失败", systemImage: "exclamationmark.triangle.fill")
                                .font(.subheadline).foregroundStyle(.orange)
                            Spacer()
                            if !model.isSearching, let runtime = sources.runtime {
                                Button("重试") { model.retryFailed(runtime: runtime) }
                                    .font(.subheadline.weight(.semibold))
                                    .buttonStyle(.borderless)
                                    .accessibilityIdentifier("search.retry")
                            }
                        }
                    }
                    .tint(.secondary)
                }
                if !failed.isEmpty && empty > 0 { Divider().padding(.vertical, 10) }
                if empty > 0 {
                    Label("\(empty) 个来源没有结果", systemImage: "tray")
                        .font(.subheadline).foregroundStyle(.secondary)
                        .accessibilityIdentifier("search.emptySources")
                }
            }
            .padding(14)
            .background(.background.secondary, in: RoundedRectangle(cornerRadius: AppShape.card, style: .continuous))
            .padding(.horizontal, AppSpacing.page)
        }
    }

    @ViewBuilder
    private func localSection(_ title: String, scope value: Scope, identifier: String, icon: String,
                              matches: [IosSourceContent], runtime: IosSources) -> some View {
        if !matches.isEmpty {
            VStack(alignment: .leading, spacing: AppSpacing.group) {
                HStack(spacing: 8) {
                    Image(systemName: icon).foregroundStyle(.tint).frame(width: 24)
                    Text(title).font(.headline)
                    Text("\(matches.count)").font(.subheadline.monospacedDigit()).foregroundStyle(.secondary)
                    Spacer()
                    if matches.count > 3 { moreButton { scope = value } }
                }
                .padding(.horizontal, AppSpacing.page)
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(identifier)
                carousel(matches, runtime: runtime)
            }
        }
    }

    private func sourceHeader(_ source: IosSource, count: Int?, runtime: IosSources) -> some View {
        HStack(spacing: 8) {
            SourceIcon(runtime: runtime, source: source, size: 24)
            Text(source.title).font(.headline).lineLimit(1)
                .accessibilityIdentifier("search.source.\(source.name)")
            if let count { Text("\(count)").font(.subheadline.monospacedDigit()).foregroundStyle(.secondary) }
            Spacer()
            NavigationLink {
                SourceBrowseView(runtime: runtime, source: source, initialQuery: model.submitted, onPick: onSelect)
                    .submitScope()
            } label: {
                moreLabel
            }
            .buttonStyle(.plain)
            .hoverEffect(.highlight)
            .accessibilityIdentifier("search.more.\(source.name)")
        }
        .padding(.horizontal, AppSpacing.page)
    }

    private var moreLabel: some View {
        HStack(spacing: 2) {
            Text("更多")
            Image(systemName: "chevron.forward").font(.caption.weight(.semibold))
        }
        .font(.subheadline)
        .foregroundStyle(.tint)
    }

    private func moreButton(_ action: @escaping () -> Void) -> some View {
        Button(action: action) { moreLabel }.buttonStyle(.plain)
    }

    private func carousel(_ items: [IosSourceContent], runtime: IosSources) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: AppSpacing.item) {
                ForEach(items, id: \.contentKey) { item in
                    resultLink(item, runtime: runtime).frame(width: 108)
                }
            }
            .padding(.horizontal, AppSpacing.page)
        }
        .scrollClipDisabled()
    }

    private func grid(_ items: [IosSourceContent], runtime: IosSources) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: AppSpacing.item, alignment: .top)],
                  spacing: 18) {
            ForEach(items, id: \.contentKey) { item in resultLink(item, runtime: runtime) }
        }
        .padding(.horizontal, AppSpacing.page)
    }

    private func resultLink(_ item: IosSourceContent, runtime: IosSources) -> some View {
        let card = GridCard(runtime: runtime, item: ContentItem(content: item, subtitle: detailLine(item), marks: marks(item)))
        return Group {
            if let onSelect {
                Button { onSelect(item) } label: { card.contentShape(Rectangle()) }
            } else {
                NavigationLink { SourceDetailsView(runtime: runtime, content: item) } label: {
                    card.contentShape(Rectangle())
                }
            }
        }
        .buttonStyle(.plain)
        .contextMenu {
            if onSelect == nil, let url = URL(string: item.publicUrl), url.scheme?.hasPrefix("http") == true {
                ShareLink(item: url) { Label("分享", systemImage: "square.and.arrow.up") }
            }
        }
        .accessibilityIdentifier("search.result.\(item.sourceName).\(item.id)")
    }

    /// The rating (out of five, as the details page shows it) and the first author, when the source gives them.
    private func detailLine(_ item: IosSourceContent) -> String? {
        let rating = item.rating > 0 ? "★ " + String(format: "%.1f", Double(item.rating) * 5) : nil
        let parts = [rating, item.authors.first].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private func marks(_ item: IosSourceContent) -> ContentMarks {
        let key = ContentMarks.key(item)
        return ContentMarks(newChapters: library.updateChapterCounts[key] ?? 0,
                            favourite: library.favouriteKeys.contains(key),
                            downloaded: downloads.keys.contains(key), adult: item.isNsfw)
    }

    private func sectionTitle(_ title: String, @ViewBuilder trailing: () -> some View) -> some View {
        HStack {
            Text(title).font(.sectionTitle)
            Spacer()
            trailing()
        }
        .padding(.horizontal, AppSpacing.page)
    }

    @ViewBuilder
    private var filterOptions: some View {
        if selectionMediaKind == nil {
            Section("内容类型") {
                ForEach(SourceFilterOption.kinds, id: \.id) { kind in
                    Toggle(isOn: Binding(get: { !SourceFilterOption.decode(hiddenKinds).contains(kind.id) }, set: { visible in
                        var hidden = SourceFilterOption.decode(hiddenKinds)
                        if visible { hidden.remove(kind.id) } else { hidden.insert(kind.id) }
                        hiddenKinds = SourceFilterOption.encode(hidden)
                    })) { Label(kind.title, systemImage: kind.icon) }
                        .menuActionDismissBehavior(.disabled)
                }
            }
        }
        Toggle("仅搜索置顶来源", systemImage: "pin", isOn: $pinnedOnly)
            .menuActionDismissBehavior(.disabled)
        Toggle("包含成人内容源", isOn: $showAdult)
            .menuActionDismissBehavior(.disabled)
    }

    private var filterMenu: some View {
        Menu {
            filterOptions
        } label: {
            // One image whatever the filters: a new label image replaces the bar button, which closes the menu after
            // each toggle that is meant to keep it open.
            Label("筛选", systemImage: "line.3.horizontal.decrease")
        }
        .toolbarFilterBadge(SourceFilterOption.decode(hiddenKinds).count + (pinnedOnly ? 1 : 0) + (activeCustomSpace == nil ? 0 : 1))
        .accessibilityIdentifier("search.filter")
    }
}
