import CoreImage
import KototoroShared
import SwiftUI
import UIKit

/// Switches the main tab bar to the records tab, the full list behind the home page's “接下来”.
private struct OpenRecordsKey: EnvironmentKey {
    static let defaultValue: () -> Void = {}
}

extension EnvironmentValues {
    var openRecords: () -> Void {
        get { self[OpenRecordsKey.self] }
        set { self[OpenRecordsKey.self] = newValue }
    }
}

/// The browse tab's single home page, top to bottom: immersive selections from today's schedule or recent activity,
/// “接下来” (reading and favourite updates in one rail), up to two of the site's native discovery sections and the local
/// suggestions collage. A site section's “全部” opens that section on the discovery page; the sources list sits behind
/// “内容源”.
struct BrowseHomeView: View {
    @ObservedObject var model: SourcesModel
    let onPreview: (IosTrackingItem) -> Void
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.openContinueReading) private var openResume
    @Environment(\.openRecords) private var openRecords
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject private var customSpaces = CustomSpaceStore.shared

    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage("sources.kind") private var pageKind = ""
    @AppStorage("sources.showAdult") private var showAdult = false
    private var preferences = BrowseTrackingPreferences()

    init(model: SourcesModel, onPreview: @escaping (IosTrackingItem) -> Void) {
        self.model = model
        self.onPreview = onPreview
    }
    /// SIMKL only: the series schedule instead of the anime one.
    @AppStorage("browse.home.seriesSchedule") private var seriesSchedule = false
    @AppStorage("tracking.bangumi.apiBase") private var bangumiApiBase = "https://api.bgm.tv"

    // The suggestion preferences, read to open the same cache the suggestions page writes.
    @AppStorage("suggestions") private var suggestionsEnabled = false
    @AppStorage("suggestions_exclude_nsfw") private var excludeAdult = false
    @AppStorage("suggestions_language") private var recommendationLanguage = "SYSTEM"
    @AppStorage("suggestions_language_only") private var recommendationLanguageOnly = false
    @AppStorage("suggestions_preferred_tags") private var preferredTags = ""
    @AppStorage("suggestions_exclude_tags") private var excludedTags = ""
    @AppStorage("suggestions_preferred_sources") private var preferredSources = ""
    @AppStorage("suggestions_excluded_sources") private var excludedSources = ""
    @AppStorage("suggestions_weigh_sources") private var weighSources = true
    @AppStorage("community_enabled") private var communityEnabled = false

    /// Days from today in the schedule strip (0 = today).
    @State private var dayOffset = 0
    @State private var today = Date()
    /// Loaded first pages of the home sections by their full query; today's schedule also feeds the lead.
    @State private var rails: [TrackingSectionRequest: RailState] = [:]
    @State private var trendRequest: UUID?
    @State private var trends: (identity: String, items: [IosTrackingItem])?
    @State private var releaseRequest: UUID?
    /// Recently released volumes; a day change alters the identity, so a stale set only waits for its replacement.
    @State private var releases: (identity: String, selection: IosNewReleases?)?
    @State private var heroSelection: String?
    @State private var heroTint: (identity: String, color: Color)?
    @State private var suggestions: [IosSourceContent] = []
    @State private var topInset: CGFloat = 0
    @ScaledMetric(relativeTo: .largeTitle) private var heroHeight: CGFloat = 300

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
    private var allSites: [IosTrackingSite] { tracking?.sites ?? [] }
    private var sites: [IosTrackingSite] { allSites.filter { $0.supports(mediaKind: siteKind) } }

    private var selectedSite: IosTrackingSite? {
        let id = preferences.selected(for: siteKind, among: allSites)
        return sites.first { Int($0.id) == id }
    }

    private var siteKind: String {
        kind ?? (["MANGA", "NOVEL"].contains(preferences.allKind) ? preferences.allKind : "VIDEO")
    }

    /// The site's native sections for the kind (`IosTrackingDiscovery`).
    private var sections: [IosTrackingDiscoverySection] {
        guard tracking != nil, let selectedSite else { return [] }
        return IosTrackingDiscovery.shared.sections(service: selectedSite.id, mediaKind: siteKind)
    }

    /// The home's preview rails when the lead is empty: at most two sections that load without a choice, the most
    /// time-bound first.
    private var previewSections: [IosTrackingDiscoverySection] {
        IosBrowseHome.shared.homeSections(sections: sections, preferSeries: seriesSchedule)
    }

    /// The section the lead stands for, among all of the site's sections for the kind (not only the preview rails).
    private var leadSection: IosTrackingDiscoverySection? {
        IosBrowseHome.shared.heroSection(sections: sections, preferSeries: seriesSchedule)
    }

    /// The preview rails once the lead shows its section: that section leaves the rails and the next ones move up.
    private var railsBelowLead: [IosTrackingDiscoverySection] {
        IosBrowseHome.shared.homeSections(sections: sections, preferSeries: seriesSchedule, excluding: leadSection?.id)
    }

    /// The rails shown under the lead. The lead's section is left out only while the lead has works, so a failed or
    /// empty lead never costs the page that section.
    private func homeSections(leading heroes: [IosTrackingItem]) -> [IosTrackingDiscoverySection] {
        heroes.isEmpty ? previewSections : railsBelowLead
    }

    /// The release calendar that leads the page with today's works, whether or not it is also a rail.
    private var scheduleSection: IosTrackingDiscoverySection? {
        leadSection.flatMap { $0.isSchedule ? $0 : nil }
    }

    private var isSchedule: Bool { scheduleSection != nil }

    private var hasSeriesSchedule: Bool { sections.contains { $0.id == "calendar_tv" } }

    /// A home section's request: the schedule strip's day for a calendar, today otherwise; seasons are the current ones.
    private func railRequest(_ section: IosTrackingDiscoverySection, day: Date? = nil) -> TrackingSectionRequest {
        TrackingSectionRequest(section: section, mediaKind: siteKind,
                               day: day ?? (section.isSchedule ? selectedDay : today), today: today,
                               season: nil, option: nil, endpoint: bangumiApiBase)
    }

    /// Every query the home sections may show (with or without the lead's section), plus today's schedule for the
    /// lead. Both rail sets load so the page does not wait when the lead appears or empties.
    private var railRequests: [TrackingSectionRequest] {
        guard tracking != nil else { return [] }
        var requests: [TrackingSectionRequest] = []
        for section in previewSections + railsBelowLead {
            let request = railRequest(section)
            if !requests.contains(request) { requests.append(request) }
        }
        if let scheduleSection {
            let lead = railRequest(scheduleSection, day: today)
            if !requests.contains(lead) { requests.append(lead) }
        }
        return requests
    }

    private var todayWindow: TrackingScheduleWindow { TrackingScheduleWindow(day: today) }
    private var selectedDay: Date {
        let days = TrackingScheduleWindow.upcoming(from: today)
        return days.indices.contains(dayOffset) ? days[dayOffset] : todayWindow.date
    }

    private var baseIdentity: String {
        "\(selectedSite?.id ?? 0)|\(siteKind)|\(previewSections.map(\.id).joined(separator: ","))|" +
            "\(todayWindow.start)|\(todayWindow.end)|\(bangumiApiBase)|\(tracking != nil)"
    }

    // MARK: Derived sections

    private var newReleases: IosNewReleases? {
        releases.flatMap { $0.identity == baseIdentity ? $0.selection : nil }
    }

    private var heroes: [IosTrackingItem] {
        let planned = scheduleSection.flatMap { rails[railRequest($0, day: today)]?.items } ?? []
        let recent = trends.flatMap { $0.identity == baseIdentity ? $0.items : nil } ?? []
        let withArtwork = planned.filter { $0.coverUrl != nil }
        let released = newReleases?.items ?? []
        guard IosBrowseHome.shared.showsHero(todayAiring: Int32(withArtwork.count), datedTrending: Int32(recent.count),
                                            newReleases: Int32(released.count)) else { return [] }
        let source = !withArtwork.isEmpty ? withArtwork : !released.isEmpty ? released : recent
        return IosBrowseHome.shared.trackingRail(items: source, shown: [], limit: IosBrowseHome.shared.heroLimit)
    }

    /// The works of each home section in order. A calendar keeps the whole selected day; a chart drops what the lead
    /// or an earlier rail already shows and stops at the rail limit.
    private func railItems(leading heroes: [IosTrackingItem]) -> [HomeRail] {
        var shown = Set(heroes.map(\.key))
        return homeSections(leading: heroes).enumerated().map { index, section in
            let source = rails[railRequest(section)]?.items ?? []
            let items = section.isSchedule
                ? IosBrowseHome.shared.trackingRail(items: source, shown: [], limit: Int32(source.count))
                : IosBrowseHome.shared.trackingRail(items: source, shown: Array(shown), limit: IosBrowseHome.shared.railLimit)
            shown.formUnion(items.map(\.key))
            return HomeRail(section: section, items: items, primary: index == 0)
        }
    }

    private struct HomeRail: Identifiable {
        let section: IosTrackingDiscoverySection
        let items: [IosTrackingItem]
        /// The first rail, whose “全部” keeps the home's original identifier.
        let primary: Bool
        var id: String { section.id }
    }

    private func admits(_ content: IosSourceContent) -> Bool {
        if let kind, content.mediaKind != kind { return false }
        if spacesEnabled && !ContentSpace.admits(content, in: ContentSpace.activeCustom(), sources: model) { return false }
        return true
    }

    private var upNext: [IosUpNextItem] {
        let history = library.history.filter { admits($0.content) && !AdultContentFilter.hides($0.content, in: .history) }
        let updates = library.updates.filter { admits($0.content) && !AdultContentFilter.hides($0.content, in: .feed) }
        return IosBrowseHome.shared.upNext(history: history, updates: updates, limit: IosBrowseHome.shared.upNextLimit)
    }

    private var suggestionSettings: IosSuggestionSettings {
        SuggestionsView.settings(excludeNsfw: !showAdult || excludeAdult, preferredTags: preferredTags,
                                 excludedTags: excludedTags, preferredSources: preferredSources,
                                 excludedSources: excludedSources, language: recommendationLanguage,
                                 languageOnly: recommendationLanguageOnly, communityEnabled: communityEnabled,
                                 weighSources: weighSources)
    }

    private var suggestionIdentity: String {
        [String(suggestionsEnabled), String(!showAdult || excludeAdult), preferredTags, excludedTags, preferredSources,
         excludedSources, recommendationLanguage, String(recommendationLanguageOnly), String(communityEnabled),
         String(weighSources), String(model.catalogRevision), String(model.revision),
         String(library.recordsRevision), String(library.library != nil), kind ?? "ALL"].joined(separator: "|")
    }

    // MARK: Body

    var body: some View {
        let items = heroes
        let lead = items.first(where: { $0.key == heroSelection }) ?? items.first
        let tintIdentity = lead.map { baseIdentity + "|" + $0.key }
        let next = upNext
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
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
                status
                if !next.isEmpty { upNextSection(next) }
                ForEach(railItems(leading: items)) { rail in
                    siteSection(rail.section, items: rail.items, primary: rail.primary)
                }
                suggestionsSection(excluding: Set(next.map(\.key)))
            }
            .padding(.bottom, 24)
            .background(alignment: .top) { pageTint(identity: tintIdentity) }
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
                if !sites.isEmpty { siteMenu }
                NavigationLink {
                    SourceCatalogView(library: library, model: model)
                } label: {
                    Label("内容源", systemImage: "square.stack.3d.up")
                }
                .accessibilityIdentifier("browse.sources")
            }
        }
        .refreshable {
            async let rail = loadRails(force: true)
            async let recent = loadTrends(force: true)
            async let volumes = loadReleases(force: true)
            _ = await (rail, recent, volumes)
        }
        .onChange(of: allSites.map(\.id), initial: true) { _, _ in preferences.migrate(allSites) }
        .onChange(of: baseIdentity) { _, _ in heroSelection = nil }
        .onChange(of: scenePhase) { _, phase in if phase == .active { today = Date() } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
            today = Date()
        }
        .task(id: railRequests) { await loadRails(force: false) }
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
        .task(id: suggestionIdentity) { await loadSuggestions() }
        .task(id: tintIdentity) { await loadTint(lead, identity: tintIdentity) }
        .sensoryFeedback(.selection, trigger: dayOffset)
    }

    // MARK: Lead

    private func heroPager(_ items: [IosTrackingItem], current: IosTrackingItem) -> some View {
        let index = items.firstIndex { $0.key == current.key } ?? 0
        let position = String(localized: "第 \(index + 1) 页，共 \(items.count) 页")
        return VStack(spacing: 8) {
            if items.count == 1 {
                heroView(current)
                heroControls { EmptyView() }
            } else {
                TabView(selection: Binding(get: { current.key }, set: { heroSelection = $0 })) {
                    ForEach(items, id: \.key) { item in
                        heroView(item).tag(item.key)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .frame(height: heroHeight)
                .transaction { if reduceMotion { $0.disablesAnimations = true } }
                .accessibilityIdentifier("browse.hero.pages")
                heroControls {
                    HStack(spacing: 4) {
                        heroPageButton(named: "上一部", icon: "chevron.left", identifier: "previous",
                                       items: items, index: index - 1)
                        Text(verbatim: "\(index + 1) / \(items.count)")
                            .font(.caption.monospacedDigit())
                            .accessibilityLabel(position)
                            .accessibilityIdentifier("browse.hero.position")
                        heroPageButton(named: "下一部", icon: "chevron.right", identifier: "next",
                                       items: items, index: index + 1)
                    }
                }
            }
        }
        .background(alignment: .top) { heroArtwork(current) }
    }

    /// The row under the lead: the page controls centred and, at the trailing edge, “全部” for the lead's section.
    /// Outside the pages, so the entry exists once and never covers the artwork or the title.
    private func heroControls<Pages: View>(@ViewBuilder pages: () -> Pages) -> some View {
        ZStack {
            pages()
            if let leadSection {
                HStack {
                    Spacer(minLength: 0)
                    NavigationLink {
                        TrackingDiscoveryView(service: Int(selectedSite?.id ?? 0), mediaKind: siteKind,
                                              sectionId: leadSection.id, date: today, onPreview: onPreview)
                    } label: {
                        AllLabel().frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .allEntry(leadSection.title, identifier: "browse.hero.all")
                }
            }
        }
        .padding(.horizontal, 16)
    }

    private func heroPageButton(named title: LocalizedStringKey, icon: String, identifier: String,
                                items: [IosTrackingItem], index: Int) -> some View {
        Button {
            if items.indices.contains(index) { heroSelection = items[index].key }
        } label: {
            Label(title, systemImage: icon).labelStyle(.iconOnly)
                .frame(minWidth: 44, minHeight: 44)
        }
        .buttonStyle(.plain)
        .disabled(!items.indices.contains(index))
        .accessibilityIdentifier("browse.hero.\(identifier)")
    }

    private var heroSourceTitle: String {
        if let newReleases {
            return newReleases.releasedToday ? String(localized: "今日发售") : String(localized: "本周新刊")
        }
        if !isSchedule { return String(localized: "近一小时趋势") }
        if selectedSite?.id == 5 { return String(localized: "今日周排期") }
        return String(localized: "今日排期")
    }

    private func heroView(_ item: IosTrackingItem) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Spacer(minLength: 0)
            Text("\(item.siteTitle) · \(heroSourceTitle)")
                .font(.caption.weight(.bold))
                .foregroundStyle(.tint)
            if let date = releaseDateLabel(item) {
                Text("\(date) 发售")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityIdentifier("browse.hero.releaseDate")
            }
            HStack(alignment: .bottom, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.title)
                        .font(.largeTitle.weight(.bold))
                        .lineLimit(2)
                        .minimumScaleFactor(0.7)
                    if !item.tags.isEmpty {
                        Text(item.tags.prefix(2).joined(separator: " · "))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
                Button { onPreview(item) } label: {
                    Label("作品详情", systemImage: "chevron.right")
                        .labelStyle(TrailingIconLabelStyle())
                        .font(.subheadline.weight(.semibold))
                }
                .buttonStyle(.glassProminent)
                .accessibilityIdentifier("browse.hero.details")
            }
        }
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, minHeight: heroHeight, alignment: .bottomLeading)
        .contentShape(Rectangle())
    }

    /// The actual date of a volume in the release lead, except where "今日发售" already says it.
    private func releaseDateLabel(_ item: IosTrackingItem) -> String? {
        guard let newReleases, let value = item.releaseDate,
              !(newReleases.releasedToday && value == TrackingLocalDate.string(today)),
              let date = TrackingLocalDate.date(value) else { return nil }
        return date.formatted(.dateTime.month().day())
    }

    private func heroArtwork(_ item: IosTrackingItem) -> some View {
        AsyncImage(url: item.coverUrl.flatMap(URL.init(string:))) { image in
            image.resizable().scaledToFill()
        } placeholder: {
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

    /// The cover's average colour as red, green and blue in 0…1.
    nonisolated private static func averageColor(_ data: Data) -> [Double]? {
        guard let image = CIImage(data: data),
              let filter = CIFilter(name: "CIAreaAverage",
                                    parameters: [kCIInputImageKey: image,
                                                 kCIInputExtentKey: CIVector(cgRect: image.extent)]),
              let output = filter.outputImage else { return nil }
        var pixel = [UInt8](repeating: 0, count: 4)
        CIContext(options: [.workingColorSpace: NSNull()]).render(
            output, toBitmap: &pixel, rowBytes: 4, bounds: CGRect(x: 0, y: 0, width: 1, height: 1),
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

    // MARK: Up next

    private func upNextSection(_ items: [IosUpNextItem]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: String(localized: "接下来")) {
                Button { openRecords() } label: { AllLabel() }
                    .allEntry(String(localized: "接下来"), identifier: "browse.upNext.all")
            }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 10) {
                    ForEach(items, id: \.key) { item in
                        UpNextCard(runtime: model.runtime, item: item) {
                            openResume(CategoryContent(content: item.content))
                        }
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, 16)
                .padding(.vertical, 6)
            }
            .scrollTargetBehavior(.viewAligned)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("接下来")
        }
    }

    // MARK: Site rails

    /// One of the site's native sections: its title with what it ranks, the day strip of a calendar, and its works.
    /// “全部” opens the section on the discovery page with the day or season shown here.
    private func siteSection(_ section: IosTrackingDiscoverySection, items: [IosTrackingItem], primary: Bool) -> some View {
        let request = railRequest(section)
        let state = rails[request]
        let siteTitle = selectedSite?.title ?? ""
        let caption = section.isAllTime ? String(localized: "\(siteTitle) · 全时期")
            : request.season.map { "\(siteTitle) · \(IosTrackingDiscovery.shared.seasonTitle(season: $0))" } ?? siteTitle
        return VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: section.title, caption: caption) {
                NavigationLink {
                    TrackingDiscoveryView(service: Int(selectedSite?.id ?? 0), mediaKind: siteKind,
                                          sectionId: section.id,
                                          date: section.parameter == "DATE" ? (section.isSchedule ? selectedDay : today) : nil,
                                          season: request.season, onPreview: onPreview)
                } label: { AllLabel() }
                    // The first rail keeps the identifier tests and the single-rail home used.
                    .allEntry(section.title, identifier: primary ? "browse.site.all" : "browse.site.all.\(section.id)")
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
            if (state == nil || state?.loading == true) && items.isEmpty {
                ProgressView().frame(maxWidth: .infinity, minHeight: 120)
            } else if let error = state?.error, items.isEmpty {
                HStack(alignment: .firstTextBaseline) {
                    Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button("重试") { Task { await loadRail(request, force: true) } }.font(.footnote)
                }
                .padding(.horizontal, 16)
            } else if items.isEmpty {
                Text("此分区暂无作品").font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 10) {
                        ForEach(items, id: \.key) { item in
                            Button { onPreview(item) } label: { TrackingPoster(item: item) }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("browse.site.\(item.remoteId)")
                        }
                    }
                    .scrollTargetLayout()
                    .padding(.horizontal, 16)
                }
                .scrollTargetBehavior(.viewAligned)
                .accessibilityElement(children: .contain)
                .accessibilityLabel(section.title)
            }
        }
    }

    private var siteMenu: some View {
        Menu {
            Picker("追踪网站", selection: Binding(get: { selectedSite.map { Int($0.id) } ?? 0 }, set: { preferences.select($0, for: siteKind) })) {
                ForEach(sites, id: \.id) { Text($0.title).tag(Int($0.id)) }
            }
            .pickerStyle(.inline)
        } label: {
            HStack(spacing: 3) {
                Text(selectedSite?.title ?? "")
                Image(systemName: "chevron.down").font(.caption.weight(.semibold))
            }
            .font(.subheadline.weight(.semibold))
        }
        .accessibilityLabel(String(localized: "追踪网站：\(selectedSite?.title ?? "")"))
        .accessibilityIdentifier("browse.site")
    }

    /// The first page of every home section (and today's schedule for the lead), through the discovery page's cache.
    @MainActor private func loadRails(force: Bool) async {
        let requests = railRequests
        // Only the queries the home shows now are kept; the cache still holds the others for the discovery page.
        rails = rails.filter { requests.contains($0.key) }
        await withTaskGroup(of: Void.self) { group in
            for request in requests {
                group.addTask { @MainActor in await loadRail(request, force: force) }
            }
        }
    }

    @MainActor private func loadRail(_ request: TrackingSectionRequest, force: Bool) async {
        guard let tracking else { return }
        var state = rails[request] ?? RailState()
        var silentRevalidate = false
        if !force, let cached = TrackingDiscoveryCache.cached(request, page: 1) {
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
        guard providesBookReleases, let tracking, let site = selectedSite else {
            if releases?.identity != identity { releases = nil }
            return
        }
        let date = TrackingLocalDate.string(today)
        let key = TrackingDiscoveryCache.bookReleasesKey(service: Int(site.id), mediaKind: siteKind, date: date,
                                                         endpoint: bangumiApiBase)
        if !force, let cached = TrackingDiscoveryCache.cachedList(key: key,
                                                                  freshness: TrackingDiscoveryCache.releaseFreshness) {
            releases = (identity, IosBrowseHome.shared.doNewReleases(items: cached.entry.items, today: date))
            if cached.isFresh { return }
        } else if releases?.identity != identity {
            releases = nil
        }
        let token = UUID()
        releaseRequest = token
        // A failed reload keeps what this site and day already showed.
        guard let items = try? await tracking.bookReleases(service: site.id, mediaKind: siteKind, today: date),
              !Task.isCancelled, releaseRequest == token, baseIdentity == identity else { return }
        TrackingDiscoveryCache.storeList(items, key: key)
        releases = (identity, IosBrowseHome.shared.doNewReleases(items: items, today: date))
    }

    private var providesBookTrends: Bool {
        guard let tracking, let site = selectedSite else { return false }
        return tracking.supportsBookTrends(service: site.id, mediaKind: siteKind)
    }

    @MainActor private func loadTrends(force: Bool) async {
        let identity = baseIdentity
        guard providesBookTrends, let tracking, let site = selectedSite else {
            if trends?.identity != identity { trends = nil }
            return
        }
        let kind = siteKind
        let key = TrackingDiscoveryCache.bookTrendsKey(service: Int(site.id), mediaKind: kind, endpoint: bangumiApiBase)
        if !force, let cached = TrackingDiscoveryCache.cachedList(key: key,
                                                                  freshness: TrackingDiscoveryCache.trendFreshness) {
            trends = (identity, cached.entry.items)
            if cached.isFresh { return }
        } else if trends?.identity != identity {
            trends = nil
        }
        let token = UUID()
        trendRequest = token
        // A failed reload keeps what this site already showed.
        guard let items = try? await tracking.bookTrends(service: site.id, mediaKind: kind),
              !Task.isCancelled, trendRequest == token, baseIdentity == identity else { return }
        TrackingDiscoveryCache.storeList(items, key: key)
        trends = (identity, items)
    }

    // MARK: Suggestions

    @ViewBuilder
    private func suggestionsSection(excluding shown: Set<String>) -> some View {
        let collage = Array(suggestions.filter { !shown.contains(ContentMarks.key($0)) }
            .prefix(Int(IosBrowseHome.shared.collageSize)))
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: String(localized: "为你推荐"), caption: String(localized: "本地推荐")) {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: { AllLabel() }
                    .allEntry(String(localized: "为你推荐"), identifier: "browse.suggestions.all")
            }
            if !suggestionsEnabled {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: {
                    Label("开启推荐", systemImage: "sparkles").font(.footnote)
                }
                .padding(.horizontal, 16)
                .accessibilityIdentifier("browse.suggestions.enable")
            } else if collage.isEmpty {
                Text("暂无推荐作品").font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16)
            } else if let runtime = model.runtime {
                SuggestionCollage(runtime: runtime, items: collage)
                    .padding(.horizontal, 16)
                    .frame(maxWidth: sizeClass == .regular ? 760 : .infinity, alignment: .leading)
            }
        }
    }

    /// The cached suggestions only: generating them stays with the suggestions page (pull to refresh, schedule).
    @MainActor private func loadSuggestions() async {
        guard suggestionsEnabled, let database = library.library else { suggestions = []; return }
        let kind = kind
        do {
            let items = try await database.suggestions.items(sources: SuggestionsView.candidates(model),
                                                              settings: suggestionSettings)
            guard !Task.isCancelled else { return }
            suggestions = items.filter { kind == nil || $0.mediaKind == kind }
        } catch {
            guard !Task.isCancelled else { return }
            suggestions = []
        }
    }
}

