import KototoroShared
import SwiftUI

/// Lets exactly one of a request and its deadline resume a continuation.
private final class TrackingDeadlineGate: @unchecked Sendable {
    private let lock = NSLock()
    private var done = false

    func claim() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if done { return false }
        done = true
        return true
    }
}

/// A source work found for a tracking-site work by searching the enabled sources with its titles.
struct TrackingSourceMatch: Identifiable {
    let content: IosSourceContent
    let sourceTitle: String
    /// The work's title equals one of the tracking work's titles (after normalizing), not only contains it.
    let exact: Bool
    var id: String { ContentMarks.key(content) }
}

/// Searches the enabled sources of a tracking work's kind for it in the background: a bounded number of sources at a
/// time, each request with its own deadline, the main title first and one alternate title when that finds nothing.
/// Results are kept per work for a while, so opening the same work again shows them at once.
@MainActor
final class TrackingSourceMatcher: ObservableObject {
    @Published private(set) var matches: [TrackingSourceMatch] = []
    @Published private(set) var completed = 0
    @Published private(set) var total = 0
    @Published private(set) var failed = 0
    @Published private(set) var isMatching = false
    private var task: Task<Void, Never>?

    /// Sources searched at the same time.
    private static let parallelism = 4
    /// The most sources one work searches; pinned and recently ordered sources come first.
    static let sourceLimit = 30
    /// Seconds before a single source search is given up.
    nonisolated private static let requestTimeout: TimeInterval = 12
    private static let cacheLifetime: TimeInterval = 10 * 60

    private struct CachedResult {
        let matches: [TrackingSourceMatch]
        let failed: Int
        let total: Int
        let storedAt: Date
    }

    private static var cache: [String: CachedResult] = [:]

    /// Starts matching unless a fresh result for the same work and sources is cached; [force] always searches again.
    func start(item: IosTrackingItem, titles: [String], sources: [IosSource], titleOf: (IosSource) -> String,
               runtime: IosSources, force: Bool = false) {
        let key = item.key + "|" + sources.map(\.name).joined(separator: ",")
        if !force, let cached = Self.cache[key], Date().timeIntervalSince(cached.storedAt) < Self.cacheLifetime {
            task?.cancel()
            matches = cached.matches; failed = cached.failed; total = cached.total; completed = cached.total
            isMatching = false
            return
        }
        task?.cancel()
        let queries = Self.queries(titles)
        let titleBySource = Dictionary(sources.map { ($0.name, titleOf($0)) }, uniquingKeysWith: { first, _ in first })
        matches = []; completed = 0; failed = 0; total = sources.count
        isMatching = !sources.isEmpty && !queries.isEmpty
        guard isMatching else { return }
        task = Task { await run(key: key, queries: queries, sources: sources, titles: titleBySource, runtime: runtime) }
    }

    private func run(key: String, queries: [String], sources: [IosSource], titles: [String: String],
                     runtime: IosSources) async {
        let order = Dictionary(sources.enumerated().map { ($0.element.name, $0.offset) },
                               uniquingKeysWith: { first, _ in first })
        await withTaskGroup(of: (String, [IosSourceContent]?).self) { group in
            var pending = sources[...]
            func startNext() {
                guard !Task.isCancelled, let source = pending.popFirst() else { return }
                let name = source.name
                group.addTask { (name, await Self.search(name, queries: queries, runtime: runtime)) }
            }
            for _ in 0..<min(Self.parallelism, sources.count) { startNext() }
            for await (name, found) in group {
                guard !Task.isCancelled else { break }
                completed += 1
                if let found {
                    let added = found.map {
                        TrackingSourceMatch(content: $0, sourceTitle: titles[name] ?? name,
                                            exact: Self.isExact($0, queries: queries))
                    }
                    var seen = Set(matches.map(\.id))
                    matches = (matches + added.filter { seen.insert($0.id).inserted }).sorted { lhs, rhs in
                        if lhs.exact != rhs.exact { return lhs.exact }
                        return (order[lhs.content.sourceName] ?? .max) < (order[rhs.content.sourceName] ?? .max)
                    }
                } else {
                    failed += 1
                }
                startNext()
            }
        }
        guard !Task.isCancelled else { return }
        isMatching = false
        Self.cache[key] = CachedResult(matches: matches, failed: failed, total: total, storedAt: Date())
    }

    func cancel() {
        task?.cancel()
        task = nil
        isMatching = false
    }

    /// The main title and at most one alternate title, distinct after normalizing.
    private static func queries(_ titles: [String]) -> [String] {
        var seen = Set<String>()
        return titles.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !normalized($0).isEmpty && seen.insert(normalized($0)).inserted }
            .prefix(2).map { $0 }
    }

    /// One source: the works whose titles match a query; nil when every request failed or timed out.
    nonisolated private static func search(_ source: String, queries: [String],
                                           runtime: IosSources) async -> [IosSourceContent]? {
        var answered = false
        for query in queries {
            guard !Task.isCancelled else { return nil }
            guard let found = await withDeadline(requestTimeout, {
                try await runtime.filteredPage(sourceName: source, page: 0, loadedCount: 0, query: query,
                                               selection: nil)
            }) else { continue }
            answered = true
            let matched = found.filter { titleMatches($0, queries: queries) }
            if !matched.isEmpty {
                var seen = Set<String>()
                return matched.filter { seen.insert(ContentMarks.key($0)).inserted }
            }
        }
        return answered ? [] : nil
    }

    /// Runs [body] and returns nil if it fails or takes longer than [seconds]; a late answer is dropped.
    nonisolated private static func withDeadline<T>(_ seconds: TimeInterval,
                                                    _ body: @escaping () async throws -> T) async -> T? {
        let once = TrackingDeadlineGate()
        var work: Task<Void, Never>?
        var timer: Task<Void, Never>?
        let result: T? = await withCheckedContinuation { continuation in
            work = Task {
                let value = try? await body()
                if once.claim() { continuation.resume(returning: value) }
            }
            timer = Task {
                try? await Task.sleep(for: .seconds(seconds))
                if once.claim() { continuation.resume(returning: nil) }
            }
        }
        work?.cancel()
        timer?.cancel()
        return result
    }

    nonisolated static func normalized(_ value: String) -> String {
        value.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: nil)
            .unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }
            .map(String.init).joined()
    }

    nonisolated private static func titles(_ content: IosSourceContent) -> [String] {
        content.matchingTitles.map(normalized).filter { !$0.isEmpty }
    }

    /// A source work matches when one of its titles equals, contains or is contained in a query (two characters or
    /// more, so single letters do not match everything).
    nonisolated private static func titleMatches(_ content: IosSourceContent, queries: [String]) -> Bool {
        let wanted = queries.map(normalized).filter { $0.count >= 2 }
        return titles(content).contains { title in
            wanted.contains { title == $0 || (title.count >= 2 && (title.contains($0) || $0.contains(title))) }
        }
    }

    nonisolated private static func isExact(_ content: IosSourceContent, queries: [String]) -> Bool {
        let wanted = Set(queries.map(normalized))
        return titles(content).contains { wanted.contains($0) }
    }
}

