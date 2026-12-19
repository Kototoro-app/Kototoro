import CoreImage
import ImageIO
import KototoroShared
import SwiftUI
import UIKit

/// Switches the main tab bar to the records tab.
private struct OpenRecordsKey: EnvironmentKey {
    static let defaultValue: () -> Void = {}
}

extension EnvironmentValues {
    var openRecords: () -> Void {
        get { self[OpenRecordsKey.self] }
        set { self[OpenRecordsKey.self] = newValue }
    }
}

/// The sources under the lead, shared by local and tracking homes: always shown once the catalog is ready, as small
/// wrapping capsules, pinned sources first and then the most recently used ones, at most `limit`. No discovery or
/// package controls here; “全部来源” opens the full list.
struct BrowseSourceShortcuts: View {
    let kind: String?
    @Environment(SourcesModel.self) private var model
    @ObservedObject private var customSpaces = CustomSpaceStore.shared
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("sources.hiddenEcosystems") private var hiddenEcosystems = ""
    @Environment(\.horizontalSizeClass) private var sizeClass

    /// Two short rows of capsules on a phone; more room on a wide screen.
    private var limit: Int { sizeClass == .regular ? 12 : 8 }

    var body: some View {
        if model.runtime != nil, model.catalogRevision > 0 {
            let inventory = model.browseInventory(showAdult: showAdult)
            let custom = spacesEnabled && ContentSpace.isCustom(space)
            let rule = custom ? customSpaces.space(space) : nil
            let hidden = SourceFilterOption.decode(hiddenEcosystems)
            let shown: (IosSource) -> Bool = { source in
                (kind == nil || source.mediaKind == kind) &&
                    (!custom || rule?.admits(source: source) == true) &&
                    !hidden.contains(SourceFilterOption.ecosystemKey(source))
            }
            let pins = Array(inventory.pins.lazy.filter(shown).prefix(limit))
            let others = Array(inventory.others.lazy.filter(shown).prefix(limit - pins.count))
            if !pins.isEmpty || !others.isEmpty {
                FlowLayout(spacing: 8) {
                    ForEach(pins, id: \.name) { source in
                        capsule(source).accessibilityIdentifier("browse.pin.\(source.name)")
                    }
                    ForEach(others, id: \.name) { source in
                        capsule(source).accessibilityIdentifier("browse.source.\(source.name)")
                    }
                    NavigationLink(value: SourceCatalogRoute.catalog) {
                        HStack(spacing: 3) {
                            Text("全部来源")
                            Image(systemName: "chevron.forward").font(.caption2.weight(.semibold))
                        }
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("browse.pins.all")
                }
                .font(.footnote.weight(.medium))
                .buttonStyle(.plain)
                .padding(.horizontal, 16)
            } else if !inventory.hasOnlineSource && !model.isLoading && model.error == nil && model.extensionError == nil {
                NavigationLink(value: SourceCatalogRoute.market) {
                    Label("插件市场", systemImage: "shippingbox")
                        .font(.subheadline.weight(.medium)).frame(minHeight: 44)
                }
                .padding(.horizontal, 16)
                .accessibilityIdentifier("browse.market")
            }
        }
    }

    private func capsule(_ source: IosSource) -> some View {
        NavigationLink(value: SourceRoute(source: source)) {
            HStack(spacing: 5) {
                SourceIcon(runtime: model.runtime, source: source, size: 18)
                Text(source.title).lineLimit(1).frame(maxWidth: 120)
            }
            .padding(.leading, 6).padding(.trailing, 10).padding(.vertical, 6)
            .background(.background.secondary, in: .capsule)
            .frame(minWidth: 44, minHeight: 44)
            .contentShape(Rectangle())
        }
    }
}

/// The browse tab's single home page, top to bottom: immersive selections from today's schedule or recent activity,
/// the site's native discovery sections in varied immersive rails, the personal recommendations and the community.
/// Everything here follows the selected tracking site; “接下来” lives on the records page and “为你推荐” on the library
/// page. A site section's “全部” opens that section on the discovery page; the sources list sits behind “内容源”.
struct BrowseHomeView: View {
    var model: SourcesModel
    /// The zoom is the ranking cover the work was opened from; nil for every other way in.
    let onPreview: (IosTrackingItem, DetailsZoom?) -> Void
    @Namespace private var zoomNamespace
    @Environment(LibraryModel.self) private var library
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var typeSize
    @ObservedObject private var customSpaces = CustomSpaceStore.shared
    @ObservedObject private var trackingAccounts = LibraryModel.shared.trackingAccounts

    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage("sources.kind") private var pageKind = ""
    @AppStorage("sources.showAdult") private var showAdult = false
    private var preferences = BrowseTrackingPreferences()

    init(model: SourcesModel, onPreview: @escaping (IosTrackingItem, DetailsZoom?) -> Void) {
        self.model = model
        self.onPreview = onPreview
    }
    /// SIMKL only: the series schedule instead of the anime one.
    @AppStorage("browse.home.seriesSchedule") private var seriesSchedule = false
    /// TMDB only: anime catalog instead of live-action movies and TV shows.
    @AppStorage("browse.home.tmdbAnime") private var tmdbAnime = false
    @AppStorage("tracking.bangumi.apiBase") private var bangumiApiBase = "https://api.bgm.tv"
    @AppStorage("tracking.tmdb.apiKey") private var tmdbApiKey = ""
    /// Which entry of the site menu the page shows: "local" (Kototoro's own), "site", or "" while the reader has not
    /// chosen, which means local once there is reading history and the tracking site before that.
    @AppStorage("browse.local.choice") private var localChoice = ""

    @AppStorage("community_enabled") private var communityEnabled = false

    /// Days from today in the schedule strip (0 = today).
    @State private var dayOffset = 0
    /// Selected publication/release date filter per sectionId (`nil` = all dates).
    @State private var selectedReleaseDates: [String: String] = [:]
    @State private var today = Date()
    /// Loaded first pages of the home sections by their full query; today's schedule also feeds the lead. Every site's
    /// and kind's rails stay here, so switching back to a site shows its works at once instead of reloading them.
    @State private var rails: [TrackingSectionRequest: RailState] = [:] { didSet { worksRevision &+= 1 } }
    /// The newest trend/release load per home identity; an older one finishing late is dropped.
    @State private var trendRequests: [String: UUID] = [:]
    /// Book trends per home identity (`baseIdentity`), kept for every site visited this session.
    @State private var trends: [String: [IosTrackingItem]] = [:] { didSet { worksRevision &+= 1 } }
    @State private var releaseRequests: [String: UUID] = [:]
    /// Why the release lead could not load, per home identity; cleared by any volume arriving or a retry.
    @State private var releaseFailures: [String: String] = [:]
    /// Recently released volumes per home identity; a day change alters the identity, so a stale set only waits for
    /// its replacement.
    @State private var releases: [String: ReleaseSelection] = [:] { didSet { worksRevision &+= 1 } }
    @State private var heroSelection: String?
    @State private var heroTint: (identity: String, color: Color)?
    @State private var heroSampleSalt = Int.random(in: 0..<100_000)
    @State private var heroSupplements: [String: IosTrackingSupplement] = [:]
    /// Account-specific recommendations kept only in memory and cleared immediately on account changes.
    @State private var personalRecommendations: [String: [IosTrackingItem]] = [:] { didSet { worksRevision &+= 1 } }
    @State private var personalRecommendationTokens: [String: UUID] = [:]
    @State private var accountSheetSite: AccountSheetTarget?
    @State private var showingBangumiConnection = false
    @State private var topInset: CGFloat = 0
    @ScaledMetric(relativeTo: .largeTitle) private var heroHeight: CGFloat = 300

    /// Bumped by every change to the loaded works (rails, trends, releases, personal picks), so the values derived
    /// from them are recomputed only when the works change, not on every body evaluation (paging the lead, a
    /// geometry report, a tint arriving).
    @State private var worksRevision = 0
    @State private var derivations = HomeDerivations()

    private struct AccountSheetTarget: Identifiable {
        let site: IosTrackingSite
        var id: Int32 { site.id }
    }

    private struct ReleaseSelection {
        let selection: IosNewReleases?
    }

    private struct RailState {
        var items: [IosTrackingItem] = []
        var loading = false
        var error: String?
        /// The newest load of this query; an older one finishing late is dropped.
        var token: UUID?
    }

    // MARK: Selection

    private var availableKinds: Set<String> { model.availableKinds(showAdult: showAdult) }

    /// The content space, or this page's own switch while spaces are off; nil shows every kind.
    private var kind: String? {
        if spacesEnabled {
            return ContentSpace.isCustom(space) ? customSpaces.space(space)?.mediaKind : ContentSpace.kind(space)
        }
        return ContentKindPicker.effective(pageKind, available: availableKinds)
    }

    private var tracking: IosTracking? { library.library?.tracking }
    private var allSites: [IosTrackingSite] { derivations.chartSites(of: tracking) }
    private var sites: [IosTrackingSite] { allSites.filter { $0.supports(mediaKind: siteKind) } }

    /// Whether the page shows the reader's own reading, library and community instead of a tracking site.
    private var showsLocal: Bool {
        localChoice == "local" || (localChoice.isEmpty && !library.history.isEmpty)
    }

    /// The tracking site picked in the menu, also while the local entry is showing.
    private var chosenSite: IosTrackingSite? {
        let id = preferences.selected(for: siteKind, among: allSites)
        return sites.first { Int($0.id) == id }
    }

    /// The tracking site the page loads and shows; none while the local entry is.
    private var selectedSite: IosTrackingSite? { showsLocal ? nil : chosenSite }

    private var siteKind: String {
        kind ?? (["MANGA", "NOVEL"].contains(preferences.allKind) ? preferences.allKind : "VIDEO")
    }

    /// The site's native sections for the kind (`IosTrackingDiscovery`).
    private var sections: [IosTrackingDiscoverySection] {
        guard tracking != nil, let selectedSite else { return [] }
        return derivations.layout(service: selectedSite.id, kind: siteKind, series: seriesSchedule,
                                  anime: tmdbAnime).sections
    }

    /// The home's preview rails when the lead is empty: at most two sections that load without a choice, the most
    /// time-bound first.
    private var previewSections: [IosTrackingDiscoverySection] {
        guard tracking != nil, let selectedSite else { return [] }
        return derivations.layout(service: selectedSite.id, kind: siteKind, series: seriesSchedule,
                                  anime: tmdbAnime).preview
    }

    /// The section the lead stands for, among all of the site's sections for the kind (not only the preview rails).
    private var leadSection: IosTrackingDiscoverySection? {
        guard tracking != nil, let selectedSite else { return nil }
        return derivations.layout(service: selectedSite.id, kind: siteKind, series: seriesSchedule,
                                  anime: tmdbAnime).lead
    }

    /// The rails shown under the lead. Keeps the lead's section in place so its header, controls and "全部" entry
    /// stay accessible; `railItems` deduplicates items already shown in the top immersive hero.
    private func homeSections(leading heroes: [IosTrackingItem]) -> [IosTrackingDiscoverySection] {
        previewSections
    }

    /// The release calendar that leads the page with today's works, whether or not it is also a rail.
    private var scheduleSection: IosTrackingDiscoverySection? {
        leadSection.flatMap { $0.isSchedule ? $0 : nil }
    }

    /// A non-calendar section (timely `NONE`/`DATE` feed or fallback chart) whose first page directly drives the hero
    /// when neither a schedule nor book releases/trends do.
    private var recentLeadSection: IosTrackingDiscoverySection? {
        guard let leadSection,
              !leadSection.isSchedule,
              !providesBookReleases,
              !providesBookTrends,
              leadSection.parameter == "NONE" || leadSection.parameter == "DATE" else { return nil }
        return leadSection
    }

    private var isSchedule: Bool { scheduleSection != nil }

    private var hasSeriesSchedule: Bool { sections.contains { $0.id == "calendar_tv" } }

