import Foundation
import KototoroShared
import SwiftUI

/// Capture the selected item and service once so parent refreshes do not replace an open preview's navigation.
struct TrackingPreviewSelection: Identifiable, Hashable {
    let item: IosTrackingItem
    let tracking: IosTracking
    var id: String { item.key }
    static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

/// The adapter owns eligibility. These labels describe linking, not chart or progress support.
enum TrackingCatalogFormat: String, CaseIterable {
    case manga = "MANGA", novel = "NOVEL", anime = "ANIME", filmTV = "FILM_TV"

    var title: String {
        switch self {
        case .manga: String(localized: "漫画")
        case .novel: String(localized: "小说")
        case .anime: String(localized: "动画")
        case .filmTV: String(localized: "tracking.catalog.filmTV", defaultValue: "影视")
        }
    }
}

extension IosTrackingSite {
    func catalogLabel(batchSearch: Bool = false) -> String {
        // SIMKL's generic batch endpoint searches anime; only the manual picker selects TV or movies.
        let formats = catalogTypes.compactMap { TrackingCatalogFormat(rawValue: $0) }
            .filter { !(batchSearch && id == 7 && $0 == .filmTV) }
        let labels = formats.map(\.title).joined(separator: " · ")
        return String(localized: "可关联：\(labels)")
    }
}

/// Only automatic discovery uses these preferences. Source keys are identifiers, not display names.
enum TrackingSuggestionPreferences {
    static let enabledKey = "tracking.suggestions.enabled"
    static let excludedKey = "tracking.suggestions.excludedSources"
    static let includedKey = "tracking.suggestions.includedSources"
    static let imageCollectionsKey = "tracking.suggestions.imageCollections"

    enum SourceOverride: String, CaseIterable, Identifiable {
        case inherited, enabled, disabled

        var id: Self { self }

        var title: LocalizedStringKey {
            switch self {
            case .inherited: "跟随默认"
            case .enabled: "为来源开启"
            case .disabled: "为来源关闭"
            }
        }

        var symbol: String {
            switch self {
            case .inherited: "arrow.uturn.backward"
            case .enabled: "checkmark.circle"
            case .disabled: "minus.circle"
            }
        }
    }

    static func excludedSources(in stored: String) -> [String: String] {
        (try? JSONDecoder().decode([String: String].self, from: Data(stored.utf8))) ?? [:]
    }

    static func encode(_ sources: [String: String]) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return (try? encoder.encode(sources)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
    }

    /// Prioritize explicit Off if both maps contain the source, e.g. after restoring preferences.
    static func sourceOverride(_ source: String, excluded: [String: String], included: [String: String]) -> SourceOverride {
        if excluded[source] != nil { return .disabled }
        if included[source] != nil { return .enabled }
        return .inherited
    }

    static func allows(enabled: Bool, policy: SourceOverride, sourceType: String, workType: String? = nil,
                       allowImageCollections: Bool) -> Bool {
        guard enabled, policy != .disabled else { return false }
        if policy == .enabled || allowImageCollections { return true }
        return !isImageCollection(sourceType) && !(workType.map(isImageCollection) ?? false)
    }

    private static func isImageCollection(_ contentType: String) -> Bool {
        let baseType = contentType.hasPrefix("HENTAI_") ? String(contentType.dropFirst("HENTAI_".count)) : contentType
        switch baseType {
        case "IMAGE_SET", "ARTIST_CG", "GAME_CG", "PHOTO": return true
        default: return false
        }
    }
}

struct TrackingSuggestionSettingsView: View {
    @AppStorage(TrackingSuggestionPreferences.enabledKey) private var enabled = true
    @AppStorage(TrackingSuggestionPreferences.imageCollectionsKey) private var allowImageCollections = false

