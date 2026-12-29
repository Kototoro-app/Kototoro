import CryptoKit
import KototoroShared
import SwiftUI

/// Sites date their lists as Gregorian yyyy-MM-dd in the reader's own time zone, whatever calendar the device shows.
enum TrackingLocalDate {
    static var style: Date.ISO8601FormatStyle {
        Date.ISO8601FormatStyle(timeZone: .current).year().month().day()
    }

    static func string(_ date: Date) -> String { date.formatted(style) }

    static func date(_ value: String) -> Date? { try? Date(value, strategy: style) }
}

/// Season arithmetic for the discovery controls; the values are the shared layer's `2026-fall` form.
enum TrackingSeasons {
    /// The season a season section opens on: the current one, the next for an announcement list, the previous for an
    /// archive (which only lists past seasons).
    static func initial(for section: IosTrackingDiscoverySection, today: Date) -> String {
        let current = IosTrackingDiscovery.shared.season(date: TrackingLocalDate.string(today))
        switch section.id {
        case "next_season": return IosTrackingDiscovery.shared.nextSeason(season: current)
        case "season_archive": return IosTrackingDiscovery.shared.previousSeason(season: current)
        default: return current
        }
    }

    /// The latest season the section can step to: archives stop before the current season, others at the next one.
    static func latest(for section: IosTrackingDiscoverySection, today: Date) -> String {
        let current = IosTrackingDiscovery.shared.season(date: TrackingLocalDate.string(today))
        return section.id == "season_archive" ? IosTrackingDiscovery.shared.previousSeason(season: current)
            : IosTrackingDiscovery.shared.nextSeason(season: current)
    }

    /// Orders seasons: four per year.
    static func ordinal(_ season: String) -> Int {
        let names = ["WINTER", "SPRING", "SUMMER", "FALL"]
        let index = names.firstIndex(of: IosTrackingDiscovery.shared.seasonName(season: season)) ?? 0
        return Int(IosTrackingDiscovery.shared.seasonYear(season: season)) * 4 + index
    }
}

/// One request of a native section without its page: every value that changes what the site returns, so it doubles
/// as the cache identity of the section's pages.
struct TrackingSectionRequest: Hashable {
    let service: Int
    let mediaKind: String
    let sectionId: String
    /// The reader's local date (yyyy-MM-dd): the selected day of a dated section, otherwise today.
    let date: String
    let dayStart: Int64
    let dayEnd: Int64
    let weekday: Int
    let season: String?
    let genre: String?
    let status: String?
    let format: String?
    /// Where the site is reached (the custom Bangumi endpoint), so a changed endpoint does not reuse old pages.
    let endpoint: String
    let titleLocale: String

    /// The request of [section] for [day] (dated sections) or today, the [season] of a season section (its initial one
    /// when nil) and the chosen [option] of a genre, status or format section.
    init(section: IosTrackingDiscoverySection, mediaKind: String, day: Date, today: Date, season: String?,
         option: String?, endpoint: String, titleLocale: String = "") {
        service = Int(section.service)
        self.mediaKind = mediaKind
        sectionId = section.id
        let dated = section.parameter == "DATE"
        date = TrackingLocalDate.string(dated ? day : today)
        if section.isSchedule {
            let window = TrackingScheduleWindow(day: day)
            dayStart = window.start
            dayEnd = window.end
            weekday = window.weekday
        } else {
            dayStart = 0
            dayEnd = 0
            weekday = 0
        }
        self.season = section.parameter == "SEASON" ? season ?? TrackingSeasons.initial(for: section, today: today) : nil
        genre = section.parameter == "GENRE" ? option : nil
        status = section.parameter == "STATUS" ? option : nil
        format = section.parameter == "FORMAT" ? option : nil
        self.endpoint = endpoint
        self.titleLocale = section.service == 9 ? titleLocale : ""
    }

    func query(page: Int) -> IosTrackingQuery {
        IosTrackingQuery(sectionId: sectionId, page: Int32(page), date: date, dayStart: dayStart, dayEnd: dayEnd,
                         weekday: Int32(weekday), season: season, genre: genre, status: status, format: format)
    }

    var requestKey: String {
        [String(service), mediaKind, sectionId, date, "\(dayStart)-\(dayEnd)", String(weekday), season ?? "",
         genre ?? "", status ?? "", format ?? "", endpoint].joined(separator: "|") + (titleLocale.isEmpty ? "" : "|" + titleLocale)
    }

    func cacheKey(page: Int) -> String {
        "\(requestKey)|\(page)"
    }
}

private struct TrackingDiscoveryDiskRecord: Codable, Sendable {
    let key: String
    let loadedAt: TimeInterval
    let payload: String
}

/// Two-tier (memory + disk) cache for tracking discovery pages and browse home lists, with tiered freshness
/// and stale-while-revalidate support across view switches and app restarts.
@MainActor enum TrackingDiscoveryCache {
    struct Entry {
        let items: [IosTrackingItem]
        let hasMore: Bool
        let loadedAt: Date
    }

    struct CachedEntry {
        let entry: Entry
        let isFresh: Bool
    }

    struct ListEntry {
        let items: [IosTrackingItem]
        let loadedAt: Date
    }

    struct CachedList {
        let entry: ListEntry
        let isFresh: Bool
    }

