import KototoroShared
import SwiftUI

/// Android's work-list display modes (`ListMode`), including the 16:9 movie grids.
enum ContentListMode: String, CaseIterable, Identifiable {
    case list, detailed, grid, compactGrid, movieGrid, compactMovieGrid
    var id: String { rawValue }

    var title: String {
        switch self {
        case .list: String(localized: "列表")
        case .detailed: String(localized: "详细列表")
        case .grid: String(localized: "网格")
        case .compactGrid: String(localized: "紧凑网格")
        case .movieGrid: String(localized: "电影网格")
        case .compactMovieGrid: String(localized: "紧凑电影网格")
        }
    }

    var icon: String {
        switch self {
        case .list: "list.bullet"
        case .detailed: "list.bullet.rectangle.portrait"
        case .grid: "square.grid.2x2"
        case .compactGrid: "square.grid.3x3"
        case .movieGrid: "film"
        case .compactMovieGrid: "film.stack"
        }
    }

    var isGrid: Bool { self != .list && self != .detailed }
    var isMovie: Bool { self == .movieGrid || self == .compactMovieGrid }
    /// Titles drawn over the cover instead of below it.
    var hasTitleOverlay: Bool { self == .compactGrid || self == .compactMovieGrid }

    /// Android's shared card geometry: poster cards target 96pt and movie cards 176pt (160–264) at 100%.
    func targetWidth(scale: Double) -> CGFloat {
        let scale = min(max(scale, 0.5), 1.5)
        return isMovie ? min(max(176 * scale, 160), 264) : min(max(96 * scale, 48), 134)
    }
}

/// Use the old global value as the initial size until each page saves its own.
enum ContentGridSize {
    static let key = "list.gridSize"
    static let range = 50.0...150.0
    static var legacyDefault: Double { UserDefaults.standard.object(forKey: key) as? Double ?? 100 }
}

/// One work in a list, with what the screen knows about it beyond the source's own fields.
struct ContentItem: Identifiable {
    let content: IosSourceContent
    let identity: String
    var progress: Float?
    /// Short emphasis on the cover, such as the number of new chapters.
    var badge: String?
    /// Replaces the default secondary line (source and kind).
    var subtitle: String?
    /// Filled by [ContentCollection] from the library and downloads.
    var marks = ContentMarks()
    /// An extra line under a grid card's title, such as the library's "2 话更新"; nil keeps the card as it was.
    var updateNote: String?
    var id: String { content.id }

    init(
        content: IosSourceContent,
        progress: Float? = nil,
        badge: String? = nil,
        subtitle: String? = nil,
        marks: ContentMarks = ContentMarks()
    ) {
        self.content = content
        self.identity = ContentMarks.key(content)
        self.progress = progress
        self.badge = badge
        self.subtitle = subtitle
        self.marks = marks
    }

    func withMarks(_ marks: ContentMarks) -> ContentItem {
        var copy = self
        copy.marks = marks
        return copy
    }
}

/// Android's card badges (`ContentCardRenderModel`), the ones that help when choosing what to read: new chapters,
/// finished, in the library, downloaded and adult content.
struct ContentMarks {
    var newChapters = 0
    var favourite = false
    var downloaded = false
    var adult = false

    /// Works are matched by source and id, as the shared records key them.
    static func key(_ content: IosSourceContent) -> String { content.contentKey }
}

extension IosSourceContent {
    var contentKey: String { "\(sourceName)|\(id)" }
}

private extension ContentItem {
    var isFinished: Bool { (progress ?? 0) >= 0.995 }
    /// The cover's count: an explicit badge (the updates list) or the library's new chapters.
    var counter: String? { badge ?? (marks.newChapters > 0 ? "\(marks.newChapters)" : nil) }
}

/// Toolbar button opening the display options: mode tiles like Android's display sheet, the grid size slider
/// and any screen-specific options (the library's sort order).
struct ContentListModeMenu<Extra: View>: View {
    @Binding var mode: ContentListMode
    @Binding var gridSize: Double
    let modes: [ContentListMode]
    @ViewBuilder var extra: () -> Extra
    @State private var presented = false

    init(mode: Binding<ContentListMode>, gridSize: Binding<Double>, modes: [ContentListMode] = ContentListMode.allCases,
         @ViewBuilder extra: @escaping () -> Extra) {
        _mode = mode
        _gridSize = gridSize
        self.modes = modes
        self.extra = extra
    }

