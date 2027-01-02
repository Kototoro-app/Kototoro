import KototoroShared
import Observation
import Security
import SwiftUI

/// Owns the routed source runtime for the app's lifetime: Apple CMS sites run natively, extensions use the JVM.
/// Observed property by property, so a view redraws only for the values its body read.
@MainActor
@Observable
final class SourcesModel {
    /// The app's one runtime: the scene and the background update check share it, so the JVM session opens once.
    static let shared = SourcesModel()

    private(set) var sources: [IosSource] = [] {
        didSet {
            catalog = sources.map(SourceFacts.init)
            byName = Dictionary(catalog.map { ($0.name, $0.source) }, uniquingKeysWith: { first, _ in first })
            ecosystemKeys = Set(catalog.map(\.ecosystemKey))
            revision += 1
            refreshDiscovery()
        }
    }
    /// [sources] as Swift values in the same order, bridged once per catalog change: the source list and the source
    /// switches filter and sort thousands of these on every search keystroke.
    private(set) var catalog: [SourceFacts] = []
    /// Ecosystems with at least one installed source (the display menu's toggles).
    private(set) var ecosystemKeys: Set<String> = []
    /// Bumped whenever the catalog or the source settings change, for values views derive from both.
    private(set) var revision = 0
    private(set) var scores: IosSourceScores?

    private(set) var scoreRevision = 0
    private(set) var scoreStatisticsRevision = 0

    private func scoresChanged() {
        refreshDiscovery()
        scoreRevision += 1
        revision += 1
        searchSettingsRevision += 1
    }

    private func scoresStatisticsChanged() {
        scoreStatisticsRevision += 1
    }

    private var qualities: [String: IosSourceQuality] = [:] {
        didSet { discoveryRevision &+= 1 }
    }
    private var discoveryRevision = 0
    @ObservationIgnored private var discoveryTask: Task<Void, Never>?

    /// Recalculate when the catalog, consent, address or board changes, not while scrolling a row.
    func refreshDiscovery() {
        discoveryTask?.cancel()
        qualities = [:] // Drop stale state immediately, including when consent is withdrawn.
        guard scores?.download == true, let runtime, !sources.isEmpty else { return }
        let catalog = sources
        discoveryTask = Task { @MainActor [weak self] in
            let values = (try? await runtime.discoveryQualities(sources: catalog)) ?? [:]
            guard !Task.isCancelled else { return }
            self?.qualities = values
        }
    }

    func quality(_ source: IosSource) -> IosSourceQuality? { qualities[source.name] }

    func discoveryOrder<Row>(_ rows: [Row], by sort: SourceSort, source: (Row) -> IosSource) -> [Row] {
        guard sort.isQuality, let scores, !qualities.isEmpty, rows.count > 1 else { return rows }
        let values = rows.map(source)
        let pins = Set(values.filter(isPinned).map(\.name))
        return scores.discoveryOrder(sources: values, mode: sort.rawValue, pinned: pins, qualities: qualities).map { rows[$0.intValue] }
    }

    func recommended(_ list: [IosSource]) -> [IosSource] {
        let rest = list.filter { !isPinned($0) }
        return list.filter(isPinned) + (scores?.recommended(sources: rest) ?? rest)
    }
    /// Rows look their source up while scrolling; a linear scan bridged every Kotlin name of a large catalog.
    private var byName: [String: IosSource] = [:]

    func source(named name: String) -> IosSource? { byName[name] }

    func favouriteSourceTitle(for item: IosSourceContent, missing: [IosMissingSource]) -> String {
        item.favouriteSourceTitle(
            installed: source(named: item.sourceName)?.title,
            restored: missing.first { $0.key == item.sourceName }?.title
        )
    }

    private(set) var catalogRevision = 0
    private(set) var extensionError: String?
    private(set) var error: String?
    private(set) var isLoading = false
    private(set) var runtime: IosSources?
    /// Shared source switches, pins, manual positions and usage metrics; absent rows use defaults.
    private(set) var settings: [String: IosSourceSetting] = [:] {
        didSet {
            revision += 1
            // Usage metrics bump [revision] too; search targets only depend on switches, pins and manual positions.
            let next = settings.mapValues {
                SearchSetting(enabled: $0.enabled, pinned: $0.pinned, sortKey: $0.sortKey)
            }
            if next != searchSettings {
                searchSettings = next
                searchSettingsRevision += 1
            }
        }
    }
    private struct SearchSetting: Equatable {
        let enabled: Bool
        let pinned: Bool
        let sortKey: Int32
    }
    @ObservationIgnored private var searchSettings: [String: SearchSetting] = [:]
    /// Bumped only when a source's enabled/pinned/manual-order values change, not for usage metrics.
    private(set) var searchSettingsRevision = 0
    /// What a running search depends on. Unlike the cache key, an unrelated source's change leaves it equal.
    struct SearchSignature: Equatable {
        let hiddenKinds: String
        let selectionMediaKind: String?
        let pinnedOnly: Bool
        let showAdult: Bool
        /// The searched sources, in search order.
        let names: [String]
        /// Under [pinnedOnly] the library and history keep works of every pinned source, searchable or not.
        let localPinned: Set<String>
    }
    /// A search's source order, cached by the inputs that can change membership or manual order.
    struct SearchPlan {
        let key: String
        let signature: SearchSignature
        let sources: [IosSource]
        let pinned: [IosSource]
        let others: [IosSource]
        /// Every installed source that is pinned, including disabled ones and those outside the Space.
        let allPinnedNames: Set<String>
    }
    /// Written while a view's body reads them, so not observed. A few plans: a search sheet can sit over the tab.
    @ObservationIgnored private var searchPlanCache: [String: SearchPlan] = [:]
    @ObservationIgnored private var featuredCache: (key: String, sources: [IosSource])?

    /// Filter, order and pin the searchable catalog once per actual input change. Typing, result batches and usage
    /// metrics reuse this snapshot instead of sorting the whole catalog again.
    func searchPlan(hiddenKinds: String, selectionMediaKind: String?, pinnedOnly: Bool, showAdult: Bool,
                    customSpace: IosCustomSpace?) -> SearchPlan {
        let spaceKey = customSpace.map { space in
            [space.id, space.mediaKind ?? "", space.contentTypes.joined(separator: ","),
             space.languages.joined(separator: ","), space.sourceKinds.joined(separator: ",")]
                .joined(separator: "\u{1F}")
        } ?? ""
        let key = [String(catalogRevision), String(searchSettingsRevision), hiddenKinds,
                   selectionMediaKind ?? "", String(pinnedOnly), String(showAdult), spaceKey]
            .joined(separator: "\u{1E}")
        if let cached = searchPlanCache[key] { return cached }
        let kinds = SourceFilterOption.decode(hiddenKinds)
        var allPinnedNames = Set<String>()
        var matched: [(facts: SourceFacts, pinned: Bool, sortKey: Int32, offset: Int)] = []
        matched.reserveCapacity(catalog.count)
        for (offset, facts) in catalog.enumerated() {
            let setting = searchSettings[facts.name]
            let isPinned = setting?.pinned ?? false
            if isPinned { allPinnedNames.insert(facts.name) }
            guard setting?.enabled ?? facts.enabledByDefault,
                  showAdult || !facts.isAdult,
                  selectionMediaKind.map({ facts.mediaKind == $0 }) ?? !kinds.contains(facts.mediaKind),
                  !pinnedOnly || isPinned,
                  customSpace?.admits(source: facts.source) ?? true else { continue }
            matched.append((facts, isPinned, setting?.sortKey ?? Int32.max, offset))
        }
        matched.sort { lhs, rhs in
            lhs.sortKey != rhs.sortKey ? lhs.sortKey < rhs.sortKey : lhs.offset < rhs.offset
        }
        let pinned = matched.filter(\.pinned)
        let unpinned = matched.filter { !$0.pinned }.map(\.facts.source)
        let others = scores?.recommended(sources: unpinned) ?? unpinned
        let signature = SearchSignature(hiddenKinds: hiddenKinds, selectionMediaKind: selectionMediaKind,
                                        pinnedOnly: pinnedOnly, showAdult: showAdult,
                                        names: pinned.map(\.facts.name) + others.map(\.name),
                                        localPinned: pinnedOnly ? allPinnedNames : [])
        let plan = SearchPlan(key: key, signature: signature,
                              sources: pinned.map(\.facts.source) + others,
                              pinned: pinned.map(\.facts.source), others: others,
                              allPinnedNames: allPinnedNames)
        if searchPlanCache.count >= 4 { searchPlanCache.removeAll() }
        searchPlanCache[key] = plan
        return plan
    }