    /// Tiered freshness windows: fast-moving trends expire sooner than schedules, releases, and catalogs.
    static let trendFreshness: TimeInterval = 30 * 60
    static let scheduleFreshness: TimeInterval = 2 * 60 * 60
    static let releaseFreshness: TimeInterval = 6 * 60 * 60
    static let catalogFreshness: TimeInterval = 12 * 60 * 60

    static func freshness(for request: TrackingSectionRequest) -> TimeInterval {
        if request.sectionId.hasPrefix("trending") { return trendFreshness }
        if request.sectionId.hasPrefix("calendar") { return scheduleFreshness }
        if request.sectionId == "new_releases" || request.sectionId == "releases" { return releaseFreshness }
        return catalogFreshness
    }

    nonisolated private static let directory = URL.cachesDirectory.appendingPathComponent("TrackingDiscoveryCache", isDirectory: true)
    nonisolated private static let ioQueue = DispatchQueue(label: "org.skepsun.kototoro.trackingDiscoveryCache", qos: .utility)
    nonisolated private static let maxDiskEntries = 200
    nonisolated private static let maxDiskAge: TimeInterval = 7 * 24 * 60 * 60
    private static let pruneInterval = 20

    private static var pages: [String: Entry] = [:]
    private static var lists: [String: ListEntry] = [:]
    private static var writesSincePrune = 0
    /// Disk reads under way by cache key, so a rail's restore and its loader share one read and decode.
    private static var pageReads: [String: Task<Entry?, Never>] = [:]
    private static var listReads: [String: Task<ListEntry?, Never>] = [:]

    /// A page already in memory. Never touches the disk, so view bodies and synchronous restores can call it.
    static func memoryCached(_ request: TrackingSectionRequest, page: Int, now: Date = Date()) -> CachedEntry? {
        guard let entry = pages[request.cacheKey(page: page)] else { return nil }
        return CachedEntry(entry: entry, isFresh: now.timeIntervalSince(entry.loadedAt) < freshness(for: request))
    }

    /// A page from memory, else from disk: the file read and the JSON decoding run off the main actor.
    static func cached(_ request: TrackingSectionRequest, page: Int, now: Date = Date()) async -> CachedEntry? {
        if let hit = memoryCached(request, page: page, now: now) { return hit }
        let key = request.cacheKey(page: page)
        let task: Task<Entry?, Never>
        if let running = pageReads[key] {
            task = running
        } else {
            let url = pageFileURL(for: request, page: page)
            let mediaKind = request.mediaKind
            task = Task { await readPage(at: url, key: key, mediaKind: mediaKind) }
            pageReads[key] = task
        }
        let read = await task.value
        if pageReads[key] == task { pageReads[key] = nil }
        // A page loaded from the site while the file was read is newer; keep it.
        if let entry = pages[key] ?? read {
            if pages[key] == nil { pages[key] = entry }
            return CachedEntry(entry: entry, isFresh: Date().timeIntervalSince(entry.loadedAt) < freshness(for: request))
        }
        return nil
    }

    /// One page from the site, kept in memory and persisted to disk; only works of the requested kind are returned.
    static func load(_ tracking: IosTracking, _ request: TrackingSectionRequest, page: Int) async throws -> Entry {
        let result = try await tracking.sectionPage(service: Int32(request.service), mediaKind: request.mediaKind,
                                                    query: request.query(page: page))
        let now = Date()
        let items = result.items.filter { $0.mediaKind == request.mediaKind }
        let entry = Entry(items: items, hasMore: result.hasMore, loadedAt: now)
        let key = request.cacheKey(page: page)
        pages[key] = entry
        let hasMore = result.hasMore
        writeRecord(key: key, loadedAt: now, to: pageFileURL(for: request, page: page)) {
            IosTrackingDiscovery.shared.encodePage(items: items, hasMore: hasMore)
        }
        return entry
    }