    var body: some View {
        Button { presented = true } label: { Label("显示", systemImage: mode.icon) }
            .accessibilityIdentifier("list.mode")
            .popover(isPresented: $presented) {
                ContentDisplayOptions(mode: $mode, gridSize: $gridSize, modes: modes, extra: extra) { presented = false }
                    .presentationCompactAdaptation(.popover)
            }
    }
}

extension ContentListModeMenu where Extra == EmptyView {
    init(mode: Binding<ContentListMode>, gridSize: Binding<Double>, modes: [ContentListMode] = ContentListMode.allCases) {
        self.init(mode: mode, gridSize: gridSize, modes: modes) { EmptyView() }
    }
}

private struct ContentDisplayOptions<Extra: View>: View {
    @Binding var mode: ContentListMode
    @Binding var gridSize: Double
    let modes: [ContentListMode]
    let extra: () -> Extra
    let done: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Text("显示方式").font(.headline)
                Spacer()
                Button("完成", action: done).fontWeight(.semibold).accessibilityIdentifier("list.options.done")
            }
            GlassEffectContainer(spacing: 8) {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
                    ForEach(modes) { option in
                        modeOptionButton(option)
                    }
                }
            }
            .sensoryFeedback(.selection, trigger: mode)
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("网格尺寸")
                    Spacer()
                    Text("\(Int(gridSize))%").monospacedDigit().foregroundStyle(.secondary)
                }
                .font(.subheadline)
                Slider(value: $gridSize, in: ContentGridSize.range, step: 10) {
                    Text("网格尺寸")
                } minimumValueLabel: {
                    Image(systemName: "square.grid.3x3")
                } maximumValueLabel: {
                    Image(systemName: "square.grid.2x2")
                }
                .accessibilityIdentifier("list.gridSize")
                .accessibilityValue("\(Int(gridSize))%")
            }
            .disabled(!mode.isGrid)
            .opacity(mode.isGrid ? 1 : 0.45)
            extra()
        }
        .padding(18)
        .frame(width: 330)
    }

    @ViewBuilder
    private func modeOptionButton(_ option: ContentListMode) -> some View {
        let selected = option == mode
        let button = Button { withAnimation(.snappy) { mode = option } } label: {
            Label(option.title, systemImage: option.icon)
                .font(.subheadline.weight(selected ? .semibold : .regular))
                .lineLimit(1).minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.vertical, 4)
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("list.options.mode.\(option.rawValue)")
        if selected {
            button.buttonStyle(.glassProminent)
        } else {
            button.buttonStyle(.glass)
        }
    }
}

/// The cards [ContentCollection] finally draws: the tag blacklist, the list's adult target and the custom Space's
/// sources. Callers that report a count (the library's "N results") use the same rule so the number matches the cards.
enum ContentVisibility {
    @MainActor
    static func shown(_ items: [ContentItem], hideAdult: Bool, tagFilter: TagFilterStore, custom: IosCustomSpace?,
                      sources: SourcesModel) -> [ContentItem] {
        if tagFilter.blacklist.isEmpty && !hideAdult && custom == nil { return items }
        return items.filter { !tagFilter.hides($0.content) && !(hideAdult && $0.content.isNsfw)
            && ContentSpace.admits($0.content, in: custom, sources: sources) }
    }
}

/// The shared work list: lazy grid or rows inside the caller's scroll view, one style per [ContentListMode].
struct ContentCollection<Destination: View, Actions: View>: View {
    let runtime: IosSources
    let items: [ContentItem]
    let mode: ContentListMode
    /// Accessibility identifier prefix for each item (`favourite.`, `history.`, `source.content.`).
    let identifierPrefix: String
    let gridSize: Double
    var onItemAppear: ((ContentItem) -> Void)?
    /// The library itself does not mark its own works as favourites.
    var marksFavourites = true
    /// A non-nil set replaces navigation with selection, using the same source/id keys as library marks.
    var selectedKeys: Set<String>? = nil
    var onSelect: ((ContentItem) -> Void)? = nil
    /// Grid edge inset and column gap; nil keeps the shared 16/14 (8/8 for title overlays) every list uses.
    var gridInset: CGFloat? = nil
    var gridSpacing: CGFloat? = nil
    @ViewBuilder let destination: (ContentItem) -> Destination
    @ViewBuilder let actions: (ContentItem) -> Actions