    /// Pinned sources, then the most recently used. Sorted again only when the plan or the stored settings change,
    /// not on every keystroke of the idle search page.
    func featuredSources(of plan: SearchPlan) -> [IosSource] {
        let key = "\(revision)\u{1E}\(plan.key)"
        if let featuredCache, featuredCache.key == key { return featuredCache.sources }
        let featured = Array((plan.pinned + ordered(plan.others, by: .lastUsed)).prefix(8))
        featuredCache = (key, featured)
        return featured
    }
    @ObservationIgnored nonisolated(unsafe) private var ownedRuntime: IosSources?
    @ObservationIgnored private var videoSources: IosVideoSources?
    /// Legado (阅读) book sources: stored in the shared table, run by the embedded JVM (see `LegadoImportView`).
    @ObservationIgnored private(set) var legadoSources: IosLegadoSources?
    /// LNReader JS plugins, run on JavaScriptCore without the embedded JVM.
    @ObservationIgnored private(set) var lnReaderPlugins: IosLNReaderPlugins?
    @ObservationIgnored private var library: IosLibrary?
    private let appVersion = max(
        1, Int32(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1") ?? 1
    )
    let previewLabel: String? = {
        guard let url = Bundle.main.resourceURL?.appendingPathComponent("jvm/sources/preview.json"),
              let data = try? Data(contentsOf: url),
              let value = try? JSONSerialization.jsonObject(with: data) as? [String: String] else { return nil }
        return value["label"]
    }()

    var videoSourceList: [IosSource] { sources.filter { $0.kind == "video" } }
    var extensionSourceList: [IosSource] { sources.filter { $0.kind == "extension" } }

    static let ecosystems: [(id: String, title: String, icon: String)] = [
        ("LOCAL", String(localized: "本地作品"), "folder"),
        ("MIHON", String(localized: "Mihon 漫画"), "book.closed"),
        ("TSUNDOKU", String(localized: "Tsundoku 小说"), "text.book.closed"),
        ("IREADER", String(localized: "IReader 小说"), "books.vertical"),
        ("ANIYOMI", String(localized: "Aniyomi 动漫"), "play.rectangle"),
        ("JAR", String(localized: "解析器插件（kototoro / kotatsu / UMA）"), "shippingbox"),
        ("CLOUDSTREAM", String(localized: "Cloudstream 影视"), "film.stack"),
        ("TVBOX", String(localized: "苹果 CMS / TVBox 影视"), "play.tv"),
        ("LEGADO", String(localized: "阅读（Legado）书源"), "books.vertical"),
        ("LNREADER", String(localized: "LNReader 小说插件"), "books.vertical"),
    ]

    struct BrowseInventory {
        var kinds = Set<String>()
        var pins: [IosSource] = []
        /// Enabled sources that are not pinned, most recently used first, then in manual order.
        var others: [IosSource] = []
        var hasOnlineSource = false
    }
    /// Written while a view's body reads `browseInventory`, so it must not be observed: a tracked write there would
    /// invalidate the reading view again.
    @ObservationIgnored private var inventoryCache: (key: String, inventory: BrowseInventory)?

    /// One Kotlin catalog pass per settings/catalog revision, not per hero or recommendation refresh.
    /// Global availability must not depend on the selected Space or the content-source page's filters.
    func browseInventory(showAdult: Bool, sort: SourceSort = .manual) -> BrowseInventory {
        let key = "\(revision)|\(showAdult)|\(sort.rawValue)|\(sort.isQuality ? discoveryRevision : 0)"
        if let inventoryCache, inventoryCache.key == key { return inventoryCache.inventory }
        var inventory = BrowseInventory()
        for source in sources where isEnabled(source) && (showAdult || !source.isAdult) {
            inventory.kinds.insert(source.mediaKind)
            if !inventory.hasOnlineSource && source.kind != "local" { inventory.hasOnlineSource = true }
            if isPinned(source) { inventory.pins.append(source) } else { inventory.others.append(source) }
        }
        inventory.pins = ordered(inventory.pins)
        // Read each source's keys once: a large catalog would otherwise bridge every name twice per comparison.
        inventory.others = inventory.others.enumerated().map { offset, source -> (IosSource, Int64, Int32, Int) in
            let setting = settings[source.name]
            return (source, setting?.lastUsedAt ?? 0, setting?.sortKey ?? Int32.max, offset)
        }.sorted { lhs, rhs in
            if lhs.1 != rhs.1 { return lhs.1 > rhs.1 }
            return lhs.2 != rhs.2 ? lhs.2 < rhs.2 : lhs.3 < rhs.3
        }.map(\.0)
        if sort.isQuality {
            inventory.others = discoveryOrder(inventory.others, by: sort) { $0 }
        } else {
            inventory.others = scores?.recommended(sources: inventory.others) ?? inventory.others
        }
        inventoryCache = (key, inventory)
        return inventory
    }

    func availableKinds(showAdult: Bool) -> Set<String> {
        browseInventory(showAdult: showAdult).kinds
    }

    func isEnabled(_ source: IosSource) -> Bool { settings[source.name]?.enabled ?? Self.defaultEnabled(source) }
    func isPinned(_ source: IosSource) -> Bool { settings[source.name]?.pinned ?? false }
    func isNewSource(_ source: IosSource) -> Bool { settings[source.name]?.addedIn == appVersion }

    func isEnabled(_ facts: SourceFacts) -> Bool { settings[facts.name]?.enabled ?? facts.enabledByDefault }
    func isPinned(_ facts: SourceFacts) -> Bool { settings[facts.name]?.pinned ?? false }
    func isNewSource(_ facts: SourceFacts) -> Bool { settings[facts.name]?.addedIn == appVersion }

    /// [ordered(_:by:)] over snapshots: each source's sort keys are read once, not twice per comparison.
    func ordered(_ list: [SourceFacts], by sort: SourceSort) -> [SourceFacts] {
        guard !list.isEmpty else { return [] }
        let keyed = list.enumerated().map { offset, facts in
            let setting = settings[facts.name]
            return (facts: facts, offset: offset, sortKey: setting?.sortKey ?? Int32.max,
                    lastUsed: setting?.lastUsedAt ?? 0, count: setting?.storedContentCount ?? 0)
        }
        let ordered = keyed.sorted { lhs, rhs in
            switch sort {
            case .manual, .recommended, .communityPopularity, .stability:
                break
            case .title:
                let comparison = lhs.facts.title.localizedStandardCompare(rhs.facts.title)
                if comparison != .orderedSame { return comparison == .orderedAscending }
            case .lastUsed:
                if lhs.lastUsed != rhs.lastUsed { return lhs.lastUsed > rhs.lastUsed }
            case .popularity:
                if lhs.count != rhs.count { return lhs.count > rhs.count }
            }
            return lhs.sortKey != rhs.sortKey ? lhs.sortKey < rhs.sortKey : lhs.offset < rhs.offset
        }.map(\.facts)
        return discoveryOrder(ordered, by: sort) { $0.source }
    }

    /// The unsaved browse order groups ecosystems before preserving each catalog's own positions.
    private static func catalogOrder(_ list: [IosSource]) -> [IosSource] {
        let browse = ecosystems.flatMap { ecosystem in
            list.filter { SourceFilterOption.ecosystemKey($0) == ecosystem.id }
        }
        let known = Set(browse.map(\.name))
        return browse + list.filter { !known.contains($0.name) }
    }

    /// Manual order: saved positions first, then the catalog's own order for sources never arranged.
    func ordered(_ list: [IosSource]) -> [IosSource] {
        list.enumerated().sorted { lhs, rhs in
            let left = settings[lhs.element.name]?.sortKey ?? Int32.max
            let right = settings[rhs.element.name]?.sortKey ?? Int32.max
            return left != right ? left < right : lhs.offset < rhs.offset
        }.map(\.element)
    }

    /// Ties retain manual order; sections keep pinned sources first independently of the selected sort.
    func ordered(_ list: [IosSource], by sort: SourceSort) -> [IosSource] {
        guard !list.isEmpty else { return [] }
        if sort.isQuality { return discoveryOrder(ordered(list), by: sort) { $0 } }
        if sort == .manual { return ordered(list) }
        return list.enumerated().sorted { lhs, rhs in
            switch sort {
            case .manual, .recommended, .communityPopularity, .stability:
                let left = settings[lhs.element.name]?.sortKey ?? Int32.max
                let right = settings[rhs.element.name]?.sortKey ?? Int32.max
                return left != right ? left < right : lhs.offset < rhs.offset
            case .title:
                let comparison = lhs.element.title.localizedStandardCompare(rhs.element.title)
                if comparison != .orderedSame { return comparison == .orderedAscending }
                let left = settings[lhs.element.name]?.sortKey ?? Int32.max
                let right = settings[rhs.element.name]?.sortKey ?? Int32.max
                return left != right ? left < right : lhs.offset < rhs.offset
            case .lastUsed:
                let left = settings[lhs.element.name]?.lastUsedAt ?? 0
                let right = settings[rhs.element.name]?.lastUsedAt ?? 0
                if left != right { return left > right }
                let leftKey = settings[lhs.element.name]?.sortKey ?? Int32.max
                let rightKey = settings[rhs.element.name]?.sortKey ?? Int32.max
                return leftKey != rightKey ? leftKey < rightKey : lhs.offset < rhs.offset
            case .popularity:
                let left = settings[lhs.element.name]?.storedContentCount ?? 0
                let right = settings[rhs.element.name]?.storedContentCount ?? 0
                if left != right { return left > right }
                let leftKey = settings[lhs.element.name]?.sortKey ?? Int32.max
                let rightKey = settings[rhs.element.name]?.sortKey ?? Int32.max
                return leftKey != rightKey ? leftKey < rightKey : lhs.offset < rhs.offset
            }
        }.map(\.element)
    }

    func videoSiteSettings(_ id: String) async throws -> IosVideoSiteSettings {
        guard let videoSources else { throw CancellationError() }
        return try await videoSources.settings(id: id)
    }

    /// Saves a CMS site's address and User-Agent; the runtime drops its cached site state to pick them up.
    func updateVideoSite(_ id: String, api: String, userAgent: String) async throws {
        guard let videoSources else { throw CancellationError() }
        try await videoSources.updateSettings(id: id, api: api, userAgent: userAgent)
        try await runtime?.reloadVideoSites()
    }

    func recordUsage(sourceName: String) async {
        guard let library, let source = byName[sourceName] else { return }
        do {
            if settings[sourceName] == nil {
                // Materialize effective positions before inserting a usage row, preserving the catalog's manual order.
                let manual = ordered(Self.catalogOrder(sources))
                try await library.setSourceOrder(names: manual.map(\.name),
                    enabled: manual.map { KotlinBoolean(value: isEnabled($0)) })
            }
            try await library.recordSourceUsage(name: sourceName, enabled: isEnabled(source))
            try await reloadSettings()
        } catch { self.error = error.localizedDescription }
    }

    func refreshSettings() async {
        do { try await reloadSettings() }
        catch { self.error = error.localizedDescription }
    }

    func setPinned(_ source: IosSource, _ pinned: Bool) async {
        guard let library else { return }
        do {
            try await library.setSourcePinned(name: source.name, pinned: pinned)
            try await reloadSettings()
        } catch { self.error = error.localizedDescription }
    }

    /// Saves [list] as the manual order, keeping every source's current on/off state.
    func saveOrder(_ list: [IosSource]) async {
        guard let library, !list.isEmpty else { return }
        do {
            try await library.setSourceOrder(names: list.map(\.name),
                                             enabled: list.map { KotlinBoolean(value: isEnabled($0)) })
            try await reloadSettings()
        } catch { self.error = error.localizedDescription }
    }

    private func reloadSettings() async throws {
        guard let rows = try await library?.sourceSettings() else { return }
        settings = Dictionary(rows.map { ($0.name, $0) }, uniquingKeysWith: { first, _ in first })
    }

    /// Like Android's first-run selection: an extension or plugin covering several languages starts with only the
    /// user's own (and language-agnostic) sources; single-language extensions and native sites are all enabled.
    static func defaultEnabled(_ source: IosSource) -> Bool {
        guard source.kind == "extension", source.groupLanguages > 1 else { return true }
        return SourceLanguage.isUserLanguage(source.locale)
    }

    func setEnabled(_ list: [IosSource], _ enabled: Bool) async {
        guard let library, !list.isEmpty else { return }
        do {
            try await library.setSourcesEnabled(names: list.map(\.name), enabled: enabled)
            try await reloadSettings()
        } catch { self.error = error.localizedDescription }
    }

    /// Sources of one ecosystem (TVBOX: the native Apple CMS / TVBox sites), filtered by search and adult setting;
    /// disabled sources are left out unless [includeDisabled].
    func sources(_ ecosystem: String, query: String, showAdult: Bool, includeDisabled: Bool = false) -> [IosSource] {
        let text = query.trimmingCharacters(in: .whitespaces)
        let pool = switch ecosystem {
        case "TVBOX": videoSourceList
        case "LOCAL": sources.filter { $0.kind == "local" }
        case "LNREADER": sources.filter { $0.kind == "lnreader" }
        default: extensionSourceList.filter { $0.ecosystem == ecosystem }
        }
        return pool.filter { source in
            (includeDisabled || isEnabled(source)) && (showAdult || !source.isAdult) &&
                (text.isEmpty || source.title.localizedCaseInsensitiveContains(text) ||
                 source.name.localizedCaseInsensitiveContains(text))
        }
    }

    deinit { ownedRuntime?.close() }

    func attach(_ library: IosLibrary) {
        guard runtime == nil else { return }
        self.library = library
        let store = IosVideoSources(library: library)
        videoSources = store
        let plugins = IosLNReaderPlugins(library: library, webRenderer: LNReaderWebRenderer.shared)
        lnReaderPlugins = plugins
        // Imported files live next to the reader's picture store, so local pages use the same `<sha256>.img` files.
        let data = try? NativeSourceTransport.dataDirectory
        // The embedded JVM reads the book sources from this file beside its preferences.
        if NativeSourceTransport.isAvailable {
            legadoSources = IosLegadoSources(library: library,
                                             mirrorPath: data?.appendingPathComponent("legado/sources.json").path)
        }
        let createdRuntime = IosSources(transport: NativeSourceTransport.isAvailable ? NativeSourceTransport() : nil,
                                        videoSources: store,
                                        localDirectory: data?.appendingPathComponent("local", isDirectory: true).path,
                                        imageDirectory: data?.appendingPathComponent("images", isDirectory: true).path,
                                        lnReaderPlugins: plugins)
        createdRuntime.attachLibrary(library: library)
        let storage = DeviceScoreStorage(
            onChange: { [weak self] in self?.scoresChanged() },
            onStatisticsChange: { [weak self] in self?.scoresStatisticsChanged() }
        )
        let service = IosSourceScores(library: library, storage: storage, zone: TimeZone.current.identifier)
        createdRuntime.attachScores(service: service)
        scores = service
        runtime = createdRuntime
        ownedRuntime = createdRuntime
    }

    /// The runtime with its catalog, for work without the UI (a background launch builds it on its own).
    func prepared(_ library: IosLibrary) async -> IosSources? {
        attach(library)
        while isLoading { try? await Task.sleep(for: .milliseconds(100)) }
        if catalogRevision == 0 { await load() }
        return catalogRevision > 0 ? runtime : nil
    }

    @ObservationIgnored private var reloadPending = false
    @ObservationIgnored private var activeLoadTask: Task<Void, Never>?

    func load() async {
        guard runtime != nil else { return }
        if let activeLoadTask {
            // An import or delete may finish while startup is still loading; wait and run once more so its rows appear.
            reloadPending = true
            await activeLoadTask.value
            return
        }
        let task = Task { @MainActor [weak self] in
            guard let self else { return }
            self.isLoading = true
            defer {
                self.isLoading = false
                self.activeLoadTask = nil
            }
            repeat {
                self.reloadPending = false
                await self.performLoad()
            } while self.reloadPending
        }
        activeLoadTask = task
        await task.value
    }

    private func performLoad() async {
        guard let runtime else { return }
        error = nil
        do {
            // Book sources restored from a backup or synced in reach the JVM before it lists its sources.
            try? await legadoSources?.publish()
            let catalog = try await runtime.catalog()
            var rows = try await library?.sourceSettings() ?? []
            if let library {
                let existing = Dictionary(rows.map { ($0.name, $0.enabled) }, uniquingKeysWith: { first, _ in first })
                let ordered = Self.catalogOrder(catalog.sources)
                let defaults = UserDefaults.standard
                try await library.registerSourceCatalog(names: ordered.map(\.name),
                    enabled: ordered.map { KotlinBoolean(value: existing[$0.name] ?? Self.defaultEnabled($0)) },
                    appVersion: appVersion, baseline: defaults.integer(forKey: "sources.catalogVersion") == 0)
                // A failed or empty startup must not mark a partial catalog as the initial baseline.
                if catalog.extensionError == nil && !catalog.sources.isEmpty {
                    defaults.set(Int(appVersion), forKey: "sources.catalogVersion")
                }
                rows = try await library.sourceSettings()
                try await library.recovery.remember(sources: catalog.sources)
            }
            settings = Dictionary(rows.map { ($0.name, $0) }, uniquingKeysWith: { first, _ in first })
            sources = catalog.sources
            catalogRevision += 1
            library?.updateSources(sources: catalog.sources)
            extensionError = catalog.extensionError
        } catch is CancellationError {
            return
        } catch {
            self.error = error.localizedDescription
        }
    }

    /// Returns a short summary for the import sheet, or throws with the reason nothing was imported.
    func importSource(url: String, title: String) async throws -> String {
        guard let videoSources, let runtime else { throw CancellationError() }
        let summary = try await videoSources.importFrom(url: url.trimmingCharacters(in: .whitespacesAndNewlines),
                                                        title: title)
        try await runtime.sourcesChanged()
        await load()
        var text = String(localized: "已导入 \(summary.imported) 个站点")
        if summary.skippedSpiderSites > 0 { text += String(localized: "，跳过 \(summary.skippedSpiderSites) 个需要爬虫运行时的站点") }
        return text
    }

    /// Imports Legado book sources from a link or from a catalog's text; returns the summary the sheet shows.
    func importLegado(url: String? = nil, text: String? = nil) async throws -> String {
        guard let legadoSources, let runtime else { throw CancellationError() }
        let summary: IosLegadoImportSummary
        if let url {
            summary = try await legadoSources.importFrom(url: url)
        } else {
            summary = try await legadoSources.importText(text: text ?? "")
        }
        try await runtime.sourcesChanged()
        await load()
        var result = String(localized: "已导入 \(summary.imported) 个书源")
        if summary.skipped > 0 { result += String(localized: "，跳过 \(summary.skipped) 个音频、文件或无网址的书源") }
        return result
    }

    /// Reloads the catalog after LNReader plugins were installed, updated or removed.
    func pluginsChanged() async {
        do { try await runtime?.sourcesChanged() } catch { self.error = error.localizedDescription }
        await load()
    }

    func delete(_ source: IosSource) async {
        guard let videoSources, let runtime else { return }
        do {
            if source.ecosystem == "LEGADO", let legadoSources {
                try await legadoSources.delete(id: source.name)
            } else if source.kind == "lnreader" {
                try await lnReaderPlugins?.delete(id: source.name)
            } else {
                try await videoSources.delete(id: source.name)
            }
            try await runtime.sourcesChanged()
            sources.removeAll { $0.name == source.name }
            catalogRevision += 1
        } catch {
            self.error = error.localizedDescription
        }
    }
}

enum SourceListLayout: String { case list, grid }

/// How the browse list groups sources: by where they come from, by what they offer, or not at all.
enum SourceGrouping: String, CaseIterable, Identifiable {
    case ecosystem, content, none
    var id: String { rawValue }
    var title: String {
        switch self {
        case .ecosystem: String(localized: "按来源类型")
        case .content: String(localized: "按内容类型")
        case .none: String(localized: "不分组")
        }
    }
}

enum SourceSort: String, CaseIterable, Identifiable {
    case manual, title, lastUsed, popularity
    case recommended = "RECOMMENDED"
    case communityPopularity = "COMMUNITY_POPULARITY"
    case stability = "STABILITY"