    /// Forgets every page of the request in memory and on disk, so a refresh starts over from the site.
    static func forget(_ request: TrackingSectionRequest) {
        let memPrefix = "\(request.requestKey)|"
        pages = pages.filter { !$0.key.hasPrefix(memPrefix) }
        let filePrefix = pageFilePrefix(for: request)
        ioQueue.async {
            let fm = FileManager.default
            guard let files = try? fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) else { return }
            for file in files where file.lastPathComponent.hasPrefix(filePrefix) {
                try? fm.removeItem(at: file)
            }
        }
    }

    /// Drops cached pages after [page] once page 1 has been refreshed, keeping page 1 intact.
    static func forgetPagesAfter(_ request: TrackingSectionRequest, page: Int) {
        let memPrefix = "\(request.requestKey)|"
        pages = pages.filter { key, _ in
            guard key.hasPrefix(memPrefix),
                  let storedPage = Int(key.dropFirst(memPrefix.count)) else { return true }
            return storedPage <= page
        }
        let filePrefix = "\(pageFilePrefix(for: request))p"
        ioQueue.async {
            let fm = FileManager.default
            guard let files = try? fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) else { return }
            for file in files {
                let name = file.deletingPathExtension().lastPathComponent
                guard name.hasPrefix(filePrefix),
                      let storedPage = Int(name.dropFirst(filePrefix.count)),
                      storedPage > page else { continue }
                try? fm.removeItem(at: file)
            }
        }
    }

    // MARK: List cache (bookTrends / bookReleases)

    static func bookTrendsKey(service: Int, mediaKind: String, endpoint: String) -> String {
        ["bookTrends", String(service), mediaKind, endpoint].joined(separator: "|")
    }

    static func bookReleasesKey(service: Int, mediaKind: String, date: String, endpoint: String) -> String {
        ["bookReleases", String(service), mediaKind, date, endpoint].joined(separator: "|")
    }

    /// A list already in memory; never touches the disk.
    static func memoryCachedList(key: String, freshness: TimeInterval, now: Date = Date()) -> CachedList? {
        guard let entry = lists[key] else { return nil }
        return CachedList(entry: entry, isFresh: now.timeIntervalSince(entry.loadedAt) < freshness)
    }

    /// A list from memory, else from disk, read and decoded off the main actor.
    static func cachedList(key: String, freshness: TimeInterval, now: Date = Date()) async -> CachedList? {
        if let hit = memoryCachedList(key: key, freshness: freshness, now: now) { return hit }
        let task: Task<ListEntry?, Never>
        if let running = listReads[key] {
            task = running
        } else {
            let url = listFileURL(for: key)
            task = Task { await readList(at: url, key: key) }
            listReads[key] = task
        }
        let read = await task.value
        if listReads[key] == task { listReads[key] = nil }
        if let entry = lists[key] ?? read {
            if lists[key] == nil { lists[key] = entry }
            return CachedList(entry: entry, isFresh: Date().timeIntervalSince(entry.loadedAt) < freshness)
        }
        return nil
    }

    @discardableResult
    static func storeList(_ items: [IosTrackingItem], key: String, loadedAt: Date = Date()) -> ListEntry {
        let entry = ListEntry(items: items, loadedAt: loadedAt)
        lists[key] = entry
        writeRecord(key: key, loadedAt: loadedAt, to: listFileURL(for: key)) {
            IosTrackingDiscovery.shared.encodeItems(items: items)
        }
        return entry
    }

    static func forgetList(key: String) {
        lists.removeValue(forKey: key)
        removeFile(at: listFileURL(for: key))
    }

    /// Removes all cached entries from memory and disk (used by UI test resets).
    static func clearAll() {
        pages.removeAll()
        lists.removeAll()
        writesSincePrune = 0
        ioQueue.sync {
            try? FileManager.default.removeItem(at: directory)
        }
    }

    // MARK: Disk I/O

    nonisolated private static func sha256Hex(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    nonisolated private static func pageFilePrefix(for request: TrackingSectionRequest) -> String {
        "page_\(sha256Hex(request.requestKey))_"
    }

    nonisolated private static func pageFileURL(for request: TrackingSectionRequest, page: Int) -> URL {
        directory.appendingPathComponent("\(pageFilePrefix(for: request))p\(page).json")
    }

    nonisolated private static func listFileURL(for key: String) -> URL {
        directory.appendingPathComponent("list_\(sha256Hex(key)).json")
    }

    /// Reads one record on the IO queue without blocking the caller's thread; the queue keeps reads ordered after
    /// earlier writes and removals of the same file.
    nonisolated private static func readRecord(at url: URL, expectedKey: String) async -> TrackingDiscoveryDiskRecord? {
        await withCheckedContinuation { continuation in
            ioQueue.async {
                guard let data = try? Data(contentsOf: url) else { return continuation.resume(returning: nil) }
                guard let record = try? JSONDecoder().decode(TrackingDiscoveryDiskRecord.self, from: data),
                      record.key == expectedKey else {
                    try? FileManager.default.removeItem(at: url)
                    return continuation.resume(returning: nil)
                }
                continuation.resume(returning: record)
            }
        }
    }

    /// Nonisolated, so the Kotlin decoding of the payload runs on the cooperative pool, not the main actor.
    nonisolated private static func readPage(at url: URL, key: String, mediaKind: String) async -> Entry? {
        guard let record = await readRecord(at: url, expectedKey: key) else { return nil }
        guard let decoded = IosTrackingDiscovery.shared.decodePage(json: record.payload) else {
            removeFile(at: url)
            return nil
        }
        return Entry(items: decoded.items.filter { $0.mediaKind == mediaKind }, hasMore: decoded.hasMore,
                     loadedAt: Date(timeIntervalSince1970: record.loadedAt))
    }

    nonisolated private static func readList(at url: URL, key: String) async -> ListEntry? {
        guard let record = await readRecord(at: url, expectedKey: key) else { return nil }
        guard let items = IosTrackingDiscovery.shared.decodeItems(json: record.payload) else {
            removeFile(at: url)
            return nil
        }
        return ListEntry(items: items, loadedAt: Date(timeIntervalSince1970: record.loadedAt))
    }

    /// Encodes [payload] (Kotlin JSON) and writes the record on the IO queue, off the main actor.
    private static func writeRecord(key: String, loadedAt: Date, to url: URL,
                                    payload: @escaping @Sendable () -> String) {
        writesSincePrune += 1
        let shouldPrune = writesSincePrune == 1 || writesSincePrune >= pruneInterval
        if shouldPrune { writesSincePrune = 0 }
        let stamp = loadedAt.timeIntervalSince1970
        ioQueue.async {
            let record = TrackingDiscoveryDiskRecord(key: key, loadedAt: stamp, payload: payload())
            guard let data = try? JSONEncoder().encode(record) else { return }
            let fm = FileManager.default
            try? fm.createDirectory(at: directory, withIntermediateDirectories: true)
            try? data.write(to: url, options: .atomic)
            if shouldPrune { pruneDiskLocked() }
        }
    }

    nonisolated private static func removeFile(at url: URL) {
        ioQueue.async {
            try? FileManager.default.removeItem(at: url)
        }
    }

    nonisolated private static func pruneDiskLocked() {
        let fm = FileManager.default
        let keys: [URLResourceKey] = [.contentModificationDateKey]
        guard let files = try? fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: keys,
                                                      options: .skipsHiddenFiles) else { return }
        let cutoff = Date().addingTimeInterval(-maxDiskAge)
        var kept: [(url: URL, modified: Date)] = []
        for file in files {
            let modified = (try? file.resourceValues(forKeys: Set(keys)).contentModificationDate) ?? .distantPast
            if modified < cutoff {
                try? fm.removeItem(at: file)
            } else {
                kept.append((file, modified))
            }
        }
        guard kept.count > maxDiskEntries else { return }
        kept.sort { $0.modified < $1.modified }
        for entry in kept.prefix(kept.count - maxDiskEntries) {
            try? fm.removeItem(at: entry.url)
        }
    }
}