/// What a details page was opened with, and how it converges: a source work from the start, or a tracking-site work
/// that becomes one in place — its bound local work at once, else the source the reader picks among the matches. The
/// tracking work's full details and its characters, staff and related works are loaded here as well, so both kinds of
/// page show them.
@MainActor
final class SourceDetailsEntry: ObservableObject {
    let trackingItem: IosTrackingItem?
    let tracking: IosTracking?
    /// The source work shown with chapters, reading, favourites and downloads; nil while a tracking work has none.
    @Published private(set) var work: IosSourceContent?
    @Published private(set) var details: IosTrackingItem?
    @Published private(set) var detailsError: String?
    @Published private(set) var supplement: IosTrackingSupplement?
    @Published private(set) var supplementError: String?
    @Published private var separateEntityRails: IosTrackingSupplement?
    /// Automatic tracking-site match when opened from a plain source work without an existing binding.
    @Published private(set) var recommendedTrackingItem: IosTrackingItem?
    @Published private(set) var recommendedTrackingMatches: [IosTrackingItem] = []
    @Published private(set) var isSearchingTracking = false
    /// The local work bound to the tracking work has been looked up, found or not.
    @Published private(set) var checkedBinding: Bool
    @Published private(set) var saving = false
    /// Said once the chosen work opens: how the association went.
    @Published var bindNote: String?
    @Published var searchingWork = false
    @Published var choosingWork = false
    @Published var sourceQuery = ""
    @Published var chosenWork: IosSourceContent?
    let matcher: TrackingSourceMatcher
    private var supplementKey: String?
    private var supplementTask: Task<Void, Never>?
    private var railsKey: String?
    private var railsToken: UUID?
    private var detailsTask: Task<Void, Never>?
    private var trackingSearchKey: String?
    private var trackingSearchTask: Task<Void, Never>?
    private var boundChanged = false

    init(content: IosSourceContent) {
        trackingItem = nil
        tracking = nil
        work = content
        checkedBinding = true
        matcher = TrackingSourceMatcher()
    }

    init(trackingItem: IosTrackingItem, tracking: IosTracking) {
        self.trackingItem = trackingItem
        self.tracking = tracking
        work = nil
        checkedBinding = false
        matcher = TrackingSourceMatcher()
    }

    /// The tracking work with its full details once they are read.
    var displayed: IosTrackingItem? { details ?? trackingItem }

    /// Enabled sources of the work's kind, pinned first then in browse order, at most `sourceLimit`.
    func matchSources(_ sources: SourcesModel, showAdult: Bool) -> [IosSource] {
        guard let kind = displayed?.mediaKind else { return [] }
        let enabled = sources.sources.filter {
            sources.isEnabled($0) && $0.mediaKind == kind && (showAdult || !$0.isAdult)
        }
        let ordered = sources.ordered(enabled)
        return Array((ordered.filter(sources.isPinned) + ordered.filter { !sources.isPinned($0) })
            .prefix(TrackingSourceMatcher.sourceLimit))
    }

    /// Searches the sources once the bound work has been looked up; a fresh cached result shows at once.
    func startMatching(_ sources: SourcesModel, showAdult: Bool, force: Bool) {
        guard let item = trackingItem, let shown = displayed, checkedBinding,
              let runtime = sources.runtime, !sources.isLoading else { return }
        matcher.start(item: item, titles: shown.matchingTitles,
                      sources: matchSources(sources, showAdult: showAdult), titleOf: { $0.title },
                      runtime: runtime, force: force)
    }

    /// The work already bound to this tracking entry opens at once, without searching any source.
    func lookUpBinding() async {
        guard !checkedBinding, let tracking, let item = trackingItem else { return }
        let bound = try? await tracking.boundContent(item: item)
        if Task.isCancelled && bound == nil { return }
        if let bound, work == nil { work = bound }
        checkedBinding = true
    }

    /// Automatically searches tracking sites for a plain source work that has no saved binding yet.
    func autoMatchTracking(for content: IosSourceContent, tracking: IosTracking, preferredService: Int,
                           existingBindings: [IosTrackingItem], enabled: Bool) {
        guard enabled, trackingItem == nil, existingBindings.isEmpty else {
            clearTrackingSuggestions()
            return
        }
        let key = "\(content.contentKey)|\(content.canonicalTitle)|\(preferredService)"
        guard trackingSearchKey != key else { return }
        clearTrackingSuggestions()
        trackingSearchKey = key
        let rawTitles = content.matchingTitles
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !rawTitles.isEmpty else { return }
        let queries = Array(rawTitles.prefix(2))
        let kind = content.mediaKind
        let supported = tracking.sites.filter { $0.supports(mediaKind: kind) }.map { Int($0.id) }
        var orderedSites: [Int] = []
        if supported.contains(preferredService) { orderedSites.append(preferredService) }
        for fallback in [5, 2, 9, 6, 3, 4, 1, 10] where supported.contains(fallback) && !orderedSites.contains(fallback) {
            orderedSites.append(fallback)
        }
        let targetSites = Array(orderedSites.prefix(3))
        guard !targetSites.isEmpty else { return }

        isSearchingTracking = true
        trackingSearchTask = Task { [weak self] in
            var found: [IosTrackingItem] = []
            let wanted = Set(rawTitles.map(TrackingSourceMatcher.normalized).filter { !$0.isEmpty })
            for siteId in targetSites {
                guard !Task.isCancelled else { return }
                for query in queries {
                    guard !Task.isCancelled else { return }
                    let page = try? await tracking.searchPage(service: Int32(siteId), query: query,
                                                              mediaKind: kind, page: 1)
                    guard let page else { continue }
                    let eligible = page.items.filter { $0.mediaKind == kind }
                    guard !eligible.isEmpty else { continue }
                    found.append(contentsOf: eligible)
                    break
                }
            }
            guard let self, !Task.isCancelled, self.trackingSearchKey == key else { return }
            var seen = Set<String>()
            let unique = found.filter { seen.insert($0.key).inserted }
            let sorted = unique.sorted { lhs, rhs in
                let lhsTitles = lhs.matchingTitles.map(TrackingSourceMatcher.normalized)
                let rhsTitles = rhs.matchingTitles.map(TrackingSourceMatcher.normalized)
                let lhsExact = lhsTitles.contains { wanted.contains($0) }
                let rhsExact = rhsTitles.contains { wanted.contains($0) }
                if lhsExact != rhsExact { return lhsExact }
                return (lhs.score?.floatValue ?? 0) > (rhs.score?.floatValue ?? 0)
            }
            self.recommendedTrackingMatches = sorted
            self.recommendedTrackingItem = sorted.first
            self.isSearchingTracking = false
        }
    }

