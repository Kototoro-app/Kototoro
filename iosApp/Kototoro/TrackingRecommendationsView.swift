import KototoroShared
import SwiftUI

/// Calendar-day windows use local midnight at each end, including DST and week/year boundaries.
struct TrackingScheduleWindow {
    let date: Date
    let endDate: Date
    let weekday: Int
    var start: Int64 { Int64(date.timeIntervalSince1970) }
    var end: Int64 { Int64(endDate.timeIntervalSince1970) }
    var cacheKey: String { "\(start)|\(end)" }

    init(weekday: Int, now: Date = Date(), calendar: Calendar = .current) {
        let today = Self(day: now, calendar: calendar)
        let offset = (1...7).contains(weekday) ? weekday - today.weekday : 0
        self.init(day: calendar.date(byAdding: .day, value: offset, to: today.date) ?? today.date,
                  calendar: calendar)
    }

    init(day: Date, calendar: Calendar = .current) {
        let interval = calendar.dateInterval(of: .day, for: day)
        date = interval?.start ?? calendar.startOfDay(for: day)
        endDate = interval?.end ?? date.addingTimeInterval(86400)
        weekday = (calendar.component(.weekday, from: date) + 5) % 7 + 1
    }

    static func upcoming(from today: Date, calendar: Calendar = .current) -> [Date] {
        let start = calendar.startOfDay(for: today)
        return (0..<7).compactMap { calendar.date(byAdding: .day, value: $0, to: start) }
    }
}

struct TrackingDateChoices: View {
    let today: Date
    let selected: Date

    var body: some View {
        let upcoming = TrackingScheduleWindow.upcoming(from: today)
        let days = upcoming.contains(selected) ? upcoming : ([selected] + upcoming).sorted()
        ForEach(days, id: \.self) { day in
            Text(day.formatted(.dateTime.month().day().weekday(.abbreviated))).tag(day)
        }
    }
}

/// Missing typed keys inherit a compatible legacy site before using the kind's default.
struct BrowseTrackingPreferences: DynamicProperty {
    @AppStorage("browse.tracking.site") private var legacy = 0
    @AppStorage("browse.tracking.site.VIDEO") private var video = 0
    @AppStorage("browse.tracking.site.MANGA") private var manga = 0
    @AppStorage("browse.tracking.site.NOVEL") private var novel = 0
    @AppStorage("browse.tracking.kind") var allKind = "VIDEO"

    func selected(for kind: String, among sites: [IosTrackingSite]) -> Int {
        let candidates = sites.filter { $0.supports(mediaKind: kind) }
        let saved = binding(for: kind).wrappedValue
        let fallback: Int32 = kind == "VIDEO" ? 5 : 2
        return Int(IosBrowseHome.shared.trackingSite(saved: Int32(exactly: saved) ?? 0, legacy: Int32(exactly: legacy) ?? 0,
                                                     fallback: fallback, candidates: candidates))
    }

    func selectAllKind(_ kind: String) {
        allKind = kind
    }

    func select(_ value: Int, for kind: String) {
        binding(for: kind).wrappedValue = value
    }

    func migrate(_ sites: [IosTrackingSite]) {
        guard !sites.isEmpty else { return }
        for kind in ["VIDEO", "MANGA", "NOVEL"] where binding(for: kind).wrappedValue == 0 {
            select(selected(for: kind, among: sites), for: kind)
        }
    }

    private func binding(for kind: String) -> Binding<Int> {
        switch kind {
        case "MANGA": $manga
        case "NOVEL": $novel
        default: $video
        }
    }
}

/// Loaded charts by selection, shared with the browse home page. Browse builds this view anew whenever its segment or the space changes, so a cache in
/// the view's own state lasted only until the reader looked at another segment and every return reloaded the chart.
@MainActor enum TrackingRecommendationsCache {
    static var entries: [String: (items: [IosTrackingItem], loadedAt: Date)] = [:]
}