    @Environment(LibraryModel.self) private var library
    @EnvironmentObject private var downloads: DownloadedContent
    @ObservedObject private var tagFilter = TagFilterStore.shared
    @ObservedObject private var customSpaces = CustomSpaceStore.shared
    @Environment(SourcesModel.self) private var sourcesModel
    @AppStorage(ContentSpace.key) private var space = ""
    @AppStorage(AdultContentFilter.Target.favourites.rawValue) private var hideAdultFavourites = false
    @AppStorage(AdultContentFilter.Target.suggestions.rawValue) private var hideAdultSuggestions = false
    @Environment(\.dynamicTypeSize) private var typeSize

    /// Android's adult filter target of this list, by its identifier prefix.
    private var adultHidden: Bool {
        switch identifierPrefix {
        case "favourite.": hideAdultFavourites
        case "suggestion.": hideAdultSuggestions
        default: false
        }
    }

    /// Title overlays would cover the whole card at accessibility sizes, so compact modes then draw titles below.
    /// The saved mode and grid size stay as they are.
    private var compactCards: Bool { mode.hasTitleOverlay && !typeSize.isAccessibilitySize }

    private var gridColumns: [GridItem] {
        let spacing: CGFloat = gridSpacing ?? (compactCards ? 8 : 14)
        var minimum = mode.targetWidth(scale: gridSize / 100)
        // Fewer, wider columns for large text; 264 and 140 still fit the narrowest (320-point) window.
        if typeSize.isAccessibilitySize { minimum = max(minimum, mode.isMovie ? 264 : 140) }
        return [GridItem(.adaptive(minimum: minimum), spacing: spacing, alignment: .top)]
    }

    private struct MarksLookup {
        let favourites: Set<String>
        let updates: [String: Int]
        let downloaded: Set<String>

        func marks(for content: IosSourceContent, key: String? = nil) -> ContentMarks {
            let itemKey = key ?? ContentMarks.key(content)
            return ContentMarks(
                newChapters: updates[itemKey] ?? 0,
                favourite: favourites.contains(itemKey),
                downloaded: downloaded.contains(itemKey),
                adult: content.isNsfw
            )
        }
    }

    private var lookup: MarksLookup {
        let favourites = marksFavourites ? library.favouriteKeys : []
        let updates = library.updateChapterCounts
        let downloaded = downloads.keys
        return MarksLookup(favourites: favourites, updates: updates, downloaded: downloaded)
    }

    var body: some View {
        // A custom Space also narrows works by their sources' language and kind.
        let custom = ContentSpace.isCustom(space) ? ContentSpace.activeCustom() : nil
        let shown = ContentVisibility.shown(items, hideAdult: adultHidden, tagFilter: tagFilter, custom: custom,
                                            sources: sourcesModel)
        VStack(spacing: 12) {
            collection(shown)
            if shown.count < items.count {
                Label("已按当前规则隐藏 \(items.count - shown.count) 部", systemImage: "eye.slash")
                    .font(.caption).foregroundStyle(.secondary)
                    .accessibilityIdentifier("\(identifierPrefix)hiddenByTags")
                    // Paging asks for more when the caller's last work appears; when that one is hidden (or a whole
                    // page is), reaching the end of what is shown stands in for it.
                    .onAppear { if shown.last?.identity != items.last?.identity, let last = items.last { onItemAppear?(last) } }
                    .id(items.count)
            }
        }
    }