/// The reader's last section and option choices, per site and media kind.
private struct TrackingDiscoveryMemory: DynamicProperty {
    @AppStorage("tracking.discovery.sections") private var sections = ""
    @AppStorage("tracking.discovery.options") private var options = ""

    func section(service: Int, kind: String) -> String? { decode(sections)["\(service)|\(kind)"] }

    func remember(section: String, service: Int, kind: String) {
        var values = decode(sections)
        values["\(service)|\(kind)"] = section
        sections = encode(values)
    }

    func option(service: Int, kind: String, section: String) -> String? {
        decode(options)["\(service)|\(kind)|\(section)"]
    }

    func remember(option: String?, service: Int, kind: String, section: String) {
        var values = decode(options)
        values["\(service)|\(kind)|\(section)"] = option
        options = encode(values)
    }

    private func decode(_ text: String) -> [String: String] {
        guard let data = text.data(using: .utf8),
              let values = try? JSONDecoder().decode([String: String].self, from: data) else { return [:] }
        return values
    }

    private func encode(_ values: [String: String]) -> String {
        guard let data = try? JSONEncoder().encode(values) else { return "" }
        return String(decoding: data, as: UTF8.self)
    }
}

/// A tracking site's native discovery sections for one media kind: the section bar, the control the selected section
/// asks for (a day, a season or one of its options), what the section ranks, and its works page by page.
struct TrackingDiscoveryView: View {
    let mediaKind: String
    private let initialService: Int
    private let initialSection: String?
    private let initialDate: Date?
    private let initialSeason: String?
    private let initialOption: String?

    @Environment(LibraryModel.self) private var library
    @AppStorage("tracker_title_language") private var trackerTitleLanguage = "default"
    @AppStorage("tracking.bangumi.apiBase") private var bangumiApiBase = "https://api.bgm.tv"
    @AppStorage("browse.home.tmdbAnime") private var tmdbAnime = false
    // The display mode of the former website charts page, kept so the reader's choice carries over.
    @AppStorage("listMode.websiteRecommendations") private var mode = ContentListMode.grid
    @AppStorage("list.gridSize.websiteRecommendations") private var gridSize = ContentGridSize.legacyDefault
    private var preferences = BrowseTrackingPreferences()
    private var memory = TrackingDiscoveryMemory()

    @State private var serviceOverride: Int?
    @State private var sectionOverride: String?
    @State private var simklCategoryOverride: String?
    @State private var tmdbModeOverride: String?
    @State private var day: Date?
    @State private var seasons: [String: String] = [:]
    @State private var options: [String: String] = [:]
    @State private var today = Date()
    @State private var feeds: [TrackingSectionRequest: Feed] = [:]
    @State private var openedWork: TrackingPreviewSelection?

    private struct Feed {
        var items: [IosTrackingItem] = []
        var page = 0
        var hasMore = true
        var loading = false
        var error: String?
        /// The newest load of this request; an older one finishing late is dropped.
        var token: UUID?
        /// Pages in a row that added no works (filtered away); scrolling stops fetching on its own after a few.
        var emptyPages = 0
    }

    /// Filtered-empty pages fetched without a tap before “加载更多” waits for the reader.
    private static let automaticEmptyPages = 3

    /// Opened from the browse home's “全部” or a genre card: the site, the section, and any day, season or option.
    init(service: Int, mediaKind: String, sectionId: String? = nil, date: Date? = nil, season: String? = nil,
         option: String? = nil) {
        initialService = service
        self.mediaKind = mediaKind
        initialSection = sectionId
        initialDate = date
        initialSeason = season
        initialOption = option
    }

    /// Opens a work as a details page (`SourceDetailsView(trackingItem:)`), pushed on this page's navigation stack.
    private func onPreview(_ item: IosTrackingItem) {
        guard let tracking else { return }
        openedWork = TrackingPreviewSelection(item: item, tracking: tracking)
    }