    var body: some View {
        List {
            Section {
                Toggle("自动推荐追踪关联", isOn: $enabled)
                    .accessibilityIdentifier("tracking.suggestions.enabled")
            } footer: {
                Text("关闭后仍可手动搜索和关联，不影响已有的关联。")
            }
            Section {
                Toggle("为图集自动推荐", isOn: $allowImageCollections)
                    .accessibilityIdentifier(TrackingSuggestionPreferences.imageCollectionsKey)
            } footer: {
                Text("自动检索图集（含写真集）、画师 CG 和游戏 CG 的追踪关联。")
            }
            Section {
                NavigationLink {
                    TrackingSuggestionSourceSettingsView()
                } label: {
                    Label("按内容源设置自动推荐", systemImage: "line.3.horizontal.decrease.circle")
                }
                .accessibilityIdentifier("tracking.suggestions.sources")
            } footer: {
                Text("可为指定来源覆盖默认偏好。全局关闭时，所有来源都不会自动检索。")
            }
        }
        .navigationTitle("自动推荐追踪关联")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct TrackingSuggestionSourceSettingsView: View {
    typealias Policy = TrackingSuggestionPreferences.SourceOverride

    /// Store the exact scope at confirmation time, not whatever the filters might return after a catalog refresh.
    private struct PendingBatch {
        let policy: Policy
        let targets: [IosSource]
    }

    @Environment(SourcesModel.self) private var sources
    @AppStorage(TrackingSuggestionPreferences.enabledKey) private var enabled = true
    @AppStorage(TrackingSuggestionPreferences.excludedKey) private var storedSources = "{}"
    @AppStorage(TrackingSuggestionPreferences.includedKey) private var storedIncluded = "{}"
    @AppStorage(TrackingSuggestionPreferences.imageCollectionsKey) private var allowImageCollections = false
    @State private var query = ""
    @State private var kind: String?
    @State private var language: String?
    @State private var selection = Set<String>()
    @State private var pendingBatch: PendingBatch?

    private var excluded: [String: String] { TrackingSuggestionPreferences.excludedSources(in: storedSources) }
    private var included: [String: String] { TrackingSuggestionPreferences.excludedSources(in: storedIncluded) }

    private var inventory: [IosSource] {
        var seen = Set<String>()
        return sources.sources.filter { seen.insert($0.name).inserted }
    }

    private func sortedOptions(_ options: Set<String>, label: (String) -> String) -> [String] {
        options.sorted { lhs, rhs in
            let comparison = label(lhs).localizedStandardCompare(label(rhs))
            return comparison == .orderedSame ? lhs < rhs : comparison == .orderedAscending
        }
    }

    private func kindTitle(_ value: String) -> String {
        if value.hasPrefix("HENTAI_") {
            let base = kindTitle(String(value.dropFirst("HENTAI_".count)))
            return String(localized: "成人 · \(base)")
        }
        return switch value {
        case "IMAGE_SET": String(localized: "图集")
        case "PHOTO": String(localized: "写真集")
        case "ARTIST_CG": String(localized: "画师 CG")
        case "GAME_CG": String(localized: "游戏 CG")
        default: SourceFilterOption.kinds.first(where: { $0.id == value })?.title ?? SourceFilterSheet.optionTitle(value)
        }
    }

    private func languageTitle(_ value: String) -> String {
        if value.isEmpty || value == "und" { return String(localized: "未标注语言") }
        return Locale.current.localizedString(forIdentifier: value) ?? value
    }

    var body: some View {
        let inventory = self.inventory
        let kindOptions = sortedOptions(Set(inventory.map(\.contentType)), label: kindTitle)
        let languageOptions = sortedOptions(Set(inventory.map(\.locale)), label: languageTitle)
        let name = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = inventory.filter { source in
            (kind == nil || source.contentType == kind) &&
                (language == nil || source.locale == language) &&
                (name.isEmpty || source.title.localizedStandardContains(name))
        }.sorted { lhs, rhs in
            let comparison = lhs.title.localizedStandardCompare(rhs.title)
            return comparison == .orderedSame ? lhs.name < rhs.name : comparison == .orderedAscending
        }
        let selected = filtered.filter { selection.contains($0.name) }
        let excluded = self.excluded
        let included = self.included

        List {
            Section {
                Picker("内容类型", selection: $kind) {
                    Text("全部").tag(nil as String?)
                    ForEach(kindOptions, id: \.self) { value in
                        Text(verbatim: kindTitle(value)).tag(Optional(value))
                    }
                }
                .accessibilityIdentifier("tracking.suggestions.sources.kind")
                Picker("语言", selection: $language) {
                    Text("全部").tag(nil as String?)
                    ForEach(languageOptions, id: \.self) { value in
                        Text(verbatim: languageTitle(value)).tag(Optional(value))
                    }
                }
                .accessibilityIdentifier("tracking.suggestions.sources.language")
            } footer: {
                if !enabled { Text("自动推荐已全局关闭，以下设置将在重新开启后生效。") }
            }

            Section {
                if filtered.isEmpty {
                    if sources.isLoading { ProgressView() }
                    else { Text("没有符合筛选条件的内容源").foregroundStyle(.secondary) }
                } else {
                    HStack {
                        Button(selected.count == filtered.count ? LocalizedStringKey("清除选择") : "全选筛选结果") {
                            selection = selected.count == filtered.count ? [] : Set(filtered.map(\.name))
                        }
                        .buttonStyle(.borderless)
                        .accessibilityIdentifier("tracking.suggestions.sources.selectAll")
                        Spacer()
                        Menu {
                            ForEach(Policy.allCases) { policy in
                                Button {
                                    pendingBatch = PendingBatch(policy: policy, targets: selected)
                                } label: { Label(policy.title, systemImage: policy.symbol) }
                            }
                        } label: {
                            Label("批量设置", systemImage: "slider.horizontal.3")
                        }
                        .disabled(selected.isEmpty)
                        .accessibilityIdentifier("tracking.suggestions.sources.batch")
                    }

                    ForEach(filtered, id: \.name) { source in
                        let policy = TrackingSuggestionPreferences.sourceOverride(source.name, excluded: excluded,
                                                                                  included: included)
                        row(source, policy: policy)
                    }
                }
            } header: {
                Text("筛选结果：\(filtered.count) · 已选 \(selected.count)")
                    .accessibilityIdentifier("tracking.suggestions.sources.count")
            }
        }
        .navigationTitle("按内容源设置自动推荐")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, prompt: "搜索来源名称")
        .onChange(of: query) { selection = [] }
        .onChange(of: kind) { selection = [] }
        .onChange(of: language) { selection = [] }
        .onChange(of: kindOptions) { if let kind, !kindOptions.contains(kind) { self.kind = nil } }
        .onChange(of: languageOptions) { if let language, !languageOptions.contains(language) { self.language = nil } }
        .alert("批量设置自动推荐", isPresented: Binding(
            get: { pendingBatch != nil }, set: { if !$0 { pendingBatch = nil } }
        ), presenting: pendingBatch) { batch in
            Button("取消", role: .cancel) { }
            Button(batch.policy.title) {
                apply(batch.policy, to: batch.targets)
                selection.removeAll()
            }
        } message: { batch in
            Text("仅修改已选中的 \(batch.targets.count) 个来源，其他来源不会改变。")
        }
    }

    private func row(_ source: IosSource, policy: Policy) -> some View {
        let active = TrackingSuggestionPreferences.allows(enabled: enabled, policy: policy,
            sourceType: source.contentType, allowImageCollections: allowImageCollections)
        let selected = selection.contains(source.name)
        return HStack(spacing: 12) {
            Button {
                if !selection.insert(source.name).inserted { selection.remove(source.name) }
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                        .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(verbatim: source.title).font(.subheadline.weight(.medium))
                        Text(verbatim: [kindTitle(source.contentType), languageTitle(source.locale), source.ecosystem]
                            .joined(separator: " · "))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
            .accessibilityAddTraits(selected ? .isSelected : [])
            .accessibilityIdentifier("tracking.suggestions.source.\(source.name)")
            Menu {
                ForEach(Policy.allCases) { choice in
                    Button {
                        apply(choice, to: [source])
                    } label: {
                        Label(choice.title, systemImage: policy == choice ? "checkmark" : choice.symbol)
                    }
                }
            } label: {
                VStack(alignment: .trailing, spacing: 3) {
                    Label(policy.title, systemImage: "chevron.up.chevron.down")
                        .font(.subheadline)
                    Text(active ? LocalizedStringKey("推荐开启") : "推荐关闭")
                        .font(.caption2).foregroundStyle(.secondary)
                }
            }
            .accessibilityIdentifier("tracking.suggestions.source.policy.\(source.name)")
        }
    }

    /// Use current maps so unrelated preference changes are preserved. Apply only exact keys still registered.
    private func apply(_ policy: Policy, to targets: [IosSource]) {
        var excluded = self.excluded
        var included = self.included
        for target in targets {
            guard let source = sources.source(named: target.name) else { continue }
            excluded.removeValue(forKey: source.name)
            included.removeValue(forKey: source.name)
            switch policy {
            case .inherited: break
            case .enabled: included[source.name] = source.title
            case .disabled: excluded[source.name] = source.title
            }
        }
        storedSources = TrackingSuggestionPreferences.encode(excluded)
        storedIncluded = TrackingSuggestionPreferences.encode(included)
    }
}

/// Public catalog search and the metadata authority of a source work share the same picker.
struct TrackingSitesView: View {
    @Environment(LibraryModel.self) private var library
    @Environment(\.dismiss) private var dismiss
    var content: IosSourceContent? = nil
    var initialMediaKind = "MANGA"
    var initialService: Int? = nil
    var initialCategory: String? = nil
    var initialDate: Date? = nil
    var followsSpace = false
    var onChange: () -> Void = {}
    private let suggestedItems: [IosTrackingItem]
    @State private var showingSuggestions: Bool
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage("tracking.preferredSite") private var metadataSite = 5
    private var preferences = BrowseTrackingPreferences()
    @ObservedObject private var customSpaces = CustomSpaceStore.shared
    @AppStorage("tracking.bangumi.apiBase") private var bangumiApiBase = "https://api.bgm.tv"
    @AppStorage("tracking.tmdb.apiKey") private var tmdbApiKey = ""
    @State private var catalogKind: String?
    @State private var searchOnlySite: Int?
    @State private var initialized = false
    @State private var resultsIdentity = ""
    @State private var date: Date?
    @State private var today = Date()
    @State private var query = ""
    @FocusState private var queryFocused: Bool
    @State private var submittedQuery = ""
    @State private var results: [IosTrackingItem] = []
    @State private var bindings: [IosTrackingItem] = []
    @State private var selectedKey: String?
    @State private var preview: TrackingPreviewSelection?
    @State private var loading = false
    @State private var mutating = false
    @State private var usingKey: String?
    @State private var error: String?
    @State private var notice: String?
    @State private var useMetadata = true
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var request: UUID?
    @State private var section = "discover"
    @State private var category = "popular"
    @State private var weekday = 0
    @State private var videoType = "anime"

    init(content: IosSourceContent? = nil, initialMediaKind: String = "MANGA", initialService: Int? = nil,
         initialCategory: String? = nil, initialDate: Date? = nil, followsSpace: Bool = false,
         suggestedItems: [IosTrackingItem] = [], onChange: @escaping () -> Void = {}) {
        self.content = content
        self.initialMediaKind = initialMediaKind
        self.initialService = initialService
        self.initialCategory = initialCategory
        self.initialDate = initialDate
        self.followsSpace = followsSpace
        self.onChange = onChange
        self.suggestedItems = suggestedItems
        _showingSuggestions = State(initialValue: content != nil && !suggestedItems.isEmpty)
    }

    private var spaceKind: String? {
        guard followsSpace && spacesEnabled else { return nil }
        return ContentSpace.isCustom(space) ? customSpaces.space(space)?.mediaKind : ContentSpace.kind(space)
    }
    private var mediaKind: String { content?.mediaKind ?? spaceKind ?? catalogKind ?? initialMediaKind }
    private var allSites: [IosTrackingSite] { library.library?.tracking.sites ?? [] }
    private var availableSites: [IosTrackingSite] { allSites.filter { $0.supports(mediaKind: mediaKind) } }
    private var service: Int {
        if content == nil {
            if let searchOnlySite, availableSites.contains(where: { Int($0.id) == searchOnlySite }) {
                return searchOnlySite
            }
            return preferences.selected(for: mediaKind, among: allSites.filter(\.supportsCharts))
        }
        return availableSites.first(where: { Int($0.id) == metadataSite }).map { Int($0.id) } ??
            availableSites.first.map { Int($0.id) } ?? 0
    }
    private var window: TrackingScheduleWindow {
        if let date = date ?? initialDate { return TrackingScheduleWindow(day: date) }
        return TrackingScheduleWindow(weekday: weekday, now: today)
    }
    private var searchIdentity: String {
        let day = effectiveCategory.hasPrefix("calendar") ? window.cacheKey : "all"
        return "\(initialized)|\(showingSuggestions)|\(service)|\(mediaKind)|\(submittedQuery)|\(effectiveCategory)|" +
            "\(day)|\(section)|\(videoType)|\(bangumiApiBase)|\(tmdbApiKey)"
    }
    private var catalogSections: [IosTrackingSection] {
        guard service != 0 else { return [] }
        return library.library?.tracking.recommendationSections(service: Int32(service), mediaKind: mediaKind) ?? []
    }
    private var effectiveCategory: String { catalogSections.contains { $0.id == category } ? category : "popular" }

    var body: some View {
        List {
            if content != nil { currentMetadata }
            if let notice {
                Section {
                    Label(notice, systemImage: "checkmark.circle.fill").font(.subheadline)
                        .accessibilityIdentifier("tracking.notice")
                }
            }
            if content == nil {
                Section {
                    Picker("追踪网站", selection: $section) {
                        Text("发现作品").tag("discover")
                        Text("我的账号").tag("accounts")
                    }.pickerStyle(.segmented).accessibilityIdentifier("tracking.section")
                } footer: { Text(section == "discover" ? "浏览资料无需登录，找到作品后可关联到本地作品。" : "连接账号后，在作品详情开启追踪与进度同步。") }
            }
            if section == "accounts", content == nil {
                TrackingAccountRows(model: library.trackingAccounts,
                                    sites: (library.library?.tracking.sites ?? []).filter(\.supportsAccount))
            } else {
                Section {
                    if content == nil && spaceKind == nil {
                        Picker("作品类型", selection: Binding(get: { mediaKind }, set: { kind in
                            catalogKind = kind
                            if followsSpace { preferences.selectAllKind(kind) }
                        })) {
                            Text("漫画").tag("MANGA")
                            Text("小说").tag("NOVEL")
                            Text("动画 / 影视").tag("VIDEO")
                        }
                        .accessibilityIdentifier("tracking.mediaKind")
                    }
                    ScrollView(.horizontal) {
                        HStack(spacing: 8) {
                            ForEach(availableSites, id: \.id) { site in
                                Button {
                                    if content != nil {
                                        metadataSite = Int(site.id)
                                        if showingSuggestions { submit() }
                                    } else if site.supportsDiscovery(mediaKind: mediaKind) {
                                        searchOnlySite = nil
                                        preferences.select(Int(site.id), for: mediaKind)
                                    } else { searchOnlySite = Int(site.id) }
                                } label: {
                                    Text(site.title).font(.subheadline.weight(.medium))
                                        .padding(.horizontal, 14).padding(.vertical, 8)
                                        .background(!showingSuggestions && service == Int(site.id) ? Color.accentColor.opacity(0.15) : Color(.secondarySystemFill), in: .capsule)
                                        .foregroundStyle(!showingSuggestions && service == Int(site.id) ? Color.accentColor : .primary)
                                }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("tracking.site.\(site.id)")
                                .accessibilityAddTraits(!showingSuggestions && service == Int(site.id) ? .isSelected : [])
                            }
                        }.padding(.vertical, 3)
                    }
                    .scrollIndicators(.hidden)
                    if !showingSuggestions, let site = availableSites.first(where: { Int($0.id) == service }) {
                        Text(site.catalogLabel())
                            .font(.caption).foregroundStyle(.secondary)
                            .accessibilityIdentifier("tracking.catalogTypes")
                    } else if !showingSuggestions && !allSites.isEmpty {
                        Text("暂无可关联所选作品的追踪网站。").font(.subheadline).foregroundStyle(.secondary)
                    }
                    if !showingSuggestions && service == 7 && (!effectiveCategory.hasPrefix("calendar") || !submittedQuery.isEmpty) {
                        Picker("影视类型", selection: $videoType) {
                            Text("动画").tag("anime")
                            Text("剧集").tag("tv")
                            Text("电影").tag("movies")
                        }.pickerStyle(.segmented).accessibilityIdentifier("tracking.videoType")
                    }
                    HStack {
                        TextField("搜索作品名称", text: $query)
                            .focused($queryFocused)
                            .submitLabel(.search)
                            .onSubmit { submit() }
                            .accessibilityIdentifier("tracking.query")
                        Button("搜索") { submit() }
                            .disabled(query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                            .accessibilityIdentifier("tracking.search")
                    }
                    if showingSuggestions {
                        Text("选择追踪网站或搜索可查找更多结果。")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    if content != nil {
                        Toggle("关联后用它的资料展示", isOn: $useMetadata).font(.subheadline)
                            .accessibilityIdentifier("tracking.useMetadata")
                    }
                    if !showingSuggestions && submittedQuery.isEmpty && !catalogSections.isEmpty {
                        Picker("榜单", selection: Binding(get: { effectiveCategory }, set: { category = $0 })) {
                            ForEach(catalogSections, id: \.id) { Text($0.title).tag($0.id) }
                        }.pickerStyle(.segmented).accessibilityIdentifier("tracking.ranking")
                        if effectiveCategory.hasPrefix("calendar") {
                            if initialDate != nil {
                                Picker("放送日", selection: Binding(get: { window.date }, set: { date = $0 })) {
                                    TrackingDateChoices(today: today, selected: window.date)
                                }.accessibilityIdentifier("tracking.weekday")
                            } else {
                                Picker("放送日", selection: $weekday) {
                                    Text("今天").tag(0)
                                    ForEach(1...7, id: \.self) { Text(TrackingScheduleWindow.weekdayTitle($0)).tag($0) }
                                }.accessibilityIdentifier("tracking.weekday")
                            }
                            if service != 5 {
                                Text(window.date, format: .dateTime.year().month().day())
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    } else if !submittedQuery.isEmpty {
                        if catalogSections.isEmpty {
                            Button("清除搜索", systemImage: "xmark.circle") { query = ""; submittedQuery = "" }.font(.caption)
                        } else {
                            Button("清除搜索，浏览榜单", systemImage: "xmark.circle") { query = ""; submittedQuery = "" }.font(.caption)
                        }
                    }
                } header: { Text(content == nil ? "检索追踪网站" : "添加关联 · 已登录的网站自动同步进度") }
                if service == 5 && content == nil {
                    Section {
                        NavigationLink { TrackingConnectionView() } label: {
                            Label("Bangumi 连接设置", systemImage: "network")
                        }.accessibilityIdentifier("tracking.connection")
                    }
                }
                if service == 9 && content == nil {
                    Section {
                        NavigationLink { TmdbApiKeyView() } label: {
                            Label("TMDB API 设置", systemImage: "key")
                        }.accessibilityIdentifier("tracking.tmdb.settings")
                    }
                }
                if let error, resultsIdentity == searchIdentity {
                    Section {
                        Text(error).foregroundStyle(.red).accessibilityIdentifier("tracking.error")
                        Button("重试") { Task { await search(reset: results.isEmpty) } }
                    }
                }
                Section {
                    ForEach(showingSuggestions ? suggestedItems : (resultsIdentity == searchIdentity ? results : []), id: \.key) { item in
                        HStack(spacing: 10) {
                            Button {
                                if let tracking = library.library?.tracking {
                                    preview = TrackingPreviewSelection(item: item, tracking: tracking)
                                }
                            } label: {
                                TrackingItemRow(item: item, compact: content != nil, showsSite: showingSuggestions)
                            }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("tracking.result.\(item.remoteId)")
                            if let content, item.mediaKind == content.mediaKind {
                                let isBound = bindings.contains { $0.key == item.key }
                                Button {
                                    Task { await use(item) }
                                } label: {
                                    if usingKey == item.key { ProgressView() }
                                    else { Text(isBound ? "已关联" : "关联").font(.subheadline.weight(.semibold)) }
                                }
                                .buttonStyle(.borderedProminent)
                                .disabled(mutating || isBound)
                                .accessibilityIdentifier("tracking.use.\(item.remoteId)")
                            }
                        }
                    }
                    if loading && !showingSuggestions { ProgressView(submittedQuery.isEmpty ? "正在读取榜单…" : "正在检索…").frame(maxWidth: .infinity) }
                    else if resultsIdentity == searchIdentity && hasMore {
                        // A page can be empty after type filtering while the site still has more.
                        Button("加载更多") { Task { await search(reset: false) } }
                            .accessibilityIdentifier("tracking.more")
                    } else if resultsIdentity == searchIdentity && !submittedQuery.isEmpty && results.isEmpty && error == nil {
                        ContentUnavailableView.search(text: submittedQuery)
                    }
                } header: {
                    if showingSuggestions { Text("已检索到的推荐结果") }
                }
                if content == nil {
                    Section {
                        Text("点开作品可查看介绍，通过全局搜索或作品库选择对应作品，再使用网站资料或开启进度追踪。")
                    }
                    .font(.footnote).foregroundStyle(.secondary)
                }
            }
        }
        .listSectionSpacing(.compact)
        .environment(\.defaultMinListRowHeight, 34)
        .navigationTitle(content == nil ? "追踪网站" : "追踪与资料")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if content != nil {
                ToolbarItem(placement: .cancellationAction) { Button("完成") { dismiss() }.disabled(mutating) }
            }
        }
        .interactiveDismissDisabled(mutating)
        .refreshable { await search(reset: true); await loadBindings() }
        .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged)) { _ in today = Date() }
        .task(id: allSites.map(\.id)) {
            guard let tracking = library.library?.tracking, !initialized else { return }
            preferences.migrate(allSites.filter(\.supportsCharts))
            if let initialService, content == nil,
               let site = availableSites.first(where: { Int($0.id) == initialService }) {
                if site.supportsDiscovery(mediaKind: mediaKind) { preferences.select(initialService, for: mediaKind) }
                else { searchOnlySite = initialService }
            }
            category = initialCategory ?? "popular"
            if service == 7 && category == "calendar_tv" { videoType = "tv" }
            await loadBindings()
            if let content {
                query = bindings.first(where: { $0.key == selectedKey })?.canonicalTitle ?? content.canonicalTitle
                if !showingSuggestions { submit() }
            }
            initialized = true
            await library.trackingAccounts.prepare(tracking)
        }
        .onChange(of: effectiveCategory) { _, value in
            if service == 7 && value.hasPrefix("calendar") { videoType = value == "calendar_tv" ? "tv" : "anime" }
        }
        .task(id: searchIdentity) { await search(reset: true) }
        .sheet(item: $preview, onDismiss: { Task { await library.refresh() } }) { selection in
                TrackingItemPreview(item: selection.item, tracking: selection.tracking, content: content,
                    onBound: { Task { await loadBindings(); await library.refresh(); onChange() } },
                    onTracked: { Task { await loadBindings(); await library.refresh() } })
        }
    }

    @ViewBuilder private var currentMetadata: some View {
        if !bindings.isEmpty { displaySection }
    }

    private var displaySection: some View {
        Section {
            if let content {
                TrackingBindingsPanel(content: content, bindings: bindings, selectedKey: selectedKey, showsAdd: false) {
                    Task { await loadBindings(); await library.refresh(); onChange() }
                }
                TrackingSyncBanner(content: content, tracking: library.library?.tracking, model: library.trackingAccounts)
            }
        }
        .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
    }

    private func submit() {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        queryFocused = false
        if showingSuggestions {
            submittedQuery = text
            showingSuggestions = false
            return
        }
        if text == submittedQuery { Task { await search(reset: true) } }
        else { submittedQuery = text }
    }

    @MainActor private func search(reset: Bool) async {
        guard !showingSuggestions, initialized, section == "discover", service != 0, let tracking = library.library?.tracking,
              reset || (!loading && resultsIdentity == searchIdentity) else { return }
        let token = UUID()
        let identity = searchIdentity
        request = token
        loading = true; error = nil
        if reset { results = []; page = 0; hasMore = false }
        resultsIdentity = identity
        let next = page + 1
        defer { if request == token { loading = false } }
        do {
            let result: IosTrackingPage
            if service == 7 && (!submittedQuery.isEmpty || !effectiveCategory.hasPrefix("calendar")) {
                result = try await tracking.videosPage(query: submittedQuery, remoteType: videoType, page: next)
            } else if submittedQuery.isEmpty {
                if catalogSections.isEmpty { return }
                let window = window
                result = try await tracking.recommendationsPage(service: Int32(service), mediaKind: mediaKind,
                    category: effectiveCategory, weekday: Int32(window.weekday), page: next,
                    dayStart: window.start, dayEnd: window.end)
            } else {
                result = try await tracking.searchPage(service: Int32(service), query: submittedQuery, mediaKind: mediaKind,
                                                       page: next)
            }
            guard !Task.isCancelled, request == token, identity == searchIdentity else { return }
            var keys = Set(results.map(\.key))
            results += result.items.filter { $0.mediaKind == mediaKind && keys.insert($0.key).inserted }
            page = next
            // Decided by the shared layer from the site's unfiltered page; calendars are a single page.
            hasMore = result.hasMore
        } catch {
            if !Task.isCancelled, request == token, identity == searchIdentity {
                self.error = error.localizedDescription
            }
        }
    }

    @MainActor private func loadBindings() async {
        guard let content, let tracking = library.library?.tracking else { return }
        do {
            bindings = try await tracking.bindings(content: content)
            selectedKey = try await tracking.selected(content: content)?.key
        } catch { self.error = error.localizedDescription }
    }

    @MainActor private func select(_ item: IosTrackingItem?) async {
        guard selectedKey != item?.key else { return }
        await mutate { tracking, content in try await tracking.select(content: content, item: item) }
    }

    @MainActor private func use(_ item: IosTrackingItem) async {
        guard !mutating, let tracking = library.library?.tracking, let content else { return }
        usingKey = item.key; mutating = true; error = nil; notice = nil
        defer { usingKey = nil; mutating = false }
        do {
            let outcome = try await library.trackingAccounts.bind(content: content, item: item,
                                                                 useMetadata: useMetadata, tracking: tracking)
            notice = TrackingBindNotice.text(outcome, site: item.siteTitle, usedMetadata: useMetadata)
            await loadBindings(); await library.refresh(); onChange()
        } catch { self.error = error.localizedDescription }
    }

    @MainActor private func unbind(_ item: IosTrackingItem) async {
        await mutate { tracking, content in try await tracking.unbind(content: content, service: item.service) }
    }

    @MainActor private func mutate(_ body: (IosTracking, IosSourceContent) async throws -> Void) async {
        guard !mutating, let tracking = library.library?.tracking, let content else { return }
        mutating = true; error = nil
        defer { mutating = false }
        do {
            try await body(tracking, content)
            await loadBindings(); await library.refresh(); onChange()
        } catch { self.error = error.localizedDescription }
    }
}

/// A star hugging its score; `Label` puts a wide gap between icon and title, which reads as two separate items.
struct StarScore: View {
    let value: String
    var spacing: CGFloat = 3
    var body: some View {
        HStack(spacing: spacing) {
            Image(systemName: "star.fill").foregroundStyle(.yellow).imageScale(.small)
            Text(verbatim: value).monospacedDigit()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("评分 \(value)")
    }
}

enum TrackingBindNotice {
    static func text(_ outcome: TrackingAccountsModel.BindOutcome, site: String, usedMetadata: Bool) -> String {
        let shown = usedMetadata ? String(localized: "，并使用其资料展示") : ""
        switch outcome {
        case .linkedAccount: return String(localized: "已关联 \(site)，阅读进度会自动同步") + shown
        case .noAccount: return String(localized: "已关联 \(site)。连接账号后可自动同步进度") + shown
        case .linkedManual: return String(localized: "已关联 \(site)，可手动编辑进度") + shown
        case .noAccountManual: return String(localized: "已关联 \(site)。连接账号后可手动编辑进度") + shown
        case .readOnlyManual: return String(localized: "已关联 \(site)。当前账号仅允许读取，未写入网站。") + shown
        case .discoveryOnly: return String(localized: "已关联 \(site)") + shown
        case .accountFailed(let reason): return String(localized: "已关联 \(site)，但同步失败：\(reason)") + shown
        }
    }
}

struct TrackingItemRow: View {
    let item: IosTrackingItem
    var compact = false
    var showsSite = false
    var body: some View {
        if compact { compactBody } else { fullBody }
    }

    private var compactBody: some View {
        HStack(spacing: 10) {
            TrackingCoverImage(urlString: item.coverUrl) {
                Rectangle().fill(.quaternary)
            }
                .frame(width: 36, height: 52).clipShape(.rect(cornerRadius: 5))
            VStack(alignment: .leading, spacing: 2) {
                Text(item.title).font(.subheadline.weight(.medium)).lineLimit(2)
                HStack(spacing: 6) {
                    if showsSite { Text(item.siteTitle).lineLimit(1) }
                    if let year = item.year { Text(String(year.intValue)) }
                    if let score = item.score, item.scoreMax > 0 {
                        StarScore(value: String(format: "%.1f", score.floatValue / item.scoreMax * 10), spacing: 2)
                    }
                }.font(.caption2).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var fullBody: some View {
        HStack(alignment: .top, spacing: 12) {
            TrackingCoverImage(urlString: item.coverUrl) {
                Rectangle().fill(.quaternary).overlay { Image(systemName: "book.closed") }
            }
                .frame(width: 54, height: 78).clipShape(.rect(cornerRadius: 6))
            VStack(alignment: .leading, spacing: 4) {
                Text(item.title).font(.headline)
                if let alternate = item.alternateTitles.first { Text(alternate).font(.caption).foregroundStyle(.secondary) }
                Text("\(item.siteTitle) · #\(item.remoteHid ?? item.remoteId)").font(.caption).foregroundStyle(.secondary)
                HStack {
                    if let year = item.year { Text(String(year.intValue)) }
                    if let score = item.score { StarScore(value: String(format: "%.1f", score.floatValue / item.scoreMax * 10), spacing: 2) }
                    if item.mediaKind == "NOVEL" { Text("小说") }
                }.font(.caption).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct TrackingArtwork: View {
    let url: String?

    var body: some View {
        TrackingCoverImage(urlString: url) {
            Rectangle().fill(Color.gray.opacity(0.3)).overlay { Image(systemName: "book.closed").foregroundStyle(.secondary) }
        }
    }
}

private struct TrackingPreviewHero: View {
    let item: IosTrackingItem
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        // Beside the cover the text column is too narrow for accessibility sizes, so it moves below.
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 18))
            : AnyLayout(HStackLayout(alignment: .center, spacing: 18))
        layout {
            TrackingArtwork(url: item.coverUrl).frame(width: 104, height: 156)
                .clipShape(.rect(cornerRadius: 12)).shadow(color: .black.opacity(0.3), radius: 12, y: 6)
            VStack(alignment: .leading, spacing: 10) {
                if let url = URL(string: item.url) {
                    Link(destination: url) {
                        Label(item.siteTitle, systemImage: "arrow.up.right")
                            .font(.caption.weight(.semibold)).padding(.horizontal, 10).padding(.vertical, 6)
                            .background(.white.opacity(0.16), in: .capsule)
                    }.foregroundStyle(.white.opacity(0.9))
                }
                Text(item.title).font(.title3.bold()).lineLimit(typeSize.isAccessibilitySize ? nil : 4)
                    .textSelection(.enabled)
                    .accessibilityIdentifier("tracking.preview.title")
                HStack(spacing: 8) {
                    Text(ContentSpace.title(item.mediaKind))
                    if let year = item.year { Text(String(year.intValue)) }
                }.font(.caption).foregroundStyle(.white.opacity(0.75))
                if let score = item.score, item.scoreMax > 0 {
                    HStack(alignment: .firstTextBaseline, spacing: 5) {
                        Image(systemName: "star.fill").font(.caption).foregroundStyle(.yellow)
                        Text(String(format: "%.1f", score.floatValue / item.scoreMax * 10))
                            .font(.title3.bold().monospacedDigit())
                        Text("/ 10").font(.caption).foregroundStyle(.white.opacity(0.65))
                    }
                }
                if let total = item.totalChapters, total.intValue > 0 {
                    Text(item.mediaKind == "VIDEO" ? String(localized: "共 \(total.intValue) 集") :
                        String(localized: "共 \(total.intValue) 章"))
                        .font(.caption).foregroundStyle(.white.opacity(0.75))
                }
            }.frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(20).frame(maxWidth: .infinity, minHeight: 216, alignment: .leading)
        .foregroundStyle(.white)
        .background {
            GeometryReader { geometry in
                TrackingArtwork(url: item.coverUrl).frame(width: geometry.size.width, height: geometry.size.height)
                    .blur(radius: 24).overlay(Color.black.opacity(0.65))
            }
        }
        .background(Color(.secondarySystemBackground))
        .clipShape(.rect(cornerRadius: 22))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tracking.preview.hero")
    }
}

struct TrackingItemPreview: View {
    let item: IosTrackingItem
    let tracking: IosTracking
    let content: IosSourceContent?
    let onBound: () -> Void
    var onTracked: () -> Void = {}
    @Environment(\.dismiss) private var dismiss
    @State private var details: IosTrackingItem?
    @State private var error: String?
    @State private var loading = true
    @State private var saving = false
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @State private var choosingWork = false
    @State private var searchingWork = false
    @State private var sourceQuery = ""
    @State private var chosenWork: IosSourceContent?
    @State private var supplement: IosTrackingSupplement?
    @State private var supplementError: String?
    @State private var relatedPreview: TrackingPreviewSelection?
    @State private var expandedSummary = false
    @State private var openingWork = false
    @State private var bound = false
    @State private var useMetadata = true
    @State private var accountNote: String?
    private var target: IosSourceContent? { content ?? chosenWork }
    private var displayed: IosTrackingItem { details ?? item }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    TrackingPreviewHero(item: displayed)
                        .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                }
                if loading { ProgressView("正在读取详情…") }
                if let error {
                    Text(error).foregroundStyle(.red)
                    if details == nil { Button("重试") { Task { await load() } } }
                }
                association
                if let details {
                    if let summary = details.summary, !summary.isEmpty {
                        Section("简介") {
                            Text(summary).font(.body).lineSpacing(5)
                                .lineLimit(expandedSummary ? nil : 6).textSelection(.enabled)
                            if summary.count > 100 || summary.components(separatedBy: .newlines).count > 4 {
                                Button(expandedSummary ? "收起简介" : "展开简介") { expandedSummary.toggle() }
                                    .font(.subheadline).accessibilityIdentifier("tracking.summary.expand")
                            }
                        }
                    }
                    if !details.authors.isEmpty || !details.tags.isEmpty || !details.alternateTitles.isEmpty {
                        Section("作品信息") {
                            if !details.alternateTitles.isEmpty {
                                LabeledContent("其他名称", value: details.alternateTitles.joined(separator: "\n"))
                            }
                            if !details.authors.isEmpty {
                                LabeledContent("作者 / 制作", value: details.authors.joined(separator: "、"))
                            }
                            if !details.tags.isEmpty {
                                FlowLayout(spacing: 8) {
                                    ForEach(Array(details.tags.prefix(12).enumerated()), id: \.offset) { _, tag in
                                        Text(tag).font(.caption).padding(.horizontal, 10).padding(.vertical, 6)
                                            .background(.quaternary, in: .capsule)
                                    }
                                }.padding(.vertical, 4)
                            }
                        }.font(.subheadline)
                    }
                    if let supplement {
                        people(supplement.characters, title: String(localized: "角色与声优"))
                        people(supplement.staff, title: String(localized: "创作者与制作人员"))
                        related(supplement.related, title: String(localized: "关联作品"))
                        related(supplement.recommendations, title: String(localized: "你可能也喜欢"))
                    }
                    if let supplementError {
                        Section {
                            Text(supplementError).font(.caption).foregroundStyle(.secondary)
                            Button("重试补充资料") { Task { await loadSupplement() } }
                        }
                    }
                }
            }
            .navigationTitle("作品资料")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("完成") { dismiss() }.disabled(saving) } }
            .interactiveDismissDisabled(saving)
            .task { await load() }
            .task { await loadSupplement() }
            .navigationDestination(isPresented: $openingWork) {
                if let target, let runtime = sources.runtime {
                    SourceDetailsView(runtime: runtime, content: target)
                }
            }
            .sheet(item: $relatedPreview) { selection in
                TrackingItemPreview(item: selection.item, tracking: selection.tracking,
                                    content: nil, onBound: onBound, onTracked: onTracked)
            }
            .sheet(isPresented: $choosingWork) {
                NavigationStack {
                    TrackingLocalWorkPicker(mediaKind: (details ?? item).mediaKind) {
                        chosenWork = $0; bound = false; choosingWork = false
                    }
                }
            }
            .navigationDestination(isPresented: $searchingWork) {
                GlobalSearchView(query: $sourceQuery, selectionMediaKind: (details ?? item).mediaKind) {
                    chosenWork = $0
                    bound = false
                    searchingWork = false
                }
            }
        }
    }

    private var association: some View {
        Section {
            if let target, target.mediaKind == displayed.mediaKind {
                HStack(spacing: 12) {
                    if let runtime = sources.runtime {
                        CoverImage(runtime: runtime, content: target).frame(width: 42, height: 62)
                            .clipShape(.rect(cornerRadius: 6))
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text(target.title).font(.headline).lineLimit(2)
                        Text(sources.source(named: target.sourceName)?.title ?? target.sourceName)
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }.accessibilityIdentifier("tracking.chosenWork")
                Toggle("用它的资料展示", isOn: $useMetadata).disabled(bound)
                    .accessibilityIdentifier("tracking.preview.useMetadata")
                Button {
                    Task { await bind(target) }
                } label: {
                    HStack {
                        if saving { ProgressView() }
                        Label(bound ? "已关联此作品" : "关联此作品",
                              systemImage: bound ? "checkmark.circle.fill" : "link")
                    }.frame(maxWidth: .infinity).padding(.vertical, 5)
                }
                .buttonStyle(.borderedProminent).disabled(saving || loading || details == nil || bound)
                .accessibilityIdentifier("tracking.bind")
                if content == nil {
                    Button("重新选择作品", systemImage: "arrow.triangle.2.circlepath") {
                        if sourceQuery.isEmpty { sourceQuery = displayed.title }
                        searchingWork = true
                    }.disabled(saving)
                }
                if let accountNote { Text(accountNote).font(.caption).foregroundStyle(.secondary) }
                if tracking.sites.first(where: { $0.id == displayed.service })?.supportsAccount == true {
                    NavigationLink {
                        TrackingProgressView(content: target, item: displayed, tracking: tracking,
                            model: library.trackingAccounts, onSaved: onTracked)
                    } label: {
                        Label(library.trackingAccounts.accounts[displayed.service] == nil ? "连接账号并追踪进度" : "编辑追踪状态与评分",
                              systemImage: "chart.line.uptrend.xyaxis")
                    }
                        .disabled(saving || loading || details == nil).accessibilityIdentifier("tracking.track")
                }
            } else if target == nil {
                Button {
                    sourceQuery = displayed.title
                    searchingWork = true
                } label: {
                    Label("搜索作品并关联", systemImage: "magnifyingglass")
                        .frame(maxWidth: .infinity).padding(.vertical, 5)
                }.buttonStyle(.borderedProminent).accessibilityIdentifier("tracking.searchWork")
                Button("关联作品库中的作品", systemImage: "books.vertical") { choosingWork = true }
                    .accessibilityIdentifier("tracking.chooseLocalWork")
            } else {
                Text("作品类型不同，请选择相同类型的条目。").font(.caption).foregroundStyle(.secondary)
            }
        } header: { Text(target == nil ? "找到可阅读或播放的作品" : "关联到本地作品") }
          footer: { Text("一步完成：关联作品；已登录该网站时同时开始自动同步进度，也可选择是否用它的封面与简介展示。") }
    }

    @MainActor private func bind(_ target: IosSourceContent) async {
        guard let details else { return }
        saving = true; error = nil
        defer { saving = false }
        do {
            let outcome = try await library.trackingAccounts.bind(content: target, item: details,
                                                                 useMetadata: useMetadata, tracking: tracking)
            bound = true
            accountNote = TrackingBindNotice.text(outcome, site: details.siteTitle, usedMetadata: useMetadata)
            if content == nil && sources.runtime != nil {
                // Refresh the parent after dismissal; publishing while pushing can replace the preview's state.
                openingWork = true
            } else {
                onBound()
                dismiss()
            }
        } catch { self.error = error.localizedDescription }
    }

    @ViewBuilder private func people(_ values: [IosTrackingPerson], title: String) -> some View {
        if !values.isEmpty {
            Section(title) {
                ForEach(Array(values.enumerated()), id: \.offset) { _, person in
                    HStack(spacing: 12) {
                        TrackingCoverImage(urlString: person.image) {
                            Circle().fill(.quaternary).overlay { Image(systemName: "person") }
                        }
                            .frame(width: 42, height: 42).clipShape(.circle)
                        VStack(alignment: .leading, spacing: 3) {
                            if let url = person.url.flatMap(URL.init(string:)) { Link(person.name, destination: url) }
                            else { Text(person.name) }
                            if let role = person.role { Text(role).font(.caption).foregroundStyle(.secondary) }
                            ForEach(Array(person.voiceActors.enumerated()), id: \.offset) { _, actor in
                                if let url = actor.url.flatMap(URL.init(string:)) {
                                    Link("声优 · \(actor.name)", destination: url).font(.caption)
                                } else { Text("声优 · \(actor.name)").font(.caption).foregroundStyle(.secondary) }
                            }
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder private func related(_ values: [IosTrackingRelated], title: String) -> some View {
        if !values.isEmpty {
            Section(title) {
                ForEach(Array(values.enumerated()), id: \.offset) { _, entry in
                    Button { relatedPreview = TrackingPreviewSelection(item: entry.item, tracking: tracking) } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            TrackingItemRow(item: entry.item)
                            if !entry.relation.isEmpty { Text(entry.relation).font(.caption).foregroundStyle(.secondary) }
                        }
                    }.buttonStyle(.plain)
                }
            }
        }
    }

    @MainActor private func loadSupplement() async {
        supplementError = nil
        do {
            let value = try await tracking.supplement(item: item)
            if !Task.isCancelled { supplement = value }
        } catch { if !Task.isCancelled { supplementError = String(localized: "补充资料暂时无法读取，作品信息和关联功能仍可使用。") } }
    }

    @MainActor private func load() async {
        loading = true; error = nil
        defer { loading = false }
        do {
            let result = try await tracking.details(item: item, mediaKind: item.mediaKind)
            if !Task.isCancelled { details = result }
        } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
    }
}

private struct TrackingAccountRows: View {
    @ObservedObject var model: TrackingAccountsModel
    let sites: [IosTrackingSite]
    @State private var format: TrackingCatalogFormat?

    private var visibleSites: [IosTrackingSite] {
        sites.filter { site in
            site.supportsAccount && (format.map { site.catalogTypes.contains($0.rawValue) } ?? true)
        }
    }

    var body: some View {
        Section {
            Picker("按可关联类型筛选", selection: $format) {
                Text("全部").tag(nil as TrackingCatalogFormat?)
                ForEach(TrackingCatalogFormat.allCases, id: \.self) { value in
                    Text(value.title).tag(Optional(value))
                }
            }
            .accessibilityIdentifier("tracking.accountFilter")
            ForEach(visibleSites, id: \.id) { site in
                NavigationLink {
                    TrackingAccountView(site: site, model: model)
                } label: {
                    HStack(spacing: 12) {
                        Text(String(site.title.prefix(1))).font(.title3.bold())
                            .frame(width: 40, height: 40).background(.tint.opacity(0.12), in: .rect(cornerRadius: 12))
                        VStack(alignment: .leading, spacing: 4) {
                            Text(site.title).font(.headline)
                            Text(site.catalogLabel()).font(.caption).foregroundStyle(.secondary)
                            if site.id == TrackingAccountsModel.comickService && model.accounts[site.id] != nil {
                                Text("手动同步").font(.caption).foregroundStyle(.secondary)
                            } else if !site.supportsProgress && model.accounts[site.id] != nil {
                                Text("仅同步想看与评分").font(.caption).foregroundStyle(.secondary)
                            }
                            Text(model.accounts[site.id] ?? (site.supportsManualProgress
                                 ? String(localized: "连接账号以同步进度")
                                 : String(localized: "连接账号以同步想看与评分")))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        if model.accounts[site.id] != nil { Image(systemName: "checkmark.circle.fill").foregroundStyle(.green) }
                    }
                }
                .accessibilityIdentifier("tracking.account.\(site.id)")
            }
        } footer: { Text("浏览公开作品资料无需登录。连接账号后，在作品详情中明确选择要追踪的条目。") }
    }
}

struct TrackingConnectionView: View {
    @AppStorage("tracking.bangumi.apiBase") private var base = "https://api.bgm.tv"
    @ObservedObject private var trackingAccounts = LibraryModel.shared.trackingAccounts
    @State private var mode = "official"
    @State private var custom = ""
    @State private var message: String?
    @State private var probing = false
    @State private var mirrorStatuses: [MirrorProbe] = []
    @State private var mirrorNote: String?
    @State private var pendingMirrorUrl: String?

    private var isLoggedIn: Bool { trackingAccounts.accounts[5] != nil }
    private var isUsingMirror: Bool { base != "https://api.bgm.tv" }

    private struct MirrorProbe: Identifiable {
        let url: String
        let label: String
        let latencyMs: Int?
        let available: Bool
        var id: String { url }
    }

    private static let builtInEndpoints: [(url: String, label: String)] = [
        ("https://api.bgm.tv", "Bangumi 官方"),
    ]

    var body: some View {
        Form {
            if isLoggedIn || isUsingMirror {
                Section {
                    Label {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(isLoggedIn ? "已登录 Bangumi 账号 · 请注意镜像数据风险" : "正在使用第三方镜像接口")
                                .font(.subheadline.weight(.semibold))
                            Text("第三方镜像站由社区或个人维护，可能记录访问与检索数据，存在隐私与数据泄露风险。请勿向非官方站点输入账号密码或 Token；本应用的账号授权与进度同步始终直连 Bangumi 官方接口。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    } icon: {
                        Image(systemName: "exclamationmark.shield.fill")
                            .foregroundStyle(.orange)
                    }
                    .accessibilityIdentifier("tracking.bangumi.mirrorWarning")
                }
            }

            Section {
                Picker("公开资料接口", selection: $mode) {
                    Text("Bangumi 官方").tag("official")
                    Text("自定义").tag("custom")
                }.accessibilityIdentifier("tracking.bangumi.endpoint")
                if mode == "custom" {
                    TextField("https://api.example.com", text: $custom)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .accessibilityIdentifier("tracking.bangumi.customEndpoint")
                    Button("使用此接口") { saveCustom() }
                }
                if let message { Text(message).font(.caption).foregroundStyle(.secondary) }
            } footer: {
                Text("只切换作品检索、榜单和公开资料。备用接口由第三方提供；账号授权和进度同步始终使用 Bangumi 官方接口。")
            }

            Section {
                Button {
                    Task { await probeMirrors(autoSelectBest: true) }
                } label: {
                    HStack {
                        Label("自动获取并检测最快镜像", systemImage: "bolt.horizontal.circle")
                        Spacer()
                        if probing { ProgressView() }
                    }
                }
                .disabled(probing)
                .accessibilityIdentifier("tracking.bangumi.probeMirrors")

                ForEach(mirrorStatuses) { item in
                    Button {
                        requestMirrorSwitch(item.url)
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: item.available ? "checkmark.circle.fill" : "xmark.circle")
                                .foregroundStyle(item.available ? .green : .secondary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: item.label).font(.subheadline.weight(.medium)).foregroundStyle(.primary)
                                Text(verbatim: item.url).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer(minLength: 8)
                            if let ms = item.latencyMs, item.available {
                                Text("\(ms) ms").font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                            } else {
                                Text("不可用").font(.caption).foregroundStyle(.secondary)
                            }
                            if base == item.url {
                                Image(systemName: "checkmark").font(.caption.weight(.bold)).foregroundStyle(Color.accentColor)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }

                if let mirrorNote {
                    Text(mirrorNote).font(.caption).foregroundStyle(.secondary)
                }
            } header: {
                Text("镜像检测与测速")
            } footer: {
                Text("会优先从 bangumi.wiki/api/v1/mirrors 拉取镜像列表（该探测接口通常需要外网环境才能连通；若无法访问会自动回退到云端镜像清单），并与官方节点一起实测连通性与延迟。")
            }
        }
        .navigationTitle("Bangumi 连接").navigationBarTitleDisplayMode(.inline)
        .onAppear {
            custom = base
            mode = base == "https://api.bgm.tv" ? "official" : "custom"
        }
        .onChange(of: mode) { _, value in
            message = nil
            if value == "official" { base = "https://api.bgm.tv" }
        }
        .alert("使用第三方镜像风险提示", isPresented: Binding(
            get: { pendingMirrorUrl != nil },
            set: { if !$0 { pendingMirrorUrl = nil } }
        )) {
            Button("取消", role: .cancel) {
                pendingMirrorUrl = nil
                mode = base == "https://api.bgm.tv" ? "official" : "custom"
            }
            Button("继续使用镜像") {
                if let url = pendingMirrorUrl {
                    pendingMirrorUrl = nil
                    applyMirror(url)
                }
            }
        } message: {
            Text("你当前已登录 Bangumi 账号。第三方镜像由外部维护，存在数据或隐私泄露风险；虽然账号授权与进度同步仍走官方接口，但公开检索与浏览请求将经过该镜像。")
        }
    }

    private func requestMirrorSwitch(_ url: String) {
        let normalized = url.hasSuffix("/") ? String(url.dropLast()) : url
        if normalized != "https://api.bgm.tv", isLoggedIn, base != normalized {
            pendingMirrorUrl = normalized
        } else {
            applyMirror(normalized)
        }
    }

    private func applyMirror(_ url: String) {
        let normalized = url.hasSuffix("/") ? String(url.dropLast()) : url
        base = normalized
        custom = normalized
        mode = normalized == "https://api.bgm.tv" ? "official" : "custom"
        message = String(localized: "已切换到 \(normalized)")
    }

    private enum MirrorListSource {
        case bangumiWiki
        case remoteFallback
        case none
    }

    private func probeMirrors(autoSelectBest: Bool) async {
        probing = true
        mirrorNote = nil
        var candidates = Self.builtInEndpoints
        let (remoteMirrors, listSource) = await fetchBangumiMirrors()
        for remote in remoteMirrors {
            if !candidates.contains(where: { $0.url == remote.url }) {
                candidates.append(remote)
            }
        }
        let results = await withTaskGroup(of: MirrorProbe.self) { group in
            for candidate in candidates {
                group.addTask { await Self.testMirror(url: candidate.url, label: candidate.label) }
            }
            var list: [MirrorProbe] = []
            for await item in group { list.append(item) }
            return list.sorted { lhs, rhs in
                if lhs.available != rhs.available { return lhs.available }
                return (lhs.latencyMs ?? .max) < (rhs.latencyMs ?? .max)
            }
        }
        mirrorStatuses = results
        if autoSelectBest, let fastest = results.first(where: \.available) {
            requestMirrorSwitch(fastest.url)
            let ms = fastest.latencyMs ?? 0
            switch listSource {
            case .bangumiWiki:
                mirrorNote = String(localized: "已从 bangumi.wiki 获取镜像并检测到最快节点（\(ms) ms）。")
            case .remoteFallback:
                mirrorNote = String(localized: "bangumi.wiki 暂不可达（探测接口通常需外网访问），已从云端镜像清单获取并检测到最快节点（\(ms) ms）。")
            case .none:
                mirrorNote = String(localized: "未能获取镜像列表（bangumi.wiki 探测接口通常需外网访问），已检测官方节点（\(ms) ms）。")
            }
        } else if results.allSatisfy({ !$0.available }) {
            mirrorNote = listSource == .none
                ? String(localized: "未能获取镜像列表（bangumi.wiki 探测接口通常需外网访问），且官方接口暂不可用，请检查网络或手动输入自定义地址。")
                : String(localized: "暂未检测到可用的 Bangumi 接口，请检查网络或手动输入自定义地址。")
        }
        probing = false
    }

    private func fetchBangumiMirrors() async -> ([(url: String, label: String)], MirrorListSource) {
        let wikiEndpoints = [
            "https://www.bangumi.wiki/api/v1/mirrors",
            "https://bangumi.wiki/api/v1/mirrors",
        ]
        for endpoint in wikiEndpoints {
            let parsed = await fetchMirrorList(from: endpoint)
            if !parsed.isEmpty { return (parsed, .bangumiWiki) }
        }
        let fallbackEndpoints = [
            "https://cdn.jsdelivr.net/gh/Kototoro-app/Kototoro@devel/bangumi-mirrors.json",
            "https://fastly.jsdelivr.net/gh/Kototoro-app/Kototoro@devel/bangumi-mirrors.json",
            "https://raw.githubusercontent.com/Kototoro-app/Kototoro/devel/bangumi-mirrors.json",
        ]
        for endpoint in fallbackEndpoints {
            let parsed = await fetchMirrorList(from: endpoint)
            if !parsed.isEmpty { return (parsed, .remoteFallback) }
        }
        return ([], .none)
    }

    private func fetchMirrorList(from endpoint: String) async -> [(url: String, label: String)] {
        guard let url = URL(string: endpoint) else { return [] }
        var request = URLRequest(url: url, timeoutInterval: 5)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) else { return [] }
        return Self.extractMirrorUrls(from: json)
    }

    private static func extractMirrorUrls(from json: Any) -> [(url: String, label: String)] {
        var found: [(url: String, label: String)] = []
        func appendIfValid(_ raw: String, label: String? = nil) {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            let candidate: String
            if trimmed.lowercased().hasPrefix("https://") {
                candidate = trimmed
            } else if !trimmed.contains("://") && !trimmed.contains("/") && trimmed.contains(".") {
                let host = trimmed.lowercased()
                let apiHost = host.hasPrefix("api.") ? host : "api.\(host)"
                candidate = "https://\(apiHost)"
            } else {
                return
            }
            guard let comp = URLComponents(string: candidate), comp.scheme?.lowercased() == "https",
                  let host = comp.host?.lowercased(), !host.isEmpty,
                  host != "bangumi.wiki", host != "www.bangumi.wiki", host != "api.bangumi.wiki" else { return }
            let normalized = candidate.hasSuffix("/") ? String(candidate.dropLast()) : candidate
            if !found.contains(where: { $0.url == normalized }) {
                found.append((normalized, label?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? label! : host))
            }
        }
        func extractFromMirrorObject(_ obj: [String: Any]) {
            if let status = (obj["status"] as? String)?.lowercased(), !status.isEmpty, status != "active" {
                return
            }
            let name = (obj["name"] as? String) ?? (obj["base"] as? String)
            if let services = obj["services"] as? [[String: Any]],
               let apiService = services.first(where: { ($0["id"] as? String) == "api" || ($0["upstream"] as? String) == "api.bgm.tv" }) {
                if let urls = apiService["urls"] as? [String], let first = urls.first {
                    appendIfValid(first, label: name)
                    return
                }
                if let hosts = apiService["hosts"] as? [String], let first = hosts.first {
                    appendIfValid("https://\(first)", label: name)
                    return
                }
            }
            if let api = obj["api"] as? String {
                appendIfValid(api, label: name)
            } else if let base = obj["base"] as? String {
                appendIfValid(base, label: name)
            } else if let url = obj["url"] as? String {
                appendIfValid(url, label: name)
            }
        }
        if let dict = json as? [String: Any] {
            if let list = dict["mirrors"] { found.append(contentsOf: extractMirrorUrls(from: list)) }
            if let list = dict["data"] { found.append(contentsOf: extractMirrorUrls(from: list)) }
            if dict["services"] != nil || dict["api"] != nil || dict["base"] != nil || dict["url"] != nil {
                extractFromMirrorObject(dict)
            }
        } else if let array = json as? [Any] {
            for item in array {
                if let str = item as? String { appendIfValid(str) }
                else if let obj = item as? [String: Any] { extractFromMirrorObject(obj) }
            }
        }
        return found
    }

    private static func testMirror(url: String, label: String) async -> MirrorProbe {
        guard let target = URL(string: "\(url)/calendar") else {
            return MirrorProbe(url: url, label: label, latencyMs: nil, available: false)
        }
        let start = Date()
        var request = URLRequest(url: target, timeoutInterval: 6)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            let elapsed = Int(Date().timeIntervalSince(start) * 1000)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let parsed = try? JSONSerialization.jsonObject(with: data), parsed is [Any] else {
                return MirrorProbe(url: url, label: label, latencyMs: nil, available: false)
            }
            return MirrorProbe(url: url, label: label, latencyMs: elapsed, available: true)
        } catch {
            return MirrorProbe(url: url, label: label, latencyMs: nil, available: false)
        }
    }

    private func saveCustom() {
        let value = custom.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URLComponents(string: value), url.scheme?.lowercased() == "https",
              url.host?.isEmpty == false, url.user == nil, url.password == nil,
              url.query == nil, url.fragment == nil else {
            message = String(localized: "请输入完整的 HTTPS 接口地址。")
            return
        }
        base = value.hasSuffix("/") ? String(value.dropLast()) : value
        message = String(localized: "已保存，返回后会重新读取作品资料。")
    }
}

struct TmdbApiKeyView: View {
    @AppStorage("tracking.tmdb.apiKey") private var storedKey = ""
    @State private var draft = ""
    @State private var message: String?

    var body: some View {
        Form {
            Section {
                SecureField("留空使用内置 API Key", text: $draft)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .accessibilityIdentifier("tracking.tmdb.apiKey")
                Button("保存") {
                    storedKey = draft.trimmingCharacters(in: .whitespacesAndNewlines)
                    draft = storedKey
                    message = storedKey.isEmpty
                        ? String(localized: "已恢复使用内置 TMDB API Key。")
                        : String(localized: "已保存自定义 TMDB API Key。")
                }
                .accessibilityIdentifier("tracking.tmdb.save")
                if !storedKey.isEmpty {
                    Button("恢复默认", role: .destructive) {
                        storedKey = ""
                        draft = ""
                        message = String(localized: "已恢复使用内置 TMDB API Key。")
                    }
                    .accessibilityIdentifier("tracking.tmdb.reset")
                }
                if let message { Text(message).font(.caption).foregroundStyle(.secondary) }
            } header: {
                Text("自定义 TMDB API Key")
            } footer: {
                Text("可选配置。填写你自己的 TMDB v3 API Key；留空则使用应用内置配置。")
            }
        }
        .navigationTitle("TMDB API 设置")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { draft = storedKey }
    }
}

struct TrackingLocalWorkPicker: View {
    let mediaKind: String
    let onSelect: (IosSourceContent) -> Void
    @Environment(LibraryModel.self) private var library
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    private var works: [IosSourceContent] {
        var seen = Set<String>()
        return (library.favourites + library.history).map(\.content).filter {
            $0.mediaKind == mediaKind && seen.insert($0.id).inserted &&
                (query.isEmpty || $0.title.localizedCaseInsensitiveContains(query))
        }
    }

    var body: some View {
        List {
            if works.isEmpty {
                ContentUnavailableView("还没有可关联的作品", systemImage: "books.vertical",
                                       description: Text("先从内容源打开或收藏作品，再选择对应的网站条目。"))
            }
            ForEach(works, id: \.id) { work in
                Button { onSelect(work) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(work.title).foregroundStyle(.primary)
                        Text(work.sourceName).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .searchable(text: $query, prompt: "搜索收藏和最近阅读")
        .navigationTitle("选择本地作品").navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } } }
    }
}


private struct TrackingPanelSheet: Identifiable {
    let item: IosTrackingItem
    let connect: Bool
    var id: String { item.key + (connect ? "#connect" : "#progress") }
}

/// The works a title is bound to — the source's own plus each tracker's — as compact covers or rows. Tapping one makes
/// it the data the details page shows; the menu manages that tracker's progress, opens the site or removes the link.
struct TrackingBindingsPanel: View {
    @Environment(LibraryModel.self) private var library
    @Environment(SourcesModel.self) private var sources
    @AppStorage("tracking.bindings.layout") private var layout = "grid"
    let content: IosSourceContent
    let bindings: [IosTrackingItem]
    let selectedKey: String?
    var showsAdd = true
    var onAdd: () -> Void = {}
    let onChange: () -> Void
    @State private var busy = false
    @State private var error: String?
    @State private var sheet: TrackingPanelSheet?

    private var model: TrackingAccountsModel { library.trackingAccounts }
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("追踪关联").font(.headline)
                Spacer()
                Picker("布局", selection: $layout) {
                    Image(systemName: "square.grid.2x2").tag("grid")
                    Image(systemName: "list.bullet").tag("list")
                }.pickerStyle(.segmented).frame(width: 96)
                    .accessibilityIdentifier("tracking.bindings.layout")
                if showsAdd {
                    Button(action: onAdd) { Image(systemName: "plus.circle.fill").font(.title3) }
                        .buttonStyle(.plain).foregroundStyle(Color.accentColor)
                        .accessibilityLabel("添加关联").accessibilityIdentifier("tracking.bindings.add")
                }
            }
            if layout == "grid" {
                // Wider tiles for large text, so captions stay readable.
                let widths: (CGFloat, CGFloat) = typeSize.isAccessibilitySize ? (120, 160) : (62, 76)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: widths.0, maximum: widths.1), spacing: 8, alignment: .top)],
                          spacing: 10) {
                    sourceTile
                    ForEach(bindings, id: \.key) { tile($0) }
                }
            } else {
                VStack(spacing: 8) {
                    sourceRow
                    ForEach(bindings, id: \.key) { row($0) }
                }
            }
            if let error { Text(error).font(.caption).foregroundStyle(.red) }
        }
        .disabled(busy)
        .sheet(item: $sheet) { selection in
            NavigationStack {
                if let tracking = library.library?.tracking {
                    if selection.connect, let site = tracking.sites.first(where: { $0.id == selection.item.service }) {
                        TrackingAccountView(site: site, model: model)
                            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("完成") { sheet = nil } } }
                    } else {
                        TrackingProgressView(content: content, item: selection.item, tracking: tracking, model: model) { onChange() }
                    }
                }
            }
        }
    }