/// Website charts in Browse, scoped to the current content space.
struct TrackingRecommendationsView: View {
    let spaceKind: String
    let onPreview: (IosTrackingItem) -> Void
    /// Opened from the browse home: the section and exact date shown there become this page's selection.
    var initialCategory: String? = nil
    var initialDate: Date? = nil
    @State private var categoryOverride: String?
    @EnvironmentObject private var library: LibraryModel
    private var preferences = BrowseTrackingPreferences()
    @AppStorage("browse.tracking.category") private var category = "calendar"
    @State private var date: Date?
    @State private var today = Date()
    @AppStorage("tracking.bangumi.apiBase") private var bangumiApiBase = "https://api.bgm.tv"
    @State private var items: [IosTrackingItem] = []
    @State private var loadedIdentity = ""
    @State private var loading = true
    @State private var error: String?
    @State private var request: UUID?
    @State private var requestIdentity = ""
    @State private var loadedAt = Date.distantPast

    init(spaceKind: String, onPreview: @escaping (IosTrackingItem) -> Void,
         initialCategory: String? = nil, initialDate: Date? = nil) {
        self.spaceKind = spaceKind
        self.onPreview = onPreview
        self.initialCategory = initialCategory
        self.initialDate = initialDate
    }

    private var mediaKind: String { spaceKind }
    private var sites: [IosTrackingSite] { library.library?.tracking.sites ?? [] }
    private var availableSites: [IosTrackingSite] { sites.filter { $0.supports(mediaKind: mediaKind) } }
    private var selectedSite: Int { preferences.selected(for: mediaKind, among: sites) }
    private var window: TrackingScheduleWindow {
        TrackingScheduleWindow(day: date ?? initialDate ?? today)
    }
    private var dateSelection: Binding<Date> {
        Binding(get: { window.date }, set: { date = $0 })
    }
    private var sections: [IosTrackingSection] {
        guard selectedSite != 0 else { return [] }
        return library.library?.tracking.recommendationSections(service: Int32(selectedSite), mediaKind: mediaKind) ?? []
    }
    private var selectedCategory: String {
        let wanted = categoryOverride ?? initialCategory ?? category
        return sections.contains { $0.id == wanted } ? wanted : "popular"
    }
    private var identity: String {
        let day = selectedCategory.hasPrefix("calendar") ? window.cacheKey : "all"
        return "\(selectedSite)|\(mediaKind)|\(selectedCategory)|\(day)|\(bangumiApiBase)|\(library.library != nil)"
    }
    private var visible: [IosTrackingItem] { loadedIdentity == identity ? items : [] }
    private var isLoadingSelection: Bool { requestIdentity != identity || loading }
    private var selectionError: String? { requestIdentity == identity ? error : nil }
    private var siteTitle: String { availableSites.first { Int($0.id) == selectedSite }?.title ?? "Bangumi" }
    private var categoryTitle: String {
        sections.first { $0.id == selectedCategory }?.title ?? String(localized: "热门作品")
    }

