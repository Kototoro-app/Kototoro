import CoreImage
import KototoroShared
import SwiftUI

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

/// The browse tab's single home page, top to bottom: today's release as the lead (left out when the site has no
/// schedule for the kind), “接下来” (reading and favourite updates in one rail), the site's main rail and the local
/// suggestions collage. Every section's “全部” opens the existing full page; the sources list sits behind “内容源”.
struct BrowseHomeView: View {
    @ObservedObject var model: SourcesModel
    let onPreview: (IosTrackingItem) -> Void
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.openContinueReading) private var openResume
    @Environment(\.openRecords) private var openRecords
    @Environment(\.horizontalSizeClass) private var sizeClass

    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(ContentSpace.enabledKey) private var spacesEnabled = true
    @AppStorage("sources.kind") private var pageKind = ""
    @AppStorage("sources.showAdult") private var showAdult = false
    /// The same site choice as the full website charts, so “全部” opens on the site shown here.
    @AppStorage("browse.tracking.site") private var site = 5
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
    @State private var schedule = SiteRail()
    @State private var suggestions: [IosSourceContent] = []
    @State private var heroTint: Color?
    @State private var topInset: CGFloat = 0
    @ScaledMetric(relativeTo: .largeTitle) private var heroHeight: CGFloat = 300

    private struct SiteRail {
        /// Site, kind, section and today's date: what the lead and today's rail depend on.
        var base = ""
        /// [base] and the strip's selected day.
        var identity = ""
        var today: [IosTrackingItem] = []
        var day: [IosTrackingItem] = []
        var loading = false
        var error: String?
    }

    // MARK: Selection

    private var availableKinds: Set<String> { model.availableKinds(showAdult: showAdult) }

    /// The content space, or this page's own switch while spaces are off; nil shows every kind.
    private var kind: String? {
        if spacesEnabled { return ContentSpace.kind(space) }
        return ContentKindPicker.effective(pageKind, available: availableKinds)
    }

    private var tracking: IosTracking? { library.library?.tracking }

    private var sites: [IosTrackingSite] {
        let all = tracking?.sites ?? []
        guard let kind else { return all }
        return all.filter { $0.supports(mediaKind: kind) }
    }

    private var selectedSite: IosTrackingSite? {
        sites.first { Int($0.id) == site } ?? sites.first { $0.id == 5 } ?? sites.first
    }

    /// The kind the site rail asks for: the space's own, or (all kinds) video where the site has it, as the full
    /// website charts choose.
    private var siteKind: String {
        if let kind { return kind }
        return selectedSite?.supports(mediaKind: "VIDEO") == true ? "VIDEO" : "MANGA"
    }

    private var sections: [IosTrackingSection] {
        guard let tracking, let selectedSite else { return [] }
        return tracking.recommendationSections(service: selectedSite.id, mediaKind: siteKind)
    }

    private var mainSection: String? {
        IosBrowseHome.shared.mainSection(sections: sections, preferSeries: seriesSchedule)
    }

    private var isSchedule: Bool { mainSection.map { IosBrowseHome.shared.isSchedule(section: $0) } ?? false }

    private var hasSeriesSchedule: Bool { sections.contains { $0.id == "calendar_tv" } }

    private var selectedDay: Date {
        Calendar.current.date(byAdding: .day, value: dayOffset, to: Calendar.current.startOfDay(for: Date())) ?? Date()
    }

    private var baseIdentity: String {
        "\(selectedSite?.id ?? 0)|\(siteKind)|\(mainSection ?? "")|" +
            "\(TrackingScheduleWindow(day: Date()).start)|\(bangumiApiBase)|\(tracking != nil)"
    }

    private var railIdentity: String {
        "\(baseIdentity)|\(isSchedule ? TrackingScheduleWindow(day: selectedDay).start : 0)"
    }

    // MARK: Derived sections

    private var hero: IosTrackingItem? {
        guard schedule.base == baseIdentity, isSchedule,
              IosBrowseHome.shared.showsHero(todayAiring: Int32(schedule.today.count), datedTrending: 0) else { return nil }
        return schedule.today.first
    }

    private var railItems: [IosTrackingItem] {
        let byDay = isSchedule && dayOffset != 0
        guard byDay ? schedule.identity == railIdentity : schedule.base == baseIdentity else { return [] }
        let source = byDay ? schedule.day : schedule.today
        return IosBrowseHome.shared.trackingRail(items: source, shown: hero.map { [$0.key] } ?? [],
                                                 limit: IosBrowseHome.shared.railLimit)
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
        let lead = hero
        let next = upNext
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                if let lead {
                    heroView(lead)
                }
                if !spacesEnabled && ContentKindPicker.isShown(availableKinds) {
                    ContentKindPicker(selection: $pageKind, available: availableKinds).padding(.horizontal, 16)
                }
                status
                if !next.isEmpty { upNextSection(next) }
                if mainSection != nil { siteSection }
                suggestionsSection(excluding: Set(next.map(\.key)))
            }
            .padding(.bottom, 24)
            .background(alignment: .top) { pageTint(hasLead: lead != nil) }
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
        .refreshable { await loadRail(force: true) }
        .task(id: railIdentity) { await loadRail(force: false) }
        .task(id: suggestionIdentity) { await loadSuggestions() }
        .task(id: lead?.key) { await loadTint(lead) }
        .sensoryFeedback(.selection, trigger: dayOffset)
    }

    // MARK: Lead

    /// Today's release over the page's top; the art fades down into a page tinted with the cover's colour.
    private func heroView(_ item: IosTrackingItem) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Spacer(minLength: 0)
            Text("\(selectedSite?.title ?? item.siteTitle) · 今日放送")
                .font(.caption.weight(.bold))
                .foregroundStyle(.tint)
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
                .accessibilityLabel(String(localized: "今日放送：\(item.title)"))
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
        .background(alignment: .bottom) {
            // Reaches under the navigation bar, as the lead art fills the top of the screen.
            AsyncImage(url: item.coverUrl.flatMap(URL.init(string:))) { image in
                image.resizable().scaledToFill()
            } placeholder: {
                Color.clear
            }
            .frame(height: heroHeight + topInset)
            .frame(maxWidth: .infinity)
            .clipped()
            .overlay {
                // The system title and toolbar stay legible over any art, in light and dark appearance.
                LinearGradient(colors: [Color(uiColor: .systemBackground).opacity(0.7), .clear],
                               startPoint: .top, endPoint: UnitPoint(x: 0.5, y: 0.35))
            }
            .mask(LinearGradient(stops: [.init(color: .black, location: 0.52), .init(color: .clear, location: 0.9)],
                                 startPoint: .top, endPoint: .bottom))
            .accessibilityHidden(true)
        }
        .contentShape(Rectangle())
        .onTapGesture { onPreview(item) }
    }

    /// The page colour under the lead: the cover's average tint, fading into the grouped background.
    @ViewBuilder
    private func pageTint(hasLead: Bool) -> some View {
        if hasLead, let heroTint {
            LinearGradient(stops: [.init(color: heroTint, location: 0), .init(color: heroTint, location: 0.55),
                                   .init(color: .clear, location: 1)],
                           startPoint: .top, endPoint: .bottom)
                .frame(height: heroHeight * 1.85 + topInset)
                .offset(y: -topInset)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }

    private func loadTint(_ item: IosTrackingItem?) async {
        guard let url = item?.coverUrl.flatMap(URL.init(string:)) else { heroTint = nil; return }
        guard let data = try? await CoverCache.loadData(url), !Task.isCancelled else { return }
        let rgb = await Task.detached(priority: .utility) { Self.averageColor(data) }.value
        guard !Task.isCancelled else { return }
        heroTint = rgb.map { Color(red: $0[0], green: $0[1], blue: $0[2]).opacity(0.38) }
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

    // MARK: Site rail

    private var siteSection: some View {
        let items = railItems
        let section = sections.first { $0.id == mainSection }
        let siteTitle = selectedSite?.title ?? ""
        return VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: section?.title ?? "",
                          caption: isSchedule ? siteTitle : String(localized: "\(siteTitle) · 全时期")) {
                NavigationLink {
                    // The full website charts, which also lead on to the sites' own discovery pages.
                    TrackingRecommendationsView(spaceKind: kind, onPreview: onPreview, initialCategory: mainSection,
                                                initialWeekday: isSchedule ? TrackingScheduleWindow(day: selectedDay).weekday : nil)
                        .navigationTitle("网站推荐")
                } label: { AllLabel() }
                    .allEntry(section?.title ?? "", identifier: "browse.site.all")
            }
            if isSchedule {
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
                ScheduleStrip(offset: $dayOffset)
                    .padding(.horizontal, 16)
            }
            if schedule.loading && items.isEmpty {
                ProgressView().frame(maxWidth: .infinity, minHeight: 120)
            } else if let error = schedule.error, items.isEmpty {
                HStack(alignment: .firstTextBaseline) {
                    Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button("重试") { Task { await loadRail(force: true) } }.font(.footnote)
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
                .accessibilityLabel(section?.title ?? "")
            }
        }
    }

    private var siteMenu: some View {
        Menu {
            Picker("追踪网站", selection: Binding(get: { selectedSite.map { Int($0.id) } ?? site }, set: { site = $0 })) {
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

    /// How long a loaded rail is shown again without asking the site; pull to refresh always asks.
    private static let freshness: TimeInterval = 15 * 60

    @MainActor private func loadRail(force: Bool) async {
        let key = railIdentity
        let base = baseIdentity
        guard let tracking, let selectedSite, let section = mainSection else {
            schedule = SiteRail(base: base, identity: key)
            return
        }
        if schedule.base != base { schedule = SiteRail(base: base) }
        if schedule.identity != key { schedule.identity = key; schedule.day = [] }
        schedule.loading = true
        schedule.error = nil
        let today = TrackingScheduleWindow(day: Date())
        let day = TrackingScheduleWindow(day: selectedDay)
        do {
            let todayItems = try await request(tracking: tracking, site: selectedSite.id, section: section,
                                               window: today, force: force)
            var dayItems: [IosTrackingItem] = []
            if IosBrowseHome.shared.isSchedule(section: section) && dayOffset != 0 {
                dayItems = try await request(tracking: tracking, site: selectedSite.id, section: section,
                                             window: day, force: force)
            }
            guard !Task.isCancelled, railIdentity == key else { return }
            schedule = SiteRail(base: base, identity: key, today: todayItems, day: dayItems)
        } catch {
            guard !Task.isCancelled, railIdentity == key else { return }
            schedule.loading = false
            schedule.error = error.localizedDescription
        }
    }

    /// One page of the site's section for the day, through the website charts' cache.
    @MainActor private func request(tracking: IosTracking, site: Int32, section: String,
                                    window: TrackingScheduleWindow, force: Bool) async throws -> [IosTrackingItem] {
        let kind = siteKind
        let dated = IosBrowseHome.shared.isSchedule(section: section)
        let cacheKey = "home|\(site)|\(kind)|\(section)|\(dated ? window.start : 0)|\(bangumiApiBase)"
        if !force, let cached = TrackingRecommendationsCache.entries[cacheKey],
           Date().timeIntervalSince(cached.loadedAt) < Self.freshness {
            return cached.items
        }
        let items = try await tracking.recommendations(service: site, mediaKind: kind, category: section,
                                                       weekday: Int32(window.weekday), page: 1,
                                                       dayStart: window.start, dayEnd: window.end)
            .filter { $0.mediaKind == kind }
        TrackingRecommendationsCache.entries[cacheKey] = (items, Date())
        return items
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
    @Binding var offset: Int

    var body: some View {
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: Date())
        HStack(spacing: 0) {
            ForEach(0..<7, id: \.self) { index in
                let date = calendar.date(byAdding: .day, value: index, to: today) ?? today
                let selected = index == offset
                Button { withAnimation(.snappy) { offset = index } } label: {
                    VStack(spacing: 1) {
                        Text(index == 0 ? String(localized: "今天")
                             : TrackingRecommendationsView.weekdayTitle(TrackingScheduleWindow(day: date).weekday))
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
