import Combine
import KototoroShared
import SwiftUI

/// Details fetched this session, so reopening a work, or going back to it, shows its chapters at once while the
/// source is asked again. Long lists come from many sequential page requests (a 2,000-chapter novel takes about a
/// minute on the interpreter-only JVM), so waiting on every open is not acceptable.
@MainActor
enum DetailsCache {
    private static var entries: [String: IosSourceContent] = [:]
    private static var order: [String] = []
    private static let limit = 24

    private static func key(_ content: IosSourceContent) -> String { content.sourceName + "\n" + content.url }

    static func get(_ content: IosSourceContent) -> IosSourceContent? { entries[key(content)] }

    static func put(_ content: IosSourceContent) {
        let key = key(content)
        order.removeAll { $0 == key }
        order.append(key)
        entries[key] = content
        while order.count > limit { entries[order.removeFirst()] = nil }
    }
}

/// Both child screens borrow the browsing session; leaving a screen must not close the process VM.
@MainActor
final class SourceDetailsModel: ObservableObject {
    @Published private(set) var details: IosSourceContent? {
        didSet {
            chapters = details?.chapters ?? []
            rebuildChapterMetadata()
            rebuildVisibleChapters()
        }
    }
    /// Bridged once per details: every `IosSourceContent.chapters` read maps the whole list again.
    private(set) var chapters: [IosSourceChapter] = []
    private(set) var chapterIndices: [String: Int] = [:]
    private(set) var branches: [String?] = []
    private(set) var lines: [String?] = []

    private func rebuildChapterMetadata() {
        var indices: [String: Int] = [:]
        var seenBranches = Set<String?>()
        var branchList: [String?] = []
        var seenLines = Set<String?>()
        var lineList: [String?] = []

        for (idx, ch) in chapters.enumerated() {
            indices[ch.id] = idx
            if seenBranches.insert(ch.branch).inserted { branchList.append(ch.branch) }
            if seenLines.insert(ch.line).inserted { lineList.append(ch.line) }
        }
        chapterIndices = indices
        branches = branchList
        lines = lineList
    }
    @Published private(set) var error: String?
    /// The last failure was a browser challenge (Cloudflare): the error offers the in-app browser.
    @Published private(set) var challenge: IosChallenge?
    @Published private(set) var isLoading = false
    @Published var selectedLine: String? {
        didSet { rebuildVisibleChapters() }
    }
    @Published private(set) var visibleChapters: [IosSourceChapter] = [] {
        didSet { chaptersRevision += 1 }
    }
    /// Changes whenever the listed chapters or their order may have; views key their derived rows on it.
    private(set) var chaptersRevision = 0
    @Published private(set) var related: [IosSourceContent] = []
    let runtime: IosSources
    @Published private(set) var content: IosSourceContent
    private var detailsRequest: UUID?
    private var relatedRequest: UUID?
    private var bookListingRequest: UUID?
    private var bookListingTask: Task<Void, Never>?
    private var bookListingBase: IosSourceContent?
    /// The shown details came from the source in this screen, not from the cache or the saved record.
    private var fetched = false

    func loadRelated() async {
        guard related.isEmpty, relatedRequest == nil else { return }
        let request = UUID()
        relatedRequest = request
        defer { if relatedRequest == request { relatedRequest = nil } }
        let current = details ?? content
        let identity = ContentMarks.key(current)
        func suggestions(_ list: [IosSourceContent]) -> [IosSourceContent] {
            var seen: Set<String> = [identity]
            return list.filter { candidate in
                !(candidate.sourceName == current.sourceName && candidate.url == current.url) &&
                    seen.insert(ContentMarks.key(candidate)).inserted
            }
        }
        if let list = try? await runtime.related(content: current), !list.isEmpty {
            guard relatedIsCurrent(request, identity: identity) else { return }
            let filtered = suggestions(list)
            if !filtered.isEmpty {
                related = filtered
                return
            }
        }
        guard relatedIsCurrent(request, identity: identity) else { return }
        // Fallback: search works by the same author in the same source
        if let author = current.authors.first(where: { !$0.trimmingCharacters(in: .whitespaces).isEmpty }) {
            if let list = try? await runtime.page(sourceName: current.sourceName, page: 0, loadedCount: 0, query: author, tag: nil) {
                guard relatedIsCurrent(request, identity: identity) else { return }
                let filtered = suggestions(list)
                if !filtered.isEmpty {
                    related = filtered
                    return
                }
            }
        }
        guard relatedIsCurrent(request, identity: identity) else { return }
        // Fallback: search works with the primary tag in the same source
        if let tag = current.tags.first(where: { !$0.trimmingCharacters(in: .whitespaces).isEmpty }) {
            if let list = try? await runtime.page(sourceName: current.sourceName, page: 0, loadedCount: 0, query: tag, tag: nil) {
                guard relatedIsCurrent(request, identity: identity) else { return }
                let filtered = suggestions(list)
                if !filtered.isEmpty {
                    related = filtered
                    return
                }
            }
        }
    }

    private func relatedIsCurrent(_ request: UUID, identity: String) -> Bool {
        !Task.isCancelled && relatedRequest == request && ContentMarks.key(content) == identity
    }

    init(runtime: IosSources, content: IosSourceContent) {
        self.runtime = runtime
        self.content = content
    }

    @Published var selectedBranch: String?

    /// List chapters by the numbers the extension declared instead of the source's own order (the default, as Mihon
    /// lists them): some extensions misparse numbers from titles, which would scramble a number-sorted list.
    @Published var orderByNumber = false {
        didSet { rebuildVisibleChapters() }
    }

    /// Stable: chapters with equal numbers keep the source order.
    private func ordered(_ list: [IosSourceChapter]) -> [IosSourceChapter] {
        guard orderByNumber else { return list }
        return list.enumerated()
            .sorted { ($0.element.number, $0.offset) < ($1.element.number, $1.offset) }
            .map(\.element)
    }

    func chapterList(query: String, newestFirst: Bool) -> [IosSourceChapter] {
        // Non-video ordering is already prepared when details or the sort preference changes.
        var chapters = isVideo ? ordered(self.chapters) : visibleChapters
        if branches.count > 1 { chapters = chapters.filter { $0.branch == selectedBranch } }
        let text = query.trimmingCharacters(in: .whitespaces)
        if !text.isEmpty { chapters = chapters.filter { $0.title.localizedCaseInsensitiveContains(text) } }
        return newestFirst ? chapters.reversed() : chapters
    }

    func isBeforeResume(_ chapter: IosSourceChapter, resume: IosReadingPosition?) -> Bool {
        guard let resume, let currentIndex = chapterIndices[resume.chapterId],
              let index = chapterIndices[chapter.id] else { return false }
        let current = chapters[currentIndex]
        guard chapter.branch == current.branch, chapter.line == current.line else { return false }
        if index < currentIndex { return true }
        // Reopening an earlier chapter must not turn the ones read further on back into unread.
        if index != currentIndex, let far = chapterIndices[resume.furthestChapterId],
           chapters[far].branch == current.branch, chapters[far].line == current.line {
            return index <= far
        }
        return false
    }

    func refresh() async {
        let request = UUID()
        detailsRequest = request
        isLoading = true
        defer { if detailsRequest == request { isLoading = false } }
        let identity = ContentMarks.key(content)
        do {
            let fetchedResult = try await runtime.refreshDetails(content: details ?? content)
            guard !Task.isCancelled, detailsRequest == request, identity == ContentMarks.key(content) else { return }
            error = nil; challenge = nil
            let result = await settled(fetchedResult)
            guard detailsRequest == request else { return }
            apply(result); fetched = true
            if fetchedResult.chapterCount > 0 { DetailsCache.put(result) }
            await loadRelated()
        } catch {
            if !Task.isCancelled, detailsRequest == request, identity == ContentMarks.key(content) {
                fail(error)
                await showDownloadedChapters()
            }
        }
    }

    /// Invalidate the previous source's in-flight result before replacing the displayed work.
    func changeContent(_ target: IosSourceContent) {
        detailsRequest = nil
        relatedRequest = nil
        related = []
        isLoading = false
        content = target
        apply(target)
        fetched = true
        error = nil; challenge = nil
        DetailsCache.put(target)
        Task { await loadRelated() }
    }

    /// The queue whose finished downloads stand in for the chapter list when there is no other.
    weak var downloads: ReaderDownloadQueue?

    /**
     * Some sources answer a failed request with the work and no chapters. That keeps the list already shown (cached
     * or saved), or else lists the downloaded chapters, instead of emptying the directory.
     */
    private func settled(_ result: IosSourceContent) async -> IosSourceContent {
        guard result.chapterCount == 0 else { return result }
        if let shown = details, shown.chapterCount > 0 {
            error = String(localized: "来源没有返回章节，显示的是上次保存的目录")
            return result.withChaptersOf(other: shown)
        }
        guard let downloads, let offline = await DownloadedWorksModel.offlineContent(for: result, queue: downloads)
        else { return result }
        error = String(localized: "来源没有返回章节，仅显示已下载的章节")
        return result.withChaptersOf(other: offline)
    }

    /// Nothing listed and the source failed: the downloaded chapters stay readable.
    func showDownloadedChapters() async {
        guard (details?.chapterCount ?? 0) == 0, let downloads,
              let offline = await DownloadedWorksModel.offlineContent(for: details ?? content, queue: downloads),
              (details?.chapterCount ?? 0) == 0 else { return }
        apply((details ?? offline).withChaptersOf(other: offline))
    }

    /// Readable text, and whether the site asked for browser verification.
    private func fail(_ error: Error) {
        self.error = SourceErrorText.describe(error)
        challenge = SourceErrorText.challenge(error)
    }

    /// A book download finished or was removed: list it by its chapters, or as the download again.
    func relistBooks() {
        guard isNovel, let details else { return }
        startBookListing(for: details, force: true)
    }

    var isVideo: Bool { content.mediaKind == "VIDEO" }
    var isNovel: Bool { content.mediaKind == "NOVEL" }

    func rebuildVisibleChapters() {
        guard isVideo, lines.count > 1 else {
            visibleChapters = ordered(chapters)
            return
        }
        let line = lines.contains(selectedLine) ? selectedLine : lines.first ?? nil
        visibleChapters = ordered(chapters.filter { $0.line == line })
    }

    /// Shows this session's details, the record the screen was opened with (library, history) or the details saved
    /// when the work was last opened, before [load] asks the source; the fresh list replaces it when it arrives.
    func showCached(stored library: IosLibrary?) async {
        guard details == nil else { return }
        if let cached = DetailsCache.get(content) ?? (content.chapterCount > 0 ? content : nil) {
            apply(cached)
            Task { await loadRelated() }
        } else if let library, let saved = try? await library.storedDetails(content: content), details == nil {
            apply(saved)
            Task { await loadRelated() }
        } else {
            await showDownloadedChapters()
        }
    }

    /// Keeps the chosen line and branch when they still exist.
    private func apply(_ result: IosSourceContent) {
        show(result)
        startBookListing(for: result)
    }

    /// Shows details without starting another listing scan, so expanding books does not rescan itself.
    private func show(_ result: IosSourceContent) {
        details = result
        if !lines.contains(selectedLine) { selectedLine = lines.first ?? nil }
        if !branches.contains(selectedBranch) { selectedBranch = branches.first ?? nil }
        rebuildVisibleChapters()
    }

    /// Scans finished book downloads off the main actor; apply shares one in-flight scan, relistBooks forces one.
    private func startBookListing(for current: IosSourceContent, force: Bool = false) {
        if !force, bookListingTask != nil, bookListingBase === current { return }
        bookListingTask?.cancel()
        bookListingTask = nil
        bookListingRequest = nil
        bookListingBase = nil
        guard current.mediaKind == "NOVEL", !current.isLocal else { return }
        let request = UUID()
        let identity = ContentMarks.key(current)
        let base = current
        bookListingRequest = request
        bookListingBase = base
        bookListingTask = Task { [weak self] in
            let listed = await NovelDownloads.listingBooks(base)
            guard !Task.isCancelled else { return }
            self?.finishBookListing(listed, request: request, identity: identity, base: base)
        }
    }

    /// Applies a background listing only if the same details request is still shown.
    private func finishBookListing(_ listed: IosSourceContent, request: UUID, identity: String,
                                   base: IosSourceContent) {
        guard bookListingRequest == request, bookListingBase === base else { return }
        bookListingRequest = nil
        bookListingBase = nil
        bookListingTask = nil
        guard let current = details, ContentMarks.key(current) == identity else { return }
        if listed !== current { show(listed) }
    }

    func load() async {
        guard !isLoading, !fetched || error != nil else { return }
        let request = UUID()
        detailsRequest = request
        isLoading = true
        error = nil; challenge = nil
        defer { if detailsRequest == request { isLoading = false } }
        do {
            let fetchedResult = try await runtime.details(content: content)
            try Task.checkCancellation()
            guard detailsRequest == request else { return }
            let result = await settled(fetchedResult)
            if detailsRequest == request {
                apply(result)
                fetched = true
                if fetchedResult.chapterCount > 0 { DetailsCache.put(result) }
                isLoading = false
                await loadRelated()
            }
        } catch {
            // A shown cached or saved list stays (offline reading); the error offers a retry above it.
            if !Task.isCancelled, detailsRequest == request {
                fail(error)
                await showDownloadedChapters()
            }
        }
    }
}