    // MARK: Selection

    private var tracking: IosTracking? { library.library?.tracking }
    private var sites: [IosTrackingSite] { (tracking?.sites ?? []).filter { $0.supportsDiscovery(mediaKind: mediaKind) } }
    private var service: Int { serviceOverride ?? initialService }
    private var siteTitle: String { sites.first { Int($0.id) == service }?.title ?? "" }

    private var allSections: [IosTrackingDiscoverySection] {
        IosTrackingDiscovery.shared.sections(service: Int32(service), mediaKind: mediaKind)
    }

    private var activeSimklCategory: String {
        if let simklCategoryOverride { return simklCategoryOverride }
        if serviceOverride == nil, let initialSection,
           let matched = allSections.first(where: { $0.id == initialSection })?.simklType {
            return matched
        }
        return "anime"
    }

    private var activeTmdbMode: String {
        if let tmdbModeOverride { return tmdbModeOverride }
        if serviceOverride == nil, let initialSection,
           let matched = allSections.first(where: { $0.id == initialSection })?.tmdbMode {
            return matched
        }
        return tmdbAnime ? "anime" : "live"
    }

    private var sections: [IosTrackingDiscoverySection] {
        let all = allSections
        if service == 7 {
            let filtered = all.filter { $0.simklType == activeSimklCategory }
            return filtered.isEmpty ? all : filtered
        }
        if service == 9 {
            let mode = activeTmdbMode
            let filtered = all.filter { $0.tmdbMode == nil || $0.tmdbMode == mode }
            return filtered.isEmpty ? all : filtered
        }
        return all
    }

    private var supportsCommunitySection: Bool {
        tracking?.supportsCommunity(service: Int32(service), mediaKind: mediaKind) == true
    }

    private var isCommunitySelected: Bool {
        guard supportsCommunitySection else { return false }
        let wanted = sectionOverride ?? (serviceOverride == nil ? initialSection : nil)
            ?? memory.section(service: service, kind: mediaKind)
        return wanted == TrackingCommunitySectionId
    }

    private var section: IosTrackingDiscoverySection? {
        if isCommunitySelected { return nil }
        let all = sections
        // The home's section applies to the site it was opened for; another site falls back to its remembered one.
        let wanted = sectionOverride ?? (serviceOverride == nil ? initialSection : nil)
            ?? memory.section(service: service, kind: mediaKind)
        return all.first { $0.id == wanted } ?? all.first
    }

    private var selectedDay: Date { day ?? initialDate ?? today }

    private func season(of section: IosTrackingDiscoverySection) -> String {
        if let value = seasons[section.id] { return value }
        if section.id == initialSection && serviceOverride == nil, let initialSeason { return initialSeason }
        return TrackingSeasons.initial(for: section, today: today)
    }

    private func option(of section: IosTrackingDiscoverySection) -> String? {
        let fallback = section.id == initialSection && serviceOverride == nil ? initialOption : nil
        let value = options[section.id] ?? fallback ?? memory.option(service: service, kind: mediaKind, section: section.id)
        return section.options.contains { $0.value == value } ? value : nil
    }

    /// Whether the section has every value it needs: genre, status and format sections need a chosen option.
    private func isReady(_ section: IosTrackingDiscoverySection) -> Bool {
        !["GENRE", "STATUS", "FORMAT"].contains(section.parameter) || option(of: section) != nil
    }

    private var request: TrackingSectionRequest? {
        guard let section, isReady(section) else { return nil }
        // A window counted back from a day cannot end in the future, even after a calendar picked one.
        let day = section.isSchedule ? selectedDay : min(selectedDay, today)
        return TrackingSectionRequest(section: section, mediaKind: mediaKind, day: day, today: today,
                                      season: section.parameter == "SEASON" ? season(of: section) : nil,
                                      option: option(of: section), endpoint: bangumiApiBase,
                                      titleLocale: ["system", "en", "zh"].contains(trackerTitleLanguage)
                                        ? trackerTitleLanguage + ":" + (Bundle.main.preferredLocalizations.first ?? "") : "")
    }

    // MARK: Body