    func clearTrackingSuggestions() {
        trackingSearchTask?.cancel()
        trackingSearchTask = nil
        trackingSearchKey = nil
        recommendedTrackingItem = nil
        recommendedTrackingMatches = []
        isSearchingTracking = false
    }

    func acceptRecommendedTracking(_ item: IosTrackingItem, for content: IosSourceContent, useMetadata: Bool,
                                   accounts: TrackingAccountsModel, tracking: IosTracking) async {
        saving = true
        defer { saving = false }
        do {
            let outcome = try await accounts.bind(content: content, item: item, useMetadata: useMetadata,
                                                  tracking: tracking)
            boundChanged = true
            bindNote = TrackingBindNotice.text(outcome, site: item.siteTitle, usedMetadata: useMetadata)
            clearTrackingSuggestions()
        } catch {
            bindNote = String(localized: "关联失败：\(error.localizedDescription)")
        }
    }

    /// The site's full details. Owned by the entry rather than a view, so leaving or converging the page while
    /// they load does not drop them.
    func loadDetails(force: Bool = false) {
        guard details == nil, force || detailsTask == nil, let tracking, let item = trackingItem else { return }
        detailsTask?.cancel()
        detailsError = nil
        detailsTask = Task { [weak self] in
            do {
                let result = try await tracking.details(item: item, mediaKind: item.mediaKind)
                self?.details = result
            } catch {
                guard let self, !Task.isCancelled else { return }
                self.detailsError = error.localizedDescription
                self.detailsTask = nil
            }
        }
    }

    /// Characters, staff, related works and recommendations of [item]; [force] reads them again.
    func loadSupplement(_ item: IosTrackingItem, tracking: IosTracking, force: Bool = false) {
        guard force || supplementKey != item.key else { return }
        supplementKey = item.key
        supplementTask?.cancel()
        supplement = nil
        supplementError = nil
        supplementTask = Task { [weak self] in
            do {
                let value = try await tracking.supplement(item: item)
                guard let self, self.supplementKey == item.key else { return }
                self.supplement = value
            } catch {
                guard let self, self.supplementKey == item.key, !Task.isCancelled else { return }
                self.supplementError = String(localized: "补充资料暂时无法读取，作品信息和关联功能仍可使用。")
            }
        }
    }

    func people(for item: IosTrackingItem, characters: Bool) -> [IosTrackingPerson] {
        let key = TrackingEntityTrail.workID(item)
        if railsKey == key, let rails = separateEntityRails {
            return characters ? rails.characters : rails.staff
        }
        guard supplementKey == item.key else { return [] }
        return (characters ? supplement?.characters : supplement?.staff) ?? []
    }

    func loadEntityRails(_ item: IosTrackingItem, tracking: IosTracking) async {
        guard tracking.supportsSeparateEntityRails(item: item) else { return }
        let key = TrackingEntityTrail.workID(item)
        guard key != railsKey else { return }
        let token = UUID()
        railsToken = token
        let cancellation = IosCancellation()
        do {
            let rails = try await withTaskCancellationHandler {
                try await tracking.entityRails(item: item, cancellation: cancellation)
            } onCancel: { cancellation.cancel() }
            guard !Task.isCancelled, railsToken == token else { return }
            railsKey = key
            separateEntityRails = rails
        } catch {
            // A site can rate-limit or not expose credits for this work. Core supplement stays usable.
        }
    }

    func beginManualSearch() {
        if sourceQuery.isEmpty, let title = displayed?.title { sourceQuery = title }
        searchingWork = true
    }

    /// Associates [content] with the tracking work (when asked) and loads it on this same page. A failed association
    /// never blocks reading the work.
    func choose(_ content: IosSourceContent, bind: Bool, useMetadata: Bool, accounts: TrackingAccountsModel) async {
        if bind, let tracking, let item = displayed, content.mediaKind == item.mediaKind {
            saving = true
            defer { saving = false }
            do {
                let outcome = try await accounts.bind(content: content, item: item, useMetadata: useMetadata,
                                                      tracking: tracking)
                boundChanged = true
                bindNote = TrackingBindNotice.text(outcome, site: item.siteTitle, usedMetadata: useMetadata)
            } catch {
                bindNote = String(localized: "关联失败：\(error.localizedDescription)")
            }
        }
        attach(content)
    }

    /// Shows [content] in place of the current work, keeping the tracking work and its matches.
    func attach(_ content: IosSourceContent) {
        matcher.cancel()
        chosenWork = nil
        checkedBinding = true
        work = content
    }

    /// Tracking progress was saved on the page: the shelves are refreshed on leaving.
    func noteBoundChange() { boundChanged = true }

    /// True once after an association changed the library, so the shelves are refreshed on leaving.
    func takeBoundChange() -> Bool {
        defer { boundChanged = false }
        return boundChanged
    }
}

/// The details page of a tracking-site work before a source work is known. It is laid out as a source work's details
/// page (same backdrop, header, information strip, synopsis and section order); the site card stands where the bound
/// sites are and the enabled sources that carry the work, matched in the background, where the chapters are. Picking
/// one loads it on this same page.
struct TrackingWorkLanding: View {
    @ObservedObject var entry: SourceDetailsEntry
    @ObservedObject var matcher: TrackingSourceMatcher
    let item: IosTrackingItem
    let tracking: IosTracking
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("community_enabled") private var communityEnabled = false
    @State private var relatedSelection: TrackingPreviewSelection?
    @State private var entitySelection: TrackingEntitySelection?
    @State private var copied = false
    /// Every author in full: the strip and the video header show them on one line.
    @State private var showingAuthors = false

    init(entry: SourceDetailsEntry, item: IosTrackingItem, tracking: IosTracking) {
        self.entry = entry
        matcher = entry.matcher
        self.item = item
        self.tracking = tracking
    }

    private var displayed: IosTrackingItem { entry.displayed ?? item }
    private var site: IosTrackingSite? { tracking.sites.first { $0.id == item.service } }
    private var isVideo: Bool { displayed.mediaKind == "VIDEO" }
    /// The page's horizontal margin, as the source details list's.
    private static let margin = AppSpacing.page
    private static let sourcesSectionID = "tracking.work.sourcesSection"
    @State private var sourcesScrollRequest: UUID?

