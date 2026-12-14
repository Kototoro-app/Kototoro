import KototoroShared
import SwiftUI

/// The browse page's own choice next to the tracking sites: the reader's reading, library and community, shown the way
/// a site's page is. A lead carousel of what to pick up, “更新” as a feature card with a grid of smaller ones, “历史”
/// as one row, the community's charts, and the local suggestions in a lazy grid that fills the end of the page.
struct LocalHomeView: View {
    /// The content kind in view, or nil for every kind.
    let kind: String?
    /// The status bar and navigation bar height the lead's artwork reaches up under.
    let topInset: CGFloat
    /// The content space (and adult) rules of the page.
    let admits: (IosSourceContent) -> Bool

    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var sources: SourcesModel
    @Environment(\.openContinueReading) private var openResume
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .largeTitle) private var heroHeight: CGFloat = 300

    @AppStorage("community_enabled") private var communityEnabled = false
    @AppStorage("suggestions") private var suggestionsEnabled = false
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("suggestions_exclude_nsfw") private var excludeAdult = false
    @AppStorage("suggestions_language") private var recommendationLanguage = "SYSTEM"
    @AppStorage("suggestions_language_only") private var recommendationLanguageOnly = false
    @AppStorage("suggestions_preferred_tags") private var preferredTags = ""
    @AppStorage("suggestions_exclude_tags") private var excludedTags = ""
    @AppStorage("suggestions_preferred_sources") private var preferredSources = ""
    @AppStorage("suggestions_excluded_sources") private var excludedSources = ""
    @AppStorage("suggestions_weigh_sources") private var weighSources = true

    @State private var heroKey: String?
    @State private var suggestionSnapshot: SuggestionSnapshot?
    /// How many suggestions the grid shows; it grows as the end of the grid comes into view.
    @State private var suggestionLimit = Self.suggestionBatch

    private static let suggestionBatch = 24
    private static let heroLimit = 20
    private static let heroResumeLimit = 12
    private static let heroSuggestionLimit = 8
    private static let historyLimit = 30
    private static let updatesPerPage = 7
    private static let updatesLimit = 28

    // MARK: Data

    private struct SuggestionSnapshot {
        let identity: String
        let items: [IosSourceContent]
    }

    private func visibleSuggestions(identity: String) -> [IosSourceContent] {
        guard suggestionsEnabled, let suggestionSnapshot, suggestionSnapshot.identity == identity else { return [] }
        return suggestionSnapshot.items.filter(admits)
    }

    private var history: [IosLibraryEntry] {
        library.history.filter { admits($0.content) && !AdultContentFilter.hides($0.content, in: .history) }
    }

    private var updates: [IosUpdate] {
        library.updates.filter { admits($0.content) && !AdultContentFilter.hides($0.content, in: .feed) }
    }

    private var favourites: [IosLibraryEntry] {
        library.favourites.filter { admits($0.content) && !AdultContentFilter.hides($0.content, in: .favourites) }
    }


    private struct HeroEntry: Identifiable {
        let content: IosSourceContent
        let key: String
        let label: String
        let detail: String?
        let resumable: Bool
        var id: String { key }
    }

    /// The Android hero's mix: what to pick up and the updates (12, as its resume + 6 history + 5 updates), then up to 8
    /// recommendations, 20 in all. Favourites are not part of it.
    private func heroEntries(history: [IosLibraryEntry], updates: [IosUpdate],
                             favourites: [IosLibraryEntry], suggestions: [IosSourceContent]) -> [HeroEntry] {
        let upNext = IosBrowseHome.shared.upNext(history: history, updates: updates, limit: 24)
        var entries = upNext.prefix(Self.heroResumeLimit).map { item in
            let video = item.content.mediaKind == "VIDEO"
            let label = item.newChapters > 0 ? String(localized: "有更新")
                : video ? String(localized: "继续播放") : String(localized: "继续阅读")
            return HeroEntry(content: item.content, key: item.key, label: label,
                             detail: UpNextText.detail(item), resumable: item.history != nil)
        }
        var seen = Set(entries.map(\.key))
        // Titles already in the reader's own records are not "recommended".
        var known = seen
        for entry in history { known.insert(ContentMarks.key(entry.content)) }
        for entry in favourites { known.insert(ContentMarks.key(entry.content)) }
        var added = 0
        for suggestion in suggestions where added < Self.heroSuggestionLimit && entries.count < Self.heroLimit {
            let key = ContentMarks.key(suggestion)
            guard !known.contains(key), seen.insert(key).inserted else { continue }
            entries.append(HeroEntry(content: suggestion, key: key, label: String(localized: "为你推荐"),
                                     detail: nil, resumable: false))
            added += 1
        }
        return entries
    }

    // MARK: Body

    var body: some View {
        // Filter each record list once per body pass instead of once per use.
        let history = self.history
        let updates = self.updates
        let identity = suggestionIdentity
        let suggestions = visibleSuggestions(identity: identity)
        let entries = heroEntries(history: history, updates: updates, favourites: favourites, suggestions: suggestions)
        let lead = entries.first(where: { $0.key == heroKey }) ?? entries.first
        let updateItems = Array(updates.prefix(Self.updatesLimit))
        let historyItems = IosBrowseHome.shared.upNext(history: history, updates: [], limit: Int32(Self.historyLimit))
        LazyVStack(alignment: .leading, spacing: 22) {
            if let lead { heroPager(entries, current: lead) }
            BrowseSourceShortcuts(kind: kind)
            if !updateItems.isEmpty { updatesSection(updateItems) }
            if !historyItems.isEmpty { historySection(historyItems) }
            if entries.isEmpty && updateItems.isEmpty && historyItems.isEmpty { emptyNotice }
            if communityEnabled, let community = library.library?.community {
                CommunityHighlightsSection(community: community)
                CommunityHotSection(community: community)
            }
            suggestionsSection(suggestions)
        }
        .padding(.bottom, 24)
        .background(alignment: .top) { if let lead { heroArtwork(lead) } }
        .task(id: identity) { await loadSuggestions(identity: identity) }
    }

    private var emptyNotice: some View {
        VStack(spacing: 6) {
            Image(systemName: "books.vertical").font(.largeTitle).foregroundStyle(.secondary)
            Text("还没有可显示的内容").font(.headline)
            Text("读过的作品、收藏及其更新会显示在这里").font(.footnote).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("local.empty")
    }

    // MARK: Lead

    private func heroPager(_ entries: [HeroEntry], current: HeroEntry) -> some View {
        let index = entries.firstIndex { $0.key == current.key } ?? 0
        return VStack(spacing: 8) {
            if entries.count == 1 {
                heroView(current)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 0) {
                        ForEach(entries) { entry in
                            heroView(entry)
                                .containerRelativeFrame(.horizontal)
                                .id(entry.key)
                        }
                    }
                    .scrollTargetLayout()
                }
                .scrollTargetBehavior(.paging)
                .scrollPosition(id: Binding(get: { current.key }, set: { if let key = $0 { heroKey = key } }))
                .frame(height: heroHeight)
                .transaction { if reduceMotion { $0.disablesAnimations = true } }
                .accessibilityIdentifier("local.hero.pages")
                HStack(spacing: 4) {
                    pageButton("上一部", icon: "chevron.left", entries: entries, index: index - 1)
                    Text(verbatim: "\(index + 1) / \(entries.count)")
                        .font(.caption.monospacedDigit())
                        .accessibilityLabel(String(localized: "第 \(index + 1) 页，共 \(entries.count) 页"))
                    pageButton("下一部", icon: "chevron.right", entries: entries, index: index + 1)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func pageButton(_ title: LocalizedStringKey, icon: String, entries: [HeroEntry], index: Int) -> some View {
        Button {
            if entries.indices.contains(index) { heroKey = entries[index].key }
        } label: {
            Label(title, systemImage: icon).labelStyle(.iconOnly).frame(minWidth: 44, minHeight: 44)
        }
        .buttonStyle(.plain)
        .disabled(!entries.indices.contains(index))
    }

    private func heroView(_ entry: HeroEntry) -> some View {
        let video = entry.content.mediaKind == "VIDEO"
        return VStack(alignment: .leading, spacing: 6) {
            Spacer(minLength: 0)
            Text(entry.label).font(.caption.weight(.bold)).foregroundStyle(.tint)
            HStack(alignment: .bottom, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(entry.content.title)
                        .font(.largeTitle.weight(.bold))
                        .lineLimit(2)
                        .minimumScaleFactor(0.7)
                    if let detail = entry.detail, !detail.isEmpty {
                        Text(detail).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
                if let runtime = sources.runtime {
                    if entry.resumable {
                        Button { openResume(CategoryContent(content: entry.content)) } label: {
                            Label(video ? "继续播放" : "继续阅读", systemImage: video ? "play.fill" : "book.fill")
                                .font(.subheadline.weight(.semibold))
                        }
                        .buttonStyle(.glassProminent)
                        .accessibilityIdentifier("local.hero.resume")
                    } else {
                        NavigationLink { SourceDetailsView(runtime: runtime, content: entry.content) } label: {
                            Label("作品详情", systemImage: "chevron.right")
                                .labelStyle(TrailingIconLabelStyle())
                                .font(.subheadline.weight(.semibold))
                        }
                        .buttonStyle(.glassProminent)
                        .accessibilityIdentifier("local.hero.details")
                    }
                }
            }
        }
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, minHeight: heroHeight, alignment: .bottomLeading)
        .contentShape(Rectangle())
    }

    private func heroArtwork(_ entry: HeroEntry) -> some View {
        Group {
            if let runtime = sources.runtime {
                CoverImage(runtime: runtime, content: entry.content, plain: true)
            } else {
                Color.clear
            }
        }
        .id(entry.key)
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

    // MARK: Updates

    /// Pages of one feature card and a 2 × 3 grid of smaller ones, swiped sideways.
    private func updatesSection(_ items: [IosUpdate]) -> some View {
        let pages = stride(from: 0, to: items.count, by: Self.updatesPerPage).map {
            Array(items[$0..<min($0 + Self.updatesPerPage, items.count)])
        }
        return VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: String(localized: "更新"), caption: String(localized: "\(items.count) 部有新章节")) {
                NavigationLink { RecordsPage() } label: { ShelfAllLabel() }
                    .shelfAllEntry(String(localized: "更新"), identifier: "local.updates.all")
            }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(pages.indices, id: \.self) { page in
                        UpdatesPage(updates: pages[page], runtime: sources.runtime)
                            .containerRelativeFrame(.horizontal) { width, _ in width - 32 }
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, 16)
                .padding(.vertical, 4)
            }
            .scrollTargetBehavior(.viewAligned)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("更新")
            .accessibilityIdentifier("local.updates")
        }
    }

    // MARK: History

    private func historySection(_ items: [IosUpNextItem]) -> some View {
        let width: CGFloat = sizeClass == .regular ? 108 : 92
        return VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: String(localized: "历史")) {
                NavigationLink { RecordsPage() } label: { ShelfAllLabel() }
                    .shelfAllEntry(String(localized: "历史"), identifier: "local.history.all")
            }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 10) {
                    ForEach(items, id: \.key) { item in
                        UpNextCard(runtime: sources.runtime, item: item) {
                            openResume(CategoryContent(content: item.content))
                        }
                        .frame(width: width, height: width * 3 / 2)
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, 16)
                .padding(.vertical, 4)
            }
            .scrollTargetBehavior(.viewAligned)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("历史")
            .accessibilityIdentifier("local.history")
        }
    }

    // MARK: Suggestions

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
         String(weighSources), String(sources.catalogRevision), String(sources.revision),
         String(library.recordsRevision), String(library.library != nil), kind ?? "ALL"].joined(separator: "|")
    }

    private func suggestionsSection(_ suggestions: [IosSourceContent]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: String(localized: "为你推荐"), caption: String(localized: "本地推荐")) {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: { ShelfAllLabel() }
                    .shelfAllEntry(String(localized: "为你推荐"), identifier: "local.suggestions.all")
            }
            if !suggestionsEnabled {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: { enablePrompt }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 16)
                    .accessibilityIdentifier("local.suggestions.enable")
            } else if suggestions.isEmpty {
                Text("暂无推荐作品").font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16)
            } else if let runtime = sources.runtime {
                suggestionGrid(runtime, suggestions: suggestions)
            }
        }
    }

    private var enablePrompt: some View {
        HStack(spacing: 10) {
            Image(systemName: "sparkles").font(.body.weight(.semibold)).foregroundStyle(.tint)
            VStack(alignment: .leading, spacing: 1) {
                Text("开启推荐").font(.subheadline.weight(.semibold))
                Text("根据你读过的作品推荐，全部在本机完成").font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .background(Color(uiColor: .secondarySystemGroupedBackground),
                    in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func suggestionGrid(_ runtime: IosSources, suggestions: [IosSourceContent]) -> some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: sizeClass == .regular ? 6 : 3)
        let shown = suggestions.prefix(suggestionLimit)
        return VStack(spacing: 12) {
            LazyVGrid(columns: columns, spacing: 8) {
                ForEach(Array(shown), id: \.id) { content in
                    CoverTile(runtime: runtime, content: content, identifier: "local.suggestion.\(content.id)")
                        .onAppear {
                            // The end of the batch came into view: reveal the next one.
                            if content.id == shown.last?.id, suggestionLimit < suggestions.count {
                                suggestionLimit += Self.suggestionBatch
                            }
                        }
                }
            }
            .padding(.horizontal, 16)
            if suggestionLimit >= suggestions.count {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: {
                    Label("查看全部推荐与设置", systemImage: "sparkles")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.bordered)
                .padding(.horizontal, 16)
                .accessibilityIdentifier("local.suggestions.more")
            }
        }
    }

    /// The cached suggestions only: generating them stays with the suggestions page (pull to refresh, schedule).
    @MainActor private func loadSuggestions(identity: String) async {
        guard !Task.isCancelled, identity == suggestionIdentity else { return }
        guard suggestionsEnabled, let database = library.library else { suggestionSnapshot = nil; return }
        let kind = kind
        do {
            let items = try await database.suggestions.items(sources: SuggestionsView.candidates(sources),
                                                             settings: suggestionSettings)
            guard !Task.isCancelled, identity == suggestionIdentity else { return }
            suggestionSnapshot = SuggestionSnapshot(identity: identity, items: items.filter { kind == nil || $0.mediaKind == kind })
            suggestionLimit = Self.suggestionBatch
        } catch {
            guard !Task.isCancelled, identity == suggestionIdentity else { return }
            suggestionSnapshot = nil
        }
    }
}

/// One page of the updates row: a feature card and two rows of three smaller ones beside it, together as tall as the
/// feature card, which is 40% of the page wide.
private struct UpdatesPage: View {
    let updates: [IosUpdate]
    let runtime: IosSources?

    var body: some View {
        GeometryReader { geometry in
            HStack(alignment: .top, spacing: 8) {
                if let first = updates.first {
                    UpdateTile(update: first, runtime: runtime, featured: true)
                        .frame(width: geometry.size.width * 0.4, height: geometry.size.height)
                }
                let rest = Array(updates.dropFirst())
                VStack(spacing: 8) {
                    ForEach(0..<2, id: \.self) { row in
                        HStack(spacing: 8) {
                            ForEach(0..<3, id: \.self) { column in
                                let index = row * 3 + column
                                if rest.indices.contains(index) {
                                    UpdateTile(update: rest[index], runtime: runtime, featured: false)
                                } else {
                                    Color.clear
                                }
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        // 40% wide feature card at 2:3 sets the page's height: 0.4 × 1.5 = 0.6 of its width.
        .aspectRatio(1 / 0.6, contentMode: .fit)
    }
}

private struct UpdateTile: View {
    let update: IosUpdate
    let runtime: IosSources?
    let featured: Bool

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: featured ? 14 : 8, style: .continuous)
        NavigationLink {
            if let runtime { SourceDetailsView(runtime: runtime, content: update.content) }
        } label: {
            Color.clear
                .overlay { if let runtime { CoverImage(runtime: runtime, content: update.content) } }
                .overlay(alignment: .bottomLeading) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(update.content.title)
                            .font(.system(size: featured ? 15 : 9, weight: .semibold))
                            .lineLimit(featured ? 3 : 2)
                            .multilineTextAlignment(.leading)
                        if featured {
                            Text(UpNextText.update(update.newChapters, kind: update.content.mediaKind))
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.white.opacity(0.85))
                        }
                    }
                    .foregroundStyle(.white)
                    .shadow(color: .black.opacity(0.5), radius: 1, y: 1)
                    .padding(.horizontal, featured ? 10 : 4)
                    .padding(.top, 24)
                    .padding(.bottom, featured ? 10 : 4)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(LinearGradient(colors: [.clear, .black.opacity(0.8)],
                                               startPoint: .top, endPoint: .bottom))
                }
                .overlay(alignment: .topTrailing) {
                    Text(verbatim: "+\(update.newChapters)")
                        .font(.system(size: featured ? 12 : 9, weight: .bold).monospacedDigit())
                        .foregroundStyle(.white)
                        .padding(.horizontal, featured ? 7 : 4)
                        .padding(.vertical, 2)
                        .background(Color.accentColor, in: .capsule)
                        .padding(featured ? 8 : 4)
                }
                .clipShape(shape)
                .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
                .background(shape.fill(.quaternary))
                .shadow(color: .black.opacity(0.1), radius: featured ? 6 : 3, y: 2)
                .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(update.content.title)，\(UpNextText.update(update.newChapters, kind: update.content.mediaKind))")
        .accessibilityIdentifier("local.update.\(update.content.id)")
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
