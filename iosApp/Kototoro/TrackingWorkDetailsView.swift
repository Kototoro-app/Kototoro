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
        ([content.title] + content.altTitles).map(normalized).filter { !$0.isEmpty }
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

/// A source work opened from the tracking work page.
struct TrackingOpenedWork: Identifiable, Hashable {
    let content: IosSourceContent
    var id: String { ContentMarks.key(content) }
    static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

extension View {
    /// Pushes the tracking work page for [selection] on the enclosing navigation stack.
    func trackingWorkDestination(_ selection: Binding<TrackingPreviewSelection?>) -> some View {
        navigationDestination(item: selection) { selection in
            TrackingWorkDetailsView(item: selection.item, tracking: selection.tracking)
        }
    }
}

/// A tracking-site work as a full details page, in the style of a source work's details: the cover over a faded
/// backdrop, title, score, tags and summary; the site it comes from, already associated, with the account's tracking
/// entry; and the enabled sources that carry it, matched in the background so it can be read or played at once.
struct TrackingWorkDetailsView: View {
    let item: IosTrackingItem
    let tracking: IosTracking
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var sources: SourcesModel
    @StateObject private var matcher = TrackingSourceMatcher()
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("tracking.work.autoBind") private var autoBind = true
    @AppStorage("tracking.work.useMetadata") private var useMetadata = true

    @State private var details: IosTrackingItem?
    @State private var loading = true
    @State private var error: String?
    @State private var supplement: IosTrackingSupplement?
    @State private var supplementError: String?
    @State private var expandedSummary = false
    @State private var showsAllMatches = false
    @State private var relatedSelection: TrackingPreviewSelection?
    @State private var opened: TrackingOpenedWork?
    @State private var chosenWork: IosSourceContent?
    @State private var lastOpened: IosSourceContent?
    @State private var searchingWork = false
    @State private var choosingWork = false
    @State private var sourceQuery = ""
    @State private var saving = false
    @State private var bindNote: String?
    @State private var boundAny = false
    @State private var scrollOffset: CGFloat = 0

    private var displayed: IosTrackingItem { details ?? item }
    private var site: IosTrackingSite? { tracking.sites.first { $0.id == item.service } }
    private var isVideo: Bool { displayed.mediaKind == "VIDEO" }

    /// The local work the account's tracking entry is attached to: the one chosen or opened here, else the best match.
    private var trackingTarget: IosSourceContent? {
        chosenWork ?? lastOpened ?? matcher.matches.first?.content
    }

    /// Enabled sources of the work's kind, pinned first then in browse order, at most `sourceLimit`.
    private var matchSources: [IosSource] {
        let enabled = sources.sources.filter {
            sources.isEnabled($0) && $0.mediaKind == displayed.mediaKind && (showAdult || !$0.isAdult)
        }
        let ordered = sources.ordered(enabled)
        return Array((ordered.filter(sources.isPinned) + ordered.filter { !sources.isPinned($0) })
            .prefix(TrackingSourceMatcher.sourceLimit))
    }