    // MARK: Tiles

    private func score(_ item: IosTrackingItem) -> String? {
        guard let value = item.score, item.scoreMax > 0, value.floatValue > 0 else { return nil }
        return String(format: "%.1f", value.floatValue / item.scoreMax * 10)
    }

    private var sourceScore: String? {
        content.sourceRating > 0 ? String(format: "%.1f", Double(content.sourceRating) * 10) : nil
    }

    private func supportsAccount(_ service: Int32) -> Bool {
        library.library?.tracking.sites.first(where: { $0.id == service })?.supportsAccount == true
    }

    private func supportsProgress(_ service: Int32) -> Bool {
        library.library?.tracking.sites.first(where: { $0.id == service })?.supportsProgress == true
    }

    private func syncCaption(_ item: IosTrackingItem) -> String? {
        guard supportsAccount(item.service) else { return nil }
        if model.accounts[item.service] == nil { return String(localized: "未登录") }
        if !supportsProgress(item.service) { return String(localized: "已登录") }
        return model.automatic(item.service) ? String(localized: "自动同步") : String(localized: "同步已关闭")
    }

    private var sourceTile: some View {
        Button { select(nil) } label: {
            tileLabel(selected: selectedKey == nil, caption: String(localized: "内容源"), title: content.title, sync: nil,
                      rating: sourceScore) {
                if let runtime = sources.runtime { CoverImage(runtime: runtime, content: content) }
                else { Rectangle().fill(.quaternary) }
            }
        }.buttonStyle(.plain).accessibilityIdentifier("tracking.useSource")
    }