    var body: some View {
        let all = sections
        let section = self.section
        let communityActive = isCommunitySelected
        let request = self.request
        let feed = request.flatMap { feeds[$0] }
        ScrollView {
            VStack(alignment: .leading, spacing: AppSpacing.item) {
                if service == 7 {
                    Picker("SIMKL 分类", selection: Binding(
                        get: { activeSimklCategory },
                        set: { simklCategoryOverride = $0 }
                    )) {
                        Text("动画").tag("anime")
                        Text("剧集").tag("tv")
                        Text("电影").tag("movies")
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal)
                    .accessibilityIdentifier("discovery.simkl.category")
                }
                if service == 9 {
                    Picker("TMDB 内容", selection: Binding(
                        get: { activeTmdbMode },
                        set: {
                            tmdbModeOverride = $0
                            tmdbAnime = ($0 == "anime")
                        }
                    )) {
                        Text("影视剧集").tag("live")
                        Text("动画").tag("anime")
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal)
                    .accessibilityIdentifier("discovery.tmdb.mode")
                }
                sectionBar(all, selectedId: communityActive ? TrackingCommunitySectionId : section?.id)
                if communityActive, let tracking {
                    TrackingCommunityFeedView(
                        service: service,
                        mediaKind: mediaKind,
                        site: sites.first { Int($0.id) == service },
                        tracking: tracking,
                        accountsModel: library.trackingAccounts,
                        onOpenWork: onPreview
                    )
                } else if let section {
                    controls(section)
                    header(section)
                    results(section: section, request: request, feed: feed)
                } else if tracking != nil {
                    ContentUnavailableView("此网站没有该类型的分区", systemImage: "chart.bar")
                }
            }
            .padding(.vertical)
        }
        .navigationTitle(siteTitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                ContentListModeMenu(mode: $mode, gridSize: $gridSize, modes: [.list, .grid, .movieGrid])
                optionsMenu(request: request, loading: feed?.loading == true)
            }
        }
        .refreshable { if let request { await load(request, page: 1, force: true) } }
        .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged)) { _ in today = Date() }
        .task(id: request) {
            guard let request, feeds[request]?.page ?? 0 == 0 else { return }
            await load(request, page: 1, force: false)
        }
        .navigationDestination(item: $openedWork) { selection in
            SourceDetailsView(trackingItem: selection.item, tracking: selection.tracking)
        }
    }

    // MARK: Sections and controls

    private func sectionBar(_ all: [IosTrackingDiscoverySection], selectedId: String?) -> some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(all, id: \.id) { item in
                        let selected = item.id == selectedId
                        Button {
                            sectionOverride = item.id
                            memory.remember(section: item.id, service: service, kind: mediaKind)
                        } label: {
                            DiscoveryChip(title: item.title, selected: selected)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                        .accessibilityIdentifier("discovery.section.\(item.id)")
                        .id(item.id)
                    }
                    if supportsCommunitySection {
                        let selected = selectedId == TrackingCommunitySectionId
                        Button {
                            sectionOverride = TrackingCommunitySectionId
                            memory.remember(section: TrackingCommunitySectionId, service: service, kind: mediaKind)
                        } label: {
                            DiscoveryChip(title: String(localized: "社区 · 评论与文章"), selected: selected)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                        .accessibilityIdentifier("discovery.section.community")
                        .id(TrackingCommunitySectionId)
                    }
                }
                .padding(.horizontal)
            }
            .onAppear { if let selectedId { proxy.scrollTo(selectedId, anchor: .center) } }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("分区")
    }

    @ViewBuilder
    private func controls(_ section: IosTrackingDiscoverySection) -> some View {
        switch section.parameter {
        case "DATE":
            if section.isSchedule { scheduleDays } else { windowDate }
        case "SEASON":
            seasonStepper(section)
        case "GENRE", "STATUS", "FORMAT":
            optionChips(section)
        default:
            EmptyView()
        }
    }

    /// A release calendar: today and the next six days, plus a day the home opened beyond them.
    private var scheduleDays: some View {
        let upcoming = TrackingScheduleWindow.upcoming(from: today)
        let selected = TrackingScheduleWindow(day: selectedDay).date
        let days = upcoming.contains(selected) ? upcoming : ([selected] + upcoming).sorted()
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(days, id: \.self) { date in
                    let isSelected = date == selected
                    let isToday = Calendar.current.isDate(date, inSameDayAs: today)
                    Button { day = date } label: {
                        DiscoveryChip(title: isToday ? String(localized: "今天")
                                          : date.formatted(.dateTime.month().day().weekday(.abbreviated)),
                                      selected: isSelected)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(date.formatted(.dateTime.month().day().weekday(.wide)))
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                    .accessibilityIdentifier("discovery.day.\(TrackingLocalDate.string(date))")
                }
            }
            .padding(.horizontal)
        }
    }

    /// A window counted back from a day (the past 30 days, a release month): any day up to today.
    private var windowDate: some View {
        DatePicker("截止日期", selection: Binding(get: { min(selectedDay, today) }, set: { day = $0 }),
                   in: ...today, displayedComponents: .date)
            .font(.subheadline)
            .padding(.horizontal)
            .accessibilityIdentifier("discovery.date")
    }

    private func seasonStepper(_ section: IosTrackingDiscoverySection) -> some View {
        let current = season(of: section)
        let latest = TrackingSeasons.latest(for: section, today: today)
        let canAdvance = TrackingSeasons.ordinal(current) < TrackingSeasons.ordinal(latest)
        return HStack(spacing: 4) {
            Button {
                seasons[section.id] = IosTrackingDiscovery.shared.previousSeason(season: current)
            } label: {
                Label("上一季", systemImage: "chevron.left").labelStyle(.iconOnly).frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityIdentifier("discovery.season.previous")
            Text(IosTrackingDiscovery.shared.seasonTitle(season: current))
                .font(.headline.monospacedDigit())
                .frame(minWidth: 110)
                .accessibilityIdentifier("discovery.season")
            Button {
                seasons[section.id] = IosTrackingDiscovery.shared.nextSeason(season: current)
            } label: {
                Label("下一季", systemImage: "chevron.right").labelStyle(.iconOnly).frame(minWidth: 44, minHeight: 44)
            }
            .disabled(!canAdvance)
            .accessibilityIdentifier("discovery.season.next")
            Spacer()
        }
        .padding(.horizontal, 8)
    }

    private func optionChips(_ section: IosTrackingDiscoverySection) -> some View {
        let chosen = option(of: section)
        return ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(section.options, id: \.value) { item in
                        let selected = item.value == chosen
                        Button {
                            options[section.id] = item.value
                            memory.remember(option: item.value, service: service, kind: mediaKind, section: section.id)
                        } label: {
                            DiscoveryChip(title: item.title, selected: selected)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                        .accessibilityIdentifier("discovery.option.\(item.value)")
                        .id(item.value)
                    }
                }
                .padding(.horizontal)
            }
            .onAppear { if let chosen { proxy.scrollTo(chosen, anchor: .center) } }
        }
    }

    /// The site and section, and the note saying what the section actually ranks.
    private func header(_ section: IosTrackingDiscoverySection) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline) {
                Text(section.isAllTime ? String(localized: "\(siteTitle) · 全时期") : siteTitle)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Spacer()
                NavigationLink {
                    // Search, bindings and accounts stay on the tracking sites page.
                    TrackingSitesView(initialMediaKind: mediaKind, initialService: service,
                                      initialCategory: section.id,
                                      initialDate: section.isSchedule ? selectedDay : nil, followsSpace: true)
                } label: { Label("追踪网站", systemImage: "chevron.right") }
                    .font(.subheadline)
                    .accessibilityIdentifier("sources.tracking")
            }
            if let note = section.note, !note.isEmpty {
                Label(note, systemImage: "info.circle")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("discovery.note")
            }
        }
        .padding(.horizontal)
    }

    private func optionsMenu(request: TrackingSectionRequest?, loading: Bool) -> some View {
        Menu {
            Button {
                if let request { Task { await load(request, page: 1, force: true) } }
            } label: {
                Label("刷新", systemImage: "arrow.clockwise")
            }
            .disabled(request == nil || loading)
            .accessibilityIdentifier("discovery.refresh")
            if sites.count > 1 {
                Divider()
                Picker("追踪网站", selection: Binding(get: { service }, set: { value in
                    serviceOverride = value
                    sectionOverride = nil
                    preferences.select(value, for: mediaKind)
                })) {
                    ForEach(sites, id: \.id) { Text($0.title).tag(Int($0.id)) }
                }
                .pickerStyle(.menu)
            }
        } label: {
            Label("分区选项", systemImage: "ellipsis").labelStyle(.iconOnly)
                .frame(minWidth: 32, minHeight: 32).contentShape(Rectangle())
        }
        .accessibilityIdentifier("discovery.menu")
    }

    // MARK: Results

    @ViewBuilder
    private func results(section: IosTrackingDiscoverySection, request: TrackingSectionRequest?, feed: Feed?) -> some View {
        if let request {
            let items = feed?.items ?? []
            Group {
                if items.isEmpty && (feed == nil || feed?.loading == true) {
                    ProgressView("正在读取…").frame(maxWidth: .infinity, minHeight: 160)
                } else if items.isEmpty, let error = feed?.error {
                    failure(error, request: request, page: 1)
                } else if items.isEmpty && feed?.hasMore != true {
                    ContentUnavailableView("此分区暂无作品", systemImage: "chart.bar")
                } else {
                    works(items)
                    footer(request: request, feed: feed ?? Feed())
                }
            }
            .padding(.horizontal)
        } else {
            ContentUnavailableView(String(localized: "请选择\(section.title)"), systemImage: "line.3.horizontal.decrease",
                                   description: Text("选择上方的一项后显示作品"))
        }
    }

    @ViewBuilder
    private func works(_ items: [IosTrackingItem]) -> some View {
        if mode.isGrid {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: mode.targetWidth(scale: gridSize / 100)),
                                         spacing: AppSpacing.item, alignment: .top)], spacing: 16) {
                ForEach(items, id: \.key) { item in
                    Button { onPreview(item) } label: { DiscoveryPoster(item: item, mode: mode, siteTitle: siteTitle) }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("tracking.preview.\(item.remoteId)")
                }
            }
        } else {
            LazyVStack(alignment: .leading, spacing: 10) {
                ForEach(items, id: \.key) { item in
                    Button { onPreview(item) } label: { TrackingItemRow(item: item) }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("tracking.preview.\(item.remoteId)")
                }
            }
        }
    }

    /// The next page follows the site's own page, so a page emptied by filtering does not end the list.
    @ViewBuilder
    private func footer(request: TrackingSectionRequest, feed: Feed) -> some View {
        if feed.loading {
            ProgressView().frame(maxWidth: .infinity, minHeight: 44)
        } else if let error = feed.error {
            failure(error, request: request, page: feed.page + 1)
        } else if feed.hasMore {
            Button("加载更多") { Task { await load(request, page: feed.page + 1, force: false) } }
                .frame(maxWidth: .infinity, minHeight: 44)
                .accessibilityIdentifier("discovery.loadMore")
                .onAppear {
                    guard feed.emptyPages < Self.automaticEmptyPages else { return }
                    Task { await load(request, page: feed.page + 1, force: false) }
                }
        }
    }

    private func failure(_ error: String, request: TrackingSectionRequest, page: Int) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)
            Spacer()
            Button("重试") { Task { await load(request, page: page, force: true) } }.font(.footnote)
        }
        .accessibilityIdentifier("discovery.error")
    }

    // MARK: Loading

    /// Loads [page] of the request into its own slot: switching sections never discards another section's pages or
    /// error, and a section that failed does not keep the others from loading. Stale cached pages are displayed
    /// immediately while page 1 silently revalidates in the background.
    @MainActor private func load(_ request: TrackingSectionRequest, page: Int, force: Bool) async {
        guard let tracking else { return }
        var feed = feeds[request] ?? Feed()
        if page > 1 && (feed.loading || !feed.hasMore || page != feed.page + 1) { return }
        var silentRevalidate = false
        if page == 1 && !force {
            // Pages this exact query loaded earlier (in memory or on disk), shown immediately. Disk pages are read
            // and decoded off the main actor.
            var restored = Feed()
            var allFresh = true
            var keys = Set<String>()
            while let cached = await TrackingDiscoveryCache.cached(request, page: restored.page + 1) {
                restored.items += cached.entry.items.filter { keys.insert($0.key).inserted }
                restored.page += 1
                restored.hasMore = cached.entry.hasMore
                if !cached.isFresh { allFresh = false }
                if !cached.entry.hasMore { break }
            }
            // A refresh or another restore of this query moved on while the files were read.
            if Task.isCancelled { return }
            if let current = feeds[request], current.loading || current.page > 0 { return }
            if restored.page > 0 {
                if allFresh {
                    feeds[request] = restored
                    return
                }
                feed = restored
                silentRevalidate = true
            }
        } else if page > 1 && !force, let cached = await TrackingDiscoveryCache.cached(request, page: page),
                  cached.isFresh {
            // Re-check against the feed as it is now: another "load more" may have taken this page meanwhile.
            feed = feeds[request] ?? Feed()
            guard !feed.loading, feed.hasMore, page == feed.page + 1 else { return }
            let before = feed.items.count
            var keys = Set(feed.items.map(\.key))
            feed.items += cached.entry.items.filter { keys.insert($0.key).inserted }
            feed.emptyPages = feed.items.count > before ? 0 : feed.emptyPages + 1
            feed.page = page
            feed.hasMore = cached.entry.hasMore
            feed.loading = false
            feed.error = nil
            feeds[request] = feed
            return
        }
        if page > 1 && !force {
            // The cache check above may have suspended; only one load of the next page goes to the site.
            feed = feeds[request] ?? Feed()
            guard !feed.loading, feed.hasMore, page == feed.page + 1 else { return }
        }
        let token = UUID()
        feed.loading = !silentRevalidate
        feed.error = nil
        feed.token = token
        feeds[request] = feed
        do {
            let entry = try await TrackingDiscoveryCache.load(tracking, request, page: page)
            guard var current = feeds[request], current.token == token else { return }
            let before = page == 1 ? 0 : current.items.count
            if page == 1 {
                TrackingDiscoveryCache.forgetPagesAfter(request, page: 1)
                current.items = entry.items
            } else {
                var keys = Set(current.items.map(\.key))
                current.items += entry.items.filter { keys.insert($0.key).inserted }
            }
            current.emptyPages = current.items.count > before ? 0 : current.emptyPages + 1
            current.page = page
            current.hasMore = entry.hasMore
            current.loading = false
            current.error = nil
            feeds[request] = current
        } catch {
            guard var current = feeds[request], current.token == token else { return }
            current.loading = false
            if !silentRevalidate {
                current.error = Task.isCancelled ? nil : error.localizedDescription
            }
            feeds[request] = current
        }
    }
}