    var isQuality: Bool { self == .recommended || self == .communityPopularity || self == .stability }
    var id: String { rawValue }
    var title: String {
        switch self {
        case .manual: String(localized: "手动顺序")
        case .title: String(localized: "名称")
        case .lastUsed: String(localized: "最近使用")
        case .popularity: String(localized: "本机书库数量")
        case .recommended: String(localized: "推荐")
        case .communityPopularity: String(localized: "社区热度")
        case .stability: String(localized: "稳定性")
        }
    }
}

/// The browse tab: one home page (lead, up next, the site's rail, suggestions); the source list is one tap away under
/// “内容源”, and every rail's “全部” opens the existing full page.
struct SourcesView: View {
    /// Only an action reads it, so this body does not depend on it: an `@Observable` model is tracked wherever a body
    /// reads it, however the view holds it. The home page observes what it shows; the preview sheet only reads it.
    let library: LibraryModel
    var model: SourcesModel
    /// The tracking work opened from the home, pushed as a full details page.
    @State private var trackingWork: HomeTrackingWork?
    /// Content types hidden by the former display-menu toggles; migrated once into the page's kind switch.
    @AppStorage("sources.hiddenKinds") private var hiddenKinds = ""
    @AppStorage("sources.kind") private var pageKind = ""

    var body: some View {
        NavigationStack {
            BrowseHomeView(model: model, onPreview: previewTracking)
                // Value-based like the source route, so both live in one stack path; a closure link pushed from the
                // home's toolbar was dropped and re-pushed when a source was opened from the catalog.
                .navigationDestination(for: SourceCatalogRoute.self) { route in
                    switch route {
                    // One page: the source list is its first tab, extensions and repositories the other two.
                    case .catalog: RepositoriesView(startTab: RepositoriesView.sourcesTab)
                    case .market: RepositoriesView()
                    }
                }
                .navigationDestination(for: SourceRoute.self) { route in
                    if let runtime = model.runtime {
                        SourceBrowseView(runtime: runtime, source: route.source)
                    }
                }
                // Presentation belongs to the screen, not a row that can be recreated as source usage changes.
                .navigationDestination(item: $trackingWork) { work in
                    SourceDetailsView(trackingItem: work.selection.item, tracking: work.selection.tracking)
                        .environment(\.detailsZoom, work.zoom)
                }
                .onAppear(perform: migrateHiddenKinds)
        }
    }