// MARK: - Parts

/// A section title with an optional caption and, trailing, the “全部 ›” entry to the full page.
private struct SectionHeader<Trailing: View>: View {
    let title: String
    var caption: String?
    @ViewBuilder let trailing: () -> Trailing

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 7) {
            Text(title).font(.title3.weight(.bold)).accessibilityAddTraits(.isHeader)
            if let caption, !caption.isEmpty {
                Text(caption).font(.caption).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 8)
            trailing()
        }
        .padding(.horizontal, 16)
    }
}

/// “全部 ›”, the entry of a section's full page.
private struct AllLabel: View {
    var body: some View {
        HStack(spacing: 1) {
            Text("全部")
            Image(systemName: "chevron.right").font(.caption.weight(.semibold))
        }
        .font(.subheadline)
        .foregroundStyle(.secondary)
    }
}

private extension View {
    /// Names a “全部” entry after its section for VoiceOver.
    func allEntry(_ section: String, identifier: String) -> some View {
        accessibilityLabel(String(localized: "全部：\(section)")).accessibilityIdentifier(identifier)
    }
}

private struct TrailingIconLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 3) {
            configuration.title
            configuration.icon.font(.caption.weight(.bold))
        }
    }
}

/// A wide card of “接下来”: cover, title, where to continue or what is new, the progress, and a resume button.
private struct UpNextCard: View {
    let runtime: IosSources?
    let item: IosUpNextItem
    let resume: () -> Void
    @ScaledMetric(relativeTo: .subheadline) private var width: CGFloat = 252
    @ScaledMetric(relativeTo: .subheadline) private var coverWidth: CGFloat = 50
    @ScaledMetric(relativeTo: .subheadline) private var buttonSide: CGFloat = 34