/// Android's details header folds a long title at three lines and opens it no further than six
/// (`DetailsHeader.detailsTitleMaxLines`), so a pathological title lengthens the header by three lines at most
/// instead of pushing the read button down the page. The rendered text uses Android's character budget as well;
/// the copy action still receives the whole title.
enum DetailsTitlePolicy {
    static let collapsedLines = 3
    static let expandedLines = 6
    /// Android keeps alternative titles at two lines, whatever the main title is doing.
    static let alternateTitleLines = 2
    static let renderedCharacterLimit = 1_000

    static func lineLimit(isExpanded: Bool) -> Int {
        isExpanded ? expandedLines : collapsedLines
    }

    static func rendered(_ title: String) -> String {
        String(title.prefix(renderedCharacterLimit))
    }
}

/// The cover a details page zooms out of. The id carries the section it is in, since one work is often shown in
/// several sections of a page at once.
struct DetailsZoom {
    let id: String
    let namespace: Namespace.ID

    static func sourceID(scope: String, key: String) -> String { "\(scope):\(key)" }
}

private struct DetailsZoomKey: EnvironmentKey {
    static var defaultValue: DetailsZoom? { nil }
}

extension EnvironmentValues {
    /// Set by [DetailsZoomLink]; nil for every other way into the details page, which keeps the default transition.
    var detailsZoom: DetailsZoom? {
        get { self[DetailsZoomKey.self] }
        set { self[DetailsZoomKey.self] = newValue }
    }
}

/// A link whose destination zooms out of the cover its label marks with `detailsZoomSource`.
struct DetailsZoomLink<Destination: View, Cover: View>: View {
    let scope: String
    let key: String
    @ViewBuilder let destination: () -> Destination
    @ViewBuilder let label: () -> Cover
    @Namespace private var namespace

    var body: some View {
        let zoom = DetailsZoom(id: DetailsZoom.sourceID(scope: scope, key: key), namespace: namespace)
        NavigationLink {
            destination().environment(\.detailsZoom, zoom)
        } label: {
            label().environment(\.detailsZoom, zoom)
        }
    }
}

private struct DetailsZoomSource: ViewModifier {
    let cornerRadius: CGFloat
    @Environment(\.detailsZoom) private var zoom

    func body(content: Content) -> some View {
        if let zoom {
            let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            content.matchedTransitionSource(id: zoom.id, in: zoom.namespace) {
                $0.clipShape(shape)
            }
        } else {
            content
        }
    }
}

private struct DetailsZoomTransition: ViewModifier {
    let zoom: DetailsZoom?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Held from the first appearance: switching branches later would rebuild the open page and lose its state.
    @State private var reducedAtOpen: Bool?

    func body(content: Content) -> some View {
        Group {
            if let zoom, !(reducedAtOpen ?? reduceMotion) {
                content.navigationTransition(.zoom(sourceID: zoom.id, in: zoom.namespace))
            } else {
                content
            }
        }
        .onAppear { if reducedAtOpen == nil { reducedAtOpen = reduceMotion } }
    }
}

extension View {
    /// Marks a cover as what [DetailsZoomLink] zooms from; does nothing outside such a link.
    func detailsZoomSource(cornerRadius: CGFloat) -> some View { modifier(DetailsZoomSource(cornerRadius: cornerRadius)) }

    /// The trackpad and pencil hover of a cover card, rounded like the card.
    func coverHover(cornerRadius: CGFloat) -> some View {
        contentShape(.hoverEffect, .rect(cornerRadius: cornerRadius, style: .continuous)).hoverEffect(.lift)
    }
}

/// The one details page of a work. Opened with a source work it lists its chapters at once; opened with a tracking-site
/// work it shows the site's details straight away, then converges in place on a source work — the one already bound to
/// that entry, or the source the reader picks from the background matches — without pushing another page. Either way
/// a bound tracking work's characters, staff and related works are shown with it.
struct SourceDetailsView: View {
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @Environment(\.detailsZoom) private var zoom
    @StateObject private var entry: SourceDetailsEntry
    private let runtime: IosSources?
    private let autoResume: Bool

    init(runtime: IosSources, content: IosSourceContent, autoResume: Bool = false) {
        _entry = StateObject(wrappedValue: SourceDetailsEntry(content: content))
        self.runtime = runtime
        self.autoResume = autoResume
    }

    init(trackingItem: IosTrackingItem, tracking: IosTracking) {
        _entry = StateObject(wrappedValue: SourceDetailsEntry(trackingItem: trackingItem, tracking: tracking))
        runtime = nil
        autoResume = false
    }