    private var matchTitles: [String] { [displayed.title] + displayed.alternateTitles }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                header
                if loading && details == nil {
                    ProgressView("正在读取详情…").frame(maxWidth: .infinity)
                        .accessibilityIdentifier("tracking.work.loading")
                }
                if let error {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(error).foregroundStyle(.red).font(.subheadline)
                        if details == nil { Button("重试") { Task { await load() } } }
                    }
                    .padding(.horizontal, 20)
                }
                siteCard
                sourcesSection
                infoSection
                if let supplement {
                    people(supplement.characters, title: String(localized: "角色与声优"))
                    people(supplement.staff, title: String(localized: "创作者与制作人员"))
                    related(supplement.related, title: String(localized: "关联作品"), identifier: "related")
                    related(supplement.recommendations, title: String(localized: "你可能也喜欢"),
                            identifier: "recommendations")
                }
                if let supplementError {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(supplementError).font(.caption).foregroundStyle(.secondary)
                        Button("重试补充资料") { Task { await loadSupplement() } }.font(.subheadline)
                    }
                    .padding(.horizontal, 20)
                }
            }
            .padding(.bottom, 32)
            .background(alignment: .top) { backdrop }
        }
        .onScrollGeometryChange(for: CGFloat.self, of: { $0.contentOffset.y + $0.contentInsets.top }) { _, offset in
            scrollOffset = offset
        }
        .background(Color(.systemBackground))
        .navigationTitle(scrollOffset > 180 ? displayed.title : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        .toolbar {
            if let url = URL(string: displayed.url), !displayed.url.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    ShareLink(item: url) { Label("分享", systemImage: "square.and.arrow.up") }
                }
            }
        }
        // Coming back from a source work re-runs these tasks; what already loaded stays.
        .task { if details == nil { await load() } }
        .task { if supplement == nil { await loadSupplement() } }
        .task { await library.trackingAccounts.prepare(tracking) }
        .task(id: "\(sources.catalogRevision)|\(sources.runtime != nil)|\(sources.isLoading)") { startMatching(force: false) }
        .onDisappear {
            matcher.cancel()
            if boundAny { Task { await library.refresh() } }
        }
        .navigationDestination(item: $opened) { work in
            if let runtime = sources.runtime { SourceDetailsView(runtime: runtime, content: work.content) }
        }
        .trackingWorkDestination($relatedSelection)
        .navigationDestination(isPresented: $searchingWork) {
            GlobalSearchView(query: $sourceQuery, selectionMediaKind: displayed.mediaKind) {
                chosenWork = $0
                searchingWork = false
            }
        }
        .sheet(isPresented: $choosingWork) {
            NavigationStack {
                TrackingLocalWorkPicker(mediaKind: displayed.mediaKind) {
                    chosenWork = $0
                    choosingWork = false
                }
            }
        }
    }

    // MARK: Header

    private var backdrop: some View {
        TrackingCoverImage(urlString: displayed.coverUrl) { Color.clear }
            .frame(height: 380).frame(maxWidth: .infinity)
            .clipped()
            .blur(radius: 30)
            .opacity(0.55)
            .mask(LinearGradient(stops: [.init(color: .black, location: 0), .init(color: .black.opacity(0.7), location: 0.45),
                                         .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom))
            .padding(.top, -120)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top, spacing: 14) {
                TrackingCoverImage(urlString: displayed.coverUrl) {
                    Rectangle().fill(.quaternary).overlay {
                        Image(systemName: isVideo ? "play.rectangle" : "book.closed").foregroundStyle(.secondary)
                    }
                }
                .frame(width: 112, height: 168)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.18), lineWidth: 0.5))
                .shadow(color: .black.opacity(0.22), radius: 8, y: 3)
                .accessibilityIdentifier("tracking.work.cover")

                VStack(alignment: .leading, spacing: 8) {
                    Text(displayed.title)
                        .font(.title3.weight(.bold)).lineSpacing(2).lineLimit(5)
                        .fixedSize(horizontal: false, vertical: true)
                        .textSelection(.enabled)
                        .accessibilityIdentifier("tracking.preview.title")
                    if let alternate = displayed.alternateTitles.first, !alternate.isEmpty {
                        Text(alternate).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                    }
                    siteChip
                    HStack(spacing: 8) {
                        Text(ContentSpace.title(displayed.mediaKind))
                        if let year = displayed.year { Text(verbatim: String(year.intValue)) }
                        if let total = displayed.totalChapters, total.intValue > 0 {
                            Text(isVideo ? String(localized: "共 \(total.intValue) 集") :
                                String(localized: "共 \(total.intValue) 章"))
                        }
                    }
                    .font(.caption).foregroundStyle(.secondary)
                    if let score = displayed.score, displayed.scoreMax > 0 {
                        HStack(alignment: .firstTextBaseline, spacing: 5) {
                            Image(systemName: "star.fill").font(.caption).foregroundStyle(.yellow)
                            Text(String(format: "%.1f", score.floatValue / displayed.scoreMax * 10))
                                .font(.title3.bold().monospacedDigit())
                            Text(verbatim: "/ 10").font(.caption).foregroundStyle(.secondary)
                        }
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(Text("评分 \(String(format: "%.1f", score.floatValue / displayed.scoreMax * 10))"))
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            primaryAction
            if !displayed.authors.isEmpty {
                LabeledContent("作者 / 制作", value: displayed.authors.joined(separator: "、"))
                    .font(.subheadline)
            }
            if !displayed.tags.isEmpty {
                FlowLayout(spacing: 8) {
                    ForEach(Array(displayed.tags.prefix(12).enumerated()), id: \.offset) { _, tag in
                        Text(tag).font(.caption).padding(.horizontal, 10).padding(.vertical, 6)
                            .background(Color(.secondarySystemFill), in: .capsule)
                    }
                }
            }
            if let summary = displayed.summary, !summary.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Text(summary).font(.body).lineSpacing(5)
                        .lineLimit(expandedSummary ? nil : 5).textSelection(.enabled)
                    if summary.count > 100 || summary.components(separatedBy: .newlines).count > 4 {
                        Button(expandedSummary ? "收起简介" : "展开简介") {
                            withAnimation(.snappy) { expandedSummary.toggle() }
                        }
                        .font(.subheadline).accessibilityIdentifier("tracking.summary.expand")
                    }
                }
            }
        }
        .padding(.horizontal, 20)
        .padding(.top, 8)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tracking.preview.hero")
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

    /// Reads or plays the best match at once; while matching it says so, and without any match it searches.
    @ViewBuilder private var primaryAction: some View {
        let best = matcher.matches.first
        Button {
            if let best { Task { await open(best.content, bind: autoBind) } }
            else { beginManualSearch() }
        } label: {
            HStack(spacing: 8) {
                if saving || (best == nil && matcher.isMatching) { ProgressView().tint(.white) }
                else { Image(systemName: best == nil ? "magnifyingglass" : (isVideo ? "play.fill" : "book.fill")) }
                Text(best.map { _ in isVideo ? String(localized: "立即播放") : String(localized: "立即阅读") }
                     ?? (matcher.isMatching ? String(localized: "正在匹配来源…") : String(localized: "搜索来源")))
                    .fontWeight(.semibold)
            }
            .frame(maxWidth: .infinity).padding(.vertical, 6)
        }
        .buttonStyle(.glassProminent)
        .disabled(saving || (best == nil && matcher.isMatching))
        .accessibilityIdentifier("tracking.work.primary")
    }

    // MARK: Site and account

    private var siteCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionTitle(String(localized: "追踪网站"))
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    Text(String(displayed.siteTitle.prefix(1))).font(.title3.bold())
                        .frame(width: 40, height: 40).background(.tint.opacity(0.12), in: .rect(cornerRadius: 12))
                    VStack(alignment: .leading, spacing: 3) {
                        Text("已关联 \(displayed.siteTitle)").font(.headline)
                        Text(verbatim: "#\(displayed.remoteId)").font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(.green).accessibilityHidden(true)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("tracking.work.linkedSite")
                TrackingWorkAccountRows(
                    site: site, item: displayed, tracking: tracking, model: library.trackingAccounts,
                    target: trackingTarget, matching: matcher.isMatching || sources.isLoading,
                    ready: !loading && details != nil,
                    sourceTitle: { sources.source(named: $0)?.title ?? $0 },
                    onSaved: { boundAny = true }
                )
                if let bindNote { Text(bindNote).font(.caption).foregroundStyle(.secondary) }
            }
            .padding(14)
            .background(Color(.secondarySystemGroupedBackground).opacity(0.9), in: .rect(cornerRadius: 18))
            .padding(.horizontal, 16)
        }
    }

    // MARK: Sources

    private var sourcesSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                sectionTitle(isVideo ? String(localized: "可用播放源") : String(localized: "可用阅读源"))
                Spacer()
                Menu {
                    Button("重新匹配", systemImage: "arrow.clockwise") { startMatching(force: true) }
                        .disabled(matcher.isMatching)
                    Button("手动搜索来源", systemImage: "magnifyingglass") { beginManualSearch() }
                    Button("从作品库选择", systemImage: "books.vertical") { choosingWork = true }
                    Toggle("打开时自动关联", isOn: $autoBind)
                    Toggle("用网站资料展示", isOn: $useMetadata)
                } label: {
                    Image(systemName: "ellipsis.circle").font(.title3).frame(minWidth: 44, minHeight: 44)
                }
                .accessibilityLabel("来源选项")
                .accessibilityIdentifier("tracking.match.menu")
                .padding(.trailing, 8)
            }
            VStack(alignment: .leading, spacing: 10) {
                if let chosenWork { chosenCard(chosenWork) }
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
                if !matcher.isMatching && matcher.matches.isEmpty && chosenWork == nil {
                    HStack(spacing: 10) {
                        Button { beginManualSearch() } label: {
                            Label("搜索作品并关联", systemImage: "magnifyingglass").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("tracking.searchWork")
                        Button { choosingWork = true } label: {
                            Label("作品库", systemImage: "books.vertical").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("tracking.chooseLocalWork")
                    }
                } else if chosenWork == nil {
                    Button("没有想要的？手动搜索", systemImage: "magnifyingglass") { beginManualSearch() }
                        .font(.subheadline)
                        .accessibilityIdentifier("tracking.searchWork")
                }
            }
            .padding(.horizontal, 20)
        }
    }

    @ViewBuilder private var matchStatus: some View {
        if matchSources.isEmpty && !sources.isLoading {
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
                Button(String(localized: "\(matcher.failed) 个来源超时或失败，重试")) { startMatching(force: true) }
                    .font(.caption)
                    .accessibilityIdentifier("tracking.match.retry")
            }
        }
    }

    private func matchRow(_ match: TrackingSourceMatch) -> some View {
        Button { Task { await open(match.content, bind: autoBind) } } label: {
            HStack(spacing: 12) {
                if let runtime = sources.runtime {
                    CoverImage(runtime: runtime, content: match.content).frame(width: 46, height: 66)
                        .clipShape(.rect(cornerRadius: 7))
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
            .background(Color(.secondarySystemGroupedBackground).opacity(0.9), in: .rect(cornerRadius: 14))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .disabled(saving)
        .accessibilityIdentifier("tracking.match.\(match.content.sourceName).\(match.content.id)")
    }

    private func chosenCard(_ work: IosSourceContent) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                if let runtime = sources.runtime {
                    CoverImage(runtime: runtime, content: work).frame(width: 42, height: 62)
                        .clipShape(.rect(cornerRadius: 6))
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text(work.title).font(.headline).lineLimit(2)
                    Text(sources.source(named: work.sourceName)?.title ?? work.sourceName)
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Button { chosenWork = nil } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary) }
                    .buttonStyle(.plain).accessibilityLabel("取消选择")
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("tracking.chosenWork")
            if work.mediaKind == displayed.mediaKind {
                Button { Task { await open(work, bind: true) } } label: {
                    HStack {
                        if saving { ProgressView() }
                        Label("关联并打开", systemImage: "link")
                    }
                    .frame(maxWidth: .infinity).padding(.vertical, 4)
                }
                .buttonStyle(.borderedProminent)
                .disabled(saving)
                .accessibilityIdentifier("tracking.bind")
            } else {
                Text("作品类型不同，请选择相同类型的条目。").font(.caption).foregroundStyle(.secondary)
            }
        }
        .padding(12)
        .background(Color.accentColor.opacity(0.08), in: .rect(cornerRadius: 14))
    }

    // MARK: More information

    @ViewBuilder private var infoSection: some View {
        if displayed.alternateTitles.count > 1 {
            VStack(alignment: .leading, spacing: 8) {
                sectionTitle(String(localized: "其他名称"))
                Text(displayed.alternateTitles.joined(separator: "\n")).font(.subheadline)
                    .foregroundStyle(.secondary).textSelection(.enabled)
                    .padding(.horizontal, 20)
            }
        }
    }

    @ViewBuilder private func people(_ values: [IosTrackingPerson], title: String) -> some View {
        if !values.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                sectionTitle(title)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(Array(values.enumerated()), id: \.offset) { _, person in personCard(person) }
                    }
                    .padding(.horizontal, 20)
                }
            }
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
        if let url = person.url.flatMap(URL.init(string:)) {
            Link(destination: url) { card }.buttonStyle(.plain)
        } else {
            card
        }
    }

    @ViewBuilder private func related(_ values: [IosTrackingRelated], title: String, identifier: String) -> some View {
        if !values.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                sectionTitle(title)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(Array(values.enumerated()), id: \.offset) { _, entry in
                            Button {
                                relatedSelection = TrackingPreviewSelection(item: entry.item, tracking: tracking)
                            } label: {
                                VStack(alignment: .leading, spacing: 5) {
                                    TrackingCoverImage(urlString: entry.item.coverUrl) {
                                        Rectangle().fill(.quaternary)
                                    }
                                    .frame(width: 100, height: 150).clipShape(.rect(cornerRadius: 10))
                                    Text(entry.item.title).font(.caption.weight(.medium)).lineLimit(2)
                                        .foregroundStyle(.primary)
                                    if !entry.relation.isEmpty {
                                        Text(entry.relation).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                                    }
                                }
                                .frame(width: 100, alignment: .leading)
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("tracking.\(identifier).\(entry.item.remoteId)")
                        }
                    }
                    .padding(.horizontal, 20)
                }
            }
        }
    }

    private func sectionTitle(_ title: String) -> some View {
        Text(title).font(.title3.weight(.bold)).padding(.horizontal, 20)
            .accessibilityAddTraits(.isHeader)
    }

    // MARK: Actions

    private func startMatching(force: Bool) {
        guard let runtime = sources.runtime, !sources.isLoading else { return }
        matcher.start(item: item, titles: matchTitles, sources: matchSources, titleOf: { $0.title },
                      runtime: runtime, force: force)
    }

    private func beginManualSearch() {
        if sourceQuery.isEmpty { sourceQuery = displayed.title }
        searchingWork = true
    }

    /// Associates [work] with this site (when asked) and opens its details, from which it is read or played.
    /// A failed association never blocks opening the work.
    @MainActor private func open(_ work: IosSourceContent, bind: Bool) async {
        guard sources.runtime != nil else { return }
        if bind, work.mediaKind == displayed.mediaKind {
            saving = true
            defer { saving = false }
            do {
                let outcome = try await library.trackingAccounts.bind(content: work, item: displayed,
                                                                     useMetadata: useMetadata, tracking: tracking)
                boundAny = true
                bindNote = TrackingBindNotice.text(outcome, site: displayed.siteTitle, usedMetadata: useMetadata)
            } catch {
                bindNote = String(localized: "关联失败：\(error.localizedDescription)")
            }
        }
        lastOpened = work
        opened = TrackingOpenedWork(content: work)
    }

    @MainActor private func load() async {
        loading = true; error = nil
        defer { loading = false }
        do {
            let result = try await tracking.details(item: item, mediaKind: item.mediaKind)
            if !Task.isCancelled { details = result }
        } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
    }

    @MainActor private func loadSupplement() async {
        supplementError = nil
        do {
            let value = try await tracking.supplement(item: item)
            if !Task.isCancelled { supplement = value }
        } catch {
            if !Task.isCancelled {
                supplementError = String(localized: "补充资料暂时无法读取，作品信息和关联功能仍可使用。")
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