    private func previewTracking(_ item: IosTrackingItem, zoom: DetailsZoom?) {
        guard let tracking = library.library?.tracking else { return }
        trackingWork = HomeTrackingWork(selection: TrackingPreviewSelection(item: item, tracking: tracking), zoom: zoom)
    }

    /// A tracking work with the home cover it zooms out of, carried together into the destination.
    private struct HomeTrackingWork: Hashable {
        let selection: TrackingPreviewSelection
        let zoom: DetailsZoom?
        static func == (lhs: Self, rhs: Self) -> Bool { lhs.selection == rhs.selection && lhs.zoom?.id == rhs.zoom?.id }
        func hash(into hasher: inout Hasher) {
            hasher.combine(selection)
            hasher.combine(zoom?.id)
        }
    }

    /// The former menu hid kinds; one remaining kind becomes the switch's selection, anything else shows all.
    private func migrateHiddenKinds() {
        guard !hiddenKinds.isEmpty else { return }
        let visible = Set(SourceFilterOption.kinds.map(\.id)).subtracting(SourceFilterOption.decode(hiddenKinds))
        if visible.count == 1, let only = visible.first { pageKind = only }
        hiddenKinds = ""
    }
}

/// The installed sources: grouping, sort, layout, pins, migration and the display menu. The 来源 tab of the
/// 内容源 page (`RepositoriesView`), which owns the search field, the tabs and the add menu.
struct SourceCatalogContent: View {
    /// Read only in actions, never in this body: an `@Observable` model is tracked wherever a body reads it, and the
    /// library changes often (update checks, refreshes), which would rebuild and re-diff the whole source list
    /// mid-scroll.
    let library: LibraryModel
    var model: SourcesModel
    /// The page's search text once typing pauses: every applied query filters and regroups the whole catalog.
    let appliedQuery: String
    /// Shows the switched-off sources on the page's 扩展 tab, without pushing another screen.
    let manage: () -> Void
    /// Opens the page's add sheet.
    let add: () -> Void
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("sources.layout") private var layout = SourceListLayout.list
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage("sources.kind") private var pageKind = ""
    @AppStorage("sources.hiddenEcosystems") private var hiddenEcosystems = ""
    @AppStorage("sources.grouping") private var grouping = SourceGrouping.ecosystem
    @AppStorage("sources.sort") private var sort = SourceSort.manual
    @AppStorage("sources.newOnly") private var newOnly = false
    @State private var reordering = false
    @State private var migration: LibraryMigrationRequest?
    /// The grid page's content width, measured once at the page rather than by every grid or tile.
    @State private var contentWidth: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.openSpaceSwitcher) private var openSpaceSwitcher