    /// The site's native genre/format catalog section for the current media kind, used to render the 2×2 cover mosaic.
    private var genreSection: IosTrackingDiscoverySection? {
        sections.first { ($0.parameter == "GENRE" || $0.parameter == "FORMAT") && !$0.options.isEmpty }
    }

    /// Deduplicated tracking items already loaded on the home page, used as zero-network artwork for tag mosaics.
    private func loadedArtworkPool(leading heroes: [IosTrackingItem]) -> [IosTrackingItem] {
        var seen = Set<String>()
        var result: [IosTrackingItem] = []
        for item in heroes {
            if item.coverUrl != nil, seen.insert(item.key).inserted { result.append(item) }
        }
        for section in previewSections {
            guard let list = rails[railRequest(section)]?.items else { continue }
            for item in list where item.coverUrl != nil && seen.insert(item.key).inserted {
                result.append(item)
            }
        }
        return result
    }

    /// A home section's request: the schedule strip's day for a calendar, today otherwise; seasons are the current ones.
    private func railRequest(_ section: IosTrackingDiscoverySection, day: Date? = nil) -> TrackingSectionRequest {
        TrackingSectionRequest(section: section, mediaKind: siteKind,
                               day: day ?? (section.isSchedule ? selectedDay : today), today: today,
                               season: nil, option: nil, endpoint: bangumiApiBase)
    }

    /// Above-the-fold requests loaded immediately (the hero source and the first two rails); lower rails load on demand
    /// when scrolled into view inside the `LazyVStack`.
    private var eagerRailRequests: [TrackingSectionRequest] {
        guard tracking != nil else { return [] }
        var requests: [TrackingSectionRequest] = []
        for section in previewSections.prefix(4) {
            let request = railRequest(section)
            if !requests.contains(request) { requests.append(request) }
        }
        if let scheduleSection {
            let lead = railRequest(scheduleSection, day: today)
            if !requests.contains(lead) { requests.append(lead) }
        }
        if let recentLeadSection {
            let lead = railRequest(recentLeadSection)
            if !requests.contains(lead) { requests.append(lead) }
        }
        return requests
    }

    /// Every request the current site/kind/day may display across all home rails.
    private var allRailRequests: Set<TrackingSectionRequest> {
        var set = Set(eagerRailRequests)
        for section in previewSections {
            set.insert(railRequest(section))
        }
        return set
    }

    private var todayWindow: TrackingScheduleWindow { TrackingScheduleWindow(day: today) }
    private var selectedDay: Date {
        let days = TrackingScheduleWindow.upcoming(from: today)
        return days.indices.contains(dayOffset) ? days[dayOffset] : todayWindow.date
    }

    private var baseIdentity: String {
        "\(selectedSite?.id ?? 0)|\(siteKind)|\(seriesSchedule)|\(tmdbAnime)|" +
            "\(previewSections.map(\.id).joined(separator: ","))|" +
            "\(todayWindow.start)|\(todayWindow.end)|\(bangumiApiBase)|\(tmdbApiKey)|\(tracking != nil)"
    }

    private var personalRecommendationIdentity: String {
        "\(selectedSite?.id ?? 0)|\(siteKind)|\(trackingAccounts.revision)"
    }

    // MARK: Derived sections

    private var newReleases: IosNewReleases? {
        releases[baseIdentity]?.selection
    }

    /// What the derived works depend on besides `rails`, `trends`, `releases` and personal picks, which
    /// `worksRevision` stands for.
    private var worksKey: HomeDerivations.WorksKey {
        let personal = selectedSite.map { trackingAccounts.accounts[$0.id] != nil } ?? false
        return HomeDerivations.WorksKey(base: baseIdentity, revision: worksRevision, salt: heroSampleSalt,
                                        releaseDates: selectedReleaseDates, dayOffset: dayOffset,
                                        personal: personalRecommendationIdentity + "|\(personal)")
    }

    /// The lead's works; sorted and filtered once per change of the works, not on every page turn of the lead.
    private var heroes: [IosTrackingItem] {
        derivations.heroes(worksKey) { computeHeroes() }
    }

    private func computeHeroes() -> [IosTrackingItem] {
        let planned = scheduleSection.flatMap { rails[railRequest($0)]?.items } ?? []
        let recentLeadRaw = recentLeadSection.flatMap { rails[railRequest($0)]?.items } ?? []
        let recentLeadDate = recentLeadSection.flatMap { selectedReleaseDates[$0.id] }
        let recentLead = recentLeadDate.map { d in
            let filtered = recentLeadRaw.filter { $0.releaseDate == d }
            return filtered.isEmpty ? recentLeadRaw : filtered
        } ?? recentLeadRaw
        let recent = trends[baseIdentity] ?? []
        let withArtwork = planned.filter { $0.coverUrl != nil }
        let recentLeadWithArtwork = recentLead.filter { $0.coverUrl != nil }
        let releasedRaw = newReleases?.items ?? []
        let releasedDate = selectedReleaseDates["new_releases"]
        let released = releasedDate.map { d in
            let filtered = releasedRaw.filter { $0.releaseDate == d }
            return filtered.isEmpty ? releasedRaw : filtered
        } ?? releasedRaw
        let timelyLead = recentLeadSection?.canLeadHero == true
        let datedCount = !recent.isEmpty ? recent.count : (timelyLead ? recentLeadWithArtwork.count : 0)
        let fallbackCount = (!timelyLead && recent.isEmpty) ? recentLeadWithArtwork.count : 0
        guard IosBrowseHome.shared.showsHero(todayAiring: Int32(withArtwork.count),
                                            datedTrending: Int32(datedCount),
                                            newReleases: Int32(released.count),
                                            fallback: Int32(fallbackCount)) else { return [] }
        let primarySource = !withArtwork.isEmpty ? withArtwork
            : !released.isEmpty ? released
            : !recent.isEmpty ? recent
            : recentLeadWithArtwork
        let limit = Int(IosBrowseHome.shared.heroLimit)
        let primaryCount = max(1, min(primarySource.count, max(3, limit - 2)))
        var combined = Array(primarySource.prefix(primaryCount))
        var seen = Set(combined.map(\.key))
        if combined.count < limit {
            // Each work's sampling hash and key are bridged once, not twice per comparison.
            let belowPool = previewSections.flatMap { rails[railRequest($0)]?.items ?? [] }
                .compactMap { item -> (item: IosTrackingItem, rank: Int)? in
                    guard item.coverUrl != nil else { return nil }
                    let key = item.key
                    guard !seen.contains(key) else { return nil }
                    var hasher = Hasher(); hasher.combine(key); hasher.combine(heroSampleSalt)
                    return (item, hasher.finalize())
                }
                .sorted { $0.rank < $1.rank }
                .map(\.item)
            for item in belowPool where combined.count < limit {
                if seen.insert(item.key).inserted {
                    combined.append(item)
                }
            }
        }
        if combined.count < limit {
            for item in primarySource.dropFirst(primaryCount) where combined.count < limit {
                if seen.insert(item.key).inserted {
                    combined.append(item)
                }
            }
        }
        return IosBrowseHome.shared.trackingRail(items: combined, shown: [], limit: IosBrowseHome.shared.heroLimit)
    }

    private func personalItems(excluding heroes: [IosTrackingItem]) -> [IosTrackingItem] {
        guard let site = selectedSite,
              trackingAccounts.accounts[site.id] != nil,
              trackingAccounts.supportsRecommendations(service: site.id, kind: siteKind),
              let raw = personalRecommendations[personalRecommendationIdentity],
              !raw.isEmpty else { return [] }
        let filtered = IosBrowseHome.shared.trackingRail(items: raw, shown: [],
                                                         limit: IosBrowseHome.shared.railLimit)
        return filtered.isEmpty ? Array(raw.prefix(Int(IosBrowseHome.shared.railLimit))) : filtered
    }

    /// The works of each home section in order. A calendar keeps the whole selected day; a chart drops what the lead
    /// or an earlier rail already shows and stops at the rail limit.
    private func railItems(leading heroes: [IosTrackingItem], personal: [IosTrackingItem]) -> [HomeRail] {
        // Rails may repeat the immersive lead's works; they only avoid repeating each other.
        var shown = Set(personal.map(\.key))
        var previousStyle: HomeRailStyle?
        return homeSections(leading: heroes).enumerated().map { index, section in
            let source = rails[railRequest(section)]?.items ?? []
            let items = section.isSchedule
                ? IosBrowseHome.shared.trackingRail(items: source, shown: [], limit: Int32(source.count))
                : IosBrowseHome.shared.trackingRail(items: source, shown: Array(shown), limit: IosBrowseHome.shared.railLimit)
            shown.formUnion(items.map(\.key))
            var style = preferredStyle(for: section, index: index)
            if style != .coverWall && style == previousStyle {
                switch style {
                case .featuredMix:
                    style = siteKind == "VIDEO" ? .movieWide : .immersivePoster
                case .movieWide:
                    style = .immersivePoster
                case .immersivePoster:
                    style = siteKind == "VIDEO" && index % 2 == 1 ? .movieWide : .featuredMix
                case .coverWall:
                    break
                }
            }
            previousStyle = style
            return HomeRail(section: section, items: items, primary: index == 0, style: style)
        }
    }

    private func preferredStyle(for section: IosTrackingDiscoverySection, index: Int) -> HomeRailStyle {
        if section.isAllTime {
            return .coverWall
        }
        let id = section.id
        let movieSections: Set<String> = [
            "now_playing", "trending_movies", "upcoming", "weekly", "global_tv", "best", "best_tv", "anime_movies",
        ]
        if siteKind == "VIDEO" && movieSections.contains(id) {
            return .movieWide
        }
        if index == 0 || ["trending", "trending_tv", "recent_heat", "new_releases", "releases",
                          "premieres", "premieres_tv", "light_novels", "airing_anime", "anime_tv"].contains(id) {
            return .featuredMix
        }
        return .immersivePoster
    }

    /// Values the page derives from its state, kept between body evaluations. Not observed: every input that can
    /// change them is part of the keys, so a body evaluation that changes nothing reads the stored value instead of
    /// bridging, filtering and sorting the site's works again.
    @MainActor fileprivate final class HomeDerivations {
        struct WorksKey: Equatable {
            let base: String
            let revision: Int
            let salt: Int
            let releaseDates: [String: String]
            let dayOffset: Int
            let personal: String
        }

        struct Layout {
            let sections: [IosTrackingDiscoverySection]
            let preview: [IosTrackingDiscoverySection]
            let lead: IosTrackingDiscoverySection?
        }

        private var sitesOwner: ObjectIdentifier?
        private var sites: [IosTrackingSite] = []
        private var layoutKey: String?
        private var cachedLayout = Layout(sections: [], preview: [], lead: nil)
        private var heroesKey: WorksKey?
        private var cachedHeroes: [IosTrackingItem] = []
        private var personalKey: WorksKey?
        private var cachedPersonal: [IosTrackingItem] = []
        private var railsKey: WorksKey?
        private var cachedRails: [HomeRail] = []
        private var poolKey: WorksKey?
        private var cachedPool: [IosTrackingItem] = []

        /// The chart sites of [tracking]; its site list is fixed for the instance.
        func chartSites(of tracking: IosTracking?) -> [IosTrackingSite] {
            guard let tracking else { return [] }
            let owner = ObjectIdentifier(tracking)
            if sitesOwner != owner {
                sitesOwner = owner
                sites = tracking.sites.filter(\.supportsCharts)
            }
            return sites
        }

        /// The site's sections for the kind come from a static catalog, so they only change with these inputs.
        func layout(service: Int32, kind: String, series: Bool, anime: Bool) -> Layout {
            let key = "\(service)|\(kind)|\(series)|\(anime)"
            if layoutKey != key {
                let sections = IosTrackingDiscovery.shared.sections(service: service, mediaKind: kind)
                cachedLayout = Layout(
                    sections: sections,
                    preview: IosBrowseHome.shared.homeSections(sections: sections, preferSeries: series,
                                                               preferAnime: anime),
                    lead: IosBrowseHome.shared.heroSection(sections: sections, preferSeries: series,
                                                           preferAnime: anime))
                layoutKey = key
            }
            return cachedLayout
        }

        func heroes(_ key: WorksKey, _ compute: () -> [IosTrackingItem]) -> [IosTrackingItem] {
            if heroesKey != key { cachedHeroes = compute(); heroesKey = key }
            return cachedHeroes
        }

        func personal(_ key: WorksKey, _ compute: () -> [IosTrackingItem]) -> [IosTrackingItem] {
            if personalKey != key { cachedPersonal = compute(); personalKey = key }
            return cachedPersonal
        }

        func rails(_ key: WorksKey, _ compute: () -> [HomeRail]) -> [HomeRail] {
            if railsKey != key { cachedRails = compute(); railsKey = key }
            return cachedRails
        }

        func pool(_ key: WorksKey, _ compute: () -> [IosTrackingItem]) -> [IosTrackingItem] {
            if poolKey != key { cachedPool = compute(); poolKey = key }
            return cachedPool
        }
    }

