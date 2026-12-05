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

    /// The request of [section] for [day] (dated sections) or today, the [season] of a season section (its initial one
    /// when nil) and the chosen [option] of a genre, status or format section.
    init(section: IosTrackingDiscoverySection, mediaKind: String, day: Date, today: Date, season: String?,
         option: String?, endpoint: String) {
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
    }

    func query(page: Int) -> IosTrackingQuery {
        IosTrackingQuery(sectionId: sectionId, page: Int32(page), date: date, dayStart: dayStart, dayEnd: dayEnd,
                         weekday: Int32(weekday), season: season, genre: genre, status: status, format: format)
    }

    func cacheKey(page: Int) -> String {
        [String(service), mediaKind, sectionId, date, "\(dayStart)-\(dayEnd)", String(weekday), season ?? "",
         genre ?? "", status ?? "", format ?? "", endpoint, String(page)].joined(separator: "|")
    }
}

/// Loaded section pages by their full query, shared by the browse home and the discovery page, so “全部” opens on the
/// page the home already loaded and returning to a section does not ask the site again.
@MainActor enum TrackingDiscoveryCache {
    struct Entry {
        let items: [IosTrackingItem]
        let hasMore: Bool
        let loadedAt: Date
    }

    /// How long a loaded page is shown again without asking the site; refreshing always asks.
    static let freshness: TimeInterval = 15 * 60
    static var pages: [String: Entry] = [:]

    static func fresh(_ request: TrackingSectionRequest, page: Int) -> Entry? {
        guard let entry = pages[request.cacheKey(page: page)],
              Date().timeIntervalSince(entry.loadedAt) < freshness else { return nil }
        return entry
    }

    /// One page from the site, kept in the cache; only works of the requested kind are returned.
    static func load(_ tracking: IosTracking, _ request: TrackingSectionRequest, page: Int) async throws -> Entry {
        let result = try await tracking.sectionPage(service: Int32(request.service), mediaKind: request.mediaKind,
                                                    query: request.query(page: page))
        let entry = Entry(items: result.items.filter { $0.mediaKind == request.mediaKind }, hasMore: result.hasMore,
                          loadedAt: Date())
        pages[request.cacheKey(page: page)] = entry
        return entry
    }

    /// Forgets every page of the request, so a refresh starts over from the site.
    static func forget(_ request: TrackingSectionRequest) {
        let prefix = request.cacheKey(page: 0).dropLast()
        pages = pages.filter { !$0.key.hasPrefix(prefix) }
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
    let onPreview: (IosTrackingItem) -> Void
    private let initialService: Int
    private let initialSection: String?
    private let initialDate: Date?
    private let initialSeason: String?

    @EnvironmentObject private var library: LibraryModel
    @AppStorage("tracking.bangumi.apiBase") private var bangumiApiBase = "https://api.bgm.tv"
    // The display mode of the former website charts page, kept so the reader's choice carries over.
    @AppStorage("listMode.websiteRecommendations") private var mode = ContentListMode.grid
    @AppStorage("list.gridSize.websiteRecommendations") private var gridSize = ContentGridSize.legacyDefault
    private var preferences = BrowseTrackingPreferences()
    private var memory = TrackingDiscoveryMemory()

    @State private var serviceOverride: Int?
    @State private var sectionOverride: String?
    @State private var day: Date?
    @State private var seasons: [String: String] = [:]
    @State private var options: [String: String] = [:]
    @State private var today = Date()
    @State private var feeds: [TrackingSectionRequest: Feed] = [:]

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

    /// Opened from the browse home's “全部”: the site, the section and the day or season the home showed.
    init(service: Int, mediaKind: String, sectionId: String? = nil, date: Date? = nil, season: String? = nil,
         onPreview: @escaping (IosTrackingItem) -> Void) {
        initialService = service
        self.mediaKind = mediaKind
        initialSection = sectionId
        initialDate = date
        initialSeason = season
        self.onPreview = onPreview
    }

    // MARK: Selection

    private var tracking: IosTracking? { library.library?.tracking }
    private var sites: [IosTrackingSite] { (tracking?.sites ?? []).filter { $0.supports(mediaKind: mediaKind) } }
    private var service: Int { serviceOverride ?? initialService }
    private var siteTitle: String { sites.first { Int($0.id) == service }?.title ?? "" }

    private var sections: [IosTrackingDiscoverySection] {
        IosTrackingDiscovery.shared.sections(service: Int32(service), mediaKind: mediaKind)
    }

    private var section: IosTrackingDiscoverySection? {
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
        let value = options[section.id] ?? memory.option(service: service, kind: mediaKind, section: section.id)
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
                                      option: option(of: section), endpoint: bangumiApiBase)
    }

    // MARK: Body

    var body: some View {
        let all = sections
        let section = self.section
        let request = self.request
        let feed = request.flatMap { feeds[$0] }
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                sectionBar(all, selectedId: section?.id)
                if let section {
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
        return ScrollView(.horizontal, showsIndicators: false) {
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
                }
            }
            .padding(.horizontal)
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
            LazyVGrid(columns: [GridItem(.adaptive(minimum: mode.targetWidth(scale: gridSize / 100)), spacing: 14,
                                         alignment: .top)], spacing: 16) {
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
    /// error, and a section that failed does not keep the others from loading.
    @MainActor private func load(_ request: TrackingSectionRequest, page: Int, force: Bool) async {
        guard let tracking else { return }
        var feed = feeds[request] ?? Feed()
        if page > 1 && (feed.loading || !feed.hasMore || page != feed.page + 1) { return }
        if page == 1 && !force {
            // Pages this exact query loaded a little earlier, here or on the home, shown as they were.
            var restored = Feed()
            while let entry = TrackingDiscoveryCache.fresh(request, page: restored.page + 1) {
                var keys = Set(restored.items.map(\.key))
                restored.items += entry.items.filter { keys.insert($0.key).inserted }
                restored.page += 1
                restored.hasMore = entry.hasMore
                if !entry.hasMore { break }
            }
            if restored.page > 0 { feeds[request] = restored; return }
        }
        if page == 1 && force { TrackingDiscoveryCache.forget(request) }
        let token = UUID()
        feed.loading = true
        feed.error = nil
        feed.token = token
        feeds[request] = feed
        do {
            let entry = try await TrackingDiscoveryCache.load(tracking, request, page: page)
            guard var current = feeds[request], current.token == token else { return }
            let before = page == 1 ? 0 : current.items.count
            if page == 1 {
                current.items = entry.items
            } else {
                var keys = Set(current.items.map(\.key))
                current.items += entry.items.filter { keys.insert($0.key).inserted }
            }
            current.emptyPages = current.items.count > before ? 0 : current.emptyPages + 1
            current.page = page
            current.hasMore = entry.hasMore
            current.loading = false
            feeds[request] = current
        } catch {
            guard var current = feeds[request], current.token == token else { return }
            current.loading = false
            current.error = error.localizedDescription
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
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        VStack(alignment: .leading, spacing: 6) {
            Color.clear.aspectRatio(mode.isMovie ? 16.0 / 9 : 2.0 / 3, contentMode: .fit)
                .overlay {
                    AsyncImage(url: item.coverUrl.flatMap(URL.init(string:))) { image in
                        image.resizable().scaledToFill()
                    } placeholder: {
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