    private struct DisplaySources {
        let sections: [(id: String, title: String, sources: [SourceFacts])]
        let newSourceCount: Int
    }

    /// Content types among the enabled sources, independent of the search text so the switch stays put.
    private var availableKinds: Set<String> { model.availableKinds(showAdult: showAdult) }

    /// The content space, or this page's own switch while spaces are off.
    private var kind: String? {
        if spacesEnabled { return ContentSpace.kind(space) }
        return ContentKindPicker.effective(pageKind, available: availableKinds)
    }

    private var displaySources: DisplaySources {
        let hidden = SourceFilterOption.decode(hiddenEcosystems)
        let selectedKind = kind
        let text = appliedQuery.trimmingCharacters(in: .whitespaces)
        let custom = spacesEnabled ? ContentSpace.activeCustom() : nil

        let filtered = model.catalog.filter { source in
            guard model.isEnabled(source) else { return false }
            if !showAdult && source.isAdult { return false }
            if let selectedKind, source.mediaKind != selectedKind { return false }
            if hidden.contains(source.ecosystemKey) { return false }
            if !text.isEmpty && !source.matches(text) { return false }
            // Last: the only check that still calls into Kotlin.
            if let custom, !custom.admits(source: source.source) { return false }
            return true
        }

        let newCount = filtered.reduce(0) { model.isNewSource($1) ? $0 + 1 : $0 }
        let visible = model.ordered(filtered.filter { !newOnly || model.isNewSource($0) }, by: sort)
        var pinned: [SourceFacts] = []
        var rest: [SourceFacts] = []
        pinned.reserveCapacity(min(visible.count, 8))
        rest.reserveCapacity(visible.count)
        for source in visible {
            if model.isPinned(source) { pinned.append(source) }
            else { rest.append(source) }
        }
        var result: [(id: String, title: String, sources: [SourceFacts])] = []
        if !pinned.isEmpty { result.append(("pinned", String(localized: "置顶"), pinned)) }
        switch effectiveGrouping {
        case .ecosystem:
            let grouped = Dictionary(grouping: rest, by: \.ecosystemKey)
            for ecosystem in SourcesModel.ecosystems {
                if let members = grouped[ecosystem.id], !members.isEmpty {
                    result.append((ecosystem.id, ecosystem.title, members))
                }
            }
        case .content:
            let grouped = Dictionary(grouping: rest, by: \.mediaKind)
            for kind in SourceFilterOption.kinds {
                if let members = grouped[kind.id], !members.isEmpty {
                    result.append((kind.id, kind.title, members))
                }
            }
        case .none:
            if !rest.isEmpty { result.append(("all", pinned.isEmpty ? String(localized: "全部来源") : String(localized: "其他来源"), rest)) }
        }
        return DisplaySources(sections: result, newSourceCount: newCount)
    }