    @ViewBuilder private func collection(_ items: [ContentItem]) -> some View {
        let lookup = self.lookup
        if mode.isGrid {
            let compact = compactCards
            LazyVGrid(columns: gridColumns, spacing: compact ? 8 : 16) {
                ForEach(items, id: \.identity) { rawItem in
                    let item = rawItem.withMarks(lookup.marks(for: rawItem.content, key: rawItem.identity))
                    link(item) {
                        if compact { CompactCard(runtime: runtime, item: item, movie: mode.isMovie) }
                        else { GridCard(runtime: runtime, item: item, movie: mode.isMovie) }
                    }
                }
            }
            .padding(.horizontal, gridInset ?? (compact ? 12 : 16))
        } else {
            let lastIdentity = items.last?.identity
            LazyVStack(spacing: 0) {
                // Keyed by the work, as the grid is: an index would rebind a row's cover, menu and tasks to
                // whichever work moved into that position after a refresh, filter or page.
                ForEach(items, id: \.identity) { rawItem in
                    let item = rawItem.withMarks(lookup.marks(for: rawItem.content, key: rawItem.identity))
                    link(item) {
                        ContentRow(runtime: runtime, item: item, detailed: mode == .detailed,
                                   sourceTitle: sourcesModel.source(named: rawItem.content.sourceName)?.title)
                            .padding(.horizontal, 16).padding(.vertical, mode == .detailed ? 12 : 9)
                    }
                    if rawItem.identity != lastIdentity {
                        Divider().padding(.leading, mode == .detailed ? 120 : 76)
                    }
                }
            }
            .background(.background.secondary, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(.horizontal, 16)
        }
    }

    private func link(_ item: ContentItem, @ViewBuilder label: @escaping () -> some View) -> some View {
        Group {
            if let selectedKeys {
                let selected = selectedKeys.contains(ContentMarks.key(item.content))
                Button { onSelect?(item) } label: {
                    label()
                        .overlay {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(selected ? Color.accentColor : .clear, lineWidth: 2.5)
                        }
                        .overlay(alignment: .topTrailing) {
                            Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                .font(.title2)
                                .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                                .background(.background, in: .circle)
                                .shadow(color: .black.opacity(0.15), radius: 2, y: 1)
                                .padding(6)
                        }
                        .scaleEffect(selected ? 0.96 : 1)
                        .animation(.snappy(duration: 0.2), value: selected)
                        .contentShape(Rectangle())
                }
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityValue(selected ? "已选中" : "未选中")
            } else if mode.isGrid {
                // The library, a source's list and the suggestions each scope their own covers.
                DetailsZoomLink(scope: identifierPrefix, key: item.identity) { destination(item) } label: {
                    label().contentShape(Rectangle())
                }
            } else {
                NavigationLink { destination(item) } label: { label().contentShape(Rectangle()) }
            }
        }
            .buttonStyle(.plain)
            .accessibilityIdentifier("\(identifierPrefix)\(item.id)")
            .contextMenu { if selectedKeys == nil { actions(item) } }
            // A new layout needs a new menu interaction rather than the previous cell's UIKit registration.
            .id("\(identifierPrefix)\(item.identity).\(mode.rawValue)")
            .onAppear { onItemAppear?(item) }
    }
}

// MARK: - Cells

struct GridCard: View {
    let runtime: IosSources
    let item: ContentItem
    var movie = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            CoverFrame(runtime: runtime, item: item, cornerRadius: 12, aspect: movie ? 16 / 9 : 2 / 3)
                .coverHover(cornerRadius: 12)
                .detailsZoomSource(cornerRadius: 12)
            Text(item.content.title)
                .font(.footnote.weight(.semibold))
                .lineLimit(typeSize.isAccessibilitySize ? 3 : 2, reservesSpace: true)
            if let note = item.updateNote {
                Text(note)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(Color.accentColor)
                    .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                    .accessibilityIdentifier("content.updateNote")
            }
            if let line = item.subtitle ?? item.content.summary.map(ContentText.firstLine) {
                Text(line).font(.caption2).foregroundStyle(.secondary)
                    .lineLimit(typeSize.isAccessibilitySize ? 2 : 1)
            }
        }
    }
}

/// Title over the cover (Android's compact grid), so more works fit per row.
private struct CompactCard: View {
    let runtime: IosSources
    let item: ContentItem
    var movie = false
    @ScaledMetric(relativeTo: .caption) private var bottomMarkInset: CGFloat = 48

    var body: some View {
        CoverFrame(runtime: runtime, item: item, cornerRadius: 10, aspect: movie ? 16 / 9 : 2 / 3,
                   bottomMarkInset: bottomMarkInset)
            .overlay(alignment: .bottomLeading) {
                Text(item.content.title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(2)
                    .padding(.horizontal, 7).padding(.top, 18)
                    .padding(.bottom, item.progress == nil ? 7 : 11)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(LinearGradient(colors: [.clear, .black.opacity(0.72)], startPoint: .top, endPoint: .bottom))
                    .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 10, bottomTrailingRadius: 10, style: .continuous))
            }
            .coverHover(cornerRadius: 10)
            .detailsZoomSource(cornerRadius: 10)
    }
}