    private func tile(_ item: IosTrackingItem) -> some View {
        Button { select(item) } label: {
            tileLabel(selected: selectedKey == item.key, caption: item.siteTitle, title: item.title,
                      sync: model.accounts[item.service] != nil && supportsProgress(item.service) && model.automatic(item.service),
                      rating: score(item)) {
                TrackingCoverImage(urlString: item.coverUrl) {
                    Rectangle().fill(.quaternary)
                }
            }
        }
        .buttonStyle(.plain)
        .contextMenu { menu(item) }
        .accessibilityIdentifier("tracking.display.\(item.service)")
    }

    private func tileLabel<Cover: View>(selected: Bool, caption: String, title: String, sync: Bool?,
                                        rating: String?, @ViewBuilder cover: () -> Cover) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Color.clear
                .aspectRatio(2 / 3, contentMode: .fit)
                .overlay { cover() }
                .clipped()
                .clipShape(.rect(cornerRadius: 8))
                .overlay { RoundedRectangle(cornerRadius: 8).stroke(selected ? Color.accentColor : .clear, lineWidth: 2.5) }
                .overlay(alignment: .topTrailing) {
                    if selected {
                        Image(systemName: "checkmark.circle.fill").font(.callout).foregroundStyle(.white, Color.accentColor).padding(3)
                    }
                }
                .overlay(alignment: .bottomLeading) {
                    if let rating {
                        HStack(spacing: 2) {
                            Image(systemName: "star.fill").font(.caption2.weight(.bold)).imageScale(.small)
                                .foregroundStyle(.yellow)
                            Text(rating).font(.caption2.weight(.semibold).monospacedDigit()).foregroundStyle(.white)
                        }
                            .padding(.horizontal, 5).padding(.vertical, 2)
                            .background(.black.opacity(0.6), in: .capsule).padding(4)
                            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    }
                }
                .overlay(alignment: .bottomTrailing) {
                    if sync == true {
                        Image(systemName: "arrow.triangle.2.circlepath").font(.caption2.weight(.bold)).foregroundStyle(.white)
                            .padding(4).background(.black.opacity(0.55), in: .circle).padding(4)
                    }
                }
            Text(caption).font(.caption2.weight(.semibold)).foregroundStyle(selected ? Color.accentColor : .secondary).lineLimit(1)
            Text(title).font(.caption2).lineLimit(2).multilineTextAlignment(.leading)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    // MARK: Rows