    /// Switched-off sources the 扩展 tab will list: adult ones only while adult content is shown there too.
    private var disabledCount: Int {
        model.catalog.reduce(0) { !model.isEnabled($1) && (showAdult || !$1.isAdult) ? $0 + 1 : $0 }
    }
    private var isKindSelected: Bool { kind != nil }

    /// Grouping by content type only means something while every kind is shown; a single kind groups by source
    /// type and the stored choice returns with “全部”.
    private var effectiveGrouping: SourceGrouping {
        isKindSelected && grouping == .content ? .ecosystem : grouping
    }

    private var filtersActive: Bool {
        newOnly || !hiddenEcosystems.isEmpty
    }

    var body: some View {
        sourcePage
            // The bar keeps the tabs' names and no subtitle of this tab's own, so the tabs stand where the other
            // tabs have them; the space switch heads the list instead.
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { displayMenu }
            }
            .sheet(isPresented: $reordering) { SourceOrderSheet() }
            .sheet(item: $migration) { request in
                NavigationStack { BatchMigrationView(contents: request.contents) }
            }
    }

    private var sourcePage: some View {
        let display = displaySources
        return Group {
            if layout == .grid { grid(display) } else { list(display) }
        }
        .overlay { if model.isLoading && model.sources.isEmpty { ProgressView("正在读取源…") } }
    }

    // MARK: Layouts

    private func list(_ display: DisplaySources) -> some View {
        List {
            if spacesEnabled { Section { spaceRow } }
            if !spacesEnabled && ContentKindPicker.isShown(availableKinds) {
                Section { ContentKindPicker(selection: $pageKind, available: availableKinds) }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
            }
            statusSections
            if display.newSourceCount > 0 { Section { newSourcesNotice(count: display.newSourceCount) } }
            ForEach(display.sections, id: \.id) { section in
                Section("\(section.title) · \(section.sources.count)") {
                    ForEach(section.sources, id: \.name) { facts in
                        let source = facts.source
                        sourceLink(facts)
                            .contextMenu { sourceActions(source) }
                            .swipeActions(edge: .leading) {
                                let pinned = model.isPinned(facts)
                                Button(pinned ? "取消置顶" : "置顶", systemImage: pinned ? "pin.slash" : "pin") {
                                    Task { await model.setPinned(source, !pinned) }
                                }
                                .tint(.orange)
                            }
                            .swipeActions {
                                if facts.kind == "video" {
                                    Button("删除", systemImage: "trash", role: .destructive) { Task { await model.delete(source) } }
                                } else {
                                    Button("关闭", systemImage: "eye.slash") { Task { await model.setEnabled([source], false) } }
                                }
                            }
                    }
                }
            }
            emptyState(hasSections: !display.sections.isEmpty)
            if disabledCount > 0 { Section { disabledFooter } }
        }
        .headerProminence(.increased)
    }

    /// Four columns on a 390 pt or wider phone, three on a 375 pt one.
    private static let tileMinimum: CGFloat = 80
    private static let tileSpacing = AppSpacing.item

    /// Side insets of each section's grid.
    private static let gridInset = AppSpacing.page

    /// Matches the adaptive grid's column count, so the frame equals the rows the grid lays out.
    private func gridHeight(count: Int) -> CGFloat? {
        let gridWidth = contentWidth - 2 * Self.gridInset
        guard gridWidth >= Self.tileMinimum, count > 0 else { return nil }
        let tileHeight = SourceTile.height(dynamicTypeSize)
        let columns = max(1, Int((gridWidth + Self.tileSpacing) / (Self.tileMinimum + Self.tileSpacing)))
        let rows = (count + columns - 1) / columns
        return CGFloat(rows) * tileHeight + CGFloat(rows - 1) * Self.tileSpacing
    }

    private func grid(_ display: DisplaySources) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: AppSpacing.section) {
                if spacesEnabled {
                    spaceRow
                        .padding(.horizontal, 16).padding(.vertical, 11)
                        .background(Color(uiColor: .secondarySystemGroupedBackground),
                                    in: RoundedRectangle(cornerRadius: AppShape.card, style: .continuous))
                        .padding(.horizontal, AppSpacing.page)
                }
                if !spacesEnabled && ContentKindPicker.isShown(availableKinds) {
                    ContentKindPicker(selection: $pageKind, available: availableKinds)
                        .padding(.horizontal, AppSpacing.page)
                }
                if let error = model.error {
                    Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(.red).padding(.horizontal)
                        .accessibilityIdentifier("sources.error")
                }
                if NativeSourceTransport.isAvailable {
                    if let error = model.extensionError {
                        Text(error).foregroundStyle(.red).padding(.horizontal).accessibilityIdentifier("sources.extensionError")
                    }
                    if showsRuntimeBanner {
                        runtimeLabel.padding(.horizontal, AppSpacing.page)
                    }
                }
                if display.newSourceCount > 0 {
                    newSourcesNotice(count: display.newSourceCount).padding(.horizontal, AppSpacing.page)
                }
                ForEach(display.sections, id: \.id) { section in
                    VStack(alignment: .leading, spacing: AppSpacing.group) {
                        Text("\(section.title) · \(section.sources.count)")
                            .font(.sectionTitle)
                            .accessibilityAddTraits(.isHeader)
                            .padding(.horizontal, AppSpacing.page)
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: Self.tileMinimum), spacing: Self.tileSpacing)],
                                  spacing: Self.tileSpacing) {
                            ForEach(section.sources, id: \.name) { facts in
                                NavigationLink { SourceBrowseDestination(source: facts.source) } label: {
                                    SourceTile(runtime: model.runtime, source: facts.source,
                                               quality: model.quality(facts.source))
                                }
                                    .buttonStyle(.plain)
                                    .accessibilityIdentifier("source.\(facts.name)")
                                    .contextMenu { sourceActions(facts.source) }
                            }
                        }
                        // Lazy grids report estimated heights for rows out of view, and returning from a source or
                        // the background re-estimates them, moving a deep position into another group. Neither one
                        // grid with sections nor scrollPosition(id:) keeps it (both reproduced the jump), so each
                        // section takes its exact height: every tile has the same height from its fonts, and rows
                        // follow the column count of the page's measured width.
                        .frame(height: gridHeight(count: section.sources.count), alignment: .top)
                        .padding(.horizontal, Self.gridInset)
                    }
                }
                emptyState(hasSections: !display.sections.isEmpty).padding(.top, 40)
                if disabledCount > 0 { disabledFooter.padding(.horizontal, AppSpacing.page) }
            }
            .padding(.vertical, 8)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width in
                // A zero or collapsed report during a transition must not size every grid from it.
                if width >= Self.tileMinimum + 2 * Self.gridInset, abs(contentWidth - width) > 0.5 { contentWidth = width }
            }
        }
        .background(Color(uiColor: .systemGroupedBackground))
    }

    @ViewBuilder
    private func sourceActions(_ source: IosSource) -> some View {
        if source.ecosystem != "LOCAL" {
            Button("迁移此来源的收藏与历史", systemImage: "arrow.triangle.swap") {
                migration = LibraryMigrationRequest(contents: (library.favourites + library.history)
                    .map(\.content).filter { $0.sourceName == source.name })
            }
        }
        let pinned = model.isPinned(source)
        Button(pinned ? "取消置顶" : "置顶", systemImage: pinned ? "pin.slash" : "pin") {
            Task { await model.setPinned(source, !pinned) }
        }
        if source.kind == "video" {
            Button("删除站点", systemImage: "trash", role: .destructive) { Task { await model.delete(source) } }
        } else {
            Button("关闭此来源", systemImage: "eye.slash") { Task { await model.setEnabled([source], false) } }
        }
    }

    // MARK: Parts

    /// The content space the page lists, and its switch: a row of the page, not a menu item, so the space stays in
    /// view and the switch is one tap (and found by its identifier, which items in a menu lose).
    private var spaceRow: some View {
        Button(action: openSpaceSwitcher) {
            LabeledContent {
                HStack(spacing: 4) {
                    Text(ContentSpace.title(space))
                    Image(systemName: "chevron.up.chevron.down").font(.caption.weight(.semibold))
                }
                .foregroundStyle(.secondary)
            } label: {
                Label("内容空间", systemImage: ContentSpace.icon(space)).foregroundStyle(.primary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("当前：\(ContentSpace.title(space))，切换内容空间")
        .accessibilityIdentifier("space.menu")
    }

    @ViewBuilder
    private var statusSections: some View {
        if let error = model.error {
            Section {
                Label(error, systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.red)
                    .accessibilityIdentifier("sources.error")
                Button("重试") { Task { await model.load() } }.disabled(model.isLoading)
            }
        }
        if NativeSourceTransport.isAvailable, model.extensionError != nil || showsRuntimeBanner {
            Section {
                if let error = model.extensionError {
                    Text(error).foregroundStyle(.red).accessibilityIdentifier("sources.extensionError")
                }
            } footer: {
                if showsRuntimeBanner {
                    runtimeLabel
                }
            }
        }
    }

    private var showsRuntimeBanner: Bool {
        model.previewLabel != nil || ProcessInfo.processInfo.environment["KOTOTORO_SOURCE_DIAGNOSTICS"] == "1"
    }

    /// Shown only with the embedded extension runtime (preview builds name their profile here).
    private var runtimeLabel: some View {
        Text(model.previewLabel ?? String(localized: "扩展运行时已启用"))
            .font(.footnote).foregroundStyle(.secondary)
            .accessibilityIdentifier("sources.extensionRuntime")
    }

    private func newSourcesNotice(count: Int) -> some View {
        Button {
            newOnly.toggle()
        } label: {
            Label(newOnly ? "正在显示本版本新增的 \(count) 个来源 · 显示全部"
                          : "本版本新增 \(count) 个来源 · 查看", systemImage: "sparkles")
                .font(.footnote)
        }
        .accessibilityIdentifier("sources.newNotice")
    }

    @ViewBuilder
    private func emptyState(hasSections: Bool) -> some View {
        if model.sources.isEmpty && !model.isLoading && model.error == nil {
            ContentUnavailableView {
                Label("还没有来源", systemImage: "safari")
            } description: {
                Text("在“仓库与扩展”中添加扩展仓库，或苹果 CMS / TVBox 影视站点。")
            } actions: {
                Button("添加来源", action: add)
                .buttonStyle(.borderedProminent)
                .accessibilityIdentifier("sources.addVideo.inline")
            }
            .listRowBackground(Color.clear)
        } else if !model.sources.isEmpty && !hasSections {
            if newOnly || appliedQuery.trimmingCharacters(in: .whitespaces).isEmpty {
                // Not a ContentUnavailableView: the system treats a list holding one as an empty page and rebuilds the
                // navigation bar, which closes the open 显示 menu after the toggle that emptied the list.
                FilterEmptyState(title: "没有符合条件的来源", systemImage: "line.3.horizontal.decrease",
                                 message: newOnly ? "本版本没有符合当前条件的新来源。" : "切换内容空间，或调整显示菜单中的来源类型。") {
                    if filtersActive || isKindSelected {
                        Button("显示全部") { space = ""; pageKind = ""; hiddenEcosystems = ""; newOnly = false }
                            .buttonStyle(.bordered).accessibilityIdentifier("sources.showAll")
                    }
                }
                .listRowBackground(Color.clear)
            } else {
                ContentUnavailableView.search(text: appliedQuery).listRowBackground(Color.clear)
            }
        }
    }

    private var disabledFooter: some View {
        Button(action: manage) {
            // Says where a source that was switched off went and what the link does, in the switches' own words.
            HStack(spacing: 4) {
                Label("已关闭 \(disabledCount) 个来源 · 去开启", systemImage: "slider.horizontal.3")
                Image(systemName: "chevron.right").imageScale(.small).accessibilityHidden(true)
            }
            .font(.footnote)
            // `.secondary` in a button's label is a lighter tint, not gray.
            .foregroundStyle(Color.secondary)
        }
        .accessibilityIdentifier("sources.manage")
    }

    /// Layout and filters in one menu, in three titled parts: how the page looks, how sources are arranged, and which
    /// sources show. The toggles of the last part keep the menu open so several can be changed in one go; single
    /// choices (layout, grouping, sort) and actions close it as usual. A reset sits at the top.
    private var displayMenu: some View {
        Menu {
            // Always present, and the label below never changes: a row that comes and goes, or a new label image,
            // makes the system rebuild the menu and close it after a toggle that is meant to keep it open.
            Button("显示全部类型", systemImage: "arrow.counterclockwise") {
                hiddenEcosystems = ""; newOnly = false
            }
            .disabled(!filtersActive)
            Section("外观") {
                Picker("布局", selection: $layout) {
                    Label("列表", systemImage: "list.bullet").tag(SourceListLayout.list)
                    Label("网格", systemImage: "square.grid.2x2").tag(SourceListLayout.grid)
                }
                .pickerStyle(.inline)
            }
            Section("排列") {
                Picker("分组", systemImage: "rectangle.3.group",
                       selection: Binding(get: { effectiveGrouping }, set: { grouping = $0 })) {
                    ForEach(SourceGrouping.allCases.filter { !isKindSelected || $0 != .content }) { Text($0.title).tag($0) }
                }
                .pickerStyle(.menu)
                Picker("排序", systemImage: "arrow.up.arrow.down", selection: $sort) {
                    ForEach(SourceSort.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.menu)
                Button("手动调整顺序…", systemImage: "line.3.horizontal") { sort = .manual; reordering = true }
                    .accessibilityIdentifier("sources.reorder")
            }
            Section("显示哪些来源") {
                ForEach(SourcesModel.ecosystems.filter { model.ecosystemKeys.contains($0.id) },
                        id: \.id) { ecosystem in
                    Toggle(isOn: hiddenBinding(ecosystem.id, in: $hiddenEcosystems)) {
                        Label(ecosystem.title, systemImage: ecosystem.icon)
                    }
                    .menuActionDismissBehavior(.disabled)
                }
                Toggle("显示成人来源", isOn: $showAdult)
                    .menuActionDismissBehavior(.disabled)
                Toggle("仅本版本新增", isOn: $newOnly).accessibilityIdentifier("sources.newOnly")
                    .menuActionDismissBehavior(.disabled)
            }
        } label: {
            // One image whatever the filters (the toolbar badge counts them); the space has its own row on the page.
            Label("显示", systemImage: "line.3.horizontal.decrease")
        }
        .toolbarFilterBadge(SourceFilterOption.decode(hiddenEcosystems).count + (newOnly ? 1 : 0))
        .accessibilityIdentifier("sources.filter")
    }

    /// A toggle that is on while the key is not in the stored hidden set.
    private func hiddenBinding(_ key: String, in storage: Binding<String>) -> Binding<Bool> {
        Binding(get: { !SourceFilterOption.decode(storage.wrappedValue).contains(key) },
                set: { visible in
                    var hidden = SourceFilterOption.decode(storage.wrappedValue)
                    if visible { hidden.remove(key) } else { hidden.insert(key) }
                    storage.wrappedValue = SourceFilterOption.encode(hidden)
                })
    }

    private func sourceLink(_ facts: SourceFacts) -> some View {
        NavigationLink { SourceBrowseDestination(source: facts.source) } label: {
            SourceRow(runtime: model.runtime, facts: facts, pinned: model.isPinned(facts),
                      quality: model.quality(facts.source))
        }
        .accessibilityIdentifier("source.\(facts.name)")
    }
}

/// A source's browse page behind a destination link, so the 内容源 page opens it from every stack it is pushed on
/// (Browse, Settings, search, recovery), not only the browse home's, which registers `SourceRoute`. Nothing it
/// shows appends a value to the stack's path, so it stays above a value-pushed page.
struct SourceBrowseDestination: View {
    let source: IosSource
    @Environment(SourcesModel.self) private var sources

    var body: some View {
        if let runtime = sources.runtime {
            SourceBrowseView(runtime: runtime, source: source)
        } else {
            ProgressView()
        }
    }
}

/// A browse row built from plain values, so a publish that leaves the source unchanged does not redraw it.
private struct SourceRow: View {
    let runtime: IosSources?
    let facts: SourceFacts
    let pinned: Bool
    let quality: IosSourceQuality?

    var body: some View {
        HStack(spacing: 12) {
            SourceIcon(runtime: runtime, source: facts.source)
            VStack(alignment: .leading, spacing: 2) {
                Text(facts.title)
                SourceQualityBadges(quality: quality)
                Text(facts.kind == "video" ? String(localized: "影视站点")
                     : facts.kind == "local" ? String(localized: "导入的\(SourcesView.kindName(facts.mediaKind))文件")
                     : [facts.languageTitle, SourcesView.kindName(facts.mediaKind)].joined(separator: " · "))
                    .font(.footnote).foregroundStyle(.secondary)
            }
            if pinned {
                Spacer()
                Image(systemName: "pin.fill").font(.caption).foregroundStyle(.secondary).accessibilityLabel("已置顶")
            }
        }
    }
}

extension SourcesView {
    static func kindName(_ mediaKind: String) -> String {
        switch mediaKind {
        case "VIDEO": String(localized: "视频")
        case "NOVEL": String(localized: "小说")
        default: String(localized: "漫画")
        }
    }
}

/// A source's fields as Swift values. Every read of an `IosSource` property bridges a Kotlin string, so lists that
/// filter, group and sort the whole catalog read these copies, made once per catalog change by `SourcesModel`.
struct SourceFacts {
    let source: IosSource
    let name: String
    let title: String
    let kind: String
    let ecosystem: String
    /// `SourceFilterOption.ecosystemKey`: native video sites group as TVBOX.
    let ecosystemKey: String
    let mediaKind: String
    let locale: String
    let group: String
    let isAdult: Bool
    let languageCode: String?
    let languageTitle: String
    /// `SourcesModel.defaultEnabled`.
    let enabledByDefault: Bool

    init(_ source: IosSource) {
        self.source = source
        name = source.name
        title = source.title
        kind = source.kind
        ecosystem = source.ecosystem
        ecosystemKey = kind == "video" ? "TVBOX" : ecosystem
        mediaKind = source.mediaKind
        locale = source.locale
        group = source.group
        isAdult = source.isAdult
        languageCode = SourceLanguage.code(of: locale)
        languageTitle = SourceLanguage.title(locale)
        enabledByDefault = kind != "extension" || source.groupLanguages <= 1 || SourceLanguage.isUserLanguage(locale)
    }

    /// The source list's search: title or internal name.
    func matches(_ text: String) -> Bool {
        title.localizedCaseInsensitiveContains(text) || name.localizedCaseInsensitiveContains(text)
    }
}

/// A value push stays open when installing a site removes the home page's first-run link.
enum SourceCatalogRoute: Hashable { case catalog, market }

struct SourceRoute: Hashable {
    let source: IosSource
    static func == (lhs: SourceRoute, rhs: SourceRoute) -> Bool { lhs.source.name == rhs.source.name }
    func hash(into hasher: inout Hasher) { hasher.combine(source.name) }
}

/// Consent, pending withdrawals and snapshots belong only to this installation.
private final class DeviceScoreStorage: IosScoreStorage {
    private let onChange: @MainActor () -> Void
    private let onStatisticsChange: @MainActor () -> Void

    init(
        onChange: @escaping @MainActor () -> Void,
        onStatisticsChange: @escaping @MainActor () -> Void
    ) {
        self.onChange = onChange
        self.onStatisticsChange = onStatisticsChange
    }

    func scoresChanged() {
        Task { @MainActor in onChange() }
    }

    func statisticsChanged() {
        Task { @MainActor in onStatisticsChange() }
    }

    private let directory = URL.applicationSupportDirectory.appending(path: "SourceScores", directoryHint: .isDirectory)
    private let lock = NSLock()
    private var cache = [String: String]()
    private var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: "org.skepsun.kototoro.source-score",
         kSecAttrAccount as String: "upload"]
    }

    func value(key: String) -> String? {
        lock.withLock {
            if let value = cache[key] { return value }
            let value = try? String(contentsOf: directory.appending(path: key), encoding: .utf8)
            cache[key] = value
            return value
        }
    }

    func save(key: String, value: String?) -> Bool {
        lock.withLock {
            do {
                var folder = directory
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                var options = URLResourceValues()
                options.isExcludedFromBackup = true
                try folder.setResourceValues(options)
                let path = folder.appending(path: key)
                if let value {
                    try Data(value.utf8).write(to: path, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                } else if FileManager.default.fileExists(atPath: path.path) {
                    try FileManager.default.removeItem(at: path)
                }
                cache[key] = value
                return true
            } catch { return false }
        }
    }

    func readSecret() -> String? {
        var attributes = query
        attributes[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(attributes as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let bytes = result as? Data else { return "" }
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    func createSecret() -> String? {
        var bytes = [UInt8](repeating: 0, count: 32)
        guard SecRandomCopyBytes(kSecRandomDefault, 32, &bytes) == errSecSuccess else { return nil }
        var attributes = query
        attributes[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        attributes[kSecValueData as String] = Data(bytes)
        guard SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess else { return nil }
        return readSecret()
    }

    func removeSecret() { SecItemDelete(query as CFDictionary) }
}