private struct ContentRow: View {
    let runtime: IosSources
    let item: ContentItem
    let detailed: Bool
    /// Passed in rather than observed, so a source-settings publish does not redraw every row.
    let sourceTitle: String?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let content = item.content
        HStack(alignment: detailed ? .top : .center, spacing: 12) {
            CoverFrame(runtime: runtime, item: item, cornerRadius: detailed ? 10 : 7, showsProgress: false, showsMarks: false)
                .frame(width: detailed ? 92 : 48)
            VStack(alignment: .leading, spacing: detailed ? 5 : 3) {
                Text(content.title)
                    .font(detailed ? .headline : .body)
                    .lineLimit(2)
                    .foregroundStyle(.primary)
                if detailed, !content.authors.isEmpty {
                    Text(content.authors.joined(separator: "、")).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                }
                Text(item.subtitle ?? sourceLine).font(.caption).foregroundStyle(.secondary)
                    .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                if detailed {
                    if !content.tags.isEmpty {
                        Text(content.tags.prefix(4).joined(separator: " · ")).font(.caption).foregroundStyle(.tertiary).lineLimit(1)
                    }
                    if let summary = content.summary.map(ContentText.plain), !summary.isEmpty {
                        Text(summary).font(.footnote).foregroundStyle(.secondary).lineLimit(3)
                    }
                }
                ContentStatusLine(item: item).padding(.top, 1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var sourceLine: String {
        "\(sourceTitle ?? item.content.sourceName) · \(SourcesView.kindName(item.content.mediaKind))"
    }
}

private struct CardProgressBar: View {
    let progress: Float
    var body: some View {
        ProgressView(value: Double(min(max(progress, 0), 1)))
            .progressViewStyle(CardProgressStyle())
            .frame(height: 3)
    }
}

/// A thin capsule over artwork: the system linear style offers neither this height nor a light track.
private struct CardProgressStyle: ProgressViewStyle {
    func makeBody(configuration: Configuration) -> some View {
        Capsule().fill(.white.opacity(0.35))
            .overlay { LeadingCapsule(fraction: configuration.fractionCompleted ?? 0).fill(Color.accentColor) }
    }
}

/// A capsule over the leading [fraction] of its frame; shapes mirror themselves in right-to-left layouts.
private struct LeadingCapsule: Shape {
    let fraction: Double
    func path(in rect: CGRect) -> Path {
        guard fraction > 0 else { return Path() }
        return Capsule().path(in: CGRect(x: rect.minX, y: rect.minY, width: rect.width * fraction, height: rect.height))
    }
}

/// Cover in a fixed frame (2:3 poster or 16:9 movie, cropped to fill), drawn like Android's poster: a hairline rim, a
/// soft shadow and a book spine on posters, with the reading progress along the bottom and the card badges.
private struct CoverFrame: View {
    let runtime: IosSources
    let item: ContentItem
    let cornerRadius: CGFloat
    var aspect: CGFloat = 2 / 3
    var showsProgress = true
    /// Compact cells (list thumbnails) keep only the counter; the row spells out the rest.
    var showsMarks = true
    /// Title overlays reserve space above the cover's bottom edge for corner marks.
    var bottomMarkInset: CGFloat = 0

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        Color.clear
            .aspectRatio(aspect, contentMode: .fit)
            .overlay { CoverImage(runtime: runtime, content: item.content) }
            .overlay(alignment: .leading) {
                // Android's spine: a shaded strip on the binding edge of book-shaped covers.
                if aspect < 1 {
                    LinearGradient(colors: [.black.opacity(0.22), .black.opacity(0.05), .clear],
                                   startPoint: .leading, endPoint: .trailing)
                        .frame(width: 5)
                        .allowsHitTesting(false)
                }
            }
            .overlay(alignment: .bottom) {
                if showsProgress, let progress = item.progress, !item.isFinished {
                    CardProgressBar(progress: progress)
                        .padding(.horizontal, 6).padding(.bottom, 5)
                        .accessibilityElement()
                        .accessibilityLabel(String(localized: "已读 \(Int(progress * 100))%"))
                }
            }
            .overlay(alignment: .topTrailing) {
                if let counter = item.counter {
                    // A list row without its own badge spells the new chapters out in its status line.
                    BadgeView(text: counter).padding(5).accessibilityLabel("\(counter) 个新章节")
                        .accessibilityHidden(!showsMarks && item.badge == nil)
                } else if showsMarks && item.isFinished {
                    MarkIcon(symbol: "checkmark", tint: .green).padding(5).accessibilityLabel("已读完")
                }
            }
            .overlay(alignment: .topLeading) {
                if showsMarks && (item.marks.favourite || item.marks.downloaded) {
                    VStack(spacing: 4) {
                        if item.marks.favourite { MarkIcon(symbol: "heart.fill", tint: .pink).accessibilityLabel("已收藏") }
                        if item.marks.downloaded {
                            MarkIcon(symbol: "arrow.down", tint: .blue).accessibilityLabel("已下载")
                        }
                    }
                    .padding(5)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if showsMarks && item.marks.adult {
                    Text("18+")
                        .font(.caption2.weight(.heavy))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 4).padding(.vertical, 1.5)
                        .background(Color.red.opacity(0.85), in: .rect(cornerRadius: 4, style: .continuous))
                        // A corner mark, so it stops growing before it covers the artwork.
                        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                        .padding(.trailing, 5)
                        .padding(.bottom, max(bottomMarkInset,
                                              showsProgress && item.progress != nil && !item.isFinished ? 12 : 5))
                        .accessibilityLabel("成人内容")
                }
            }
            .clipShape(shape)
            .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
            .background {
                shape.fill(Color(uiColor: .secondarySystemBackground))
                    .shadow(color: .black.opacity(0.12), radius: 2.5, y: 1)
            }
    }
}

/// A small mark on the cover: a glyph on a tinted circle that stays legible over any artwork.
private struct MarkIcon: View {
    let symbol: String
    let tint: Color
    /// Grows with Dynamic Type, but stays a corner mark that leaves the cover visible.
    @ScaledMetric(relativeTo: .caption2) private var side: CGFloat = 18
    var body: some View {
        let side = min(self.side, 28)
        Image(systemName: symbol)
            .font(.system(size: side / 2, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: side, height: side)
            .background(tint.opacity(0.92), in: .circle)
            .shadow(color: .black.opacity(0.22), radius: 2, y: 1)
    }
}

private struct BadgeView: View {
    let text: String
    var body: some View {
        Text(text)
            .font(.caption2.weight(.bold).monospacedDigit())
            .foregroundStyle(.white)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(Color.red.opacity(0.92), in: .capsule)
            .shadow(color: .black.opacity(0.22), radius: 2, y: 1)
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
}

/// Android's status line of list rows: a tonal "N new chapters" pill, then the reading state and the other marks
/// spelled out.
private struct ContentStatusLine: View {
    let item: ContentItem
    @Environment(\.dynamicTypeSize) private var typeSize
    var body: some View {
        let parts = [
            item.isFinished ? String(localized: "已读完") : item.progress.map { String(localized: "已读 \(Int($0 * 100))%") },
            item.marks.favourite ? String(localized: "已收藏") : nil,
            item.marks.downloaded ? String(localized: "已下载") : nil,
        ].compactMap { $0 }
        // An explicit badge (the updates list) already shows the count on the cover.
        let newChapters = item.badge == nil ? item.marks.newChapters : 0
        if newChapters > 0 || !parts.isEmpty || item.marks.adult {
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
                : AnyLayout(HStackLayout(spacing: 6))
            layout {
                if newChapters > 0 {
                    Text("\(newChapters) 个新章节")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                        .padding(.horizontal, 7).padding(.vertical, 2)
                        .background(Color.accentColor.opacity(0.14), in: .capsule)
                }
                if item.marks.adult {
                    Text("18+").font(.caption2.weight(.heavy)).foregroundStyle(.red)
                }
                if !parts.isEmpty {
                    Text(parts.joined(separator: " · ")).font(.caption2).foregroundStyle(.secondary)
                        .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                }
            }
        }
    }
}

enum ContentText {
    /// Cards ask again whenever they reappear while scrolling; the regex passes run once per summary.
    nonisolated(unsafe) private static let plainCache: NSCache<NSString, NSString> = {
        let cache = NSCache<NSString, NSString>()
        cache.countLimit = 1_000
        return cache
    }()
    nonisolated(unsafe) private static let firstLineCache: NSCache<NSString, NSString> = {
        let cache = NSCache<NSString, NSString>()
        cache.countLimit = 1_000
        return cache
    }()

    /// Source summaries are often HTML; lists show plain text.
    static func plain(_ text: String) -> String {
        let key = text as NSString
        if let cached = plainCache.object(forKey: key) { return cached as String }
        let plain = strip(text)
        plainCache.setObject(plain as NSString, forKey: key)
        return plain
    }

    static func firstLine(_ text: String) -> String {
        let key = text as NSString
        if let cached = firstLineCache.object(forKey: key) { return cached as String }
        // Only the first line is needed; splitting the whole summary allocated every line of it.
        let first = text.firstIndex(where: \.isNewline).map { String(text[..<$0]) } ?? text
        let line = strip(first)
        firstLineCache.setObject(line as NSString, forKey: key)
        return line
    }

    private static func strip(_ text: String) -> String {
        text.replacingOccurrences(of: "<[^>]+>", with: " ", options: .regularExpression)
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