    private var sourceRow: some View {
        Button { select(nil) } label: {
            rowLabel(selected: selectedKey == nil, caption: [String(localized: "内容源原始资料"), sourceScore.map { "★ \($0)" }].compactMap { $0 }.joined(separator: " · "),
                     title: content.title) {
                if let runtime = sources.runtime { CoverImage(runtime: runtime, content: content) }
                else { Rectangle().fill(.quaternary) }
            }
        }.buttonStyle(.plain).accessibilityIdentifier("tracking.useSource")
    }

    private func row(_ item: IosTrackingItem) -> some View {
        Button { select(item) } label: {
            rowLabel(selected: selectedKey == item.key, caption: ["\(item.siteTitle)", score(item).map { "★ \($0)" }, syncCaption(item)].compactMap { $0 }.joined(separator: " · "),
                     title: item.title) {
                TrackingCoverImage(urlString: item.coverUrl) {
                    Rectangle().fill(.quaternary)
                }
            }
        }
        .buttonStyle(.plain)
        .contextMenu { menu(item) }
        .accessibilityIdentifier("tracking.display.\(item.service)")
    }

    private func rowLabel<Cover: View>(selected: Bool, caption: String, title: String,
                                       @ViewBuilder cover: () -> Cover) -> some View {
        HStack(spacing: 10) {
            cover().frame(width: 34, height: 50).clipped().clipShape(.rect(cornerRadius: 5))
            VStack(alignment: .leading, spacing: 2) {
                Text(caption).font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
                Text(title).font(.subheadline).lineLimit(1)
            }
            Spacer(minLength: 0)
            Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(selected ? Color.accentColor : .secondary)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    // MARK: Actions

    @ViewBuilder private func menu(_ item: IosTrackingItem) -> some View {
        if selectedKey != item.key { Button("用它的资料展示", systemImage: "checkmark.circle") { select(item) } }
        if supportsAccount(item.service) {
            if model.accounts[item.service] != nil {
                Button("追踪状态与评分", systemImage: "chart.line.uptrend.xyaxis") { sheet = TrackingPanelSheet(item: item, connect: false) }
            } else {
                Button("连接 \(item.siteTitle) 账号", systemImage: "person.badge.key") { sheet = TrackingPanelSheet(item: item, connect: true) }
            }
        }
        if let url = URL(string: item.url) { Link(destination: url) { Label("在 \(item.siteTitle) 打开", systemImage: "safari") } }
        Button("解除关联", systemImage: "link.badge.minus", role: .destructive) { unbind(item) }
    }

    private func select(_ item: IosTrackingItem?) {
        guard !busy, selectedKey != item?.key, let tracking = library.library?.tracking else { return }
        run { try await tracking.select(content: content, item: item) }
    }

    private func unbind(_ item: IosTrackingItem) {
        guard !busy, let tracking = library.library?.tracking else { return }
        run { try await tracking.unbind(content: content, service: item.service) }
    }

    private func run(_ body: @escaping () async throws -> Void) {
        busy = true; error = nil
        Task { @MainActor in
            defer { busy = false }
            do { try await body(); await library.refresh(); onChange() }
            catch { self.error = error.localizedDescription }
        }
    }
}