    /// The local work the account's tracking entry is attached to: the one chosen here, else the best match.
    private var trackingTarget: IosSourceContent? { entry.chosenWork ?? matcher.matches.first?.content }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: AppSpacing.section) {
                    header
                    if entry.details == nil && entry.detailsError == nil {
                        ProgressView("正在读取详情…").frame(maxWidth: .infinity)
                            .accessibilityIdentifier("tracking.work.loading")
                    }
                    if let error = entry.detailsError {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(error).foregroundStyle(.red).font(.subheadline)
                            if entry.details == nil { Button("重试") { entry.loadDetails(force: true) } }
                        }
                        .padding(.horizontal, Self.margin)
                    }
                    siteCard
                    TrackingSourcesSection(entry: entry)
                        .id(Self.sourcesSectionID)
                    if let episodes = entry.supplement?.episodes, !episodes.isEmpty {
                        TrackingEpisodesPreviewSection(
                            episodes: episodes,
                            siteTitle: displayed.siteTitle,
                            isVideo: isVideo,
                            inset: Self.margin,
                            onChooseSource: { sourcesScrollRequest = UUID() }
                        )
                    }
                    infoSection
                    TrackingSupplementContent(entry: entry, inset: Self.margin, origin: displayed, tracking: tracking,
                                              onEntity: { entitySelection = $0 }) {
                        relatedSelection = TrackingPreviewSelection(item: $0, tracking: tracking)
                    } retry: {
                        entry.loadSupplement(item, tracking: tracking, force: true)
                    }
                    WorkCommunitySection(
                        content: nil,
                        trackingItem: displayed,
                        supplement: entry.supplement,
                        tracking: tracking,
                        community: communityEnabled ? library.library?.community : nil,
                        accountsModel: library.trackingAccounts,
                        inset: Self.margin,
                        onRefreshSupplement: { entry.loadSupplement(item, tracking: tracking, force: true) }
                    )
                }
                .padding(.bottom, 32)
            }
            .onChange(of: sourcesScrollRequest) { _, request in
                guard request != nil else { return }
                withAnimation(.snappy) { proxy.scrollTo(Self.sourcesSectionID, anchor: .top) }
            }
        }
        .modifier(DetailsBackdropModifier(artwork: .remote(url: displayed.coverUrl, title: displayed.title,
                                                           isVideo: isVideo)))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        .detailsPresence()
        .toolbar {
            if let url = URL(string: displayed.url), !displayed.url.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    ShareLink(item: url) { Label("分享", systemImage: "square.and.arrow.up") }
                }
            }
        }
        // Coming back from a pushed page re-runs these tasks; what already loaded stays.
        .task { await entry.lookUpBinding() }
        .onAppear {
            entry.loadDetails()
            entry.loadSupplement(item, tracking: tracking)
        }
        .task { await library.trackingAccounts.prepare(tracking) }
        .task(id: "\(sources.catalogRevision)|\(sources.runtime != nil)|\(sources.isLoading)|\(entry.checkedBinding)") {
            entry.startMatching(sources, showAdult: showAdult, force: false)
        }
        .task(id: TrackingEntityTrail.workID(item)) { await entry.loadEntityRails(item, tracking: tracking) }
        .onDisappear { matcher.cancel() }
        .navigationDestination(item: $entitySelection) { selection in
            TrackingEntityProfilePage(selection: selection)
        }
        .navigationDestination(item: $relatedSelection) { selection in
            SourceDetailsView(trackingItem: selection.item, tracking: selection.tracking)
        }
        .sheet(isPresented: $showingAuthors) { DetailsAuthorsSheet(authors: displayed.authors) }
    }

    // MARK: Header

    private var header: some View {
        VStack(alignment: .leading, spacing: 14) {
            if isVideo { videoHeader } else { coverHeader }
            if !isVideo { metaStrip }
            DetailsSummaryView(summary: SourceWorkDetailsView.plainText(displayed.summary ?? ""),
                               tags: displayed.tags, showHeader: !isVideo)
        }
        .padding(.horizontal, Self.margin)
        .padding(.top, 8)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tracking.preview.hero")
    }

    private var coverHeader: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top, spacing: 14) {
                TrackingCoverImage(urlString: displayed.coverUrl) {
                    Rectangle().fill(.quaternary).overlay {
                        Image(systemName: "book.closed").foregroundStyle(.secondary)
                    }
                }
                .frame(width: 112, height: 168)
                .clipShape(RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.18), lineWidth: 0.5))
                .shadow(color: .black.opacity(0.22), radius: 8, y: 3)
                .accessibilityIdentifier("tracking.work.cover")
                .anchorPreference(key: DetailsCoverBoundsKey.self, value: .bounds) { $0 }

                VStack(alignment: .leading, spacing: 8) {
                    title(centered: false)
                    siteChip
                    quickActions
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    /// Centred over the backdrop, as a video source work's header.
    private var videoHeader: some View {
        VStack(spacing: 12) {
            VStack(spacing: 12) {
                Color.clear.frame(height: 176)
                VStack(spacing: 6) {
                    title(centered: true)
                    // Year and episodes keep their width; the authors take what is left, on one line, and open
                    // the whole list.
                    HStack(spacing: 12) {
                        if let year = displayed.year { Text(verbatim: String(year.intValue)).fixedSize() }
                        if let total = displayed.totalChapters, total.intValue > 0 {
                            Text("共 \(total.intValue) 集").fixedSize()
                        }
                        if !displayed.authors.isEmpty {
                            Button { showingAuthors = true } label: {
                                DetailsAuthorsText(authors: displayed.authors)
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("tracking.header.author")
                        }
                    }
                    .font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                }
                siteChip
            }
            .anchorPreference(key: DetailsCoverBoundsKey.self, value: .bounds) { $0 }
            quickActions
        }
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder private func title(centered: Bool) -> some View {
        TrackingTitleLogo(urlString: displayed.logoUrl ?? entry.supplement?.logoUrl,
                          maxWidth: centered ? 240 : 200, maxHeight: centered ? 64 : 52,
                          alignment: centered ? .center : .leading) {
            DetailsTitleText(title: displayed.title, centered: centered, identifier: "tracking.preview.title")
        }
        if let alternate = displayed.alternateTitles.first, !alternate.isEmpty {
            Text(alternate).font(.caption).foregroundStyle(.secondary)
                .multilineTextAlignment(centered ? .center : .leading)
                .lineLimit(DetailsTitlePolicy.alternateTitleLines)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// Copy the title and the site's score, where a source work has its quick actions. Favourites need a source work.
    private var quickActions: some View {
        GlassEffectContainer(spacing: 8) {
            HStack(spacing: 8) {
                Button("复制标题", systemImage: copied ? "checkmark" : "doc.on.doc") {
                    UIPasteboard.general.string = displayed.title
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    copied = true
                }
                .labelStyle(.iconOnly)
                .buttonStyle(.glass)
                .buttonBorderShape(.circle)
                .tint(.primary)
                .task(id: copied) {
                    guard copied, (try? await Task.sleep(for: .seconds(2))) != nil else { return }
                    copied = false
                }
                if let score = DetailsSiteScore(displayed) {
                    let value = score.score.formatted(.number.precision(.fractionLength(1)))
                    StarScore(value: value)
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 12).padding(.vertical, 8)
                        .glassEffect()
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("评分 \(value)")
                        .accessibilityIdentifier("tracking.work.score")
                }
            }
        }
    }

    private var metaStrip: some View {
        let total = displayed.totalChapters.map(\.intValue) ?? 0
        return DetailsMetaStripLayout {
            DetailsMetaColumn(caption: "类型", value: ContentSpace.title(displayed.mediaKind)) { EmptyView() }
            DetailsMetaDivider()
            DetailsMetaColumn(caption: "章节", value: total > 0 ? String(total) : "-") { EmptyView() }
            DetailsMetaDivider()
            if displayed.authors.isEmpty {
                DetailsMetaColumn(caption: "作者", value: String(localized: "佚名")) { EmptyView() }
            } else {
                Button { showingAuthors = true } label: {
                    DetailsMetaColumn(caption: "作者", value: "", opensList: true, authors: displayed.authors) {
                        EmptyView()
                    }
                }
                .buttonStyle(.plain)
                .detailsMetaFlexible()
                .accessibilityIdentifier("tracking.meta.author")
            }
            if let year = displayed.year {
                DetailsMetaDivider()
                DetailsMetaColumn(caption: "年份", value: String(year.intValue)) { EmptyView() }
            }
        }
    }

    /// The associated site, as the details page's tracking chip: it opens the work on the site.
    @ViewBuilder private var siteChip: some View {
        let label = HStack(spacing: 5) {
            Image(systemName: "checkmark.seal.fill").font(.caption2)
            Text("已关联 · \(displayed.siteTitle)").font(.caption.weight(.medium))
            if URL(string: displayed.url) != nil { Image(systemName: "arrow.up.right").font(.caption2.weight(.bold)) }
        }
        .padding(.horizontal, 9).padding(.vertical, 4)
        .background(Color.accentColor.opacity(0.12), in: .capsule)
        .foregroundStyle(Color.accentColor)
        if let url = URL(string: displayed.url), !displayed.url.isEmpty {
            Link(destination: url) { label }.accessibilityIdentifier("tracking.work.site")
        } else {
            label.accessibilityIdentifier("tracking.work.site")
        }
    }

    // MARK: Site and account

    @ViewBuilder private var siteCard: some View {
        if let site, site.supportsAccount {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    Text("\(displayed.siteTitle) 追踪")
                        .font(.subheadline.weight(.semibold))
                    Spacer(minLength: 0)
                    Text(verbatim: "#\(displayed.remoteHid ?? displayed.remoteId)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("tracking.work.linkedSite")
                TrackingWorkAccountRows(
                    site: site, item: displayed, tracking: tracking, model: library.trackingAccounts,
                    target: trackingTarget, matching: matcher.isMatching || sources.isLoading || !entry.checkedBinding,
                    ready: entry.details != nil,
                    sourceTitle: { sources.source(named: $0)?.title ?? $0 },
                    onSaved: { entry.noteBoundChange() }
                )
            }
            .padding(14)
            .background(Color(.secondarySystemGroupedBackground).opacity(0.88), in: .rect(cornerRadius: AppShape.card))
            .padding(.horizontal, Self.margin)
        }
    }

    // MARK: More information

    @ViewBuilder private var infoSection: some View {
        if displayed.alternateTitles.count > 1 {
            VStack(alignment: .leading, spacing: 8) {
                trackingSectionTitle(String(localized: "其他名称"), inset: Self.margin)
                Text(displayed.alternateTitles.joined(separator: "\n")).font(.subheadline)
                    .foregroundStyle(.secondary).textSelection(.enabled)
                    .padding(.horizontal, Self.margin)
            }
        }
    }
}

/// The enabled sources that carry the tracking work, with manual search and the library as fallbacks; picking one
/// loads it on the details page. Changing the source afterwards is the details page's own `SourceChangeView`.
struct TrackingSourcesSection: View {
    @ObservedObject var entry: SourceDetailsEntry
    @ObservedObject var matcher: TrackingSourceMatcher
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("tracking.work.autoBind") private var autoBind = true
    @AppStorage("tracking.work.useMetadata") private var useMetadata = true
    @State private var showsAllMatches = false

    init(entry: SourceDetailsEntry) {
        self.entry = entry
        matcher = entry.matcher
    }

    private var kind: String { entry.displayed?.mediaKind ?? "" }
    private var isVideo: Bool { kind == "VIDEO" }

    var body: some View {
        VStack(alignment: .leading, spacing: AppSpacing.group) {
            HStack {
                trackingSectionTitle(isVideo ? String(localized: "可用播放源") : String(localized: "可用阅读源"), inset: 16)
                Spacer()
                Menu {
                    Button("重新匹配", systemImage: "arrow.clockwise") {
                        entry.startMatching(sources, showAdult: showAdult, force: true)
                    }
                    .disabled(matcher.isMatching)
                    Button("手动搜索来源", systemImage: "magnifyingglass") { entry.beginManualSearch() }
                    Button("从作品库选择", systemImage: "books.vertical") { entry.choosingWork = true }
                    Toggle("打开时自动关联", isOn: $autoBind)
                        .menuActionDismissBehavior(.disabled)
                    Toggle("用网站资料展示", isOn: $useMetadata)
                        .menuActionDismissBehavior(.disabled)
                } label: {
                    Image(systemName: "ellipsis.circle").font(.title3).frame(minWidth: 44, minHeight: 44)
                }
                .accessibilityLabel("来源选项")
                .accessibilityIdentifier("tracking.match.menu")
                .padding(.trailing, 8)
            }
            VStack(alignment: .leading, spacing: 10) {
                if let chosen = entry.chosenWork { chosenCard(chosen) }
                matchStatus
                let shown = showsAllMatches ? matcher.matches : Array(matcher.matches.prefix(6))
                ForEach(shown) { match in matchRow(match) }
                if matcher.matches.count > 6 {
                    Button(showsAllMatches ? String(localized: "收起")
                           : String(localized: "显示全部 \(matcher.matches.count) 个结果")) {
                        withAnimation(.snappy) { showsAllMatches.toggle() }
                    }
                    .font(.subheadline)
                    .accessibilityIdentifier("tracking.match.all")
                }
                if entry.checkedBinding && !matcher.isMatching && matcher.matches.isEmpty && entry.chosenWork == nil {
                    HStack(spacing: 10) {
                        Button { entry.beginManualSearch() } label: {
                            Label("搜索作品并关联", systemImage: "magnifyingglass").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("tracking.searchWork")
                        Button { entry.choosingWork = true } label: {
                            Label("作品库", systemImage: "books.vertical").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("tracking.chooseLocalWork")
                    }
                } else if entry.chosenWork == nil {
                    Button("没有想要的？手动搜索", systemImage: "magnifyingglass") { entry.beginManualSearch() }
                        .font(.subheadline)
                        .accessibilityIdentifier("tracking.searchWork")
                }
            }
            .padding(.horizontal, 16)
        }
        .navigationDestination(isPresented: $entry.searchingWork) {
            GlobalSearchView(query: $entry.sourceQuery, selectionMediaKind: kind) {
                entry.chosenWork = $0
                entry.searchingWork = false
            }
        }
        .sheet(isPresented: $entry.choosingWork) {
            NavigationStack {
                TrackingLocalWorkPicker(mediaKind: kind) {
                    entry.chosenWork = $0
                    entry.choosingWork = false
                }
            }
        }
    }

    @ViewBuilder private var matchStatus: some View {
        if !entry.checkedBinding {
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("正在查找已关联的作品…").font(.caption).foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("tracking.match.progress")
        } else if entry.matchSources(sources, showAdult: showAdult).isEmpty && !sources.isLoading {
            Text(isVideo ? "没有已启用的视频来源。可在「内容源」中安装或启用来源。"
                 : "没有已启用的同类型来源。可在「内容源」中安装或启用来源。")
                .font(.caption).foregroundStyle(.secondary)
        } else if matcher.isMatching || sources.isLoading {
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text(sources.isLoading ? String(localized: "正在准备来源…")
                     : String(localized: "正在匹配来源 \(matcher.completed)/\(matcher.total)…"))
                    .font(.caption).foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("tracking.match.progress")
        } else {
            Text(matcher.matches.isEmpty
                 ? String(localized: "在 \(matcher.total) 个来源中没有找到匹配的作品")
                 : String(localized: "在 \(matcher.total) 个来源中找到 \(matcher.matches.count) 个匹配"))
                .font(.caption).foregroundStyle(.secondary)
                .accessibilityIdentifier("tracking.match.summary")
            if matcher.failed > 0 {
                Button(String(localized: "\(matcher.failed) 个来源超时或失败，重试")) {
                    entry.startMatching(sources, showAdult: showAdult, force: true)
                }
                .font(.caption)
                .accessibilityIdentifier("tracking.match.retry")
            }
        }
    }

    private func choose(_ work: IosSourceContent, bind: Bool) {
        Task { await entry.choose(work, bind: bind, useMetadata: useMetadata, accounts: library.trackingAccounts) }
    }

    private func matchRow(_ match: TrackingSourceMatch) -> some View {
        Button { choose(match.content, bind: autoBind) } label: {
            HStack(spacing: 12) {
                if let runtime = sources.runtime {
                    CoverImage(runtime: runtime, content: match.content).frame(width: 46, height: 66)
                        .clipShape(.rect(cornerRadius: AppShape.thumbnail))
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text(match.content.title).font(.subheadline.weight(.semibold)).lineLimit(2)
                        .foregroundStyle(.primary)
                    HStack(spacing: 6) {
                        Text(match.sourceTitle)
                        if match.exact {
                            Text("标题一致").padding(.horizontal, 6).padding(.vertical, 1)
                                .background(Color.green.opacity(0.15), in: .capsule).foregroundStyle(.green)
                        }
                    }
                    .font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: isVideo ? "play.circle.fill" : "book.circle.fill")
                    .font(.title2).foregroundStyle(.tint)
            }
            .padding(10)
            .background(Color(.secondarySystemGroupedBackground).opacity(0.9), in: .rect(cornerRadius: AppShape.card))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .disabled(entry.saving)
        .accessibilityIdentifier("tracking.match.\(match.content.sourceName).\(match.content.id)")
    }

    private func chosenCard(_ work: IosSourceContent) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                if let runtime = sources.runtime {
                    CoverImage(runtime: runtime, content: work).frame(width: 42, height: 62)
                        .clipShape(.rect(cornerRadius: AppShape.thumbnail))
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text(work.title).font(.headline).lineLimit(2)
                    Text(sources.source(named: work.sourceName)?.title ?? work.sourceName)
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Button { entry.chosenWork = nil } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                }
                .buttonStyle(.plain).accessibilityLabel("取消选择")
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("tracking.chosenWork")
            if work.mediaKind == kind {
                Button { choose(work, bind: true) } label: {
                    HStack {
                        if entry.saving { ProgressView() }
                        Label("关联并打开", systemImage: "link")
                    }
                    .frame(maxWidth: .infinity).padding(.vertical, 4)
                }
                .buttonStyle(.borderedProminent)
                .disabled(entry.saving)
                .accessibilityIdentifier("tracking.bind")
            } else {
                Text("作品类型不同，请选择相同类型的条目。").font(.caption).foregroundStyle(.secondary)
            }
        }
        .padding(12)
        .background(Color.accentColor.opacity(0.08), in: .rect(cornerRadius: AppShape.card))
    }
}

/// The tracking work's characters, staff, related works and recommendations; related works open as details pages.
struct TrackingSupplementContent: View {
    @ObservedObject var entry: SourceDetailsEntry
    /// Horizontal inset of titles and rows: 16 on the scrolling tracking page, 0 inside the details list.
    let inset: CGFloat
    let origin: IosTrackingItem
    let tracking: IosTracking
    let onEntity: (TrackingEntitySelection) -> Void
    let onOpen: (IosTrackingItem) -> Void
    let retry: () -> Void

    var body: some View {
        let characters = entry.people(for: origin, characters: true)
        let staff = entry.people(for: origin, characters: false)
        VStack(alignment: .leading, spacing: AppSpacing.section) {
            if !characters.isEmpty {
                TrackingPeopleRow(values: characters, title: origin.castRailTitle,
                                  inset: inset, origin: origin, tracking: tracking, character: true, onOpen: onEntity)
            }
            if !staff.isEmpty {
                TrackingPeopleRow(values: staff, title: String(localized: "创作者与制作人员"),
                                  inset: inset, origin: origin, tracking: tracking, character: false, onOpen: onEntity)
            }
            if let supplement = entry.supplement {
                if !supplement.related.isEmpty {
                    TrackingRelatedRow(values: supplement.related, title: String(localized: "关联作品"),
                                       identifier: "related", inset: inset, onOpen: onOpen)
                }
                if !supplement.recommendations.isEmpty {
                    TrackingRelatedRow(values: supplement.recommendations, title: String(localized: "你可能也喜欢"),
                                       identifier: "recommendations", inset: inset, onOpen: onOpen)
                }
            } else if let error = entry.supplementError {
                VStack(alignment: .leading, spacing: 6) {
                    Text(error).font(.caption).foregroundStyle(.secondary)
                    Button("重试补充资料", action: retry).font(.subheadline)
                }
                .padding(.horizontal, inset)
            }
        }
    }
}

extension IosTrackingItem {
    // TMDB and Douban cast rows are performers with a role label, not fictional character resources.
    var castRailRepresentsPeople: Bool { service == 9 || service == 10 }
    var castRailTitle: String {
        castRailRepresentsPeople ? String(localized: "演员") : String(localized: "角色与声优")
    }
}

struct TrackingPeopleRow: View {
    let values: [IosTrackingPerson]
    let title: String
    let inset: CGFloat
    let origin: IosTrackingItem
    let tracking: IosTracking
    let character: Bool
    let onOpen: (TrackingEntitySelection) -> Void
    @Environment(\.trackingEntityTrail) private var trail

    var body: some View {
        VStack(alignment: .leading, spacing: AppSpacing.group) {
            trackingSectionTitle(title, inset: inset)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: AppSpacing.item) {
                    ForEach(Array(values.enumerated()), id: \.offset) { _, person in personCard(person) }
                }
                .padding(.horizontal, inset)
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    @ViewBuilder private func personCard(_ person: IosTrackingPerson) -> some View {
        let card = VStack(spacing: 5) {
            TrackingCoverImage(urlString: person.image) {
                Circle().fill(.quaternary).overlay { Image(systemName: "person").foregroundStyle(.secondary) }
            }
            .frame(width: 64, height: 64).clipShape(.circle)
            Text(person.name).font(.caption.weight(.medium)).lineLimit(2).multilineTextAlignment(.center)
                .foregroundStyle(.primary)
            if let role = person.role {
                Text(role).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
            }
            if let actor = person.voiceActors.first {
                Text("声优 · \(actor.name)").font(.caption2).foregroundStyle(.secondary).lineLimit(1)
            }
        }
        .frame(width: 84)
        // TMDB and Douban cast rows are performers with a role label, not fictional character resources.
        let hasCharacterProfile = character && !origin.castRailRepresentsPeople
        let selection = TrackingEntitySelection(person: person, origin: origin, tracking: tracking,
                                                character: hasCharacterProfile)
        if trail.permitsProfile(selection.id) {
            Button { onOpen(selection) } label: { card.contentShape(.rect) }.buttonStyle(.plain)
        } else {
            card
        }
    }
}

struct TrackingRelatedRow: View {
    let values: [IosTrackingRelated]
    let title: String
    let identifier: String
    let inset: CGFloat
    let onOpen: (IosTrackingItem) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: AppSpacing.group) {
            trackingSectionTitle(title, inset: inset)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: AppSpacing.item) {
                    ForEach(Array(values.enumerated()), id: \.offset) { _, link in
                        Button { onOpen(link.item) } label: {
                            VStack(alignment: .leading, spacing: 5) {
                                TrackingCoverImage(urlString: link.item.coverUrl) {
                                    Rectangle().fill(.quaternary)
                                }
                                .frame(width: 100, height: 150).clipShape(.rect(cornerRadius: AppShape.cover))
                                Text(link.item.title).font(.caption.weight(.medium)).lineLimit(2)
                                    .foregroundStyle(.primary)
                                if !link.relation.isEmpty {
                                    Text(link.relation).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                                }
                            }
                            .frame(width: 100, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("tracking.\(identifier).\(link.item.remoteId)")
                    }
                }
                .padding(.horizontal, inset)
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }
}

private func trackingSectionTitle(_ title: String, inset: CGFloat) -> some View {
    Text(title).font(.sectionTitle).padding(.horizontal, inset)
        .accessibilityAddTraits(.isHeader)
}

enum TrackingEpisodeHelpers {
    private static let isoDayFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter
    }()

    static func episodeNumberText(_ number: Float) -> String {
        let rounded = number.rounded()
        if abs(number - rounded) < 0.01 {
            return String(Int(rounded))
        }
        return String(format: "%.1f", number)
    }

    static func isUnaired(_ episode: IosTrackingEpisode, today: Date = Date()) -> Bool {
        guard let airDate = episode.airDate, let date = isoDayFormatter.date(from: airDate) else { return false }
        return Calendar.current.startOfDay(for: date) > Calendar.current.startOfDay(for: today)
    }

    static func airedCount(in episodes: [IosTrackingEpisode], today: Date = Date()) -> Int {
        episodes.filter { ep in
            guard let airDate = ep.airDate, !airDate.isEmpty else { return false }
            return !isUnaired(ep, today: today)
        }.count
    }

    static func lookupTable(for episodes: [IosTrackingEpisode]) -> [Int: IosTrackingEpisode] {
        var map: [Int: IosTrackingEpisode] = [:]
        for ep in episodes {
            let key = Int(ep.number.rounded())
            if key > 0, map[key] == nil { map[key] = ep }
        }
        return map
    }

    static func subtitle(for episode: IosTrackingEpisode, sourceTitle: String) -> String? {
        var parts: [String] = []
        let cleanTitle = episode.title.trimmingCharacters(in: .whitespacesAndNewlines)
        if !cleanTitle.isEmpty, !sourceTitle.localizedCaseInsensitiveContains(cleanTitle) {
            parts.append(cleanTitle)
        }
        if let airDate = episode.airDate, !airDate.isEmpty {
            parts.append(airDate)
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

/// Catalog episode directory preview on the unbound tracking work page; tapping opens full episode info or jumps to source selection.
private struct TrackingEpisodesPreviewSection: View {
    let episodes: [IosTrackingEpisode]
    let siteTitle: String
    let isVideo: Bool
    let inset: CGFloat
    let onChooseSource: () -> Void

    @State private var showingAll = false
    @State private var selectedEpisode: IosTrackingEpisode?

    private var sectionTitle: String { isVideo ? String(localized: "剧集目录") : String(localized: "章节目录") }
    private var countLabel: String { isVideo ? String(localized: "全部 \(episodes.count) 集") : String(localized: "全部 \(episodes.count) 章") }
    private func numberLabel(_ number: Float) -> String {
        let text = TrackingEpisodeHelpers.episodeNumberText(number)
        return isVideo ? String(localized: "第 \(text) 集") : String(localized: "第 \(text) 章")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: AppSpacing.group) {
            HStack(alignment: .firstTextBaseline) {
                trackingSectionTitle(sectionTitle, inset: inset)
                Spacer()
                Button {
                    showingAll = true
                } label: {
                    HStack(spacing: 3) {
                        Text(countLabel)
                        Image(systemName: "chevron.right").font(.caption2.weight(.semibold))
                    }
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
                }
                .padding(.trailing, inset)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: AppSpacing.item) {
                    ForEach(episodes.prefix(12), id: \.id) { episode in
                        let unaired = TrackingEpisodeHelpers.isUnaired(episode)
                        Button {
                            selectedEpisode = episode
                            showingAll = true
                        } label: {
                            VStack(alignment: .leading, spacing: 5) {
                                HStack(spacing: 6) {
                                    Text(numberLabel(episode.number))
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(unaired ? .secondary : .primary)
                                    Spacer(minLength: 0)
                                    if unaired {
                                        Text(isVideo ? "未播" : "未发布")
                                            .font(.caption2.weight(.medium))
                                            .foregroundStyle(.orange)
                                            .padding(.horizontal, 5).padding(.vertical, 1)
                                            .background(Color.orange.opacity(0.14), in: .capsule)
                                    }
                                }
                                Text(verbatim: episode.title.isEmpty ? String(localized: "暂无标题") : episode.title)
                                    .font(.caption)
                                    .foregroundStyle(episode.title.isEmpty ? .tertiary : .secondary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                                if let airDate = episode.airDate, !airDate.isEmpty {
                                    Text(verbatim: airDate)
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.tertiary)
                                }
                            }
                            .frame(width: 150, alignment: .leading)
                            .padding(10)
                            .background(Color(.secondarySystemGroupedBackground).opacity(0.9),
                                        in: .rect(cornerRadius: AppShape.card))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, inset)
            }
            .fixedSize(horizontal: false, vertical: true)
        }
        .sheet(isPresented: $showingAll, onDismiss: { selectedEpisode = nil }) {
            TrackingEpisodesSheet(
                episodes: episodes,
                siteTitle: siteTitle,
                isVideo: isVideo,
                initialEpisodeId: selectedEpisode?.id,
                onChooseSource: {
                    showingAll = false
                    onChooseSource()
                }
            )
        }
    }
}

private struct TrackingEpisodesSheet: View {
    let episodes: [IosTrackingEpisode]
    let siteTitle: String
    let isVideo: Bool
    let initialEpisodeId: Int64?
    let onChooseSource: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var expandedIds: Set<Int64> = []

    private func numberLabel(_ number: Float) -> String {
        let text = TrackingEpisodeHelpers.episodeNumberText(number)
        return isVideo ? String(localized: "第 \(text) 集") : String(localized: "第 \(text) 章")
    }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                List {
                    Section {
                        Text(isVideo
                             ? String(localized: "剧集目录来自 \(siteTitle)，绑定播放源后即可播放对应集数。")
                             : String(localized: "章节目录来自 \(siteTitle)，绑定阅读源后即可阅读对应章节。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Section {
                        ForEach(episodes, id: \.id) { episode in
                            let unaired = TrackingEpisodeHelpers.isUnaired(episode)
                            let expanded = expandedIds.contains(episode.id)
                            VStack(alignment: .leading, spacing: 6) {
                                HStack(alignment: .firstTextBaseline, spacing: 8) {
                                    Text(numberLabel(episode.number))
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(unaired ? .secondary : .primary)
                                    if unaired {
                                        Text(isVideo ? "未播" : "未发布")
                                            .font(.caption2.weight(.medium))
                                            .foregroundStyle(.orange)
                                            .padding(.horizontal, 6).padding(.vertical, 2)
                                            .background(Color.orange.opacity(0.14), in: .capsule)
                                    }
                                    Spacer(minLength: 0)
                                    if let airDate = episode.airDate, !airDate.isEmpty {
                                        Text(verbatim: airDate)
                                            .font(.caption.monospacedDigit())
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                if !episode.title.isEmpty {
                                    Text(verbatim: episode.title).font(.subheadline)
                                }
                                if let original = episode.originalTitle, !original.isEmpty {
                                    Text(verbatim: original).font(.caption).foregroundStyle(.secondary)
                                }
                                if let summary = episode.summary, !summary.isEmpty {
                                    Text(verbatim: summary)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(expanded ? nil : 2)
                                    if summary.count > 60 {
                                        Button(expanded ? "收起简介" : "展开简介") {
                                            if expanded { expandedIds.remove(episode.id) } else { expandedIds.insert(episode.id) }
                                        }
                                        .font(.caption.weight(.medium))
                                    }
                                }
                            }
                            .padding(.vertical, 4)
                            .id(episode.id)
                        }
                    }
                }
                .onAppear {
                    if let initialEpisodeId {
                        expandedIds.insert(initialEpisodeId)
                        DispatchQueue.main.async {
                            proxy.scrollTo(initialEpisodeId, anchor: .center)
                        }
                    }
                }
            }
            .navigationTitle(isVideo ? "剧集目录" : "章节目录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("选择来源") { onChooseSource() }
                }
            }
        }
    }
}

/// The site's account rows on the tracking work page: sign in, or the account's tracking entry once a local work is
/// known. Observes the accounts model itself so signing in updates the page.
private struct TrackingWorkAccountRows: View {
    let site: IosTrackingSite?
    let item: IosTrackingItem
    let tracking: IosTracking
    @ObservedObject var model: TrackingAccountsModel
    let target: IosSourceContent?
    let matching: Bool
    let ready: Bool
    let sourceTitle: (String) -> String
    let onSaved: () -> Void

    var body: some View {
        if let site, site.supportsAccount {
            Divider()
            if let account = model.accounts[site.id] {
                Label("已登录：\(account)", systemImage: "person.crop.circle.badge.checkmark")
                    .font(.subheadline).foregroundStyle(.secondary)
                if let target, target.mediaKind == item.mediaKind {
                    NavigationLink {
                        TrackingProgressView(content: target, item: item, tracking: tracking, model: model,
                                             onSaved: onSaved)
                    } label: {
                        Label("编辑追踪状态与评分", systemImage: "chart.line.uptrend.xyaxis")
                    }
                    .disabled(!ready)
                    .accessibilityIdentifier("tracking.track")
                    Text("进度记录关联到「\(sourceTitle(target.sourceName))」中的「\(target.title)」")
                        .font(.caption).foregroundStyle(.secondary)
                } else {
                    Text(matching ? "正在匹配来源，匹配到后即可编辑追踪状态与评分。"
                         : "选择下方的来源作品后，即可编辑追踪状态与评分。")
                        .font(.caption).foregroundStyle(.secondary)
                }
            } else {
                NavigationLink {
                    TrackingAccountView(site: site, model: model)
                } label: {
                    Label("登录 \(site.title) 以同步追踪状态与评分", systemImage: "person.badge.key")
                }
                .accessibilityIdentifier("tracking.work.login")
            }
        } else {
            Text("该网站只提供公开资料，无需登录。").font(.caption).foregroundStyle(.secondary)
        }
    }
}
