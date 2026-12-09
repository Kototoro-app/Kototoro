import KototoroShared
import SwiftUI

/// A shelf title with an optional caption and, trailing, the “全部 ›” entry to the section's full page.
struct ShelfHeader<Trailing: View>: View {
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

/// “全部 ›”, the entry of a shelf's full page.
struct ShelfAllLabel: View {
    var body: some View {
        HStack(spacing: 1) {
            Text("全部")
            Image(systemName: "chevron.right").font(.caption.weight(.semibold))
        }
        .font(.subheadline)
        .foregroundStyle(.secondary)
    }
}

extension View {
    /// Names a “全部” entry after its shelf for VoiceOver and keeps the label's muted style instead of link blue.
    func shelfAllEntry(_ shelf: String, identifier: String) -> some View {
        buttonStyle(.plain)
            .accessibilityLabel(String(localized: "全部：\(shelf)"))
            .accessibilityIdentifier(identifier)
    }
}

/// Tile size of the one-row shelves: a little larger on regular width.
private struct ShelfMetrics {
    let width: CGFloat
    var height: CGFloat { width * 3 / 2 }
    init(_ sizeClass: UserInterfaceSizeClass?) { width = sizeClass == .regular ? 108 : 92 }
}

/// “接下来” on the records page: the works to pick up next (reading progress and new chapters) in one scrolling row.
/// It is the page's first block, so resuming is a tap away, and it has no “全部” because the page is that list.
struct UpNextShelf: View {
    let items: [IosUpNextItem]
    @EnvironmentObject private var sources: SourcesModel
    @Environment(\.openContinueReading) private var openResume
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        let metrics = ShelfMetrics(sizeClass)
        VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: String(localized: "接下来")) { EmptyView() }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 10) {
                    ForEach(items, id: \.key) { item in
                        UpNextCard(runtime: sources.runtime, item: item) {
                            openResume(CategoryContent(content: item.content))
                        }
                        .frame(width: metrics.width, height: metrics.height)
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, 16)
                .padding(.vertical, 4)
            }
            .scrollTargetBehavior(.viewAligned)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("接下来")
        }
    }
}

/// “为你推荐” on the library page: the cached local suggestions in one scrolling row, from the works the reader keeps.
/// Generating them stays with the suggestions page (pull to refresh, schedule); this only reads the same cache.
struct SuggestionsShelf: View {
    /// The content kind in view, or nil for every kind.
    let kind: String?
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var sources: SourcesModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    @AppStorage("suggestions") private var enabled = false
    @AppStorage("sources.showAdult") private var showAdult = false
    @AppStorage("suggestions_exclude_nsfw") private var excludeAdult = false
    @AppStorage("suggestions_language") private var language = "SYSTEM"
    @AppStorage("suggestions_language_only") private var languageOnly = false
    @AppStorage("suggestions_preferred_tags") private var preferredTags = ""
    @AppStorage("suggestions_exclude_tags") private var excludedTags = ""
    @AppStorage("suggestions_preferred_sources") private var preferredSources = ""
    @AppStorage("suggestions_excluded_sources") private var excludedSources = ""
    @AppStorage("suggestions_weigh_sources") private var weighSources = true
    @AppStorage("community_enabled") private var communityEnabled = false
    @State private var items: [IosSourceContent] = []

    private let limit = 14

    private var settings: IosSuggestionSettings {
        SuggestionsView.settings(excludeNsfw: !showAdult || excludeAdult, preferredTags: preferredTags,
                                 excludedTags: excludedTags, preferredSources: preferredSources,
                                 excludedSources: excludedSources, language: language,
                                 languageOnly: languageOnly, communityEnabled: communityEnabled,
                                 weighSources: weighSources)
    }