    private var video: Bool { item.content.mediaKind == "VIDEO" }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 15, style: .continuous)
        HStack(spacing: 10) {
            NavigationLink {
                if let runtime { SourceDetailsView(runtime: runtime, content: item.content) }
            } label: {
                HStack(spacing: 10) {
                    cover
                    VStack(alignment: .leading, spacing: 4) {
                        Text(item.content.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                        Text(UpNextText.detail(item)).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                        if item.hasProgress && item.progress > 0 && item.progress < 0.995 {
                            ProgressView(value: Double(item.progress))
                                .progressViewStyle(.linear)
                                .tint(.accentColor)
                                .accessibilityHidden(true)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityLabel(UpNextText.accessibility(item))
            .accessibilityIdentifier("browse.upNext.\(item.content.id)")
            Button(action: resume) {
                Image(systemName: video ? "play.fill" : "book.fill")
                    .font(.subheadline.weight(.semibold))
                    .frame(width: buttonSide, height: buttonSide)
                    .background(Color.accentColor.opacity(0.14), in: .circle)
                    .foregroundStyle(.tint)
            }
            .buttonStyle(.plain)
            .disabled(runtime == nil)
            .accessibilityLabel(video ? String(localized: "继续播放：\(item.content.title)")
                                      : String(localized: "继续阅读：\(item.content.title)"))
            .accessibilityIdentifier("browse.upNext.resume.\(item.content.id)")
        }
        .padding(EdgeInsets(top: 8, leading: 8, bottom: 8, trailing: 9))
        .frame(width: width)
        .background(shape.fill(Color(uiColor: .secondarySystemGroupedBackground)))
        .shadow(color: .black.opacity(0.08), radius: 8, y: 3)
    }

    @ViewBuilder
    private var cover: some View {
        let shape = RoundedRectangle(cornerRadius: 8, style: .continuous)
        Color.clear
            .aspectRatio(2 / 3, contentMode: .fit)
            .overlay { if let runtime { CoverImage(runtime: runtime, content: item.content) } }
            .clipShape(shape)
            .background(shape.fill(.quaternary))
            .frame(width: coverWidth)
            .accessibilityHidden(true)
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

/// Seven dated days from today; the selected one is filled.
private struct ScheduleStrip: View {
    let today: Date
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Binding var offset: Int

    var body: some View {
        let days = TrackingScheduleWindow.upcoming(from: today)
        HStack(spacing: 0) {
            ForEach(days.indices, id: \.self) { index in
                let date = days[index]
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

/// A borderless poster of a site rail, titled on one line under the cover.
private struct TrackingPoster: View {
    let item: IosTrackingItem
    @ScaledMetric(relativeTo: .caption) private var width: CGFloat = 92

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        VStack(alignment: .leading, spacing: 5) {
            Color.clear
                .aspectRatio(2 / 3, contentMode: .fit)
                .overlay {
                    AsyncImage(url: item.coverUrl.flatMap(URL.init(string:))) { image in
                        image.resizable().scaledToFill()
                    } placeholder: {
                        Rectangle().fill(.quaternary)
                            .overlay { Image(systemName: "photo").foregroundStyle(.secondary) }
                    }
                }
                .clipShape(shape)
                .shadow(color: .black.opacity(0.12), radius: 4, y: 2)
                .accessibilityHidden(true)
            Text(item.title).font(.caption.weight(.medium)).lineLimit(1)
        }
        .frame(width: min(width, 140))
        .accessibilityElement(children: .combine)
        .accessibilityLabel(item.title)
    }
}

/// One large card with its recorded reason and four small posters.
private struct SuggestionCollage: View {
    let runtime: IosSources
    let items: [IosSourceContent]

    @State private var width: CGFloat = 0

    var body: some View {
        let lead = items.first
        let rest = Array(items.dropFirst())
        // The design's columns: 2.2 parts for the large card, one part for each small column.
        let leadWidth = max(0, (width - 16) * 2.2 / 4.2)
        HStack(alignment: .top, spacing: 8) {
            if let lead {
                LeadSuggestion(runtime: runtime, content: lead)
                    .frame(width: width > 0 ? leadWidth : nil)
                    .frame(maxHeight: .infinity)
            }
            VStack(spacing: 9) {
                HStack(alignment: .top, spacing: 8) {
                    smallCard(rest, 0)
                    smallCard(rest, 1)
                }
                HStack(alignment: .top, spacing: 8) {
                    smallCard(rest, 2)
                    smallCard(rest, 3)
                }
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { value in
            if abs(value - width) > 0.5 { width = value }
        }
    }

    @ViewBuilder
    private func smallCard(_ list: [IosSourceContent], _ index: Int) -> some View {
        if index < list.count {
            let content = list[index]
            NavigationLink { SourceDetailsView(runtime: runtime, content: content) } label: {
                VStack(alignment: .leading, spacing: 5) {
                    Color.clear
                        .aspectRatio(2 / 3, contentMode: .fit)
                        .overlay { CoverImage(runtime: runtime, content: content) }
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .shadow(color: .black.opacity(0.12), radius: 4, y: 2)
                        .accessibilityHidden(true)
                    Text(content.title).font(.caption.weight(.medium)).lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(content.title)
            .accessibilityIdentifier("browse.suggestion.\(content.id)")
        } else {
            Color.clear.frame(maxWidth: .infinity)
        }
    }
}

private struct LeadSuggestion: View {
    let runtime: IosSources
    let content: IosSourceContent

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 15, style: .continuous)
        let reason = SuggestionsView.reason(content, strict: true)
        NavigationLink { SourceDetailsView(runtime: runtime, content: content) } label: {
            VStack(alignment: .leading, spacing: 0) {
                Color.clear
                    .frame(maxWidth: .infinity, minHeight: 80, maxHeight: .infinity)
                    .overlay(alignment: .top) { CoverImage(runtime: runtime, content: content) }
                    .clipped()
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text(content.title).font(.subheadline.weight(.semibold)).lineLimit(2)
                    if let reason {
                        Text(reason).font(.caption2).foregroundStyle(.secondary).lineLimit(2)
                    }
                }
                .padding(EdgeInsets(top: 9, leading: 10, bottom: 10, trailing: 10))
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(shape.fill(Color(uiColor: .secondarySystemGroupedBackground)))
            .clipShape(shape)
            .shadow(color: .black.opacity(0.08), radius: 8, y: 3)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel([content.title, reason].compactMap { $0 }.joined(separator: "，"))
        .accessibilityIdentifier("browse.suggestion.\(content.id)")
    }
}