    fileprivate struct HomeRail: Identifiable {
        let section: IosTrackingDiscoverySection
        let items: [IosTrackingItem]
        /// The first rail, whose “全部” keeps the home's original identifier.
        let primary: Bool
        let style: HomeRailStyle
        var id: String { section.id }
    }

    private func admits(_ content: IosSourceContent) -> Bool {
        if let kind, content.mediaKind != kind { return false }
        if spacesEnabled && !ContentSpace.admits(content, in: ContentSpace.activeCustom(), sources: model) { return false }
        return true
    }

    // MARK: Body

    var body: some View {
        let key = worksKey
        let items = derivations.heroes(key) { computeHeroes() }
        let lead = items.first(where: { $0.key == heroSelection }) ?? items.first
        let tintIdentity = lead.map { key.base + "|" + $0.key }
        let personal = derivations.personal(key) { personalItems(excluding: items) }
        let homeRails = derivations.rails(key) { railItems(leading: items, personal: personal) }
        let artworkPool = derivations.pool(key) { loadedArtworkPool(leading: items) }
        ScrollView {
            if showsLocal {
                VStack(alignment: .leading, spacing: 22) {
                    if !spacesEnabled && ContentKindPicker.isShown(availableKinds) {
                        ContentKindPicker(selection: $pageKind, available: availableKinds).padding(.horizontal, 16)
                    }
                    LocalHomeView(kind: kind, topInset: topInset, admits: admits)
                }
            } else {
            LazyVStack(alignment: .leading, spacing: 22) {
                if let lead {
                    heroPager(items, current: lead)
                }
                if !spacesEnabled && ContentKindPicker.isShown(availableKinds) {
                    ContentKindPicker(selection: $pageKind, available: availableKinds).padding(.horizontal, 16)
                }
                if kind == nil {
                    Picker("内容类型", selection: Binding(get: { siteKind }, set: { preferences.selectAllKind($0) })) {
                        Text("动画 / 影视").tag("VIDEO")
                        Text("漫画").tag("MANGA")
                        Text("小说").tag("NOVEL")
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .accessibilityIdentifier("browse.tracking.kind")
                }
                if selectedSite?.id == 9 && siteKind == "VIDEO" {
                    Picker("TMDB 内容", selection: $tmdbAnime) {
                        Text("影视剧集").tag(false)
                        Text("动画").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .frame(maxWidth: 360, alignment: .leading)
                    .accessibilityIdentifier("browse.tmdb.mode")
                }
                BrowseSourceShortcuts(kind: siteKind)
                status
                releaseFailureNotice
                ForEach(homeRails) { rail in
                    let rawEmpty = rails[railRequest(rail.section)]?.items.isEmpty ?? true
                    if rail.section.isSchedule || !rail.items.isEmpty || rawEmpty {
                        siteSection(rail.section, items: rail.items, primary: rail.primary, style: rail.style)
                    }
                }
                if let selectedSite, !personal.isEmpty {
                    personalRecommendationSection(site: selectedSite, items: personal)
                }
                if let genreSection, let selectedSite {
                    genreWallSection(genreSection, site: selectedSite, pool: artworkPool)
                }
                if let selectedSite, let tracking {
                    BrowseCommunitySection(
                        site: selectedSite,
                        mediaKind: siteKind,
                        tracking: tracking,
                        accountsModel: library.trackingAccounts,
                        suggestedWorks: artworkPool,
                        onOpenWork: { onPreview($0, nil) },
                        onLogin: { accountSheetSite = AccountSheetTarget(site: selectedSite) }
                    )
                }
            }
            .padding(.bottom, 24)
            .background(alignment: .top) { pageTint(identity: tintIdentity) }
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.top } action: { topInset = $0 }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle("浏览")
        .navigationBarTitleDisplayMode(.large)
        .incognitoNavigationSubtitle()
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                if spacesEnabled { SpaceMenu() }
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                siteMenu
                if let site = selectedSite, site.supportsAccount {
                    TrackingAccountAvatarButton(
                        site: site,
                        accountsModel: library.trackingAccounts,
                        onOpenSheet: { accountSheetSite = AccountSheetTarget(site: site) },
                        onOpenConnection: site.id == 5 ? { showingBangumiConnection = true } : nil
                    )
                }
                NavigationLink(value: SourceCatalogRoute.catalog) {
                    Label("内容源", systemImage: "square.stack.3d.up")
                }
                .accessibilityIdentifier("browse.sources")
            }
        }
        .refreshable {
            heroSampleSalt = Int.random(in: 0..<100_000)
            async let rail = loadRails(force: true)
            async let recent = loadTrends(force: true)
            async let volumes = loadReleases(force: true)
            async let personal = loadPersonalRecommendations(force: true)
            _ = await (rail, recent, volumes, personal)
        }
        .onChange(of: allSites.map(\.id), initial: true) { _, _ in preferences.migrate(allSites) }
        .onChange(of: baseIdentity, initial: true) { _, _ in
            heroSelection = nil
            restoreCachedHome()
        }
        .onChange(of: trackingAccounts.accounts) { _, _ in
            personalRecommendations.removeAll()
            personalRecommendationTokens.removeAll()
        }
        .onChange(of: scenePhase) { _, phase in if phase == .active { today = Date() } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
            today = Date()
        }
        .task(id: eagerRailRequests) { await loadRails(force: false) }
        .task(id: baseIdentity) {
            guard providesBookTrends else { return }
            while !Task.isCancelled {
                await loadTrends(force: false)
                do { try await Task.sleep(for: .seconds(TrackingDiscoveryCache.trendFreshness)) } catch { return }
            }
        }
        .task(id: baseIdentity) {
            guard providesBookReleases else { return }
            while !Task.isCancelled {
                await loadReleases(force: false)
                do { try await Task.sleep(for: .seconds(TrackingDiscoveryCache.releaseFreshness)) } catch { return }
            }
        }
        .task(id: personalRecommendationIdentity) { await loadPersonalRecommendations(force: false) }
        .task(id: tracking != nil) { await library.trackingAccounts.prepare(tracking) }
        .task(id: tintIdentity) { await loadTint(lead, identity: tintIdentity) }
        .task(id: lead?.key) {
            guard let lead, let tracking, heroSupplements[lead.key] == nil else { return }
            if let sup = try? await tracking.supplement(item: lead) {
                heroSupplements[lead.key] = sup
            }
        }
        .sheet(item: $accountSheetSite) { target in
            NavigationStack {
                TrackingAccountView(site: target.site, model: library.trackingAccounts)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("完成") { accountSheetSite = nil }
                        }
                    }
            }
        }
        .sheet(isPresented: $showingBangumiConnection) {
            NavigationStack {
                TrackingConnectionView()
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("完成") { showingBangumiConnection = false }
                        }
                    }
            }
        }
        .sensoryFeedback(.selection, trigger: dayOffset)
    }

    // MARK: Lead

    /// The lead fills its frame with no row of controls under it: each page carries its section entry and its position
    /// in its top line, and the pages are swiped (or turned with VoiceOver's actions on the work).
    @ViewBuilder
    private func heroPager(_ items: [IosTrackingItem], current: IosTrackingItem) -> some View {
        Group {
            if items.count == 1 {
                heroView(current, current: current, pages: items)
            } else {
                HeroPagerScroll {
                    ForEach(items, id: \.key) { item in
                        heroView(item, current: current, pages: items)
                            .containerRelativeFrame(.horizontal)
                            .id(item.key)
                    }
                }
                .scrollTargetBehavior(.paging)
                .scrollPosition(id: Binding(get: { current.key }, set: { if let key = $0 { heroSelection = key } }))
                .frame(height: HeroPagerScroll<EmptyView>.fixedHeight(heroHeight, typeSize: typeSize))
                .transaction { if reduceMotion { $0.disablesAnimations = true } }
                .accessibilityIdentifier("browse.hero.pages")
            }
        }
        .background(alignment: .top) { heroArtwork(current) }
    }

    /// Resolves the exact discovery section a hero card belongs to (supporting sampled items from below rails).
    private func heroTargetSection(for item: IosTrackingItem) -> IosTrackingDiscoverySection? {
        if let scheduleSection,
           (rails[railRequest(scheduleSection)]?.items.contains(where: { $0.key == item.key }) == true) {
            return scheduleSection
        }
        if let newReleases, newReleases.items.contains(where: { $0.key == item.key }),
           let releaseSection = sections.first(where: { $0.id == "new_releases" }) {
            return releaseSection
        }
        if let recentLeadSection,
           (rails[railRequest(recentLeadSection)]?.items.contains(where: { $0.key == item.key }) == true) {
            return recentLeadSection
        }
        if let matched = previewSections.first(where: { section in
            rails[railRequest(section)]?.items.contains(where: { $0.key == item.key }) == true
        }) {
            return matched
        }
        return leadSection
    }

    /// The page's “站点 · 分区” line, opening that section's “全部” on the discovery page.
    @ViewBuilder
    private func heroSectionEntry(for item: IosTrackingItem, isCurrent: Bool) -> some View {
        let label = HStack(spacing: 3) {
            Text("\(item.siteTitle) · \(heroSourceTitle(for: item))")
                .lineLimit(2)
                .multilineTextAlignment(.leading)
            Image(systemName: "chevron.right").font(.caption2.weight(.bold))
        }
        .font(.caption.weight(.bold))
        .foregroundStyle(.tint)
        if let targetSection = heroTargetSection(for: item) {
            NavigationLink {
                TrackingDiscoveryView(
                    service: Int(selectedSite?.id ?? 0),
                    mediaKind: siteKind,
                    sectionId: targetSection.id,
                    date: targetSection.parameter == "DATE" ? (targetSection.isSchedule ? selectedDay : today) : nil,
                    season: railRequest(targetSection).season
                )
            } label: {
                label.compactHitTarget()
            }
            // Only the page on screen carries the identifier, so tests find one entry.
            .shelfAllEntry(targetSection.title, identifier: isCurrent ? "browse.hero.all" : "browse.hero.all.\(item.key)")
        } else {
            label
        }
    }

    private func heroSourceTitle(for item: IosTrackingItem) -> String {
        if let target = heroTargetSection(for: item), target.id != leadSection?.id {
            return target.title
        }
        return heroSourceTitle
    }

    private var heroSourceTitle: String {
        if let newReleases {
            if let date = selectedReleaseDates["new_releases"] {
                return "\(date) 发售"
            }
            return newReleases.releasedToday ? String(localized: "今日发售") : String(localized: "本周新刊")
        }
        if let recentLeadSection {
            if let date = selectedReleaseDates[recentLeadSection.id] {
                return "\(recentLeadSection.title) · \(date)"
            }
            return recentLeadSection.title
        }
        if !isSchedule { return String(localized: "近一小时趋势") }
        if dayOffset != 0 {
            let dayText = selectedDay.formatted(.dateTime.month().day().weekday(.abbreviated))
            return selectedSite?.id == 5 ? "\(dayText) 周排期" : "\(dayText) 排期"
        }
        if selectedSite?.id == 5 { return String(localized: "今日周排期") }
        return String(localized: "今日排期")
    }

    private func heroView(_ item: IosTrackingItem, current: IosTrackingItem,
                          pages: [IosTrackingItem]) -> some View {
        let isCurrent = item.key == current.key
        let index = pages.firstIndex { $0.key == item.key } ?? 0
        let sup = heroSupplements[item.key]
        let quote: String? = {
            if let c = sup?.comments.first, !c.content.isEmpty {
                return "“\(c.content)” — \(c.author)"
            }
            if let r = sup?.reviews.first, !r.excerpt.isEmpty {
                return "“\(r.excerpt)” — \(r.author)"
            }
            let trimmed = item.summary?.trimmingCharacters(in: .whitespacesAndNewlines)
            return (trimmed?.isEmpty == false) ? trimmed : nil
        }()
        return VStack(alignment: .leading, spacing: 6) {
            Spacer(minLength: 0)
            HeroTopLine {
                heroSectionEntry(for: item, isCurrent: isCurrent)
                    .layoutPriority(1)
            } facts: {
                if let score = item.score, item.scoreMax > 0 {
                    let value = String(format: "%.1f", score.floatValue / item.scoreMax * 10)
                    HStack(spacing: 3) {
                        Image(systemName: "star.fill").font(.caption2).foregroundStyle(.orange)
                        Text(verbatim: value)
                            .font(.caption.weight(.bold).monospacedDigit())
                    }
                    .padding(.horizontal, 7).padding(.vertical, 2)
                    .background(.ultraThinMaterial, in: .capsule)
                    .fixedSize()
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(String(localized: "评分 \(value)"))
                }
                if let year = item.year {
                    Text(verbatim: String(year.intValue))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .fixedSize()
                }
            } page: {
                if pages.count > 1 {
                    HeroPageBadge(index: index, count: pages.count)
                        .accessibilityIdentifier(isCurrent ? "browse.hero.position" : "browse.hero.position.\(index)")
                }
            }
            if let date = releaseDateLabel(item) {
                Text(siteKind == "VIDEO" ? "\(date) 播出 / 上映" : "\(date) 发售")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityIdentifier("browse.hero.releaseDate")
            }
            HeroTitleRow(wide: sizeClass == .regular) { showsQuote in
                VStack(alignment: .leading, spacing: 4) {
                    TrackingTitleLogo(
                        urlString: item.logoUrl ?? sup?.logoUrl,
                        maxWidth: 220,
                        maxHeight: 62,
                        alignment: .leading
                    ) {
                        Text(item.title)
                            .font(.largeTitle.weight(.bold))
                            .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
                            .minimumScaleFactor(typeSize.isAccessibilitySize ? 1 : 0.7)
                    }
                    // Artwork and text stand for the same thing: the work's name.
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(item.title)
                    if !item.tags.isEmpty {
                        Text(item.tags.prefix(3).joined(separator: " · "))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .frame(idealWidth: 0, maxWidth: .infinity, alignment: .leading)
                    }
                    if showsQuote, let quote {
                        Text(verbatim: quote)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                            .frame(minWidth: 0, idealWidth: 200, maxWidth: .infinity, alignment: .leading)
                    }
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier(isCurrent ? "browse.hero.title" : "browse.hero.title.\(item.key)")
                .accessibilityActions {
                    if pages.indices.contains(index - 1) {
                        Button("上一部") { heroSelection = pages[index - 1].key }
                    }
                    if pages.indices.contains(index + 1) {
                        Button("下一部") { heroSelection = pages[index + 1].key }
                    }
                }
            } action: {
                Button { onPreview(item, nil) } label: {
                    Label("作品详情", systemImage: "chevron.right")
                        .labelStyle(TrailingIconLabelStyle())
                        .font(.subheadline.weight(.semibold))
                        .frame(minHeight: 32)
                }
                .buttonStyle(.glassProminent)
                .accessibilityLabel(String(localized: "查看《\(item.title)》详情"))
                .accessibilityIdentifier(isCurrent ? "browse.hero.details" : "browse.hero.details.\(item.key)")
            }
        }
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, minHeight: heroHeight, alignment: .bottomLeading)
        .contentShape(Rectangle())
    }

    /// The actual date of a volume or release in the hero lead, except where "今日发售" already says it.
    private func releaseDateLabel(_ item: IosTrackingItem) -> String? {
        guard let value = item.releaseDate,
              !(newReleases?.releasedToday == true && value == TrackingLocalDate.string(today)),
              let date = TrackingLocalDate.date(value) else { return nil }
        return date.formatted(.dateTime.month().day())
    }

    private func heroArtwork(_ item: IosTrackingItem) -> some View {
        TrackingCoverImage(urlString: item.coverUrl, maxPixelSize: 1000) {
            Color.clear
        }
        .id(item.key)
        .frame(height: heroHeight + topInset)
        .frame(maxWidth: .infinity)
        .clipped()
        .overlay {
            LinearGradient(colors: [Color(uiColor: .systemBackground).opacity(0.7), .clear],
                           startPoint: .top, endPoint: UnitPoint(x: 0.5, y: 0.35))
        }
        .mask(LinearGradient(stops: [.init(color: .black, location: 0.52), .init(color: .clear, location: 0.9)],
                             startPoint: .top, endPoint: .bottom))
        .offset(y: -topInset)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    /// The page colour under the lead: the cover's average tint, fading into the grouped background.
    @ViewBuilder
    private func pageTint(identity: String?) -> some View {
        if let identity, let heroTint, heroTint.identity == identity {
            LinearGradient(stops: [.init(color: heroTint.color, location: 0), .init(color: heroTint.color, location: 0.55),
                                   .init(color: .clear, location: 1)],
                           startPoint: .top, endPoint: .bottom)
                .frame(height: heroHeight * 1.85 + topInset)
                .offset(y: -topInset)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }

    private func loadTint(_ item: IosTrackingItem?, identity: String?) async {
        guard let identity, let url = item?.coverUrl.flatMap(URL.init(string:)) else { heroTint = nil; return }
        guard let data = try? await CoverCache.loadData(url), !Task.isCancelled else { return }
        let rgb = await Task.detached(priority: .utility) { Self.averageColor(data) }.value
        guard !Task.isCancelled else { return }
        heroTint = rgb.map { (identity, Color(red: $0[0], green: $0[1], blue: $0[2]).opacity(0.38)) }
    }

    /// One context for every tint: a Core Image context holds a lot of state and is meant to be reused.
    nonisolated private static let tintContext = CIContext(options: [.workingColorSpace: NSNull()])

    /// The cover's average colour as red, green and blue in 0…1. The average of a small ImageIO thumbnail is the
    /// same colour, without decoding the full cover first.
    nonisolated private static func averageColor(_ data: Data) -> [Double]? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                  kCGImageSourceCreateThumbnailFromImageAlways: true,
                  kCGImageSourceThumbnailMaxPixelSize: 64,
              ] as CFDictionary) else { return nil }
        let image = CIImage(cgImage: thumbnail)
        guard let filter = CIFilter(name: "CIAreaAverage",
                                    parameters: [kCIInputImageKey: image,
                                                 kCIInputExtentKey: CIVector(cgRect: image.extent)]),
              let output = filter.outputImage else { return nil }
        var pixel = [UInt8](repeating: 0, count: 4)
        tintContext.render(output, toBitmap: &pixel, rowBytes: 4, bounds: CGRect(x: 0, y: 0, width: 1, height: 1),
                           format: .RGBA8, colorSpace: nil)
        return pixel.prefix(3).map { Double($0) / 255 }
    }

    // MARK: Status

    @ViewBuilder
    private var status: some View {
        if model.isLoading && model.sources.isEmpty {
            HStack(spacing: 8) {
                ProgressView()
                Text("正在读取源…").font(.footnote).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 16)
        } else if let error = model.error {
            HStack(alignment: .firstTextBaseline) {
                Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.red)
                Spacer()
                Button("重试") { Task { await model.load() } }.font(.footnote)
            }
            .padding(.horizontal, 16)
            .accessibilityIdentifier("browse.sourcesError")
        } else if model.sources.isEmpty {
            NavigationLink { RepositoriesView(addKind: NativeSourceTransport.isAvailable ? nil : "TVBOX") } label: {
                Label("还没有来源 · 添加来源", systemImage: "safari").font(.footnote)
            }
            .padding(.horizontal, 16)
            .accessibilityIdentifier("browse.addSource")
        }
    }

    /// Shown instead of a silently missing release lead when the volume listing failed and nothing is cached.
    @ViewBuilder private var releaseFailureNotice: some View {
        if let message = releaseFailures[baseIdentity], newReleases == nil {
            HStack(alignment: .firstTextBaseline) {
                Label("新刊加载失败：\(message)", systemImage: "exclamationmark.triangle")
                    .font(.footnote).foregroundStyle(.red)
                Spacer()
                Button("重试") {
                    releaseFailures[baseIdentity] = nil
                    Task { await loadReleases(force: true) }
                }
                .font(.footnote)
            }
            .padding(.horizontal, 16)
            .accessibilityIdentifier("browse.releasesError")
        }
    }

    // MARK: Personal recommendations

    private static func personalRecommendationCaption(for site: IosTrackingSite) -> String {
        switch site.id {
        case 2: return String(localized: "基于你的 AniList 列表")
        case 3: return String(localized: "基于你的 MAL 观看记录")
        case 9: return String(localized: "基于你的 TMDB 评分")
        default: return String(localized: "基于你的 \(site.title) 列表")
        }
    }

    private func personalRecommendationSection(site: IosTrackingSite, items: [IosTrackingItem]) -> some View {
        let caption = Self.personalRecommendationCaption(for: site)
        return VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: String(localized: "专属推荐"), caption: caption) {
                NavigationLink {
                    TrackingPersonalRecommendationsView(site: site, mediaKind: siteKind, caption: caption,
                                                        accounts: trackingAccounts)
                } label: { ShelfAllLabel() }
                    .shelfAllEntry(String(localized: "专属推荐"), identifier: "browse.personal.all")
            }
            FeaturedMixRail(items: items, identifierPrefix: "browse.personal",
                            zoom: RailZoom(section: "personal", namespace: zoomNamespace), onPreview: onPreview)
                .accessibilityElement(children: .contain)
                .accessibilityLabel(String(localized: "专属推荐"))
        }
    }

    @MainActor private func loadPersonalRecommendations(force: Bool) async {
        let identity = personalRecommendationIdentity
        guard let site = selectedSite,
              trackingAccounts.accounts[site.id] != nil,
              trackingAccounts.supportsRecommendations(service: site.id, kind: siteKind) else {
            personalRecommendations.removeValue(forKey: identity)
            return
        }
        if !force, personalRecommendations[identity] != nil { return }
        let token = UUID()
        personalRecommendationTokens[identity] = token
        do {
            let page = try await trackingAccounts.recommendations(service: site.id, kind: siteKind, page: 1)
            guard !Task.isCancelled, personalRecommendationTokens[identity] == token,
                  identity == personalRecommendationIdentity else { return }
            personalRecommendations[identity] = page.items.filter { $0.mediaKind == siteKind }
        } catch {
            guard !Task.isCancelled, personalRecommendationTokens[identity] == token else { return }
            if !force {
                personalRecommendations.removeValue(forKey: identity)
            }
        }
    }

    // MARK: Site rails

    /// One of the site's native sections: its title with what it ranks, the day strip of a calendar, and its works.
    /// “全部” opens the section on the discovery page with the day or season shown here.
    private func siteSection(_ section: IosTrackingDiscoverySection, items: [IosTrackingItem], primary: Bool,
                             style: HomeRailStyle) -> some View {
        let request = railRequest(section)
        let state = rails[request]
        let siteTitle = selectedSite?.title ?? ""
        let caption = section.isAllTime ? String(localized: "\(siteTitle) · 全时期")
            : request.season.map { "\(siteTitle) · \(IosTrackingDiscovery.shared.seasonTitle(season: $0))" } ?? siteTitle
        return VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: section.title, caption: caption) {
                NavigationLink {
                    TrackingDiscoveryView(service: Int(selectedSite?.id ?? 0), mediaKind: siteKind,
                                          sectionId: section.id,
                                          date: section.parameter == "DATE" ? (section.isSchedule ? selectedDay : today) : nil,
                                          season: request.season)
                } label: { ShelfAllLabel() }
                    // The first rail keeps the identifier tests and the single-rail home used.
                    .shelfAllEntry(section.title, identifier: primary ? "browse.site.all" : "browse.site.all.\(section.id)")
            }
            if let note = section.note, !note.isEmpty {
                // What the list ranks, so an all-time chart is never read as current popularity.
                Text(note)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
                    .padding(.horizontal, 16)
                    .accessibilityIdentifier("browse.site.note.\(section.id)")
            }
            if section.isSchedule {
                if hasSeriesSchedule {
                    Picker("放送类型", selection: $seriesSchedule) {
                        Text("动画").tag(false)
                        Text("剧集").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .frame(maxWidth: 360, alignment: .leading)
                    .accessibilityIdentifier("browse.schedule.kind")
                }
                ScheduleStrip(today: today, offset: $dayOffset)
                    .padding(.horizontal, 16)
            }
            let releaseDates = Array(Set(items.compactMap(\.releaseDate))).sorted(by: >)
            let showReleaseDates = !section.isSchedule && releaseDates.count > 1
                && (["new_releases", "releases", "recent_start", "airing_anime", "now_playing", "upcoming"].contains(section.id)
                    || section.parameter == "DATE")
            let selectedDate = showReleaseDates ? selectedReleaseDates[section.id].flatMap { releaseDates.contains($0) ? $0 : nil } : nil
            let visibleItems = selectedDate.map { target in items.filter { $0.releaseDate == target } } ?? items
            if showReleaseDates {
                ReleaseDateStrip(
                    dates: releaseDates,
                    today: today,
                    selection: Binding(
                        get: { selectedDate },
                        set: { selectedReleaseDates[section.id] = $0 }
                    )
                )
            }
            if (state == nil || state?.loading == true) && items.isEmpty {
                ProgressView().frame(maxWidth: .infinity, minHeight: 120)
            } else if let error = state?.error, items.isEmpty {
                HStack(alignment: .firstTextBaseline) {
                    Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button("重试") { Task { await loadRail(request, force: true) } }.font(.footnote)
                }
                .padding(.horizontal, 16)
            } else if visibleItems.isEmpty {
                Text("此分区暂无作品").font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16)
            } else if style == .coverWall {
                CompactCoverWall(items: Array(visibleItems.prefix(8)), columns: sizeClass == .regular ? 6 : 4,
                                 zoom: RailZoom(section: section.id, namespace: zoomNamespace), onPreview: onPreview)
                    .padding(.horizontal, 16)
                    .accessibilityElement(children: .contain)
                    .accessibilityLabel(section.title)
            } else if style == .featuredMix {
                FeaturedMixRail(items: visibleItems, zoom: RailZoom(section: section.id, namespace: zoomNamespace),
                                onPreview: onPreview)
                    .accessibilityElement(children: .contain)
                    .accessibilityLabel(section.title)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: style == .movieWide ? 12 : 10) {
                        ForEach(visibleItems, id: \.key) { item in
                            let zoom = RailZoom(section: section.id, namespace: zoomNamespace)(item)
                            Button { onPreview(item, zoom) } label: {
                                ImmersiveTrackingCard(item: item, style: style, isFeatured: false)
                                    .environment(\.detailsZoom, zoom)
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("browse.site.\(item.remoteId)")
                        }
                    }
                    .scrollTargetLayout()
                    .padding(.horizontal, 16)
                    .padding(.vertical, 4)
                }
                .scrollTargetBehavior(.viewAligned)
                .accessibilityElement(children: .contain)
                .accessibilityLabel(section.title)
            }
        }
        .task(id: request) { await loadRailIfNeeded(request) }
    }

    private var siteMenu: some View {
        let title = showsLocal ? String(localized: "Kototoro") : (chosenSite?.title ?? "")
        return Menu {
            Picker("浏览内容", selection: Binding(
                get: { showsLocal ? Self.localTag : (chosenSite.map { Int($0.id) } ?? 0) },
                set: { value in
                    if value == Self.localTag {
                        localChoice = "local"
                    } else {
                        localChoice = "site"
                        preferences.select(value, for: siteKind)
                    }
                }
            )) {
                Label("Kototoro", systemImage: "books.vertical").tag(Self.localTag)
                ForEach(sites, id: \.id) { Text($0.title).tag(Int($0.id)) }
            }
            .pickerStyle(.inline)
        } label: {
            HStack(spacing: 3) {
                Text(title)
                Image(systemName: "chevron.down").font(.caption.weight(.semibold))
            }
            .font(.subheadline.weight(.semibold))
        }
        .accessibilityLabel(showsLocal ? String(localized: "浏览内容：Kototoro") : String(localized: "追踪网站：\(title)"))
        .accessibilityIdentifier("browse.site")
    }

    /// The menu tag of the local entry; a tracking site's tag is its (positive) service id.
    private static let localTag = -1

    /// Fills the current site's rails, trends and releases from what `TrackingDiscoveryCache` holds in memory before
    /// any load starts, so a site switched back to shows what it last loaded at once (a stale entry is then
    /// revalidated quietly). Only memory is consulted here: the loaders read the disk cache asynchronously.
    @MainActor private func restoreCachedHome() {
        guard tracking != nil else { return }
        for request in allRailRequests where rails[request]?.items.isEmpty ?? true {
            // A rail that failed on an earlier visit tries again when its site comes back.
            if rails[request]?.error != nil { rails[request] = nil }
            guard rails[request]?.loading != true, let cached = TrackingDiscoveryCache.memoryCached(request, page: 1),
                  !cached.entry.items.isEmpty else { continue }
            rails[request] = RailState(items: cached.entry.items)
        }
        guard let site = selectedSite else { return }
        let identity = baseIdentity
        if trends[identity] == nil, providesBookTrends {
            let key = TrackingDiscoveryCache.bookTrendsKey(service: Int(site.id), mediaKind: siteKind,
                                                           endpoint: bangumiApiBase)
            if let cached = TrackingDiscoveryCache.memoryCachedList(key: key,
                                                                    freshness: TrackingDiscoveryCache.trendFreshness) {
                trends[identity] = cached.entry.items
            }
        }
        if releases[identity] == nil, providesBookReleases {
            let date = TrackingLocalDate.string(today)
            let key = TrackingDiscoveryCache.bookReleasesKey(service: Int(site.id), mediaKind: siteKind, date: date,
                                                             endpoint: bangumiApiBase)
            if let cached = TrackingDiscoveryCache.memoryCachedList(key: key,
                                                                    freshness: TrackingDiscoveryCache.releaseFreshness) {
                releases[identity] = ReleaseSelection(
                    selection: IosBrowseHome.shared.doNewReleases(items: cached.entry.items, today: date)
                )
            }
        }
    }

    /// Loads above-the-fold rails immediately (or refreshes all loaded rails on pull-to-refresh) via the shared cache.
    /// Rails of other sites, kinds and days stay in state untouched, so switching back to them never flashes empty.
    @MainActor private func loadRails(force: Bool) async {
        let allowed = allRailRequests
        let targets: [TrackingSectionRequest]
        if force {
            var list = eagerRailRequests
            for request in rails.keys where allowed.contains(request) && !list.contains(request) { list.append(request) }
            targets = list
        } else {
            targets = eagerRailRequests
        }
        await withTaskGroup(of: Void.self) { group in
            for request in targets {
                group.addTask { @MainActor in await loadRail(request, force: force) }
            }
        }
    }

    @MainActor private func loadRailIfNeeded(_ request: TrackingSectionRequest) async {
        if let state = rails[request], state.loading || state.error != nil { return }
        // Works kept from an earlier visit only revalidate once the shared cache marks them stale.
        if rails[request]?.items.isEmpty == false,
           await TrackingDiscoveryCache.cached(request, page: 1)?.isFresh != false { return }
        await loadRail(request, force: false)
    }

    @MainActor private func loadRail(_ request: TrackingSectionRequest, force: Bool) async {
        guard let tracking else { return }
        var silentRevalidate = false
        var cached: TrackingDiscoveryCache.CachedEntry?
        if !force {
            cached = await TrackingDiscoveryCache.cached(request, page: 1)
            // Another load of this rail (a pull to refresh) took over while the cache file was read.
            if rails[request]?.loading == true || Task.isCancelled { return }
        }
        var state = rails[request] ?? RailState()
        if let cached {
            if cached.isFresh {
                rails[request] = RailState(items: cached.entry.items)
                return
            }
            // Stale cache: keep displaying cached works while silently revalidating in the background.
            state = RailState(items: cached.entry.items)
            silentRevalidate = true
        }
        let token = UUID()
        state.loading = !silentRevalidate
        state.error = nil
        state.token = token
        rails[request] = state
        do {
            let entry = try await TrackingDiscoveryCache.load(tracking, request, page: 1)
            guard rails[request]?.token == token else { return }
            TrackingDiscoveryCache.forgetPagesAfter(request, page: 1)
            rails[request] = RailState(items: entry.items)
        } catch {
            guard var current = rails[request], current.token == token else { return }
            current.loading = false
            if !silentRevalidate {
                current.error = Task.isCancelled ? nil : error.localizedDescription
            }
            rails[request] = current
        }
    }

    private var providesBookReleases: Bool {
        guard let tracking, let site = selectedSite else { return false }
        return tracking.supportsBookReleases(service: site.id, mediaKind: siteKind)
    }

    @MainActor private func loadReleases(force: Bool) async {
        let identity = baseIdentity
        guard providesBookReleases, let tracking, let site = selectedSite else { return }
        let date = TrackingLocalDate.string(today)
        let key = TrackingDiscoveryCache.bookReleasesKey(service: Int(site.id), mediaKind: siteKind, date: date,
                                                         endpoint: bangumiApiBase)
        if !force, let cached = await TrackingDiscoveryCache.cachedList(key: key,
                                                                        freshness: TrackingDiscoveryCache.releaseFreshness) {
            guard !Task.isCancelled else { return }
            releases[identity] = ReleaseSelection(
                selection: IosBrowseHome.shared.doNewReleases(items: cached.entry.items, today: date)
            )
            if cached.isFresh { return }
        }
        let token = UUID()
        releaseRequests[identity] = token
        // The listing is slow: volumes show as each page arrives, and the cache only takes the finished result.
        let show: ([IosTrackingItem]) -> Void = { items in
            guard releaseRequests[identity] == token else { return }
            releaseFailures[identity] = nil
            releases[identity] = ReleaseSelection(selection: IosBrowseHome.shared.doNewReleases(items: items, today: date))
        }
        do {
            let items = try await tracking.bookReleases(service: site.id, mediaKind: siteKind, today: date) { partial in
                Task { @MainActor in show(partial) }
            }
            guard !Task.isCancelled, releaseRequests[identity] == token else { return }
            TrackingDiscoveryCache.storeList(items, key: key)
            show(items)
        } catch {
            guard !Task.isCancelled, releaseRequests[identity] == token else { return }
            // A failed reload keeps what this site and day already showed; only an empty lead reports the failure.
            if releases[identity]?.selection == nil { releaseFailures[identity] = error.localizedDescription }
        }
    }

    private var providesBookTrends: Bool {
        guard let tracking, let site = selectedSite else { return false }
        return tracking.supportsBookTrends(service: site.id, mediaKind: siteKind)
    }

    @MainActor private func loadTrends(force: Bool) async {
        let identity = baseIdentity
        guard providesBookTrends, let tracking, let site = selectedSite else { return }
        let kind = siteKind
        let key = TrackingDiscoveryCache.bookTrendsKey(service: Int(site.id), mediaKind: kind, endpoint: bangumiApiBase)
        if !force, let cached = await TrackingDiscoveryCache.cachedList(key: key,
                                                                        freshness: TrackingDiscoveryCache.trendFreshness) {
            guard !Task.isCancelled else { return }
            trends[identity] = cached.entry.items
            if cached.isFresh { return }
        }
        let token = UUID()
        trendRequests[identity] = token
        // A failed reload keeps what this site already showed.
        guard let items = try? await tracking.bookTrends(service: site.id, mediaKind: kind),
              !Task.isCancelled, trendRequests[identity] == token else { return }
        TrackingDiscoveryCache.storeList(items, key: key)
        trends[identity] = items
    }

    // MARK: Genres

    private func genreWallSection(_ section: IosTrackingDiscoverySection, site: IosTrackingSite,
                                  pool: [IosTrackingItem]) -> some View {
        let options = Array(section.options.prefix(8))
        return VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: section.title, caption: site.title) {
                NavigationLink {
                    TrackingDiscoveryView(service: Int(site.id), mediaKind: siteKind, sectionId: section.id)
                } label: { ShelfAllLabel() }
                    .shelfAllEntry(section.title, identifier: "browse.genre.all")
            }
            GenreCoverMosaicGrid(
                options: options,
                pool: pool,
                columns: sizeClass == .regular ? 6 : 4,
                destination: { option in
                    TrackingDiscoveryView(service: Int(site.id), mediaKind: siteKind, sectionId: section.id,
                                          option: option.value)
                }
            )
            .padding(.horizontal, 16)
            .accessibilityElement(children: .contain)
            .accessibilityLabel(section.title)
        }
    }
}