    var body: some View {
        Group {
            if let work = entry.work, let runtime = runtime ?? sources.runtime {
                // A new work rebuilds the source part of the page (chapters, records, downloads) in place.
                SourceWorkDetailsView(runtime: runtime, content: work, autoResume: autoResume, entry: entry)
                    .id(ContentMarks.key(work))
            } else if let item = entry.trackingItem, let tracking = entry.tracking {
                TrackingWorkLanding(entry: entry, item: item, tracking: tracking)
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .onDisappear {
            if entry.takeBoundChange() { Task { await library.refresh() } }
        }
        // Pages pushed from this one must not take over its cover.
        .environment(\.detailsZoom, nil)
        .modifier(DetailsZoomTransition(zoom: zoom))
    }

    static func chapterSubtitle(_ chapter: IosSourceChapter) -> String? { SourceWorkDetailsView.chapterSubtitle(chapter) }

    static func episodeTitle(_ chapter: IosSourceChapter) -> String { SourceWorkDetailsView.episodeTitle(chapter) }
}

/// The source work part of the details page: chapters, reading or playing, favourites, downloads and tracking.
struct SourceWorkDetailsView: View {
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @EnvironmentObject private var downloads: ReaderDownloadQueue
    @StateObject private var model: SourceDetailsModel
    @ObservedObject private var entry: SourceDetailsEntry
    @State private var relatedSelection: TrackingPreviewSelection?
    @State private var entitySelection: TrackingEntitySelection?
    @AppStorage("community_enabled") private var communityEnabled = false
    @State private var playing: PlaybackRequest?
    @State private var reading: PlaybackRequest?
    @State private var previewingCover = false
    /// Every author of the shown work in full, from the authors' menu.
    @State private var showingAuthors = false
    /// A search chosen in the full list, run when the list has closed.
    @State private var pendingAuthorSearch: (author: String, allSources: Bool)?
    @State private var toastMessage: String?
    @State private var destinationBrowse: IosSource?
    @State private var destinationDetails: IosSourceContent?
    @State private var browseInitialQuery: String?
    @State private var destinationGlobalSearchQuery: String?
    @State private var globalSearchQuery = ""
    @State private var isFavourite = false
    @State private var savedElsewhere: IosSourceContent?
    @Environment(\.dynamicTypeSize) private var typeSize

    private struct FavouriteLookup: Equatable {
        let id: String
        let title: String
        let aliases: [String]
        let revision: Int
        let available: Bool
    }

    private var favouriteLookup: FavouriteLookup {
        let item = model.details ?? model.content
        return FavouriteLookup(id: item.id, title: item.title, aliases: item.altTitles,
                               revision: library.recordsRevision, available: library.library != nil)
    }

    @ViewBuilder private var otherSourceNotice: some View {
        if !isFavourite, let saved = savedElsewhere {
            let source = sources.favouriteSourceTitle(for: saved, missing: library.missingSources)
            Button { destinationDetails = saved } label: {
                HStack(spacing: 10) {
                    Image(systemName: "heart.fill")
                        .foregroundStyle(.tint)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("可能已收藏其他来源的版本")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text(verbatim: source)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.forward")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("details.otherSourceFavourite")
        }
    }

    @State private var savingFavourite = false
    @State private var recordError: String?
    @State private var resume: IosReadingPosition?
    @State private var editingCategories = false
    @State private var changingSource = false
    @State private var managingTracking = false
    private struct TrackingSuggestionsSelection: Identifiable {
        let content: IosSourceContent
        let items: [IosTrackingItem]
        var id: String { content.contentKey }
    }
    @State private var trackingSuggestionsSelection: TrackingSuggestionsSelection?
    @State private var showingReadingStats = false
    @State private var metadataContent: IosSourceContent?
    @State private var metadataRequest: UUID?
    private var shownContent: IosSourceContent { metadataContent ?? model.details ?? model.content }
    @State private var showingAllChapters = false
    @State private var timeLeft: String?
    @State private var showingBookmarks = false
    @State private var bookmarks: [IosBookmark] = []
    @AppStorage("details.newestFirst") private var newestFirst = false
    /// "source" (default) or "number"; see SourceDetailsModel.orderByNumber.
    @AppStorage("details.chapterOrder") private var chapterOrder = "source"
    @AppStorage("tracking.preferredSite") private var metadataSite = 5
    @AppStorage("tracking.work.useMetadata") private var useMetadata = true
    @AppStorage(TrackingSuggestionPreferences.enabledKey) private var autoTrackingEnabled = true
    @AppStorage(TrackingSuggestionPreferences.excludedKey) private var excludedTrackingSources = "{}"
    @AppStorage(TrackingSuggestionPreferences.includedKey) private var includedTrackingSources = "{}"

    @AppStorage(TrackingSuggestionPreferences.imageCollectionsKey) private var autoTrackingImageCollections = false

    private var allowsAutomaticTracking: Bool {
        let sourceWork = model.details ?? model.content
        let policy = TrackingSuggestionPreferences.sourceOverride(sourceWork.sourceName,
            excluded: TrackingSuggestionPreferences.excludedSources(in: excludedTrackingSources),
            included: TrackingSuggestionPreferences.excludedSources(in: includedTrackingSources))
        let declaredType = sources.source(named: sourceWork.sourceName)?.contentType ?? sourceWork.contentType
        return TrackingSuggestionPreferences.allows(enabled: autoTrackingEnabled, policy: policy,
                                                   sourceType: declaredType, workType: sourceWork.contentType,
                                                   allowImageCollections: autoTrackingImageCollections)
    }

    private var trackingSuggestionOptions: some View {
        Menu {
            Button("对此来源关闭自动推荐", systemImage: "eye.slash") {
                var excluded = TrackingSuggestionPreferences.excludedSources(in: excludedTrackingSources)
                let source = model.content.sourceName
                excluded[source] = sources.source(named: source)?.title ?? source
                var included = TrackingSuggestionPreferences.excludedSources(in: includedTrackingSources)
                included.removeValue(forKey: source)
                excludedTrackingSources = TrackingSuggestionPreferences.encode(excluded)
                includedTrackingSources = TrackingSuggestionPreferences.encode(included)
                entry.clearTrackingSuggestions()
            }
            Button("关闭自动推荐", systemImage: "nosign") {
                autoTrackingEnabled = false
                entry.clearTrackingSuggestions()
            }
        } label: {
            Image(systemName: "ellipsis.circle")
                .font(.body)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityLabel("自动推荐选项")
        .accessibilityIdentifier("details.tracking.options")
    }
    @State private var headerReadVisible = true
    /// Set by the header's rating button to scroll the rating section into view.
    @State private var ratingScrollRequest: UUID?
    /// Reported by the rating section; preferred over the source's score in the header, as on Android.
    @State private var communityScore: Double?
    @State private var feedbackRevision = 0
    private static let ratingSectionID = "details.ratingSection"
    /// Opened from "continue reading": go straight on with the chapter being read, once.
    private let autoResume: Bool
    @State private var resumed = false
    @State private var previewOffline = ChapterOfflineIndex()
    @Environment(\.scenePhase) private var previewScenePhase

    init(runtime: IosSources, content: IosSourceContent, autoResume: Bool, entry: SourceDetailsEntry) {
        _model = StateObject(wrappedValue: SourceDetailsModel(runtime: runtime, content: content))
        self.autoResume = autoResume
        self.entry = entry
    }

    /// The tracking work whose characters, staff and related works are shown: the one this page was opened with,
    /// else the bound one used for display, else the first bound. An auto-matched recommendation is only a suggestion
    /// until the reader accepts it, so its extras stay hidden until it is bound.
    private var supplementItem: IosTrackingItem? {
        entry.displayed ?? boundBindings.first { $0.key == boundSelectedKey } ?? boundBindings.first
    }

    @ViewBuilder private var trackingSupplement: some View {
        if let tracking = library.library?.tracking, let item = supplementItem {
            let characters = entry.people(for: item, characters: true)
            let staff = entry.people(for: item, characters: false)
            if !characters.isEmpty {
                Section {
                    TrackingPeopleRow(values: characters, title: item.castRailTitle,
                                      inset: 0, origin: item, tracking: tracking, character: true) { entitySelection = $0 }
                        .padding(.vertical, 6)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                }
                .listRowSeparator(.hidden)
            }
            if !staff.isEmpty {
                Section {
                    TrackingPeopleRow(values: staff, title: String(localized: "创作者与制作人员"),
                                      inset: 0, origin: item, tracking: tracking, character: false) { entitySelection = $0 }
                        .padding(.vertical, 6)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                }
                .listRowSeparator(.hidden)
            }
            if let supplement = entry.supplement {
                if !supplement.related.isEmpty {
                    Section {
                        TrackingRelatedRow(values: supplement.related, title: String(localized: "关联作品"),
                                           identifier: "related", inset: 0) {
                            relatedSelection = TrackingPreviewSelection(item: $0, tracking: tracking)
                        }
                        .padding(.vertical, 6)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                    }
                    .listRowSeparator(.hidden)
                }
                if !supplement.recommendations.isEmpty {
                    Section {
                        TrackingRelatedRow(values: supplement.recommendations, title: String(localized: "你可能也喜欢"),
                                           identifier: "recommendations", inset: 0) {
                            relatedSelection = TrackingPreviewSelection(item: $0, tracking: tracking)
                        }
                        .padding(.vertical, 6)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                    }
                    .listRowSeparator(.hidden)
                }
            } else if let error = entry.supplementError {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(error).font(.caption).foregroundStyle(.secondary)
                        Button("重试补充资料") {
                            entry.loadSupplement(item, tracking: tracking, force: true)
                        }
                        .font(.subheadline)
                    }
                    .padding(.vertical, 6)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
                }
                .listRowSeparator(.hidden)
            }
        }
    }

    @ViewBuilder private var recommendedTrackingSection: some View {
        if allowsAutomaticTracking, entry.trackingItem == nil, boundBindings.isEmpty, let tracking = library.library?.tracking {
            if entry.isSearchingTracking && entry.recommendedTrackingItem == nil {
                Section {
                    HStack(spacing: 10) {
                        ProgressView()
                        Text("正在自动检索关联追踪站作品…").font(.subheadline).foregroundStyle(.secondary)
                        Spacer(minLength: 0)
                        trackingSuggestionOptions
                    }
                    .padding(.vertical, 4)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                }
                .listRowSeparator(.hidden)
            } else if let rec = entry.recommendedTrackingItem {
                Section {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 6) {
                            Image(systemName: "sparkles").font(.caption).foregroundStyle(Color.accentColor)
                            Text("推荐关联 · \(rec.siteTitle)").font(.caption.weight(.semibold))
                                .foregroundStyle(Color.accentColor)
                            Spacer(minLength: 0)
                            Button("查看全部结果") {
                                trackingSuggestionsSelection = TrackingSuggestionsSelection(
                                    content: model.details ?? model.content, items: entry.recommendedTrackingMatches
                                )
                            }
                            .font(.caption.weight(.medium))
                            .buttonStyle(.borderless)
                            .accessibilityIdentifier("details.tracking.allResults")
                            trackingSuggestionOptions
                        }
                        HStack(spacing: 12) {
                            TrackingCoverImage(urlString: rec.coverUrl) {
                                Rectangle().fill(.quaternary)
                            }
                            .frame(width: 48, height: 70)
                            .clipShape(.rect(cornerRadius: AppShape.thumbnail))
                            VStack(alignment: .leading, spacing: 4) {
                                Text(verbatim: rec.title).font(.subheadline.weight(.semibold)).lineLimit(2)
                                HStack(spacing: 8) {
                                    if let year = rec.year { Text(verbatim: String(year.intValue)) }
                                    if let score = rec.score, rec.scoreMax > 0 {
                                        StarScore(value: String(format: "%.1f", score.floatValue / rec.scoreMax * 10))
                                    }
                                }
                                .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 0)
                            Button {
                                Task {
                                    await entry.acceptRecommendedTracking(
                                        rec, for: model.details ?? model.content, useMetadata: useMetadata,
                                        accounts: library.trackingAccounts, tracking: tracking
                                    )
                                    await refreshMetadata()
                                }
                            } label: {
                                if entry.saving { ProgressView() }
                                else { Text("关联").font(.subheadline.weight(.semibold)) }
                            }
                            .buttonStyle(.borderedProminent)
                            .controlSize(.small)
                            .disabled(entry.saving)
                            .accessibilityIdentifier("details.tracking.acceptMatch")
                        }
                    }
                    .padding(12)
                    .background(Color(.secondarySystemGroupedBackground).opacity(0.9),
                                in: .rect(cornerRadius: AppShape.card))
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
                }
                .listRowSeparator(.hidden)
            }
        }
    }

    /// Which source the work is read or played from, and the way to another one. On every source work however the
    /// page was reached; imported files have no other source.
    @ViewBuilder private var sourceSwitch: some View {
        if !model.content.isLocal {
            Button { changingSource = true } label: {
                HStack(spacing: 8) {
                    Image(systemName: "arrow.left.arrow.right")
                    Text(model.isVideo ? "切换播放源" : "切换阅读源").fontWeight(.medium)
                    Spacer(minLength: 8)
                    Text(sources.source(named: model.content.sourceName)?.title ?? model.content.sourceName)
                        .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
                }
                .font(.subheadline)
                .padding(.horizontal, 12).padding(.vertical, 10)
                .background(Color(.secondarySystemGroupedBackground).opacity(0.85),
                            in: .rect(cornerRadius: AppShape.card))
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(!canChangeSource)
            .accessibilityIdentifier("details.switchSource")
        }
    }

    private var canChangeSource: Bool { library.library != nil && (model.details != nil || !model.isLoading) }

    private func resumeIfAsked() {
        guard autoResume, !resumed, let details = model.details,
              let target = resumeChapter() ?? model.chapters.first else { return }
        resumed = true
        if model.isVideo { playing = PlaybackRequest(content: details, chapter: target) }
        else { reading = PlaybackRequest(content: details, chapter: target) }
    }

    var body: some View {
        ScrollViewReader { proxy in
            detailsList
                .onChange(of: ratingScrollRequest) { _, request in
                    guard request != nil else { return }
                    withAnimation(.snappy) { proxy.scrollTo(Self.ratingSectionID, anchor: .top) }
                }
        }
    }

    private var detailsList: some View {
        List {
            header
            otherSourceNotice
            if let recordError { Text(recordError).foregroundStyle(.red) }
            if model.isLoading && model.details == nil {
                ProgressView("正在读取详情…").frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear).listRowSeparator(.hidden)
                    .accessibilityIdentifier("details.loading")
            }
            if let error = model.error {
                Section {
                    Text(error).foregroundStyle(.red).accessibilityIdentifier("details.error")
                    if let challenge = model.challenge {
                        ChallengeVerifyButton(challenge: challenge, runtime: model.runtime,
                                              sourceName: model.content.sourceName) { await model.load() }
                    }
                    Button("重试") { Task { await model.load() } }.disabled(model.isLoading)
                }
            }
            if let details = model.details {
                if !boundBindings.isEmpty {
                    Section {
                        TrackingBindingsPanel(content: model.details ?? model.content, bindings: boundBindings,
                                              selectedKey: boundSelectedKey, onAdd: { managingTracking = true }) {
                            Task { await refreshMetadata() }
                        }
                    }
                    .listRowSeparator(.hidden).listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
                } else {
                    recommendedTrackingSection
                }
                chapterPreview(details)
                if !model.isVideo && !bookmarks.isEmpty { bookmarkPreview(details) }
                // After the chapters, as on Android: the community's view of the work, then what is related to it.
                let community = communityEnabled && !shownContent.isNsfw ? library.library?.community : nil
                DetailsRatingSection(
                    community: community, content: details,
                    sourceTitle: sources.source(named: shownContent.sourceName)?.title,
                    sourceScore: details.sourceRating > 0 ? Double(details.sourceRating) * 10 : nil,
                    siteScores: boundBindings.compactMap(DetailsSiteScore.init),
                    tracking: library.library?.tracking, bindings: boundBindings, trackingModel: library.trackingAccounts,
                    onCommunityScore: { communityScore = $0 },
                    onPublished: {
                        feedbackRevision += 1
                        if let item = supplementItem, let tracking = library.library?.tracking {
                            entry.loadSupplement(item, tracking: tracking, force: true)
                        }
                    }
                ) {
                    WorkCommunitySection(
                        content: details,
                        trackingItem: supplementItem,
                        supplement: entry.supplement,
                        tracking: library.library?.tracking,
                        community: community,
                        accountsModel: library.trackingAccounts,
                        inset: 0,
                        showsInlineComposer: false,
                        feedbackRevision: feedbackRevision,
                        onRefreshSupplement: {
                            if let item = supplementItem, let tracking = library.library?.tracking {
                                entry.loadSupplement(item, tracking: tracking, force: true)
                            }
                        }
                    )
                }
                .id(Self.ratingSectionID)
                relatedSection
                trackingSupplement
            }
        }
        .listStyle(.plain)
        .contentMargins(.horizontal, 16, for: .scrollContent)
        .listSectionSpacing(.compact)
        .scrollContentBackground(.hidden)
        .toolbar(.hidden, for: .tabBar)
        .toolbar(.visible, for: .navigationBar)
        .toolbar(headerReadVisible ? .hidden : .visible, for: .bottomBar)
        .detailsPresence()
        .modifier(DetailsBackdropModifier(artwork: .work(model.runtime, shownContent)))
        .task(id: favouriteLookup) {
            let item = model.details ?? model.content
            let result = try? await library.library?.duplicates.savedElsewhere(contents: [item])
            if !Task.isCancelled { savedElsewhere = result }
        }
        .refreshable { await refreshDetails() }
        .overlay(alignment: .top) {
            if let toast = toastMessage {
                Text(toast)
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(.regularMaterial, in: Capsule())
                    .padding(.top, 10)
                    .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        // Each message gets its own two seconds (a newer one restarts the timer) and is read out by VoiceOver.
        .task(id: toastMessage) {
            guard let toast = toastMessage else { return }
            AccessibilityNotification.Announcement(toast).post()
            do { try await Task.sleep(for: .seconds(2)) } catch { return }
            withAnimation { toastMessage = nil }
        }
        .navigationBarTitleDisplayMode(.inline)
        .task {
            model.downloads = downloads
            await refreshMetadata()
            // Continuing from the library or history needs no fresh list: resume from the saved one at once.
            await model.showCached(stored: library.library)
            if model.details != nil {
                await refreshRecords()
                resumeIfAsked()
            }
            await sources.recordUsage(sourceName: model.content.sourceName)
            await model.load()
            await refreshRecords()
            await sources.refreshSettings()
            resumeIfAsked()
        }
        .onAppear {
            library.recordSpaceVisit(shownContent)
            model.orderByNumber = chapterOrder == "number"
            // Downloads may have been removed in storage management meanwhile.
            model.relistBooks()
        }
        .sheet(isPresented: $showingReadingStats) {
            ContentReadingStatsSheet(content: shownContent, runtime: model.runtime)
        }
        .onChange(of: chapterOrder) { _, order in withAnimation { model.orderByNumber = order == "number" } }
        // A finished or removed book download lists the book by its chapters, or as the download again.
        .onChange(of: finishedDownloads) { _, _ in model.relistBooks() }
        .toolbar {
            ToolbarItem(placement: .bottomBar) {
                Button(model.isVideo ? "剧集" : "章节", systemImage: "list.bullet") { showingAllChapters = true }
                    .disabled(model.chapters.isEmpty)
                    .accessibilityIdentifier("details.chapters.all")
            }
            ToolbarSpacer(.flexible, placement: .bottomBar)
            ToolbarItem(placement: .bottomBar) {
                primaryReadButton(identifier: "details.read")
                    .buttonStyle(.glassProminent)
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    showingReadingStats = true
                } label: {
                    Label("阅读统计", systemImage: "chart.bar.xaxis")
                }
                .accessibilityIdentifier("details.readingStats")
                if let url = URL(string: model.content.publicUrl), url.scheme?.hasPrefix("http") == true {
                    ShareLink(item: url) { Label("分享", systemImage: "square.and.arrow.up") }
                }
                Menu("更多", systemImage: "ellipsis") {
                    Button("阅读统计", systemImage: "chart.bar.xaxis") { showingReadingStats = true }
                    Button("追踪与资料", systemImage: "link") { managingTracking = true }
                        .disabled(library.library == nil)
                        .accessibilityIdentifier("details.tracking")
                    if !model.content.isLocal {
                        Button(model.isVideo ? "切换播放源" : "切换阅读源", systemImage: "arrow.left.arrow.right") {
                            changingSource = true
                        }
                        .disabled(!canChangeSource)
                        .accessibilityIdentifier("details.changeSource")
                    }
                    if let url = URL(string: model.content.publicUrl), url.scheme?.hasPrefix("http") == true {
                        Button("在浏览器中打开", systemImage: "safari") { UIApplication.shared.open(url) }
                    }
                    if isFavourite { Button("整理分类", systemImage: "folder") { editingCategories = true } }
                }
                .accessibilityIdentifier("details.more")
            }
        }
        .onChange(of: allowsAutomaticTracking) { _, allowed in
            if allowed { Task { await refreshMetadata() } }
            else { entry.clearTrackingSuggestions() }
        }
        .sheet(isPresented: $changingSource) {
            SourceChangeView(runtime: model.runtime, content: model.details ?? model.content,
                             preloadedMatches: entry.matcher.matches) { target in
                entry.clearTrackingSuggestions()
                model.changeContent(target)
                metadataContent = nil
                recordError = nil
                changingSource = false
                Task { await refreshRecords() }
            }
        }
        .sheet(isPresented: $managingTracking) {
            NavigationStack {
                TrackingSitesView(content: model.details ?? model.content) {
                    // The sheet stays open so more sites can be bound; the page behind updates live.
                    Task { await refreshMetadata() }
                }
            }
        }
        .sheet(item: $trackingSuggestionsSelection) { selection in
            NavigationStack {
                TrackingSitesView(content: selection.content, suggestedItems: selection.items) {
                    Task { await refreshMetadata() }
                }
            }
        }
        .sheet(isPresented: $editingCategories, onDismiss: { Task { await refreshRecords() } }) {
            FavouriteCategoriesView(content: model.details ?? model.content)
        }
        .sheet(isPresented: $previewingCover) {
            CoverPreviewSheet(runtime: model.runtime, content: shownContent)
        }
        .sheet(isPresented: $showingAuthors, onDismiss: {
            // Navigates once the list is gone, so the push does not race the sheet's dismissal.
            guard let search = pendingAuthorSearch else { return }
            pendingAuthorSearch = nil
            searchAuthor(search.author, in: shownContent, allSources: search.allSources)
        }) {
            DetailsAuthorsSheet(authors: shownContent.authors) { author, allSources in
                pendingAuthorSearch = (author, allSources)
            }
        }
        .navigationDestination(item: $destinationBrowse) { src in
            SourceBrowseView(runtime: model.runtime, source: src, initialQuery: browseInitialQuery)
        }
        .navigationDestination(item: $destinationDetails) { target in
            SourceDetailsView(runtime: model.runtime, content: target)
        }
        .navigationDestination(item: $entitySelection) { selection in
            TrackingEntityProfilePage(selection: selection)
        }
        .navigationDestination(item: $relatedSelection) { selection in
            SourceDetailsView(trackingItem: selection.item, tracking: selection.tracking)
        }
        .task(id: supplementItem.map(TrackingEntityTrail.workID)) {
            guard let item = supplementItem, let tracking = library.library?.tracking else { return }
            await entry.loadEntityRails(item, tracking: tracking)
        }
        .task(id: supplementItem?.key) {
            guard let item = supplementItem, let tracking = library.library?.tracking else { return }
            entry.loadSupplement(item, tracking: tracking)
        }
        // How associating the chosen work went, said once it opens here.
        .task(id: entry.bindNote) {
            guard let note = entry.bindNote else { return }
            entry.bindNote = nil
            withAnimation { toastMessage = note }
        }
        .navigationDestination(item: $destinationGlobalSearchQuery) { _ in
            GlobalSearchView(query: $globalSearchQuery, autoSubmit: true, embedded: true)
        }
        .onChange(of: reading == nil) { _, closed in if closed { Task { await refreshRecords() } } }
        .navigationDestination(isPresented: $showingAllChapters) {
            DetailsChaptersView(model: model, resume: $resume, refresh: refreshDetails, refreshRecords: refreshRecords,
                                trackingEpisodes: entry.supplement?.episodes ?? [])
        }
        .navigationDestination(isPresented: $showingBookmarks) {
            DetailsBookmarksView(model: model, bookmarks: $bookmarks, refreshRecords: refreshRecords)
        }
        .navigationDestination(item: $reading) { DetailsReaderDestination(runtime: model.runtime, request: $0) }
        .task(id: "\(model.details?.chapterCount ?? 0)|\(resume?.chapterId ?? "")|\(reading == nil)") { await loadTimeLeft() }
        .fullScreenCover(item: $playing, onDismiss: { Task { await refreshRecords() } }) { request in
            VideoPlayerDestination(runtime: model.runtime, request: request)
        }
    }

    private func removeFavourite() {
        Task {
            savingFavourite = true
            defer { savingFavourite = false }
            do {
                try await library.setFavourite(model.details ?? model.content, favourite: false)
                isFavourite = false
            } catch { recordError = error.localizedDescription }
        }
    }

    private func refreshDetails() async {
        await model.refresh()
        await refreshRecords()
        await sources.refreshSettings()
    }

    private var finishedDownloads: [String] {
        guard model.isNovel else { return [] }
        return downloads.entries.filter {
            $0.state == .completed && $0.request.source == model.content.sourceName && $0.request.contentID == model.content.id
        }.map(\.id)
    }

    private func refreshRecords() async {
        await refreshMetadata()
        guard let content = model.details, let database = library.library else { return }
        do {
            try await database.saveDetails(content: content)
            if !Task.isCancelled { library.recordSpaceVisit(shownContent) }
            isFavourite = try await database.isFavourite(content: content).boolValue
            resume = try await database.position(content: content)
            bookmarks = try await database.bookmarks(content: content)
            // Open the chapter list on the branch being read.
            if let chapter = resumeChapter(), model.branches.contains(chapter.branch) { model.selectedBranch = chapter.branch }
        } catch { recordError = error.localizedDescription }
    }

    /// Every tracker the work is bound to, so the entry chip reflects more than the one shown.
    @State private var boundBindings: [IosTrackingItem] = []
    @State private var boundSelectedKey: String?
    private var boundSiteTitles: [String] { boundBindings.map(\.siteTitle) }

    private func refreshMetadata() async {
        entry.loadDetails()
        guard let tracking = library.library?.tracking else { return }
        let request = UUID()
        metadataRequest = request
        let original = model.details ?? model.content
        do {
            let result = try await tracking.decorate(content: original)
            let bindings = try await tracking.bindings(content: original)
            let selectedKey = try? await tracking.selected(content: original)?.key
            guard !Task.isCancelled, original.contentKey == model.content.contentKey, metadataRequest == request else {
                return
            }
            metadataContent = result
            boundBindings = bindings
            boundSelectedKey = selectedKey
            entry.autoMatchTracking(for: original, tracking: tracking, preferredService: metadataSite,
                                    existingBindings: bindings, enabled: allowsAutomaticTracking)
        } catch { recordError = error.localizedDescription }
    }

    /// The header row and its heavy blocks are built behind `DetailsDeferredView`s: inlined into one generic type, the
    /// whole page overflowed the main thread's stack while opening (2.7.3, iOS 27.3).
    private var header: some View {
        Section {
            DetailsDeferredView { AnyView(headerContent) }
                .padding(.vertical, 6)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
        }
        .listRowSeparator(.hidden)
    }

    private var headerContent: some View {
        let shown = shownContent
        return VStack(alignment: .leading, spacing: 14) {
            if model.isVideo {
                DetailsDeferredView { AnyView(videoHeroHeader(shown)) }
                summaryContent(shown, showHeader: false)
                    .padding(.top, 2)
            } else {
                DetailsDeferredView { AnyView(coverRow(shown)) }
                primaryPlayRow
                    .onScrollVisibilityChange(threshold: 0.01) { headerReadVisible = $0 }
                DetailsDeferredView { AnyView(metaStrip(shown)) }
                summaryContent(shown, showHeader: true)
            }
            TrackingSyncBanner(content: model.details ?? model.content, tracking: library.library?.tracking,
                               model: library.trackingAccounts)
            sourceSwitch
        }
    }

    private var primaryPlayRow: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                primaryReadButton(identifier: "details.header.read")
                    .buttonStyle(.glassProminent)
                    .controlSize(.large)
                    .frame(maxWidth: .infinity)
                if resumeChapter() != nil {
                    Menu {
                        if let details = model.details,
                           let first = model.isVideo ? model.visibleChapters.first : model.chapters.first {
                            Button(model.isVideo ? "从第一集开始播放" : "从第一章开始阅读") {
                                openChapter(first, from: details, initialPage: 0)
                            }
                        }
                    } label: {
                        Image(systemName: "chevron.down")
                            .font(.body.weight(.semibold))
                            .frame(minWidth: 24, minHeight: 24)
                    }
                    .accessibilityLabel("阅读选项")
                    .accessibilityIdentifier("details.readOptions")
                    .menuIndicator(.hidden)
                    .buttonStyle(.glass)
                    .buttonBorderShape(.circle)
                    .controlSize(.large)
                    .disabled(model.chapters.isEmpty)
                }
            }
        }
    }

    private func videoHeroHeader(_ shown: IosSourceContent) -> some View {
        VStack(spacing: 12) {
            VStack(spacing: 12) {
                Color.clear
                    .frame(height: 176)
                    .frame(maxWidth: .infinity)
                    .contentShape(.rect)
                    .accessibilityElement()
                    .accessibilityLabel("封面")
                    .accessibilityAddTraits(.isButton)
                    .accessibilityIdentifier("details.cover")
                    .onTapGesture { previewingCover = true }

                VStack(spacing: 6) {
                    TrackingTitleLogo(
                        urlString: supplementItem?.logoUrl ?? entry.supplement?.logoUrl,
                        maxWidth: 240,
                        maxHeight: 64,
                        alignment: .center
                    ) {
                        titleText(shown, centered: true)
                    }

                    if let alt = shown.altTitles.first, !alt.isEmpty {
                        Text(alt)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .lineLimit(DetailsTitlePolicy.alternateTitleLines)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    videoMetadataLine(shown)
                        .padding(.top, 2)
                }

                FlowLayout(spacing: 8) {
                    sourceChip(shown)
                    trackingChip(shown)
                }

                primaryPlayRow
                    .onScrollVisibilityChange(threshold: 0.01) { headerReadVisible = $0 }
            }
            .anchorPreference(key: DetailsCoverBoundsKey.self, value: .bounds) { $0 }

            GlassEffectContainer(spacing: 10) {
                HStack(spacing: 10) {
                    favouriteButton
                    copyTitleButton(shown)
                    ratingButton(shown)
                }
                .frame(maxWidth: .infinity, alignment: .center)
            }
        }
    }

    private func videoMetadataLine(_ shown: IosSourceContent) -> some View {
        // One row with every author while it fits; then one row with the first author and how many others; else
        // each item on its own line (the authors still on one).
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) { videoMetadataItems(shown, compact: false) }
                .lineLimit(1)
            HStack(spacing: 12) { videoMetadataItems(shown, compact: true) }
                .lineLimit(1)
            VStack(alignment: .leading, spacing: 8) { videoMetadataItems(shown, compact: false) }
                .fixedSize(horizontal: false, vertical: true)
        }
        .labelStyle(DetailsInfoLabelStyle())
        .font(.subheadline)
        .foregroundStyle(.secondary)
        .frame(maxWidth: .infinity, alignment: .center)
    }

    @ViewBuilder
    private func videoMetadataItems(_ shown: IosSourceContent, compact: Bool) -> some View {
        stateItem(shown)
        chapterInfo
        if !shown.authors.isEmpty {
            authorItem(shown, compact: compact)
        }
    }

    private func coverRow(_ shown: IosSourceContent) -> some View {
        // Beside the cover the column is too narrow for accessibility sizes, so it moves below.
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 14))
            : AnyLayout(HStackLayout(alignment: .top, spacing: 14))
        return layout {
            CoverImage(runtime: model.runtime, content: shown)
                .frame(width: 112, height: 168)
                .clipShape(RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.18), lineWidth: 0.5)
                )
                .shadow(color: .black.opacity(0.22), radius: 8, y: 3)
                .accessibilityLabel("封面")
                .accessibilityAddTraits(.isButton)
                .accessibilityIdentifier("details.cover")
                .anchorPreference(key: DetailsCoverBoundsKey.self, value: .bounds) { $0 }
                .onTapGesture { previewingCover = true }

            VStack(alignment: .leading, spacing: 8) {
                TrackingTitleLogo(
                    urlString: supplementItem?.logoUrl ?? entry.supplement?.logoUrl,
                    maxWidth: 200,
                    maxHeight: 52,
                    alignment: .leading
                ) {
                    titleText(shown, centered: false)
                }

                if let alt = shown.altTitles.first, !alt.isEmpty {
                    Text(alt)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(DetailsTitlePolicy.alternateTitleLines)
                        // Same reason as the main title: the header column would otherwise keep one line only.
                        .fixedSize(horizontal: false, vertical: true)
                }

                sourceChip(shown)
                trackingChip(shown)

                // Quick actions below the source and metadata labels.
                GlassEffectContainer(spacing: 8) {
                    HStack(spacing: 8) {
                        copyTitleButton(shown)
                        favouriteButton
                        ratingButton(shown)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func titleText(_ shown: IosSourceContent, centered: Bool) -> some View {
        DetailsTitleText(title: shown.title, centered: centered, identifier: "details.title")
    }

    @ViewBuilder
    private func sourceChip(_ shown: IosSourceContent) -> some View {
        if let src = sources.source(named: shown.sourceName) {
            Button {
                browseInitialQuery = nil
                destinationBrowse = src
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: "globe")
                        .font(.caption2)
                    Text(src.title)
                        .font(.caption.weight(.medium))
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.bold)).imageScale(.small)
                }
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(
                    model.isVideo ? AnyShapeStyle(.regularMaterial) : AnyShapeStyle(Color(.secondarySystemFill)),
                    in: .capsule
                )
                .foregroundStyle(.primary)
                .detailsChipHitArea()
            }
            .buttonStyle(.plain)
            .padding(.vertical, -DetailsChipHitArea.outset)
            .accessibilityIdentifier("details.source")
        }
    }

    private func trackingChipTitle(_ shown: IosSourceContent) -> String {
        let extra = boundSiteTitles.count - (shown.metadataSiteTitle == nil ? 0 : 1)
        if let site = shown.metadataSiteTitle {
            return extra > 0 ? String(localized: "追踪 · \(site) 等 \(boundSiteTitles.count) 个") : String(localized: "追踪 · \(site)")
        }
        return boundSiteTitles.isEmpty ? String(localized: "追踪与资料")
            : String(localized: "已关联 \(boundSiteTitles.count) 个追踪网站")
    }

    private func trackingChip(_ shown: IosSourceContent) -> some View {
        Button { managingTracking = true } label: {
            HStack(spacing: 5) {
                Image(systemName: "text.book.closed").font(.caption2)
                Text(trackingChipTitle(shown)).font(.caption.weight(.medium))
                Image(systemName: "chevron.right").font(.caption2.weight(.bold)).imageScale(.small)
            }
            .padding(.horizontal, 9).padding(.vertical, 4)
            .background(
                model.isVideo ? AnyShapeStyle(.regularMaterial) : AnyShapeStyle(Color.accentColor.opacity(0.1)),
                in: .capsule
            )
            .foregroundStyle(Color.accentColor)
            .detailsChipHitArea()
        }
        .buttonStyle(.plain)
        .padding(.vertical, -DetailsChipHitArea.outset)
        .disabled(library.library == nil)
        .accessibilityIdentifier("details.metadata")
    }

    private func copyTitleButton(_ shown: IosSourceContent) -> some View {
        Button("复制标题", systemImage: "doc.on.doc") {
            UIPasteboard.general.string = shown.title
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            toastMessage = String(localized: "已复制标题")
        }
        .labelStyle(.iconOnly)
        .buttonStyle(.glass)
        .buttonBorderShape(.circle)
        .tint(.primary)
    }

    /// The score beside the quick actions, as on Android: the community's mean once the rating section has read it,
    /// else the source's own. The section below has the breakdown and the reader's own rating, so a tap scrolls there.
    @ViewBuilder
    private func ratingButton(_ shown: IosSourceContent) -> some View {
        if let score = communityScore ?? (shown.rating > 0 ? Double(shown.rating) * 10 : nil)
            ?? boundBindings.compactMap(DetailsSiteScore.init).first?.score {
            let value = score.formatted(.number.precision(.fractionLength(1)))
            Button { ratingScrollRequest = UUID() } label: {
                StarScore(value: value)
                    .font(.subheadline.weight(.semibold))
            }
            .buttonStyle(.glass)
            .buttonBorderShape(.capsule)
            .tint(.primary)
            .accessibilityLabel("评分 \(value)")
            .accessibilityIdentifier("details.rating")
        }
    }

    private var favouriteButton: some View {
        // The header is one list row, and a row keeps a single context menu (the tags' one won, so
        // a long press here never offered categories). A menu with a primary action is the control's
        // own: a tap keeps its meaning, a long press opens these choices.
        Menu {
            Button("收藏分类", systemImage: "folder") { editingCategories = true }
            if isFavourite {
                Button("取消收藏", systemImage: "heart.slash", role: .destructive, action: removeFavourite)
            }
        } label: {
            Label(isFavourite ? "已收藏" : "收藏", systemImage: isFavourite ? "heart.fill" : "heart")
        } primaryAction: {
            if isFavourite { removeFavourite() }
            else { editingCategories = true }
        }
        .labelStyle(.iconOnly)
        .buttonStyle(.glass)
        .buttonBorderShape(.circle)
        .tint(isFavourite ? .pink : .primary)
        .accessibilityIdentifier("details.favourite")
    }

    /// [compact] in the one-row form of the video header, so the authors' full width does not push them onto
    /// lines of their own; either way they keep to one line.
    private func authorItem(_ shown: IosSourceContent, compact: Bool) -> some View {
        Group {
            if !shown.authors.isEmpty {
                Menu {
                    authorMenu(shown)
                } label: {
                    Label {
                        DetailsAuthorsText(authors: shown.authors, compact: compact)
                    } icon: {
                        Image(systemName: "person.circle")
                    }
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("details.header.author")
            } else {
                Label("佚名", systemImage: "person.circle").foregroundStyle(.secondary)
            }
        }
    }

    /// Android's info items keep the state row when the source has none and dim it as unknown; the panel keeps the
    /// same shape here instead of dropping rows the source cannot fill.
    private func stateItem(_ shown: IosSourceContent) -> some View {
        Group {
            if let state = shown.state {
                Label {
                    Text(Self.stateTitle(state))
                } icon: {
                    Image(systemName: Self.stateSymbol(state)).foregroundStyle(Self.stateTint(state))
                }
            } else {
                Label("状态未知", systemImage: "questionmark.circle").foregroundStyle(.secondary)
            }
        }
    }

    /// Status, chapters (with how far in), author and language as one row of columns split by hairlines (the App
    /// Store's information strip) in place of a boxed grid. The score is beside the quick actions.
    private func hasSummary(_ shown: IosSourceContent) -> Bool {
        !(shown.summary.map(Self.plainText) ?? "").isEmpty || !shown.tags.isEmpty
    }

    private func metaStrip(_ shown: IosSourceContent) -> some View {
        let listed = model.isVideo ? model.visibleChapters : model.chapters
        // Top-aligned so a column without a detail line keeps its caption on the others' baseline.
        // Once reading has started the column says how far in (Android's `current/total`), not only how many.
        let readChapter = resume.flatMap { position in listed.firstIndex { $0.id == position.chapterId } }
        let chaptersValue = listed.isEmpty ? "-" : readChapter.map { "\($0 + 1)/\(listed.count)" } ?? String(listed.count)
        let language = sources.source(named: shown.sourceName)
            .flatMap { source in
                Locale.current.localizedString(forLanguageCode: source.locale)
                    .flatMap { $0.lowercased() == source.locale.lowercased() ? nil : $0 }
            }
        return DetailsMetaStripLayout {
            metaColumn("状态", value: shown.state.map(Self.stateTitle) ?? String(localized: "未知")) { EmptyView() }
            metaDivider
            // The chevron marks the caption as the way into the chapter list; the line under the count is how much is
            // left of it.
            Button { showingAllChapters = true } label: {
                metaColumn(model.isVideo ? "剧集" : "章节", value: chaptersValue, opensList: true) {
                    if let timeLeft {
                        Text(timeLeft).accessibilityIdentifier("details.timeLeft")
                    }
                }
            }
            .buttonStyle(.plain)
            .disabled(listed.isEmpty)
            .accessibilityIdentifier("details.meta.chapters")
            metaDivider
            authorColumn(shown)
            // The source's language; a multi-language or unknown source has no column rather than a "-".
            if let language {
                metaDivider
                metaColumn("语言", value: language) { EmptyView() }
            }
        }
    }

    private var metaDivider: some View { DetailsMetaDivider() }

    private func metaColumn<Detail: View>(_ caption: LocalizedStringKey, value: String, opensList: Bool = false,
                                          @ViewBuilder detail: @escaping () -> Detail) -> some View {
        DetailsMetaColumn(caption: caption, value: value, opensList: opensList, detail: detail)
    }

    /// One line whatever the names (see `DetailsAuthorsText`); its menu searches each author by the full name and
    /// opens the whole list.
    @ViewBuilder
    private func authorColumn(_ shown: IosSourceContent) -> some View {
        if shown.authors.isEmpty {
            metaColumn("作者", value: String(localized: "佚名")) { EmptyView() }
        } else {
            Menu {
                authorMenu(shown)
            } label: {
                DetailsMetaColumn(caption: "作者", value: "", opensList: true, authors: shown.authors) { EmptyView() }
            }
            .buttonStyle(.plain)
            .detailsMetaFlexible()
            .accessibilityIdentifier("details.meta.author")
        }
    }

    /// The authors' menu, in the strip and in the video header: the whole list, then each author's searches.
    @ViewBuilder
    private func authorMenu(_ shown: IosSourceContent) -> some View {
        // Typed, so both titles are looked up in the string catalog rather than shown as they are.
        let title: LocalizedStringKey = shown.authors.count > 1 ? "查看全部 \(shown.authors.count) 位作者" : "查看完整作者名"
        Button(title, systemImage: "person.2") { showingAuthors = true }
            .accessibilityIdentifier("details.authors.all")
        // A few authors' searches here; everyone else's in the full list, so the menu stays short.
        ForEach(DetailsAuthorsSummary.menuAuthors(shown.authors), id: \.self) { author in
            Section(author) {
                Button("在当前源搜索【\(author)】") { searchAuthor(author, in: shown, allSources: false) }
                Button("在全部源搜索【\(author)】") { searchAuthor(author, in: shown, allSources: true) }
            }
        }
    }

    private func searchAuthor(_ author: String, in shown: IosSourceContent, allSources: Bool) {
        if allSources {
            globalSearchQuery = author
            destinationGlobalSearchQuery = author
        } else if let src = sources.source(named: shown.sourceName) {
            destinationBrowse = src
            browseInitialQuery = author
        }
    }

    /// Android's header shows the same reading progress as `currentChapter + 1 / total` (`0/N` before the first
    /// chapter), and always includes it, video included. The count follows the listed chapters: the chosen line for
    /// video, all chapters otherwise, so the value matches the directory heading below.
    /// "约 3 小时 20 分钟" left, from the shared estimate; updated with the chapters and the reading position.
    private func loadTimeLeft() async {
        guard let library = library.library, model.details != nil else { timeLeft = nil; return }
        let content = model.details ?? model.content
        let progress = (try? await library.position(content: content)).map { $0.progress }
        guard let seconds = try? await library.readingTimeLeft(content: content, progress: progress.map { KotlinFloat(value: $0) })
        else { timeLeft = nil; return }
        let formatter = DateComponentsFormatter()
        formatter.allowedUnits = seconds.int64Value >= 3600 ? [.hour, .minute] : [.minute]
        formatter.unitsStyle = .short
        timeLeft = formatter.string(from: TimeInterval(seconds.int64Value)).map { String(localized: "剩余约 \($0)") }
    }

    private var chapterInfo: some View {
        let listed = model.isVideo ? model.visibleChapters : model.chapters
        let totalChapters = listed.count
        let readChapter = resume.flatMap { position in
            listed.firstIndex { $0.id == position.chapterId }
        }.map { $0 + 1 } ?? 0
        let progressText = totalChapters > 0 ? "\(readChapter)/\(totalChapters)" : "-"
        return Group {
            if totalChapters > 0 {
                Button {
                    showingAllChapters = true
                } label: {
                    Label {
                        HStack(spacing: 4) {
                            Text(progressText).monospacedDigit()
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold)).foregroundStyle(.tertiary)
                        }
                    } icon: {
                        Image(systemName: "list.bullet.circle")
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel("全部\(model.isVideo ? "剧集" : "章节")，\(progressText)")
            } else {
                Label(progressText, systemImage: "list.bullet.circle").foregroundStyle(.secondary)
            }
        }
    }

    private func summaryContent(_ shown: IosSourceContent, showHeader: Bool) -> some View {
        DetailsSummaryView(summary: shown.summary.map(Self.plainText) ?? "", tags: shown.tags, showHeader: showHeader)
    }

    @ViewBuilder
    private var relatedSection: some View {
        if !model.related.isEmpty {
            Section {
                VStack(alignment: .leading, spacing: AppSpacing.group) {
                    Divider()
                    Text("相关推荐")
                        .font(.sectionTitle)
                        .foregroundStyle(.primary)

                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: AppSpacing.item) {
                            ForEach(model.related, id: \.id) { item in
                                Button {
                                    destinationDetails = item
                                } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        CoverImage(runtime: model.runtime, content: item)
                                            .frame(width: 96, height: 140)
                                            .clipShape(RoundedRectangle(cornerRadius: AppShape.cover,
                                                                        style: .continuous))
                                            .overlay(
                                                RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
                                                    .strokeBorder(Color.white.opacity(0.12), lineWidth: 0.5)
                                            )
                                            .shadow(color: .black.opacity(0.12), radius: 4, y: 2)

                                        Text(item.title)
                                            .font(.caption)
                                            .lineLimit(2, reservesSpace: true)
                                            .frame(width: 96, alignment: .topLeading)
                                            .foregroundStyle(.primary)
                                    }
                                    .frame(width: 96, alignment: .top)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
                .padding(.vertical, 6)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets())
            }
            .listRowSeparator(.hidden)
        }
    }

    private var primaryTarget: IosSourceChapter? {
        resumeChapter() ?? (model.isVideo ? model.visibleChapters.first : model.chapters.first)
    }

    private func primaryReadButton(identifier: String) -> some View {
        let title = resumeChapter() != nil ? (model.isVideo ? String(localized: "继续播放") : String(localized: "继续阅读"))
            : (model.isVideo ? String(localized: "开始播放") : String(localized: "开始阅读"))
        return Button {
            if let details = model.details, let target = primaryTarget { openChapter(target, from: details) }
        } label: {
            if identifier == "details.header.read" {
                // One line: stacking the chapter under the title made this button taller than the
                // options circle beside it, so the pair read as two different thicknesses. The
                // chapter keeps its place inline and truncates instead of wrapping.
                let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 2))
                    : AnyLayout(HStackLayout(spacing: 6))
                layout {
                    Text(title).font(.headline)
                    if let chapter = resumeChapter() {
                        Text(chapter.title).font(.caption).opacity(0.85)
                    }
                    // The details page draws no progress bar; the button says how far the reader got.
                    if let resume, resume.progress > 0.005, resume.progress < 0.995 {
                        Text(verbatim: "\(Int((resume.progress * 100).rounded()))%")
                            .font(.caption.weight(.semibold)).monospacedDigit().opacity(0.85)
                    }
                }
                .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                .minimumScaleFactor(typeSize.isAccessibilitySize ? 1 : 0.85)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 24, alignment: .center)
            } else {
                Label(title, systemImage: model.isVideo ? "play.fill" : "book.fill")
                    .labelStyle(.iconOnly)
            }
        }
        .disabled(model.details == nil || primaryTarget == nil)
        .accessibilityIdentifier(identifier)
    }

    private func openChapter(_ chapter: IosSourceChapter, from details: IosSourceContent, initialPage: Int? = nil) {
        if model.isVideo { playing = PlaybackRequest(content: details, chapter: chapter) }
        else { reading = PlaybackRequest(content: details, chapter: chapter, initialPage: initialPage) }
    }

    private func chapterPreview(_ details: IosSourceContent) -> some View {
        let all = model.isVideo ? (newestFirst ? Array(model.visibleChapters.reversed()) : model.visibleChapters)
            : model.chapterList(query: "", newestFirst: newestFirst)
        let preview = DetailsChapterPreview.items(all, currentID: resume?.chapterId, id: { $0.id },
                                                 limit: model.isVideo ? 8 : 5)
        let content = VStack(alignment: .leading, spacing: model.isVideo ? 10 : 12) {
            HStack(spacing: 12) {
                Text(model.isVideo ? "剧集" : "章节").font(.sectionTitle)
                // A cached or saved list is already shown; refreshing it is signalled beside the section title.
                if model.isLoading {
                    ProgressView().controlSize(.small).accessibilityIdentifier("details.updating")
                }
                if model.isVideo && model.lines.count > 1 {
                    Picker("线路", selection: $model.selectedLine) {
                        ForEach(model.lines, id: \.self) { Text($0 ?? String(localized: "默认")).tag($0) }
                    }
                    .labelsHidden()
                    .font(.subheadline.weight(.medium))
                    .accessibilityIdentifier("details.line")
                }
                Spacer(minLength: 0)
                if !model.isVideo && model.branches.count > 1 {
                    Picker("分支", selection: $model.selectedBranch) {
                        ForEach(model.branches, id: \.self) { Text($0 ?? String(localized: "默认")).tag($0) }
                    }
                }
                Menu("排序", systemImage: "arrow.up.arrow.down") {
                    DetailsChapterSortOptions(order: $chapterOrder, newestFirst: $newestFirst)
                }
                .labelStyle(.iconOnly)
                .accessibilityIdentifier("details.sort")
                if model.isVideo && !all.isEmpty {
                    Button { showingAllChapters = true } label: {
                        HStack(spacing: 4) {
                            Text("全部 \(all.count) 集")
                                .font(.subheadline.weight(.medium))
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(.primary)
                    .accessibilityIdentifier("details.chapters.showAll")
                }
            }
            .buttonStyle(.borderless)
            .pickerStyle(.menu)
            .tint(model.isVideo ? .primary : .accentColor)
            if model.isVideo, let episodes = entry.supplement?.episodes, !episodes.isEmpty {
                let aired = TrackingEpisodeHelpers.airedCount(in: episodes)
                if aired > all.count {
                    Text("追踪站已播至第 \(aired) 集（当前来源更新至第 \(all.count) 集）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            if preview.isEmpty {
                Text("暂无章节").foregroundStyle(.secondary).accessibilityIdentifier("details.empty")
            } else if model.isVideo && !Self.hasLongTitles(all) {
                ForEach(Self.rows(Array(preview)), id: \.first?.id) { row in
                    HStack(spacing: 10) {
                        ForEach(row, id: \.id) { chapter in
                            episodeButton(chapter, from: details)
                        }
                        ForEach(row.count..<Self.rowSize, id: \.self) { _ in Color.clear.frame(maxWidth: .infinity) }
                    }
                }
            } else {
                VStack(spacing: 0) {
                    ForEach(preview, id: \.id) { chapter in
                        if chapter.id != preview.first?.id { Divider() }
                        Button { openChapter(chapter, from: details) } label: {
                            DetailsChapterLabel(chapter: chapter, resume: resume,
                                                isRead: model.isBeforeResume(chapter, resume: resume), isVideo: model.isVideo,
                                                book: details.bookOf(chapter: chapter)?.title,
                                                offline: model.isVideo ? nil : ChapterOfflineMark(previewOffline.states[chapter.id]))
                                .padding(.vertical, 4)
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("chapter.\(chapter.id)")
                        .tracksOffline(model.isVideo ? nil
                                       : ChapterOfflineMark.candidate(details, chapter, marksBookChapters: true),
                                       in: previewOffline)
                    }
                }
            }
            if !model.isVideo {
                Divider()
                Button { showingAllChapters = true } label: {
                    HStack {
                        Text("全部 \(all.count) 章")
                            .font(.subheadline.weight(.semibold))
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                    }
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .tint(.accentColor)
                .accessibilityIdentifier("details.chapters.showAll")
            }
        }
        .task(id: previewOfflineRefreshKey(details)) { previewOffline.refresh(details) }
        return Section {
            Group {
                VStack(alignment: .leading, spacing: 12) {
                    // The meta strip already ends in a rule; repeat it only when the synopsis sits between them.
                    if hasSummary(shownContent) { Divider() }
                    content
                }
                .padding(.vertical, 6)
            }
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 10, trailing: 0))
        }
        .listRowSeparator(.hidden)
    }

    private func previewOfflineRefreshKey(_ details: IosSourceContent) -> String {
        let revision = downloads.downloaded.chapterRevision(source: details.sourceName, contentID: details.id)
        return "\(details.sourceName)|\(details.id)|\(revision)|\(model.chaptersRevision)|\(previewScenePhase == .active)"
    }

    private func episodeButton(_ chapter: IosSourceChapter, from details: IosSourceContent) -> some View {
        let current = chapter.id == resume?.chapterId
        return Button { openChapter(chapter, from: details) } label: {
            Text(Self.episodeTitle(chapter))
                .font(.subheadline.weight(current ? .semibold : .medium))
                .monospacedDigit()
                .lineLimit(1)
                .foregroundStyle(current ? Color.accentColor : .primary)
                .frame(maxWidth: .infinity, minHeight: 36)
                .background(current ? Color.accentColor.opacity(0.12) : Color(.tertiarySystemFill).opacity(0.6),
                            in: .rect(cornerRadius: AppShape.cover))
                .overlay {
                    RoundedRectangle(cornerRadius: AppShape.cover)
                        .strokeBorder(current ? Color.accentColor.opacity(0.45) : Color(.separator).opacity(0.15),
                                      lineWidth: 0.5)
                }
                .frame(minHeight: 44)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(current ? .isSelected : [])
        .accessibilityIdentifier("chapter.\(chapter.id)")
    }

    private func bookmarkPreview(_ details: IosSourceContent) -> some View {
        Section {
            ScrollView(.horizontal) {
                HStack(spacing: 12) {
                    ForEach(bookmarks.prefix(5), id: \.id) { bookmark in
                        Button {
                            if let chapter = model.chapters.first(where: { $0.id == bookmark.chapterId }) {
                                reading = PlaybackRequest(content: details, chapter: chapter, initialBookmark: bookmark)
                            } else {
                                toastMessage = String(localized: "书签对应的章节已不存在，请刷新章节或检查内容源。")
                            }
                        } label: {
                            BookmarkPreviewLabel(runtime: model.runtime, content: details, bookmark: bookmark,
                                                 chapter: model.chapters.first { $0.id == bookmark.chapterId })
                                .frame(width: 220, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("details.bookmark.\(bookmark.id)")
                    }
                }
            }
            .scrollIndicators(.hidden)
            .accessibilityIdentifier("details.bookmarks.preview")
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
            .listRowSeparator(.hidden)
        } header: {
            HStack {
                Text("书签（\(bookmarks.count)）")
                Spacer()
                Button("全部", systemImage: "chevron.right") { showingBookmarks = true }
                    .accessibilityIdentifier("details.bookmarks.all")
            }
            .textCase(nil)
        }
    }

    private func pill(_ text: String, tint: Color) -> some View {
        Text(text).font(.caption2.weight(.semibold))
            .padding(.horizontal, 8).padding(.vertical, 4)
            .foregroundStyle(tint)
            .background(tint.opacity(0.15), in: .capsule)
    }

    private func resumeChapter() -> IosSourceChapter? {
        guard let resume else { return nil }
        return model.chapters.first { $0.id == resume.chapterId }
    }

    static func mediaKindTitle(_ kind: String) -> String {
        switch kind {
        case "MANGA": String(localized: "漫画")
        case "NOVEL": String(localized: "小说")
        case "VIDEO": String(localized: "视频")
        default: kind
        }
    }

    static func stateTitle(_ state: String) -> String {
        switch state {
        case "ONGOING": String(localized: "连载中")
        case "FINISHED": String(localized: "已完结")
        case "ABANDONED": String(localized: "已放弃")
        case "PAUSED": String(localized: "暂停更新")
        case "UPCOMING": String(localized: "即将推出")
        case "RESTRICTED": String(localized: "受限")
        default: state
        }
    }

    static func stateSymbol(_ state: String) -> String {
        switch state {
        case "ONGOING": "play.circle"
        case "FINISHED": "checkmark.circle"
        case "ABANDONED": "xmark.circle"
        case "PAUSED": "pause.circle"
        case "UPCOMING": "calendar.circle"
        case "RESTRICTED": "lock.circle"
        default: "questionmark.circle"
        }
    }

    static func mediaKindSymbol(_ kind: String) -> String {
        switch kind {
        case "NOVEL": "book.closed.circle"
        case "VIDEO": "tv.circle"
        default: "book.circle"
        }
    }

    static func stateTint(_ state: String) -> Color {
        switch state {
        case "ONGOING": .green
        case "FINISHED": .blue
        case "ABANDONED", "RESTRICTED": .red
        default: .orange
        }
    }

    static func chapterSubtitle(_ chapter: IosSourceChapter) -> String? {
        var parts: [String] = []
        if let scanlator = chapter.scanlator { parts.append(scanlator) }
        if chapter.uploadDate > 0 {
            parts.append(Date(timeIntervalSince1970: Double(chapter.uploadDate) / 1000).formatted(date: .abbreviated, time: .omitted))
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    static let rowSize = 4

    static func hasLongTitles(_ chapters: [IosSourceChapter]) -> Bool {
        chapters.prefix(50).contains { episodeTitle($0).count > 7 }
    }

    static func rows(_ chapters: [IosSourceChapter]) -> [ArraySlice<IosSourceChapter>] {
        stride(from: 0, to: chapters.count, by: rowSize).map { chapters[$0..<min($0 + rowSize, chapters.count)] }
    }

    /// Episode titles repeat the line name ("线路A - 第1集"); the picker already shows it.
    static func episodeTitle(_ chapter: IosSourceChapter) -> String {
        guard let line = chapter.line, chapter.title.hasPrefix("\(line) - ") else { return chapter.title }
        return String(chapter.title.dropFirst(line.count + 3))
    }

    /// CMS descriptions are often HTML fragments.
    static func plainText(_ html: String) -> String {
        guard html.contains("<") || html.contains("&") else {
            return html.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return html.replacingOccurrences(of: "<br\\s*/?>", with: "\n", options: .regularExpression)
            .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

/// The work title of a details page, shared by source and tracking works.
struct DetailsTitleText: View {
    let title: String
    let centered: Bool
    let identifier: String
    @State private var expanded = false

    var body: some View {
        // Tapping toggles between the folded three lines and at most six, like Android; a title that needs
        // more stays ellipsized in both states, so it can never expand the header without bound. The text is
        // not selectable: `textSelection` installs the text interaction that swallows this tap on a device,
        // and the copy button already hands over the whole title. The stretched frame keeps the empty space
        // to the right of a short last line tappable.
        let rendered = DetailsTitlePolicy.rendered(title)
        Text(rendered)
            .font(centered ? .title2.weight(.bold) : .title3.weight(.bold))
            .multilineTextAlignment(centered ? .center : .leading)
            .lineSpacing(2)
            .lineLimit(DetailsTitlePolicy.lineLimit(isExpanded: expanded))
            // Take the height the wrapped text needs at the proposed width. Without this the header lays the
            // text out on one line and ellipsizes it, so a two- or three-line title could never be read.
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
            .contentShape(.rect)
            .onTapGesture {
                withAnimation(.snappy) { expanded.toggle() }
            }
            .accessibilityHint(expanded ? Text("收起") : Text("展开"))
            .accessibilityIdentifier(identifier)
            // Applying tracking metadata replaces the title; the new one starts folded, as in Android.
            .onChange(of: rendered) { _, _ in expanded = false }
    }
}

/// Where the items of the details information strip go: one row while every item fits uncompressed, otherwise two
/// columns (an item wider than a column takes a whole line), and one item per line at accessibility sizes.
///
/// A [flexible] item (the authors) shortens itself on one line to the width it gets, so its full width never splits
/// the strip: the row holds while the other items fit uncompressed beside an equal share for it, and in two columns it
/// fits whichever cell it lands in.
enum DetailsMetaArrangement: Equatable {
    case strip(widths: [CGFloat])
    case rows([[Int]])

    static func resolve(ideals: [CGFloat], width: CGFloat, divider: CGFloat, stacked: Bool,
                        flexible: Set<Int> = []) -> DetailsMetaArrangement {
        if stacked { return .rows(ideals.indices.map { [$0] }) }
        let count = CGFloat(ideals.count)
        let available = width - divider * max(count - 1, 0)
        let needed = ideals.reduce(0, +)
        let equal = available / max(count, 1)
        if needed <= available {
            // Equal columns, as long as that squeezes no value; else each value plus an equal share of the rest.
            if ideals.allSatisfy({ $0 <= equal }) { return .strip(widths: ideals.map { _ in equal }) }
            let spare = (available - needed) / count
            return .strip(widths: ideals.map { $0 + spare })
        }
        let flexibles = ideals.indices.filter(flexible.contains)
        if !flexibles.isEmpty {
            // The other items keep their own width; the flexible ones share what is left, at least an equal share.
            let fixed = ideals.indices.reduce(CGFloat(0)) { flexible.contains($1) ? $0 : $0 + ideals[$1] }
            let share = (available - fixed) / CGFloat(flexibles.count)
            if share >= equal {
                return .strip(widths: ideals.indices.map { flexible.contains($0) ? share : ideals[$0] })
            }
        }
        let column = width / 2
        var rows: [[Int]] = []
        var open = false
        for (index, full) in ideals.enumerated() {
            let ideal = flexible.contains(index) ? min(full, column) : full
            if ideal > column {
                rows.append([index])
                open = false
            } else if open {
                rows[rows.count - 1].append(index)
                open = false
            } else {
                rows.append([index])
                open = true
            }
        }
        return .rows(rows)
    }
}

private struct DetailsMetaDividerKey: LayoutValueKey {
    static let defaultValue = false
}

/// Marks the information strip's item that shortens itself to the width it gets (see `DetailsMetaArrangement`).
private struct DetailsMetaFlexibleKey: LayoutValueKey {
    static let defaultValue = false
}

extension View {
    /// On the strip's direct item (the menu or button around a `DetailsMetaColumn` too): the item shortens its value
    /// on one line, so its full width does not decide where the items go.
    func detailsMetaFlexible() -> some View { layoutValue(key: DetailsMetaFlexibleKey.self, value: true) }
}

private struct DetailsMetaArrangementLayout: Layout {
    let stacked: Bool

    /// Dividers follow the row's axis, as in an `HStack`.
    static var layoutProperties: LayoutProperties {
        var properties = LayoutProperties()
        properties.stackOrientation = .horizontal
        return properties
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width.flatMap { $0.isFinite ? $0 : nil }
            ?? subviews.reduce(0) { $0 + $1.sizeThatFits(.unspecified).width }
        return CGSize(width: width, height: arrange(width: width, subviews: subviews).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let arranged = arrange(width: bounds.width, subviews: subviews)
        for index in subviews.indices {
            // A divider without a frame is not part of this arrangement and gets no size.
            let frame = arranged.items[index] ?? .zero
            subviews[index].place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY),
                                  proposal: ProposedViewSize(frame.size))
        }
    }

    private func arrange(width: CGFloat, subviews: Subviews) -> (items: [Int: CGRect], height: CGFloat) {
        let columns = subviews.indices.filter { !subviews[$0][DetailsMetaDividerKey.self] }
        let dividers = subviews.indices.filter { subviews[$0][DetailsMetaDividerKey.self] }
        let divider = dividers.first.map { subviews[$0].sizeThatFits(.unspecified).width } ?? 0
        let ideals = columns.map { subviews[$0].sizeThatFits(.unspecified).width }
        let flexible = Set(columns.indices.filter { subviews[columns[$0]][DetailsMetaFlexibleKey.self] })
        let arrangement = DetailsMetaArrangement.resolve(
            ideals: ideals, width: width, divider: divider, stacked: stacked, flexible: flexible)
        func height(_ column: Int, _ width: CGFloat) -> CGFloat {
            subviews[columns[column]].sizeThatFits(ProposedViewSize(width: width, height: nil)).height
        }
        var items: [Int: CGRect] = [:]
        var x: CGFloat = 0
        var y: CGFloat = 0
        switch arrangement {
        case .strip(let widths):
            for (column, columnWidth) in widths.enumerated() {
                if column > 0, dividers.indices.contains(column - 1) {
                    items[dividers[column - 1]] = CGRect(x: x, y: 0, width: divider, height: 36)
                    x += divider
                }
                let columnHeight = height(column, columnWidth)
                items[columns[column]] = CGRect(x: x, y: 0, width: columnWidth, height: columnHeight)
                x += columnWidth
                y = max(y, columnHeight)
            }
        case .rows(let rows):
            for (line, row) in rows.enumerated() {
                if line > 0 { y += 10 }
                // An item alone on its line takes the whole line when it needs more than half, or can use it.
                let single = row.count == 1 && (stacked || flexible.contains(row[0]) || ideals[row[0]] > width / 2)
                let cell = single ? width : width / 2
                var rowHeight: CGFloat = 0
                for (position, column) in row.enumerated() {
                    let columnHeight = height(column, cell)
                    items[columns[column]] = CGRect(x: CGFloat(position) * cell, y: y, width: cell, height: columnHeight)
                    rowHeight = max(rowHeight, columnHeight)
                }
                y += rowHeight
            }
        }
        return (items, y)
    }
}

/// Content built in this view's own body, behind a type-erased view.
///
/// Not generic on purpose: the view around it then names only this type, not the content's, and the content's type is
/// looked up, built and laid out on the stack only when SwiftUI evaluates this body, not inside the outer body. One
/// generic type for the whole details page overflowed the main thread's 1 MB stack while opening it: the runtime
/// demangled that type recursively on top of the page's own large stack-allocated values (2.7.3 on iOS 27.3).
/// Keep the closure's `AnyView(...)` at the call site, so the content's type is only needed inside the closure.
struct DetailsDeferredView: View {
    let content: () -> AnyView

    init(_ content: @escaping () -> AnyView) {
        self.content = content
    }

    var body: some View { content() }
}

/// The information strip under the primary action: columns split by hairlines between two rules.
struct DetailsMetaStripLayout<Content: View>: View {
    @ViewBuilder let content: () -> Content
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        // Top-aligned so a column without a detail line keeps its caption on the others' baseline.
        DetailsMetaArrangementLayout(stacked: typeSize.isAccessibilitySize) { content() }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .overlay(alignment: .top) { Divider() }
            .overlay(alignment: .bottom) { Divider() }
    }
}

struct DetailsMetaDivider: View {
    var body: some View {
        Divider().frame(maxHeight: 36).layoutValue(key: DetailsMetaDividerKey.self, value: true)
    }
}

/// Values are never shrunk; a value takes up to two lines (any number at accessibility sizes). [authors], when not
/// empty, replace [value] with `DetailsAuthorsText`, which keeps to one line whatever the names. At accessibility
/// sizes caption and value pair up on one line, or stack when they do not fit.
struct DetailsMetaColumn<Detail: View>: View {
    let caption: LocalizedStringKey
    let value: String
    var opensList = false
    var authors: [String] = []
    @ViewBuilder let detail: () -> Detail
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .firstTextBaseline, spacing: 0) {
                        captionLine
                        Spacer(minLength: 12)
                        VStack(alignment: .trailing, spacing: 3) { valueLine }
                    }
                    VStack(alignment: .leading, spacing: 3) {
                        captionLine
                        valueLine
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } else {
                VStack(spacing: 3) {
                    captionLine
                    valueLine
                }
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, 4)
        .frame(minHeight: 44, alignment: .top)
        .contentShape(.rect)
    }

    private var captionLine: some View {
        HStack(spacing: 2) {
            Text(caption)
            if opensList {
                Image(systemName: "chevron.right").imageScale(.small).fontWeight(.semibold)
            }
        }
        .font(.caption2).foregroundStyle(.secondary)
    }

    @ViewBuilder private var valueLine: some View {
        if authors.isEmpty {
            Text(verbatim: value)
                .font(.headline)
                .lineLimit(typeSize.isAccessibilitySize ? nil : 2)
        } else {
            DetailsAuthorsText(authors: authors).font(.headline)
        }
        detail()
            .font(.caption2)
            .foregroundStyle(.secondary)
    }
}

/// The forms a list of authors takes on one line, from the most complete: every name, then the first few names with
/// the number of the others ("甲、乙 +3"). The last form is the one cut short when nothing fits: its leading name is
/// truncated, never the count.
enum DetailsAuthorsSummary {
    struct Form: Hashable {
        let names: String
        /// The authors not named; shown as "+N".
        let others: Int
    }

    static func forms(_ authors: [String], separator: String, leading: Int = 3) -> [Form] {
        guard let first = authors.first else { return [] }
        guard authors.count > 1 else { return [Form(names: first, others: 0)] }
        let partial = stride(from: min(leading, authors.count - 1), through: 1, by: -1).map { count in
            Form(names: authors.prefix(count).joined(separator: separator), others: authors.count - count)
        }
        return [Form(names: authors.joined(separator: separator), others: 0)] + partial
    }

    /// The authors whose searches the authors' menu offers directly: the first [limit] distinct names, in order.
    static func menuAuthors(_ authors: [String], limit: Int = 5) -> [String] {
        var seen = Set<String>()
        var result: [String] = []
        for author in authors where result.count < limit && seen.insert(author).inserted {
            result.append(author)
        }
        return result
    }
}

/// Authors on one line, in the longest form that fits the width given (see `DetailsAuthorsSummary`). Its ideal width
/// is that of every name, or with [compact] that of the shortest form, for a row that should keep the authors beside
/// other items. VoiceOver reads every name.
struct DetailsAuthorsText: View {
    let authors: [String]
    var compact = false

    var body: some View {
        let separator = String(localized: "、")
        let forms = DetailsAuthorsSummary.forms(authors, separator: separator)
        let shown = compact ? Array(forms.suffix(1)) : forms
        ViewThatFits(in: .horizontal) {
            ForEach(shown, id: \.self) { form in
                HStack(spacing: 4) {
                    Text(verbatim: form.names)
                        .lineLimit(1)
                        .truncationMode(.tail)
                    if form.others > 0 {
                        Text(verbatim: "+\(form.others)")
                            .monospacedDigit()
                            .fixedSize()
                    }
                }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: authors.joined(separator: separator)))
    }
}

/// Every author in full, from the authors of a details page: the strip and the video header show them on one line.
/// With [search], each name offers the source's own search and the search across all sources; [search] only records
/// the choice, which the presenter runs once the sheet is dismissed.
struct DetailsAuthorsSheet: View {
    let authors: [String]
    var search: ((_ author: String, _ allSources: Bool) -> Void)?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(authors.indices, id: \.self) { index in
                let author = authors[index]
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    Text(verbatim: author)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if let search {
                        // Borderless: only the icon opens the menu, the name stays free for selecting text.
                        Menu {
                            Button("在当前源搜索【\(author)】") { search(author, false); dismiss() }
                            Button("在全部源搜索【\(author)】") { search(author, true); dismiss() }
                        } label: {
                            Image(systemName: "magnifyingglass")
                                .frame(minWidth: 44, minHeight: 44)
                                .contentShape(.rect)
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel(Text("搜索【\(author)】"))
                    }
                }
            }
            .accessibilityIdentifier("details.authors.list")
            .navigationTitle(Text("作者（\(authors.count)）"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// Synopsis and tags of a details page, shared by source and tracking works. [summary] is plain text.
struct DetailsSummaryView: View {
    let summary: String
    let tags: [String]
    let showHeader: Bool
    @State private var expanded = false
    /// Folded summary height and the height it needs: the toggle is offered exactly when three lines cut it off.
    @State private var heights = (folded: CGFloat(0), full: CGFloat(0))
    @AppStorage(TagFilterStore.warningsKey) private var tagWarnings = true

    /// Sources can expose the same title as both a category and a tag; keep one chip per title.
    private var uniqueTags: [String] {
        var seen = Set<String>()
        return tags.filter { seen.insert($0).inserted }
    }

    var body: some View {
        let shownTags = uniqueTags
        if !summary.isEmpty || !shownTags.isEmpty {
            VStack(alignment: .leading, spacing: AppSpacing.group) {
                if showHeader {
                    Text("简介")
                        .font(.sectionTitle)
                        .foregroundStyle(.primary)
                }

                if !summary.isEmpty {
                    // Selectable, so it takes no tap: on a device the text interaction swallows taps (see the
                    // title). The button below expands it whenever three lines do not hold it all.
                    Text(summary)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .lineSpacing(3)
                        .lineLimit(expanded ? nil : 3)
                        .textSelection(.enabled)
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: {
                            if !expanded { heights.folded = $0 }
                        }
                        .background(alignment: .topLeading) {
                            Text(summary)
                                .font(.callout)
                                .lineSpacing(3)
                                .fixedSize(horizontal: false, vertical: true)
                                .hidden()
                                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { heights.full = $0 }
                                .accessibilityHidden(true)
                        }
                        .accessibilityIdentifier("details.summary")

                    if expanded || heights.full > heights.folded + 1 {
                        Button(expanded ? "收起" : "展开") {
                            withAnimation { expanded.toggle() }
                        }
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("details.summary.toggle")
                    }
                }

                if !shownTags.isEmpty {
                    FlowLayout(spacing: 6) {
                        ForEach(Array(shownTags.enumerated()), id: \.offset) { _, tag in
                            // Android's sensitive-category highlight; a long press hides works with the tag.
                            let warned = tagWarnings && IosTags.shared.isWarned(title: tag)
                            Text(tag)
                                .font(.caption)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(warned ? AnyShapeStyle(Color.orange.opacity(0.18))
                                                   : AnyShapeStyle(Color(.tertiarySystemFill)), in: .capsule)
                                .foregroundStyle(warned ? Color.orange : Color.primary)
                                .accessibilityIdentifier(warned ? "details.tag.warning" : "details.tag")
                                .contextMenu {
                                    Button("加入标签黑名单", systemImage: "eye.slash") {
                                        TagFilterStore.shared.add(title: tag)
                                    }
                                }
                        }
                    }
                    .padding(.top, 2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// Content stays on standard material; Liquid Glass is reserved for the controls above it.
/// An item of the details info card: the icon at the text's size in a fixed column, secondary unless the item colors
/// it (the state), so every item's icon has the same size, alignment and weight.
struct DetailsInfoLabelStyle: LabelStyle {
    @ScaledMetric(relativeTo: .subheadline) private var iconWidth: CGFloat = 20

    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 6) {
            configuration.icon
                .imageScale(.medium)
                .symbolRenderingMode(.hierarchical)
                .foregroundStyle(.secondary)
                .frame(width: iconWidth)
            configuration.title
                .fontWeight(.medium)
        }
    }
}

/// One opening of a reader or player. Each opening is its own identity: reopening the chapter just closed must build
/// a new reader, which reads the saved position again, rather than get back the previous reader's state.
struct PlaybackRequest: Identifiable, Hashable {
    let content: IosSourceContent
    let chapter: IosSourceChapter
    var initialPage: Int? = nil
    var initialBookmark: IosBookmark? = nil
    let id = UUID()
    static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

struct CoverPreviewSheet: View {
    let runtime: IosSources
    let content: IosSourceContent
    @Environment(\.dismiss) private var dismiss
    @State private var scale: CGFloat = 1.0
    @State private var lastScale: CGFloat = 1.0
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero

    /// Keeps the zoomed cover covering the screen: it can move only as far as it overhangs each edge.
    private func clamped(_ proposed: CGSize, scale: CGFloat, in size: CGSize) -> CGSize {
        let limitX = max(0, size.width * (scale - 1) / 2)
        let limitY = max(0, size.height * (scale - 1) / 2)
        return CGSize(width: min(max(proposed.width, -limitX), limitX),
                      height: min(max(proposed.height, -limitY), limitY))
    }

    var body: some View {
        NavigationStack {
            GeometryReader { geometry in
                let size = geometry.size
                ZStack {
                    Color.black.ignoresSafeArea()
                    CoverImage(runtime: runtime, content: content, plain: true, contentMode: .fit)
                        .accessibilityIdentifier("details.coverPreview.image")
                        .frame(width: size.width, height: size.height)
                        .scaleEffect(scale)
                        .offset(offset)
                        .gesture(
                            MagnifyGesture()
                                .onChanged { value in
                                    scale = min(max(1.0, lastScale * value.magnification), 5)
                                    offset = clamped(offset, scale: scale, in: size)
                                }
                                .onEnded { _ in
                                    lastScale = scale
                                    lastOffset = offset
                                }
                        )
                        // Panning only once zoomed: at 1x the sheet's own drag-to-dismiss keeps working.
                        .simultaneousGesture(
                            DragGesture()
                                .onChanged { value in
                                    offset = clamped(CGSize(width: lastOffset.width + value.translation.width,
                                                            height: lastOffset.height + value.translation.height),
                                                     scale: scale, in: size)
                                }
                                .onEnded { _ in lastOffset = offset },
                            including: scale > 1 ? .all : .none
                        )
                        .onTapGesture(count: 2) {
                            withAnimation(.spring()) {
                                scale = scale > 1.5 ? 1.0 : 2.5
                                lastScale = scale
                                offset = .zero
                                lastOffset = .zero
                            }
                        }
                }
            }
            .navigationTitle("封面")
            .navigationBarTitleDisplayMode(.inline)
            // A drag on the zoomed cover moves the cover, not the sheet.
            .interactiveDismissDisabled(scale > 1)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if let url = URL(string: content.publicUrl) {
                        ShareLink(item: url) {
                            Image(systemName: "square.and.arrow.up")
                        }
                    }
                }
            }
        }
    }
}

@MainActor
final class PageThumbnailStore {
    static let shared = PageThumbnailStore()
    private var cache = NSCache<NSString, UIImage>()

    init() {
        cache.countLimit = 150
        cache.totalCostLimit = 80 * 1024 * 1024
    }

    func cachedImage(key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func putImage(_ image: UIImage, key: String) {
        let cost = Int(image.size.width * image.size.height * 4)
        cache.setObject(image, forKey: key as NSString, cost: cost)
    }
}

struct PageThumbnailCard: View {
    let runtime: IosSources
    let content: IosSourceContent
    let chapter: IosSourceChapter
    let page: IosSourcePage
    let index: Int
    let isCurrent: Bool
    var initialImage: UIImage? = nil
    let onTap: () -> Void

    @State private var image: UIImage?
    @State private var isLoading = false
    @State private var loadFailed = false

    private var cacheKey: String { "\(chapter.id)_\(index)" }

    init(
        runtime: IosSources,
        content: IosSourceContent,
        chapter: IosSourceChapter,
        page: IosSourcePage,
        index: Int,
        isCurrent: Bool,
        initialImage: UIImage? = nil,
        onTap: @escaping () -> Void
    ) {
        self.runtime = runtime
        self.content = content
        self.chapter = chapter
        self.page = page
        self.index = index
        self.isCurrent = isCurrent
        self.initialImage = initialImage
        self.onTap = onTap
        if let initialImage {
            _image = State(initialValue: initialImage)
        } else if let cached = PageThumbnailStore.shared.cachedImage(key: "\(chapter.id)_\(index)") {
            _image = State(initialValue: cached)
        }
    }

    var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .bottomTrailing) {
                RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
                    .fill(Color(.secondarySystemFill))
                    .aspectRatio(0.7, contentMode: .fit)

                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .aspectRatio(contentMode: .fill)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .clipped()
                } else if isLoading {
                    ProgressView()
                        .scaleEffect(0.8)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if loadFailed {
                    VStack(spacing: 4) {
                        Image(systemName: "photo")
                            .font(.subheadline)
                            .foregroundStyle(.tertiary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }

                Text("\(index + 1)")
                    .font(.caption2.weight(.bold))
                    .padding(.horizontal, 5)
                    .padding(.vertical, 2)
                    .background(.ultraThinMaterial,
                                in: RoundedRectangle(cornerRadius: AppShape.mark, style: .continuous))
                    .foregroundStyle(.primary)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    .padding(5)

                if isCurrent {
                    VStack {
                        HStack {
                            Image(systemName: "bookmark.fill")
                                .font(.caption2)
                                .foregroundStyle(.white)
                                .padding(4)
                                .background(Color.accentColor, in: Circle())
                                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                                .padding(5)
                            Spacer()
                        }
                        Spacer()
                    }
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
                    .strokeBorder(isCurrent ? Color.accentColor : Color.primary.opacity(0.08), lineWidth: isCurrent ? 2.5 : 1)
            )
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("details.pages.page.\(index)")
        .accessibilityLabel("第 \(index + 1) 页")
        .task(id: page.url) {
            guard image == nil else { return }
            if let cached = PageThumbnailStore.shared.cachedImage(key: cacheKey) {
                self.image = cached
                return
            }
            isLoading = true
            loadFailed = false
            do {
                let img = try await ReaderDownloads.image(runtime: runtime, content: content, chapter: chapter, page: page, index: index, cropMargins: false)
                guard !Task.isCancelled else { return }
                PageThumbnailStore.shared.putImage(img, key: cacheKey)
                self.image = img
                self.isLoading = false
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoading = false
                self.loadFailed = true
            }
        }
    }
}

struct ChapterThumbnailsView: View {
    let runtime: IosSources
    let details: IosSourceContent
    let chapters: [IosSourceChapter]
    let initialChapter: IosSourceChapter?
    var initialPages: [IosSourcePage]? = nil
    var currentReadingPage: Int? = nil
    var memoryImages: [Int: UIImage]? = nil
    let resume: IosReadingPosition?
    let onSelectPage: (IosSourceChapter, Int) -> Void

    @State private var selectedChapter: IosSourceChapter?
    @State private var pages: [IosSourcePage] = []
    /// The chapter [pages] belong to, which trails [selectedChapter] until its pages start loading.
    @State private var pagesChapter: IosSourceChapter?
    @State private var isLoading = false
    @State private var errorText: String?

    /// A grid cell's identity: another chapter's page at the same position must not reuse its card and task.
    private struct ThumbnailSlot: Identifiable {
        let id: String
        let index: Int
        let page: IosSourcePage
    }

    private var thumbnailSlots: [ThumbnailSlot] {
        let chapterID = pagesChapter?.id ?? ""
        return pages.enumerated().map {
            ThumbnailSlot(id: "\(chapterID)_\($0.offset)_\($0.element.url)", index: $0.offset, page: $0.element)
        }
    }

    private var currentChapterIndex: Int {
        guard let selected = selectedChapter else { return 0 }
        return chapters.firstIndex(where: { $0.id == selected.id }) ?? 0
    }

    var body: some View {
        VStack(spacing: 0) {
            chapterSelectorBar
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(Color(.secondarySystemGroupedBackground))

            Divider()

            if isLoading {
                VStack(spacing: 12) {
                    ProgressView()
                    Text("正在加载页面缩略图…")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let errorText {
                VStack(spacing: 12) {
                    Image(systemName: "exclamationmark.triangle")
                        .font(.title2)
                        .foregroundStyle(.orange)
                    Text(errorText)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                    Button("重试") {
                        if let selected = selectedChapter {
                            Task { await loadPages(for: selected) }
                        }
                    }
                    .buttonStyle(.borderedProminent)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if pages.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "photo.on.rectangle")
                        .font(.system(size: 32))
                        .foregroundStyle(.tertiary)
                    Text("本章暂无页面")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVGrid(
                        columns: [
                            GridItem(.flexible(), spacing: 10),
                            GridItem(.flexible(), spacing: 10),
                            GridItem(.flexible(), spacing: 10)
                        ],
                        spacing: 10
                    ) {
                        ForEach(thumbnailSlots) { slot in
                            let index = slot.index
                            if let chapter = pagesChapter {
                                let isCurrent = currentReadingPage != nil
                                    ? (chapter.id == initialChapter?.id && index == currentReadingPage)
                                    : (resume?.chapterId == chapter.id && resume?.index == Int32(index))
                                PageThumbnailCard(
                                    runtime: runtime,
                                    content: details,
                                    chapter: chapter,
                                    page: slot.page,
                                    index: index,
                                    isCurrent: isCurrent,
                                    initialImage: chapter.id == initialChapter?.id ? memoryImages?[index] : nil,
                                    onTap: {
                                        onSelectPage(chapter, index)
                                    }
                                )
                            }
                        }
                    }
                    .padding(14)

                    HStack(spacing: 16) {
                        Button {
                            selectAdjacentChapter(forward: false)
                        } label: {
                            Label("上一章", systemImage: "chevron.left")
                                .font(.footnote.weight(.medium))
                        }
                        .disabled(currentChapterIndex <= 0)

                        Spacer()

                        Text("\(pages.count) 页")
                            .font(.caption)
                            .foregroundStyle(.secondary)

                        Spacer()

                        Button {
                            selectAdjacentChapter(forward: true)
                        } label: {
                            HStack(spacing: 4) {
                                Text("下一章")
                                Image(systemName: "chevron.right")
                            }
                            .font(.footnote.weight(.medium))
                        }
                        .disabled(currentChapterIndex >= chapters.count - 1)
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 16)
                }
            }
        }
        .onAppear {
            if selectedChapter == nil {
                selectedChapter = initialChapter ?? chapters.first
            }
        }
        .task(id: selectedChapter?.id) {
            guard let chapter = selectedChapter else { return }
            await loadPages(for: chapter)
        }
    }

    private var chapterSelectorBar: some View {
        HStack(spacing: 8) {
            Button {
                selectAdjacentChapter(forward: false)
            } label: {
                Image(systemName: "chevron.left")
                    .font(.footnote.weight(.semibold))
                    .frame(width: 30, height: 30)
                    .background(Color(.tertiarySystemFill), in: Circle())
            }
            .buttonStyle(.plain)
            .disabled(currentChapterIndex <= 0)

            Spacer()

            Menu {
                ForEach(chapters, id: \.id) { ch in
                    Button {
                        selectedChapter = ch
                    } label: {
                        HStack {
                            Text(ch.title)
                            if ch.id == selectedChapter?.id {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                HStack(spacing: 5) {
                    Text(selectedChapter?.title ?? String(localized: "选择章节"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Image(systemName: "chevron.down")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color(.tertiarySystemFill), in: Capsule())
            }
            .buttonStyle(.plain)

            Spacer()

            Button {
                selectAdjacentChapter(forward: true)
            } label: {
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .frame(width: 30, height: 30)
                    .background(Color(.tertiarySystemFill), in: Circle())
            }
            .buttonStyle(.plain)
            .disabled(currentChapterIndex >= chapters.count - 1)
        }
    }

    private func selectAdjacentChapter(forward: Bool) {
        let nextIndex = forward ? currentChapterIndex + 1 : currentChapterIndex - 1
        guard chapters.indices.contains(nextIndex) else { return }
        selectedChapter = chapters[nextIndex]
    }

    private func loadPages(for chapter: IosSourceChapter) async {
        guard !Task.isCancelled, selectedChapter?.id == chapter.id else { return }
        if let initialChapter, chapter.id == initialChapter.id, let initialPages, !initialPages.isEmpty {
            self.pages = initialPages
            self.pagesChapter = chapter
            self.isLoading = false
            self.errorText = nil
            return
        }
        isLoading = true
        errorText = nil
        pages = []
        do {
            let result = try await ReaderDownloads.pages(runtime: runtime, content: details, chapter: chapter)
            guard !Task.isCancelled, selectedChapter?.id == chapter.id else { return }
            self.pages = result
            self.pagesChapter = chapter
            self.isLoading = false
        } catch {
            guard !Task.isCancelled, selectedChapter?.id == chapter.id else { return }
            self.errorText = SourceErrorText.describe(error)
            self.isLoading = false
        }
    }
}


/// The header's label-sized chips keep their look and spacing but take touches over the 44 pt height the HIG asks
/// for: the label grows a transparent band that the button's negative padding takes back out of the layout.
enum DetailsChipHitArea {
    static let outset: CGFloat = 8
}

private extension View {
    func detailsChipHitArea() -> some View {
        padding(.vertical, DetailsChipHitArea.outset).contentShape(.rect)
    }
}