// MARK: - Parts

private struct DiscoveryChip: View {
    let title: String
    let selected: Bool

    var body: some View {
        Text(title)
            .font(.subheadline.weight(selected ? .semibold : .regular))
            .lineLimit(1)
            .padding(.horizontal, 12)
            .frame(minHeight: 34)
            .foregroundStyle(selected ? Color(uiColor: .systemBackground) : .primary)
            .background(Capsule().fill(selected ? AnyShapeStyle(.primary) : AnyShapeStyle(.quaternary)))
            .contentShape(Capsule())
    }
}

private struct DiscoveryPoster: View {
    let item: IosTrackingItem
    let mode: ContentListMode
    let siteTitle: String

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
        VStack(alignment: .leading, spacing: 6) {
            Color.clear.aspectRatio(mode.isMovie ? 16.0 / 9 : 2.0 / 3, contentMode: .fit)
                .overlay {
                    TrackingCoverImage(urlString: item.coverUrl) {
                        Rectangle().fill(.quaternary).overlay { Image(systemName: "book.closed") }
                    }
                }
                .clipShape(shape)
                .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
                .background {
                    shape.fill(Color(uiColor: .secondarySystemBackground))
                        .shadow(color: .black.opacity(0.12), radius: 2.5, y: 1)
                }
            Text(item.title)
                .font(.footnote.weight(.semibold))
                .lineLimit(2, reservesSpace: true)
            if !mode.hasTitleOverlay {
                Text(subtitle).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var subtitle: String {
        if let date = item.releaseDate.flatMap(TrackingLocalDate.date) {
            return String(localized: "\(date.formatted(.dateTime.month().day())) 发售")
        }
        if let score = item.score { return String(format: "★ %.1f", score.floatValue / item.scoreMax * 10) }
        return siteTitle
    }
}