    @AppStorage("listMode.websiteRecommendations") private var mode = ContentListMode.grid
    @AppStorage("list.gridSize.websiteRecommendations") private var gridSize = ContentGridSize.legacyDefault

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("\(siteTitle) · \(selectionSubtitle)").font(.subheadline).foregroundStyle(.secondary)
                    Spacer()
                    NavigationLink {
                        TrackingSitesView(initialMediaKind: mediaKind, initialService: selectedSite,
                                          initialCategory: selectedCategory,
                                          initialDate: selectedCategory.hasPrefix("calendar") ? window.date : nil,
                                          followsSpace: true)
                    } label: { Label("追踪网站", systemImage: "chevron.right") }
                        .accessibilityIdentifier("sources.tracking")
                }
                if isLoadingSelection { ProgressView("正在读取网站推荐…") }
                if let error = selectionError { Label(error, systemImage: "exclamationmark.triangle").font(.footnote) }
                if visible.isEmpty && !isLoadingSelection && selectionError == nil {
                    ContentUnavailableView("此分区暂无作品", systemImage: "chart.bar")
                }
                if mode.isGrid {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: mode.targetWidth(scale: gridSize / 100)), spacing: 14, alignment: .top)],
                              spacing: 16) {
                        ForEach(visible, id: \.key) { item in
                            let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
                            Button { onPreview(item) } label: {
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
                                        Text(subtitle(item)).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                                    }
                                }.frame(maxWidth: .infinity, alignment: .leading)
                            }.buttonStyle(.plain).accessibilityIdentifier("tracking.preview.\(item.remoteId)")
                        }
                    }
                } else {
                    LazyVStack(alignment: .leading, spacing: 10) {
                        ForEach(visible, id: \.key) { item in
                            Button { onPreview(item) } label: { TrackingItemRow(item: item) }
                                .buttonStyle(.plain).accessibilityIdentifier("tracking.preview.\(item.remoteId)")
                        }
                    }
                }
            }.padding()
        }
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                ContentListModeMenu(mode: $mode, gridSize: $gridSize, modes: [.list, .grid, .movieGrid])
                selectionMenu
            }
        }
        .refreshable { await load(force: true) }
        .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged)) { _ in today = Date() }
        .task(id: identity) { await load() }
        .onDisappear { request = nil; loading = false }
    }

    private var selectionMenu: some View {
        Menu {
            Button { Task { await load(force: true) } } label: {
                Label("刷新推荐", systemImage: "arrow.clockwise")
            }
            .disabled(loading)
            .accessibilityIdentifier("recommendations.refresh")
            Divider()
            Picker("追踪网站", selection: Binding(get: { selectedSite }, set: { preferences.select($0, for: mediaKind) })) {
                ForEach(availableSites, id: \.id) { Text($0.title).tag(Int($0.id)) }
            }.pickerStyle(.menu)
            Picker("分区", selection: Binding(get: { selectedCategory }, set: { categoryOverride = $0; category = $0 })) {
                ForEach(sections, id: \.id) { Text($0.title).tag($0.id) }
            }.pickerStyle(.menu)
            if selectedCategory.hasPrefix("calendar") {
                Picker("放送日", selection: dateSelection) {
                    TrackingDateChoices(today: today, selected: window.date)
                }.pickerStyle(.menu)
            }
        } label: {
            Label("推荐选项", systemImage: "ellipsis").labelStyle(.iconOnly)
                .frame(minWidth: 32, minHeight: 32).contentShape(Rectangle())
        }.accessibilityIdentifier("recommendations.more")
    }

    private var selectionSubtitle: String {
        let title = selectedCategory.hasPrefix("calendar") ?
            "\(categoryTitle) · \(window.date.formatted(.dateTime.month().day().weekday(.abbreviated)))" : categoryTitle
        return title
    }

    /// How long a loaded chart is shown again without asking the site; pull to refresh always asks.
    private static let freshness: TimeInterval = 15 * 60

    static func weekdayTitle(_ day: Int) -> String {
        let names = [String(localized: "周一"), String(localized: "周二"), String(localized: "周三"),
                     String(localized: "周四"), String(localized: "周五"), String(localized: "周六"), String(localized: "周日")]
        return names[min(max(day, 1), 7) - 1]
    }

    private func subtitle(_ item: IosTrackingItem) -> String {
        if let score = item.score { return String(format: "★ %.1f", score.floatValue / item.scoreMax * 10) }
        return siteTitle
    }

    @MainActor private func load(force: Bool = false) async {
        let key = identity
        let token = UUID()
        request = token
        requestIdentity = key
        if !force && loadedIdentity == key && Date().timeIntervalSince(loadedAt) < Self.freshness {
            loading = false
            error = nil
            return
        }
        // A chart this selection loaded a little earlier, before the view was rebuilt: shown as it was.
        if !force, let cached = TrackingRecommendationsCache.entries[key],
           Date().timeIntervalSince(cached.loadedAt) < Self.freshness {
            items = cached.items
            loadedIdentity = key
            loadedAt = cached.loadedAt
            error = nil
            loading = false
            return
        }
        loading = true; error = nil
        defer { if request == token { loading = false } }
        guard let tracking = library.library?.tracking, selectedSite != 0 else { return }
        do {
            let result = try await requestItems(tracking: tracking)
            guard !Task.isCancelled, request == token, identity == key else { return }
            items = result
            loadedIdentity = key
            loadedAt = Date()
            TrackingRecommendationsCache.entries[key] = (result, loadedAt)
        } catch {
            guard !Task.isCancelled, request == token, identity == key else { return }
            self.error = error.localizedDescription
        }
    }

    @MainActor private func requestItems(tracking: IosTracking) async throws -> [IosTrackingItem] {
        let window = window
        let kind = mediaKind
        return try await tracking.recommendations(service: Int32(selectedSite), mediaKind: kind,
            category: selectedCategory, weekday: Int32(window.weekday), page: 1,
            dayStart: window.start, dayEnd: window.end).filter { $0.mediaKind == kind }
    }
}