    private var identity: String {
        [String(enabled), String(!showAdult || excludeAdult), preferredTags, excludedTags, preferredSources,
         excludedSources, language, String(languageOnly), String(communityEnabled), String(weighSources),
         String(sources.catalogRevision), String(sources.revision), String(library.recordsRevision),
         String(library.library != nil), kind ?? "ALL"].joined(separator: "|")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ShelfHeader(title: String(localized: "为你推荐"), caption: String(localized: "本地推荐")) {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: { ShelfAllLabel() }
                    .shelfAllEntry(String(localized: "为你推荐"), identifier: "library.suggestions.all")
            }
            if !enabled {
                NavigationLink { SuggestionsView().navigationTitle("为你推荐") } label: { enablePrompt }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 16)
                    .accessibilityIdentifier("library.suggestions.enable")
            } else if items.isEmpty {
                Text("暂无推荐作品").font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16)
            } else if let runtime = sources.runtime {
                row(runtime)
            }
        }
        .task(id: identity) { await load() }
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
        .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func row(_ runtime: IosSources) -> some View {
        let metrics = ShelfMetrics(sizeClass)
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        return ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 10) {
                ForEach(items, id: \.id) { content in
                    NavigationLink { SourceDetailsView(runtime: runtime, content: content) } label: {
                        Color.clear
                            .aspectRatio(2 / 3, contentMode: .fit)
                            .overlay { CoverImage(runtime: runtime, content: content) }
                            .overlay(alignment: .bottomLeading) {
                                Text(content.title)
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                                    .shadow(color: .black.opacity(0.5), radius: 1, y: 1)
                                    .padding(.horizontal, 5)
                                    .padding(.top, 18)
                                    .padding(.bottom, 5)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .background(
                                        LinearGradient(colors: [.clear, .black.opacity(0.78)],
                                                       startPoint: .top, endPoint: .bottom)
                                    )
                            }
                            .clipShape(shape)
                            .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
                            .background(shape.fill(.quaternary))
                            .shadow(color: .black.opacity(0.08), radius: 4, y: 2)
                            .contentShape(shape)
                    }
                    .buttonStyle(.plain)
                    .frame(width: metrics.width, height: metrics.height)
                    .accessibilityLabel(content.title)
                    .accessibilityIdentifier("library.suggestion.\(content.id)")
                }
            }
            .scrollTargetLayout()
            .padding(.horizontal, 16)
            .padding(.vertical, 4)
        }
        .scrollTargetBehavior(.viewAligned)
    }

    @MainActor private func load() async {
        guard enabled, let database = library.library else { items = []; return }
        let kind = kind
        do {
            let all = try await database.suggestions.items(sources: SuggestionsView.candidates(sources),
                                                           settings: settings)
            guard !Task.isCancelled else { return }
            items = Array(all.filter { kind == nil || $0.mediaKind == kind }.prefix(limit))
        } catch {
            guard !Task.isCancelled else { return }
            items = []
        }
    }
}

/// A compact portrait cover tile of “接下来” with an inline title, subtle progress bar, and quick resume button.
struct UpNextCard: View {
    let runtime: IosSources?
    let item: IosUpNextItem
    let resume: () -> Void

    private var video: Bool { item.content.mediaKind == "VIDEO" }
    private var showsProgressBar: Bool { item.hasProgress && item.progress > 0 && item.progress < 0.995 }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        ZStack(alignment: .bottomTrailing) {
            NavigationLink {
                if let runtime { SourceDetailsView(runtime: runtime, content: item.content) }
            } label: {
                Color.clear
                    .aspectRatio(2 / 3, contentMode: .fit)
                    .overlay { if let runtime { CoverImage(runtime: runtime, content: item.content) } }
                    .overlay(alignment: .bottom) {
                        LinearGradient(
                            colors: [.clear, .black.opacity(0.35), .black.opacity(0.78)],
                            startPoint: .center,
                            endPoint: .bottom
                        )
                    }
                    .overlay(alignment: .topTrailing) {
                        if item.newChapters > 0 {
                            Text(verbatim: "+\(item.newChapters)")
                                .font(.system(size: 10, weight: .bold).monospacedDigit())
                                .foregroundStyle(.white)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 2)
                                .background(Color.accentColor, in: .capsule)
                                .padding(5)
                        }
                    }
                    .overlay(alignment: .bottomLeading) {
                        Text(item.content.title)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.white)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)
                            .shadow(color: .black.opacity(0.55), radius: 1, y: 1)
                            .padding(.leading, 5)
                            .padding(.trailing, 31)
                            .padding(.bottom, showsProgressBar ? 10 : 6)
                    }
                    .overlay(alignment: .bottom) {
                        if showsProgressBar {
                            ProgressView(value: Double(item.progress))
                                .progressViewStyle(.linear)
                                .tint(.white)
                                .scaleEffect(y: 0.7, anchor: .bottom)
                                .padding(.horizontal, 5)
                                .padding(.bottom, 4)
                                .accessibilityHidden(true)
                        }
                    }
                    .clipShape(shape)
                    .background(shape.fill(.quaternary))
                    .contentShape(shape)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(UpNextText.accessibility(item))
            .accessibilityIdentifier("records.upNext.\(item.content.id)")

            Button(action: resume) {
                Image(systemName: video ? "play.fill" : "book.fill")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 24, height: 24)
                    .background(.ultraThinMaterial, in: .circle)
            }
            .buttonStyle(.plain)
            .disabled(runtime == nil)
            .padding(5)
            .accessibilityLabel(video ? String(localized: "继续播放：\(item.content.title)")
                                      : String(localized: "继续阅读：\(item.content.title)"))
            .accessibilityIdentifier("records.upNext.resume.\(item.content.id)")
        }
        .shadow(color: .black.opacity(0.08), radius: 4, y: 2)
    }
}