// MARK: - Parts

private struct TrailingIconLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 3) {
            configuration.title
            configuration.icon.font(.caption.weight(.bold))
        }
    }
}

/// A lead page's position, small in the page's top line instead of a row of controls under the lead.
struct HeroPageBadge: View {
    let index: Int
    let count: Int

    var body: some View {
        Text(verbatim: "\(index + 1)/\(count)")
            .font(.caption2.weight(.semibold).monospacedDigit())
            .foregroundStyle(.secondary)
            .fixedSize()
            .padding(.horizontal, 7).padding(.vertical, 2)
            .background(.ultraThinMaterial, in: .capsule)
            .accessibilityLabel(String(localized: "第 \(index + 1) 页，共 \(count) 页"))
    }
}

/// The lines of an up-next card, from the work's own records only.
enum UpNextText {
    static func number(_ value: Float) -> String {
        value.rounded() == value ? String(Int(value)) : String(format: "%g", value)
    }

    /// “续读第 2 话”, “续看第 4 集”, “续读第 3 章”; the chapter's own title when it has no number.
    static func resume(_ entry: IosLibraryEntry) -> String {
        let kind = entry.content.mediaKind
        if entry.lastChapterNumber > 0 {
            let value = number(entry.lastChapterNumber)
            switch kind {
            case "VIDEO": return String(localized: "续看第 \(value) 集")
            case "NOVEL": return String(localized: "续读第 \(value) 章")
            default: return String(localized: "续读第 \(value) 话")
            }
        }
        let action = kind == "VIDEO" ? String(localized: "继续播放") : String(localized: "继续阅读")
        guard let chapter = entry.lastChapterTitle else { return action }
        return "\(action) · \(chapter)"
    }

    /// “新增 3 话” from the update checker's count of chapters found since the last read.
    static func update(_ count: Int32, kind: String) -> String {
        switch kind {
        case "VIDEO": String(localized: "新增 \(Int(count)) 集")
        case "NOVEL": String(localized: "新增 \(Int(count)) 章")
        default: String(localized: "新增 \(Int(count)) 话")
        }
    }

    static func detail(_ item: IosUpNextItem) -> String {
        var parts: [String] = []
        if let history = item.history { parts.append(resume(history)) }
        if item.newChapters > 0 { parts.append(update(item.newChapters, kind: item.content.mediaKind)) }
        return parts.joined(separator: " · ")
    }

    static func accessibility(_ item: IosUpNextItem) -> String {
        var parts = [item.content.title, detail(item)]
        if item.hasProgress && item.progress > 0 { parts.append(String(localized: "已读 \(Int(item.progress * 100))%")) }
        return parts.joined(separator: "，")
    }
}

/// Horizontal date capsule strip for publication/release date sequences (books, recent starts, TMDB dates).
private struct ReleaseDateStrip: View {
    let dates: [String]
    let today: Date
    @Binding var selection: String?

    var body: some View {
        let todayKey = TrackingLocalDate.string(today)
        let yesterdayKey = Calendar.current.date(byAdding: .day, value: -1, to: today)
            .map(TrackingLocalDate.string)
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                chip(title: String(localized: "全部"), value: nil)
                ForEach(dates.prefix(14), id: \.self) { value in
                    let label: String = {
                        if value == todayKey { return String(localized: "今天") }
                        if value == yesterdayKey { return String(localized: "昨天") }
                        if let parsed = TrackingLocalDate.date(value) {
                            return parsed.formatted(.dateTime.month().day())
                        }
                        return value
                    }()
                    chip(title: label, value: value)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private func chip(title: String, value: String?) -> some View {
        let selected = selection == value
        return Button { selection = value } label: {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(selected ? Color(uiColor: .systemBackground) : .secondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background {
                    Capsule().fill(selected ? AnyShapeStyle(.primary) : AnyShapeStyle(.quaternary))
                }
        }
        .buttonStyle(.plain)
    }
}

/// Seven dated days from today; the selected one is filled.
private struct ScheduleStrip: View {
    let today: Date
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Binding var offset: Int

    var body: some View {
        let days = TrackingScheduleWindow.upcoming(from: today)
        HStack(spacing: 0) {
            ForEach(Array(days.enumerated()), id: \.element) { index, date in
                let selected = index == offset
                Button { withAnimation(reduceMotion ? nil : .snappy) { offset = index } } label: {
                    VStack(spacing: 1) {
                        Text(index == 0 ? String(localized: "今天")
                             : TrackingScheduleWindow.weekdayTitle(TrackingScheduleWindow(day: date).weekday))
                            .font(.caption2)
                            .foregroundStyle(selected ? Color(uiColor: .systemBackground) : .secondary)
                        Text(date.formatted(.dateTime.day()))
                            .font(.subheadline.weight(.semibold).monospacedDigit())
                            .foregroundStyle(selected ? Color(uiColor: .systemBackground) : .primary)
                    }
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background {
                        if selected { RoundedRectangle(cornerRadius: 12, style: .continuous).fill(.primary) }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(date.formatted(.dateTime.month().day().weekday(.wide)))
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier("browse.schedule.day.\(index)")
            }
        }
    }
}

private enum HomeRailStyle {
    /// Left 1 large 2:3 poster + right 2-row horizontal grid of small 2:3 immersive posters of matching total height.
    case featuredMix
    /// Wide 16:9 movie posters reusing ContentCollection's movie grid proportion and overlay styling.
    case movieWide
    /// Standard 2:3 vertical immersive poster cards reusing ContentCollection's compact grid overlay styling.
    case immersivePoster
    /// High-density 4-column (6 on regular) immersive compact cover grid for all-time charts.
    case coverWall
}

/// Each ranking scopes its covers, since one work is often listed by several of them.
private struct RailZoom {
    let section: String
    let namespace: Namespace.ID

    func callAsFunction(_ item: IosTrackingItem) -> DetailsZoom {
        DetailsZoom(id: DetailsZoom.sourceID(scope: "browse.rail.\(section)", key: item.key), namespace: namespace)
    }
}

/// A poster's text under its cover, used at accessibility sizes where an overlay would hide the artwork. Every
/// caption keeps the same lines, so a lazy rail does not clip a later, taller card.
private struct PosterCaption: View {
    let title: String
    var subtitle: String?
    var score: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.caption.weight(.semibold)).lineLimit(3, reservesSpace: true)
                .multilineTextAlignment(.leading)
            StarScore(value: score ?? "-").font(.caption2).foregroundStyle(.secondary).opacity(score == nil ? 0 : 1)
            Text(subtitle ?? " ").font(.caption2).foregroundStyle(.secondary).lineLimit(2, reservesSpace: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Left 1 large 2:3 poster aligned flush with a 2-row horizontal grid of small 2:3 immersive posters on the right.
private struct FeaturedMixRail: View {
    let items: [IosTrackingItem]
    var identifierPrefix = "browse.site"
    let zoom: RailZoom
    let onPreview: (IosTrackingItem, DetailsZoom?) -> Void

    @ScaledMetric(relativeTo: .caption) private var smallWidthBase: CGFloat = 84
    private let rowSpacing: CGFloat = 8
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize.isAccessibilitySize {
            // Titles sit under the covers, so the fixed two-row grid gives way to one row of equal cards.
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 10) {
                    ForEach(items, id: \.key) { item in
                        Button { onPreview(item, zoom(item)) } label: {
                            ImmersiveTrackingPoster(item: item, size: CGSize(width: 160, height: 240), cornerRadius: 12,
                                                    titleFont: .caption.weight(.semibold), showsSubtitle: true,
                                                    compactBadge: false)
                                .environment(\.detailsZoom, zoom(item))
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("\(identifierPrefix).\(item.remoteId)")
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 4)
            }
        } else {
            mosaic
        }
    }

    @ViewBuilder private var mosaic: some View {
        let smallWidth = min(smallWidthBase, 108)
        let smallHeight = smallWidth * 1.5
        let totalHeight = smallHeight * 2 + rowSpacing
        let largeWidth = totalHeight * 2 / 3
        let rows = [
            GridItem(.fixed(smallHeight), spacing: rowSpacing),
            GridItem(.fixed(smallHeight), spacing: rowSpacing),
        ]
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 8) {
                if let first = items.first {
                    Button { onPreview(first, zoom(first)) } label: {
                        ImmersiveTrackingPoster(
                            item: first,
                            size: CGSize(width: largeWidth, height: totalHeight),
                            cornerRadius: 12,
                            titleFont: .subheadline.weight(.bold),
                            showsSubtitle: true,
                            compactBadge: false
                        )
                        .environment(\.detailsZoom, zoom(first))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("\(identifierPrefix).\(first.remoteId)")
                }
                if items.count > 1 {
                    LazyHGrid(rows: rows, spacing: 8) {
                        ForEach(Array(items.dropFirst()), id: \.key) { item in
                            Button { onPreview(item, zoom(item)) } label: {
                                ImmersiveTrackingPoster(
                                    item: item,
                                    size: CGSize(width: smallWidth, height: smallHeight),
                                    cornerRadius: 9,
                                    titleFont: .caption2.weight(.semibold),
                                    showsSubtitle: false,
                                    compactBadge: true
                                )
                                .environment(\.detailsZoom, zoom(item))
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("\(identifierPrefix).\(item.remoteId)")
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 4)
        }
    }
}

/// Fixed-size 2:3 immersive poster used by FeaturedMixRail (large lead card and right-side 2-row small cards).
private struct ImmersiveTrackingPoster: View {
    let item: IosTrackingItem
    let size: CGSize
    let cornerRadius: CGFloat
    let titleFont: Font
    let showsSubtitle: Bool
    let compactBadge: Bool
    @Environment(\.dynamicTypeSize) private var typeSize

    private var formattedScore: String? {
        guard let score = item.score, item.scoreMax > 0, score.floatValue > 0 else { return nil }
        return String(format: "%.1f", score.floatValue / item.scoreMax * 10)
    }

    private var subtitle: String? {
        guard showsSubtitle else { return nil }
        if let date = item.releaseDate.flatMap(TrackingLocalDate.date) {
            let formatted = date.formatted(.dateTime.month().day())
            return item.mediaKind == "VIDEO" ? formatted : String(localized: "\(formatted) 发售")
        }
        var parts: [String] = []
        if let year = item.year, year.intValue > 0 { parts.append(String(year.intValue)) }
        parts.append(contentsOf: item.tags.prefix(2))
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    var body: some View {
        let below = typeSize.isAccessibilitySize
        VStack(alignment: .leading, spacing: 4) {
            poster(overlaid: !below)
            if below { PosterCaption(title: item.title, subtitle: subtitle, score: formattedScore) }
        }
        .frame(width: size.width)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([item.title, formattedScore.map { String(localized: "评分 \($0)") }, subtitle]
            .compactMap { $0 }.joined(separator: "，"))
    }

    private func poster(overlaid: Bool) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        return ZStack(alignment: .bottomLeading) {
            TrackingCoverImage(urlString: item.coverUrl, maxPixelSize: showsSubtitle ? 700 : 450) {
                Rectangle().fill(.quaternary)
                    .overlay { Image(systemName: "photo").foregroundStyle(.secondary) }
            }
            .frame(width: size.width, height: size.height)
            .clipped()

            LinearGradient(colors: [.black.opacity(0.22), .black.opacity(0.05), .clear],
                           startPoint: .leading, endPoint: .trailing)
                .frame(width: 5)
                .frame(maxWidth: .infinity, alignment: .leading)
                .allowsHitTesting(false)

            VStack(alignment: .leading, spacing: 2) {
                Text(item.title)
                    .font(titleFont)
                    .foregroundStyle(.white)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                if let subtitle {
                    Text(subtitle)
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.82))
                        .lineLimit(1)
                }
            }
            .padding(.horizontal, compactBadge ? 6 : 9)
            .padding(.top, compactBadge ? 18 : 30)
            .padding(.bottom, compactBadge ? 6 : 9)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                LinearGradient(stops: [
                    .init(color: .clear, location: 0),
                    .init(color: .black.opacity(0.42), location: 0.48),
                    .init(color: .black.opacity(0.82), location: 1),
                ], startPoint: .top, endPoint: .bottom)
            )
            .allowsHitTesting(false)
            .opacity(overlaid ? 1 : 0)
        }
        .frame(width: size.width, height: size.height)
        .overlay(alignment: .topTrailing) {
            if overlaid, let formattedScore {
                HStack(spacing: 2) {
                    Image(systemName: "star.fill")
                        .font(.caption2.weight(.bold))
                        .imageScale(.small)
                        .foregroundStyle(.yellow)
                    Text(verbatim: formattedScore)
                        .font((compactBadge ? Font.caption2.weight(.bold) : Font.caption.weight(.bold)).monospacedDigit())
                        .foregroundStyle(.white)
                }
                .padding(.horizontal, compactBadge ? 5 : 7)
                .padding(.vertical, compactBadge ? 2 : 3)
                .background(.black.opacity(0.58), in: .capsule)
                .overlay { Capsule().strokeBorder(.white.opacity(0.18), lineWidth: 0.5) }
                .padding(compactBadge ? 5 : 7)
                .allowsHitTesting(false)
            }
        }
        .clipShape(shape)
        .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
        .background {
            shape.fill(Color(uiColor: .secondarySystemBackground))
                .shadow(color: .black.opacity(0.14), radius: showsSubtitle ? 5 : 2.5, y: showsSubtitle ? 2.5 : 1)
        }
        .coverHover(cornerRadius: cornerRadius)
        .detailsZoomSource(cornerRadius: cornerRadius)
    }
}

/// High-density 4-column (6 on regular) immersive compact grid for all-time charts with bottom gradient titles
/// and top-right score capsules, matching ContentCollection's compact grid style.
private struct CompactCoverWall: View {
    let items: [IosTrackingItem]
    let columns: Int
    let zoom: RailZoom
    let onPreview: (IosTrackingItem, DetailsZoom?) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    private var gridColumns: [GridItem] {
        let count = typeSize.isAccessibilitySize ? min(columns, columns > 4 ? 3 : 2) : columns
        return Array(repeating: GridItem(.flexible(), spacing: 6, alignment: .top), count: max(count, 1))
    }

    private func formattedScore(_ item: IosTrackingItem) -> String? {
        guard let score = item.score, item.scoreMax > 0, score.floatValue > 0 else { return nil }
        return String(format: "%.1f", score.floatValue / item.scoreMax * 10)
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 8, style: .continuous)
        let below = typeSize.isAccessibilitySize
        LazyVGrid(columns: gridColumns, spacing: 6) {
            ForEach(items, id: \.key) { item in
                let score = formattedScore(item)
                Button { onPreview(item, zoom(item)) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Color.clear
                            .aspectRatio(2 / 3, contentMode: .fit)
                            .overlay {
                                TrackingCoverImage(urlString: item.coverUrl, maxPixelSize: 400) {
                                    Rectangle().fill(.quaternary)
                                        .overlay { Image(systemName: "photo").font(.caption).foregroundStyle(.secondary) }
                                }
                            }
                            .overlay(alignment: .bottomLeading) {
                                if !below {
                                    Text(item.title)
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .lineLimit(2)
                                        .multilineTextAlignment(.leading)
                                        .padding(.horizontal, 5)
                                        .padding(.top, 16)
                                        .padding(.bottom, 5)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .background(
                                            LinearGradient(colors: [.clear, .black.opacity(0.76)],
                                                           startPoint: .top, endPoint: .bottom)
                                        )
                                }
                            }
                            .overlay(alignment: .topTrailing) {
                                if !below, let score {
                                    HStack(spacing: 1.5) {
                                        Image(systemName: "star.fill")
                                            .font(.caption2.weight(.bold))
                                            .imageScale(.small)
                                            .foregroundStyle(.yellow)
                                        Text(verbatim: score)
                                            .font(.caption2.weight(.bold).monospacedDigit())
                                            .foregroundStyle(.white)
                                    }
                                    .padding(.horizontal, 4.5)
                                    .padding(.vertical, 2)
                                    .background(.black.opacity(0.58), in: .capsule)
                                    .padding(4)
                                }
                            }
                            .clipShape(shape)
                            .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
                            .background {
                                shape.fill(Color(uiColor: .secondarySystemBackground))
                                    .shadow(color: .black.opacity(0.12), radius: 2, y: 1)
                            }
                            .coverHover(cornerRadius: 8)
                            .detailsZoomSource(cornerRadius: 8)
                        if below { PosterCaption(title: item.title, score: score) }
                    }
                    .environment(\.detailsZoom, zoom(item))
                }
                .buttonStyle(.plain)
                .accessibilityLabel([item.title, score.map { String(localized: "评分 \($0)") }]
                    .compactMap { $0 }.joined(separator: "，"))
                .accessibilityIdentifier("tracking.preview.\(item.key)")
            }
        }
    }
}

/// Genre / category entry cards: each card holds an ultra-compact 2×2 textless cover mosaic drawn from already-loaded
/// home works (zero extra network requests) with the category title overlaid at the bottom.
private struct GenreCoverMosaicGrid<Destination: View>: View {
    let options: [IosTrackingSectionOption]
    let pool: [IosTrackingItem]
    let columns: Int
    @ViewBuilder let destination: (IosTrackingSectionOption) -> Destination
    @Environment(\.dynamicTypeSize) private var typeSize

    private var gridColumns: [GridItem] {
        let count = typeSize.isAccessibilitySize ? min(columns, 2) : columns
        return Array(repeating: GridItem(.flexible(), spacing: 8, alignment: .top), count: max(count, 1))
    }

    private func covers(for option: IosTrackingSectionOption, index: Int) -> [String?] {
        let needleTitle = option.title.lowercased()
        let needleValue = option.value.lowercased()
        var urls: [String] = []
        var seen = Set<String>()
        for item in pool {
            guard let url = item.coverUrl else { continue }
            let matched = item.tags.contains { tag in
                let lower = tag.lowercased()
                return lower == needleTitle || lower == needleValue
                    || lower.contains(needleTitle) || needleTitle.contains(lower)
            }
            if matched && seen.insert(url).inserted {
                urls.append(url)
                if urls.count == 4 { break }
            }
        }
        if urls.count < 4 && !pool.isEmpty {
            let start = (index * 4) % pool.count
            for offset in 0..<pool.count where urls.count < 4 {
                if let url = pool[(start + offset) % pool.count].coverUrl, seen.insert(url).inserted {
                    urls.append(url)
                }
            }
        }
        while urls.count < 4 {
            urls.append("")
        }
        return urls.map { $0.isEmpty ? nil : $0 }
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        LazyVGrid(columns: gridColumns, spacing: 8) {
            ForEach(Array(options.enumerated()), id: \.element.value) { index, option in
                let mosaic = covers(for: option, index: index)
                NavigationLink { destination(option) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                    VStack(spacing: 2) {
                        HStack(spacing: 2) {
                            tinyTile(mosaic[0])
                            tinyTile(mosaic[1])
                        }
                        HStack(spacing: 2) {
                            tinyTile(mosaic[2])
                            tinyTile(mosaic[3])
                        }
                    }
                    .padding(2)
                    .background(Color(uiColor: .secondarySystemGroupedBackground))
                    .overlay(alignment: .bottomLeading) {
                        if !typeSize.isAccessibilitySize {
                            Text(option.title)
                                .font(.caption.weight(.bold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                                .padding(.horizontal, 6)
                                .padding(.top, 16)
                                .padding(.bottom, 5)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(
                                    LinearGradient(colors: [.clear, .black.opacity(0.78)],
                                                   startPoint: .top, endPoint: .bottom)
                                )
                        }
                    }
                    .clipShape(shape)
                    .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
                    .shadow(color: .black.opacity(0.1), radius: 2.5, y: 1)
                    .coverHover(cornerRadius: 10)
                    if typeSize.isAccessibilitySize {
                        Text(option.title).font(.caption.weight(.bold)).multilineTextAlignment(.leading)
                    }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(option.title)
                .accessibilityIdentifier("browse.genre.\(option.value)")
            }
        }
    }

    private func tinyTile(_ url: String?) -> some View {
        Color.clear
            .aspectRatio(2 / 3, contentMode: .fit)
            .overlay {
                if let url {
                    TrackingCoverImage(urlString: url, maxPixelSize: 220) {
                        Rectangle().fill(.quaternary)
                    }
                } else {
                    Rectangle().fill(.quaternary)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
    }
}

/// Toolbar avatar control for the selected tracking site: shows the user's avatar or initial when signed in (opening
/// a quick account menu), or a sign-in avatar prompt when signed out (opening the login sheet).
private struct TrackingAccountAvatarButton: View {
    let site: IosTrackingSite
    @ObservedObject var accountsModel: TrackingAccountsModel
    let onOpenSheet: () -> Void
    var onOpenConnection: (() -> Void)? = nil

    private var username: String? { accountsModel.accounts[site.id] }
    private var avatarUrl: String? { accountsModel.avatars[site.id] }

    var body: some View {
        if let username {
            Menu {
                Text("\(site.title) · \(username)")
                Button {
                    onOpenSheet()
                } label: {
                    Label("账号与我的列表", systemImage: "person.crop.circle")
                }
                if let onOpenConnection {
                    Button {
                        onOpenConnection()
                    } label: {
                        Label("镜像与连接设置", systemImage: "network")
                    }
                }
                Divider()
                Button(role: .destructive) {
                    Task { try? await accountsModel.disconnect(site.id) }
                } label: {
                    Label("断开账号连接", systemImage: "rectangle.portrait.and.arrow.right")
                }
            } label: {
                avatarView(username: username)
            }
            .accessibilityLabel(String(localized: "\(site.title) 账号：\(username)"))
            .accessibilityIdentifier("browse.account")
        } else if let onOpenConnection {
            Menu {
                Button {
                    onOpenSheet()
                } label: {
                    Label("登录 \(site.title) 账号", systemImage: "person.crop.circle.badge.plus")
                }
                Button {
                    onOpenConnection()
                } label: {
                    Label("镜像与连接设置", systemImage: "network")
                }
            } label: {
                Image(systemName: "person.crop.circle.badge.plus")
                    .font(.title3)
            }
            .accessibilityLabel(String(localized: "登录 \(site.title) 账号"))
            .accessibilityIdentifier("browse.account")
        } else {
            Button(action: onOpenSheet) {
                Image(systemName: "person.crop.circle.badge.plus")
                    .font(.title3)
            }
            .accessibilityLabel(String(localized: "登录 \(site.title) 账号"))
            .accessibilityIdentifier("browse.account")
        }
    }

    @ViewBuilder
    private func avatarView(username: String) -> some View {
        if let avatarUrl {
            TrackingCoverImage(urlString: avatarUrl, maxPixelSize: 120) {
                initialCircle(username)
            }
            .frame(width: 28, height: 28)
            .clipShape(.circle)
            .overlay { Circle().strokeBorder(.primary.opacity(0.15), lineWidth: 0.5) }
        } else {
            initialCircle(username)
        }
    }

    private func initialCircle(_ username: String) -> some View {
        Text(String(username.prefix(1)).uppercased())
            .font(.caption.weight(.bold))
            .foregroundStyle(.tint)
            .frame(width: 28, height: 28)
            .background(Color.accentColor.opacity(0.16), in: .circle)
            .overlay { Circle().strokeBorder(Color.accentColor.opacity(0.3), lineWidth: 0.5) }
    }
}

/// Immersive work card for browse home rails: title over a bottom gradient scrim, top-right score capsule when rated,
/// and subtle book-spine/hairline rim matching ContentCollection's compact and movie grid cards.
private struct ImmersiveTrackingCard: View {
    let item: IosTrackingItem
    let style: HomeRailStyle
    let isFeatured: Bool

    @ScaledMetric(relativeTo: .caption) private var posterWidth: CGFloat = 112
    @ScaledMetric(relativeTo: .caption) private var mixPosterWidth: CGFloat = 120
    @ScaledMetric(relativeTo: .subheadline) private var featuredWidth: CGFloat = 224
    @ScaledMetric(relativeTo: .subheadline) private var movieWidth: CGFloat = 216
    @Environment(\.dynamicTypeSize) private var typeSize

    private var cardSize: CGSize {
        switch style {
        case .featuredMix:
            let baseWidth = min(mixPosterWidth, 148)
            let height = baseWidth * 1.5
            return isFeatured ? CGSize(width: min(featuredWidth, 280), height: height)
                              : CGSize(width: baseWidth, height: height)
        case .movieWide:
            let width = min(movieWidth, 264)
            return CGSize(width: width, height: width * 9 / 16)
        case .immersivePoster, .coverWall:
            let width = min(posterWidth, 140)
            return CGSize(width: width, height: width * 1.5)
        }
    }

    private var cornerRadius: CGFloat {
        if isFeatured { return 14 }
        return style == .movieWide ? 12 : 10
    }

    private var isPortrait: Bool { cardSize.width < cardSize.height }

    private var formattedScore: String? {
        guard let score = item.score, item.scoreMax > 0, score.floatValue > 0 else { return nil }
        return String(format: "%.1f", score.floatValue / item.scoreMax * 10)
    }

    private var subtitle: String? {
        if let date = item.releaseDate.flatMap(TrackingLocalDate.date) {
            return String(localized: "\(date.formatted(.dateTime.month().day())) 发售")
        }
        var parts: [String] = []
        if let year = item.year, year.intValue > 0 { parts.append(String(year.intValue)) }
        if isFeatured || style == .movieWide {
            parts.append(contentsOf: item.tags.prefix(2))
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    var body: some View {
        let below = typeSize.isAccessibilitySize
        VStack(alignment: .leading, spacing: 4) {
            card(overlaid: !below)
            if below { PosterCaption(title: item.title, subtitle: subtitle, score: formattedScore) }
        }
        .frame(width: cardSize.width)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([item.title, formattedScore.map { String(localized: "评分 \($0)") }, subtitle]
            .compactMap { $0 }.joined(separator: "，"))
    }

    private func card(overlaid: Bool) -> some View {
        let size = cardSize
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        return ZStack(alignment: .bottomLeading) {
            TrackingCoverImage(urlString: item.coverUrl, maxPixelSize: isFeatured || style == .movieWide ? 800 : 600) {
                Rectangle().fill(.quaternary)
                    .overlay { Image(systemName: "photo").foregroundStyle(.secondary) }
            }
            .frame(width: size.width, height: size.height)
            .clipped()

            if isPortrait {
                // Book-spine shading matching ContentCollection's CoverFrame.
                LinearGradient(colors: [.black.opacity(0.22), .black.opacity(0.05), .clear],
                               startPoint: .leading, endPoint: .trailing)
                    .frame(width: 5)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .allowsHitTesting(false)
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(item.title)
                    .font(isFeatured ? .subheadline.weight(.bold) : style == .movieWide ? .footnote.weight(.semibold) : .caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                if let subtitle, isFeatured || style == .movieWide {
                    Text(subtitle)
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.82))
                        .lineLimit(1)
                }
            }
            .padding(.horizontal, isFeatured || style == .movieWide ? 10 : 7)
            .padding(.top, isFeatured ? 34 : 24)
            .padding(.bottom, isFeatured || style == .movieWide ? 9 : 7)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                LinearGradient(stops: [
                    .init(color: .clear, location: 0),
                    .init(color: .black.opacity(0.42), location: 0.48),
                    .init(color: .black.opacity(0.82), location: 1),
                ], startPoint: .top, endPoint: .bottom)
            )
            .allowsHitTesting(false)
            .opacity(overlaid ? 1 : 0)
        }
        .frame(width: size.width, height: size.height)
        .overlay(alignment: .topTrailing) {
            if overlaid, let formattedScore {
                HStack(spacing: 2.5) {
                    Image(systemName: "star.fill")
                        .font(.caption2.weight(.bold))
                        .imageScale(.small)
                        .foregroundStyle(.yellow)
                    Text(verbatim: formattedScore)
                        .font((isFeatured ? Font.caption.weight(.bold) : Font.caption2.weight(.bold)).monospacedDigit())
                        .foregroundStyle(.white)
                }
                .padding(.horizontal, isFeatured ? 7 : 6)
                .padding(.vertical, 3)
                .background(.black.opacity(0.58), in: .capsule)
                .overlay { Capsule().strokeBorder(.white.opacity(0.18), lineWidth: 0.5) }
                .padding(isFeatured ? 8 : 6)
                .allowsHitTesting(false)
            }
        }
        .clipShape(shape)
        .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
        .background {
            shape.fill(Color(uiColor: .secondarySystemBackground))
                .shadow(color: .black.opacity(0.14), radius: isFeatured ? 6 : 3, y: isFeatured ? 3 : 1.5)
        }
        .coverHover(cornerRadius: cornerRadius)
        .detailsZoomSource(cornerRadius: cornerRadius)
    }
}

/// Paged full view for an account's personalized recommendations; kept in memory only and cleared on sign-out.
private struct TrackingPersonalRecommendationsView: View {
    let site: IosTrackingSite
    let mediaKind: String
    let caption: String
    @ObservedObject var accounts: TrackingAccountsModel
    @Environment(LibraryModel.self) private var library
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var items: [IosTrackingItem] = []
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var loading = false
    @State private var error: String?
    @State private var request: UUID?
    @State private var openedWork: TrackingPreviewSelection?
    @Environment(\.dynamicTypeSize) private var typeSize
    @Namespace private var zoomNamespace

    private func zoom(_ item: IosTrackingItem) -> DetailsZoom {
        DetailsZoom(id: DetailsZoom.sourceID(scope: "browse.personal.page", key: item.key), namespace: zoomNamespace)
    }

    private var identity: String { "\(site.id)|\(mediaKind)|\(accounts.revision)" }
    private var posterWidth: CGFloat {
        typeSize.isAccessibilitySize ? 140 : sizeClass == .regular ? 132 : 108
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(caption)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)
                if accounts.accounts[site.id] == nil {
                    ContentUnavailableView("请先连接账号", systemImage: "person.crop.circle.badge.exclamationmark",
                                           description: Text("登录 \(site.title) 后即可查看专属推荐。"))
                        .padding(.horizontal, 16)
                } else if items.isEmpty && loading {
                    ProgressView("正在读取…")
                        .frame(maxWidth: .infinity, minHeight: 160)
                } else if items.isEmpty, let error {
                    VStack(spacing: 10) {
                        Text(error).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center)
                        Button("重试") { Task { await load(reset: true) } }
                            .buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity, minHeight: 160)
                    .padding(.horizontal, 16)
                } else if items.isEmpty {
                    ContentUnavailableView("暂无专属推荐", systemImage: "sparkles",
                                           description: Text("在 \(site.title) 记录更多作品或评分后，这里会为你生成推荐。"))
                        .padding(.horizontal, 16)
                } else {
                    let size = CGSize(width: posterWidth, height: posterWidth * 1.5)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: posterWidth), spacing: 10, alignment: .top)],
                              spacing: 12) {
                        ForEach(items, id: \.key) { item in
                            Button {
                                if let tracking = library.library?.tracking {
                                    openedWork = TrackingPreviewSelection(item: item, tracking: tracking)
                                }
                            } label: {
                                ImmersiveTrackingPoster(
                                    item: item,
                                    size: size,
                                    cornerRadius: 10,
                                    titleFont: .caption.weight(.semibold),
                                    showsSubtitle: false,
                                    compactBadge: true
                                )
                                .environment(\.detailsZoom, zoom(item))
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("tracking.preview.\(item.remoteId)")
                        }
                    }
                    .padding(.horizontal, 16)
                    if loading {
                        ProgressView().frame(maxWidth: .infinity).padding(.vertical, 12)
                    } else if let error {
                        VStack(spacing: 8) {
                            Text(error).font(.footnote).foregroundStyle(.red)
                            Button("重试") { Task { await load(reset: false) } }
                                .buttonStyle(.bordered)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                    } else if hasMore {
                        Button("加载更多") { Task { await load(reset: false) } }
                            .buttonStyle(.bordered)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .accessibilityIdentifier("browse.personal.loadMore")
                    }
                }
            }
            .padding(.vertical, 12)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle("专属推荐")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load(reset: true) }
        .onChange(of: accounts.accounts) { _, _ in
            items = []
            page = 0
            hasMore = false
            error = nil
            request = nil
        }
        .task(id: identity) { await load(reset: true) }
        .navigationDestination(item: $openedWork) { selection in
            SourceDetailsView(trackingItem: selection.item, tracking: selection.tracking)
                .environment(\.detailsZoom, zoom(selection.item))
        }
    }

    @MainActor private func load(reset: Bool) async {
        guard accounts.accounts[site.id] != nil,
              accounts.supportsRecommendations(service: site.id, kind: mediaKind) else {
            items = []; page = 0; hasMore = false; error = nil
            return
        }
        guard reset || (!loading && hasMore) else { return }
        let token = UUID()
        request = token
        loading = true
        error = nil
        if reset { items = []; page = 0; hasMore = false }
        defer { if request == token { loading = false } }
        do {
            let next = page + 1
            let result = try await accounts.recommendations(service: site.id, kind: mediaKind, page: next)
            guard !Task.isCancelled, request == token else { return }
            var keys = Set(items.map(\.key))
            items += result.items.filter { $0.mediaKind == mediaKind && keys.insert($0.key).inserted }
            page = next
            hasMore = result.hasMore
        } catch {
            if !Task.isCancelled, request == token {
                self.error = error.localizedDescription
            }
        }
    }
}
