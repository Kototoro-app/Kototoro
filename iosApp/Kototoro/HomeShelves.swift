import KototoroShared
import SwiftUI

/// A shelf title with an optional caption and, trailing, the “全部 ›” entry to the section's full page.
struct ShelfHeader<Trailing: View>: View {
    let title: String
    var caption: String?
    @ViewBuilder let trailing: () -> Trailing

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: 7) {
                titleText
                captionText.lineLimit(1)
                Spacer(minLength: 8)
                trailing()
            }
            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline, spacing: 7) {
                    titleText
                    Spacer(minLength: 8)
                    trailing()
                }
                captionText
            }
        }
        .padding(.horizontal, AppSpacing.page)
    }

    private var titleText: some View {
        Text(title).font(.sectionTitle).accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var captionText: some View {
        if let caption, !caption.isEmpty {
            Text(caption).font(.caption).foregroundStyle(.secondary)
        }
    }
}

extension View {
    /// A 44-point touch target for a small inline entry, without growing the line it sits in.
    func compactHitTarget() -> some View {
        frame(minWidth: 44, minHeight: 44)
            .contentShape(Rectangle())
            .padding(.vertical, -10)
    }
}

/// The paging scroll view of a lead: one page per item, as wide as the scroll view, swiped one at a time.
///
/// `selection` is the key of the page on screen and the one source of truth for everything drawn from it (artwork,
/// tint, the page's identifiers): the scroll view writes it as the reader swipes, and writing it (VoiceOver's
/// “上一部”/“下一部”) scrolls there. It is nil until the scroll view first reports a page, which is then the first.
///
/// Each stack carries `scrollTargetLayout()` itself: the scroll view only learns its pages' keys from the layout that
/// modifier is on, and without them it still pages (`.paging` needs no targets) but never writes `selection`.
/// Large text makes pages taller than the artwork, so the pager then takes its tallest page's height, which only a
/// non-lazy stack knows.
struct HeroPagerScroll<Item, Page: View>: View {
    let items: [Item]
    let key: KeyPath<Item, String>
    @Binding var selection: String?
    /// The pager's height at ordinary text sizes.
    let height: CGFloat
    @ViewBuilder let page: (Item) -> Page
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let measuresPages = typeSize >= .xxxLarge
        ScrollView(.horizontal, showsIndicators: false) {
            if measuresPages {
                HStack(alignment: .bottom, spacing: 0) { pages }
                    .scrollTargetLayout()
            } else {
                LazyHStack(spacing: 0) { pages }
                    .scrollTargetLayout()
            }
        }
        .scrollTargetBehavior(.paging)
        .scrollPosition(id: $selection)
        .frame(height: measuresPages ? nil : height)
        .transaction { if reduceMotion { $0.disablesAnimations = true } }
        .onChange(of: items.map { $0[keyPath: key] }) { _, keys in
            // A page that left the list (a refresh, a new order) takes the lead back to the first page instead of
            // leaving the artwork on the first work while the scroll view still shows another one.
            if let selection, !keys.contains(selection) { self.selection = keys.first }
        }
    }

    /// The ForEach's identity is the pages' scroll target identity, the value `selection` holds.
    private var pages: some View {
        ForEach(items, id: key) { item in
            page(item).containerRelativeFrame(.horizontal)
        }
    }
}

extension View {
    /// Reports where a page's text starts, from the top of the lead that carries `heroSpace()`.
    func onHeroTextTop(_ report: @escaping (CGFloat) -> Void) -> some View {
        onGeometryChange(for: CGFloat.self) { $0.frame(in: .named(HeroVeil.space)).minY.rounded() } action: { report($0) }
    }

    func heroSpace() -> some View { coordinateSpace(.named(HeroVeil.space)) }

    /// Veils a lead's artwork with the page's colour where text lies on it and lets it fade into the page below.
    /// The artwork starts under the navigation bar, [topInset] above the lead's [heroHeight]; [textTop] is where the
    /// lead's text starts, nil before it is laid out.
    func heroArtworkVeil(topInset: CGFloat, heroHeight: CGFloat, textTop: CGFloat?) -> some View {
        overlay {
            LinearGradient(stops: HeroVeil.stops(topInset: topInset, heroHeight: heroHeight, textTop: textTop),
                           startPoint: .top, endPoint: .bottom)
        }
        .mask(LinearGradient(stops: [.init(color: .black, location: 0.52), .init(color: .clear, location: 0.9)],
                             startPoint: .top, endPoint: .bottom))
    }
}

/// How much of the page's colour covers a lead's artwork at each height. The text on it has no plate, and a cover can
/// be as dark or as bright as the text: 0.55 keeps `.primary` text above 4.5:1 on either, 0.45 the large title above
/// 3:1. The veil follows the text, which starts much higher at large text sizes, and eases in and out so that a plain
/// cover does not show as a band between two edges.
enum HeroVeil {
    static let space = "hero"
    private static let samples = 32

    static func stops(topInset: CGFloat, heroHeight: CGFloat, textTop: CGFloat?) -> [Gradient.Stop] {
        let total = max(1, topInset + heroHeight)
        let text = topInset + (textTop ?? heroHeight - 140)
        let page = Color(uiColor: .systemBackground)
        return (0...samples).map { index in
            let location = CGFloat(index) / CGFloat(samples)
            return .init(color: page.opacity(opacity(at: location * total, title: topInset, text: text)),
                         location: location)
        }
    }

    /// [title] is the bottom of the navigation bar's large title, [text] the top of the lead's own text.
    static func opacity(at y: CGFloat, title: CGFloat, text: CGFloat) -> CGFloat {
        let overTitle = y <= title ? 0.55 - 0.1 * y / max(title, 1) : 0.45 * (1 - ease((y - title) / 90))
        // Full a little above the text, so the steps between samples stay out of it.
        let overText = 0.55 * ease((y - text + 130) / 112) + 0.15 * ease((y - text) / 80)
        return max(overTitle, overText)
    }

    /// 0 to 1 without a corner at either end.
    private static func ease(_ value: CGFloat) -> CGFloat {
        let x = min(max(value, 0), 1)
        return x * x * (3 - 2 * x)
    }
}

/// The lead's top line: the section and the page position keep the first line; score and year move under it when
/// there is no room for all of them.
struct HeroTopLine<Entry: View, Facts: View, Page: View>: View {
    @ViewBuilder let entry: () -> Entry
    @ViewBuilder let facts: () -> Facts
    @ViewBuilder let page: () -> Page

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                entry()
                facts()
                Spacer(minLength: 0)
                page()
            }
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    entry()
                    Spacer(minLength: 0)
                    page()
                }
                HStack(spacing: 8) { facts() }
            }
            VStack(alignment: .leading, spacing: 4) {
                entry()
                HStack(spacing: 8) {
                    facts()
                    Spacer(minLength: 0)
                    page()
                }
            }
        }
    }
}

/// The lead's title with its button at the right. A long title takes more lines, and since the lead's text sits on its
/// bottom edge they grow up over the artwork; the quote goes when the lead is too low for both. At accessibility sizes
/// the button alone takes most of the width, so it goes under the title.
struct HeroTitleRow<Title: View, Action: View>: View {
    /// Builds the title block, with or without its quote.
    @ViewBuilder let title: (Bool) -> Title
    @ViewBuilder let action: () -> Action
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize.isAccessibilitySize {
            stacked
        } else {
            ViewThatFits(in: .vertical) {
                beside(quote: true)
                beside(quote: false)
            }
        }
    }

    private func beside(quote: Bool) -> some View {
        HStack(alignment: .bottom, spacing: 12) {
            title(quote).frame(maxWidth: .infinity, alignment: .leading)
            action().fixedSize()
        }
    }

    private var stacked: some View {
        VStack(alignment: .leading, spacing: 8) {
            title(false).frame(maxWidth: .infinity, alignment: .leading)
            action()
        }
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
        .fixedSize()
        .compactHitTarget()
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

/// A portrait cover tile with its title over a bottom gradient: the one card of the local page's grids and rows.
struct CoverTile: View {
    let runtime: IosSources
    let content: IosSourceContent
    let identifier: String
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
        let titleBelow = typeSize.isAccessibilitySize
        DetailsZoomLink(scope: identifier, key: ContentMarks.key(content)) {
            SourceDetailsView(runtime: runtime, content: content)
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Color.clear
                    .aspectRatio(2 / 3, contentMode: .fit)
                    .overlay { CoverImage(runtime: runtime, content: content) }
                    .overlay(alignment: .bottomLeading) {
                        if !titleBelow {
                            Text(content.title)
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                                .shadow(color: .black.opacity(0.5), radius: 1, y: 1)
                                .padding(.horizontal, 5)
                                .padding(.top, 18)
                                .padding(.bottom, 5)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(LinearGradient(colors: [.clear, .black.opacity(0.78)],
                                                           startPoint: .top, endPoint: .bottom))
                        }
                    }
                    .clipShape(shape)
                    .overlay { shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5) }
                    .background(shape.fill(.quaternary))
                    .shadow(color: .black.opacity(0.08), radius: 4, y: 2)
                    .coverHover(cornerRadius: AppShape.cover)
                    .detailsZoomSource(cornerRadius: AppShape.cover)
                if titleBelow {
                    Text(content.title)
                        .font(.caption2.weight(.semibold))
                        .lineLimit(3, reservesSpace: true)
                        .multilineTextAlignment(.leading)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(content.title)
        .accessibilityIdentifier(identifier)
    }
}

/// A compact portrait cover tile of “接下来” with an inline title, subtle progress bar, and quick resume button.
struct UpNextCard: View {
    let runtime: IosSources?
    let item: IosUpNextItem
    let resume: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize
    /// The resume button grows with Dynamic Type and stays inside its 44-point touch target.
    @ScaledMetric(relativeTo: .caption2) private var scaledResumeSide: CGFloat = 24
    private var resumeSide: CGFloat { min(scaledResumeSide, 36) }

    private var video: Bool { item.content.mediaKind == "VIDEO" }
    private var showsProgressBar: Bool { item.hasProgress && item.progress > 0 && item.progress < 0.995 }

    var body: some View {
        // At accessibility sizes the title sits under the cover, which the caller then leaves free to set the height.
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                card(titleBelow: true)
                Text(item.content.title)
                    .font(.caption2.weight(.semibold))
                    .lineLimit(3, reservesSpace: true)
                    .accessibilityHidden(true)
            }
        } else {
            card(titleBelow: false)
        }
    }

    private func card(titleBelow: Bool) -> some View {
        let shape = RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
        return ZStack(alignment: .bottomTrailing) {
            DetailsZoomLink(scope: "local.history", key: item.key) {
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
                            NewChapterBadge(item.newChapters).padding(5)
                        }
                    }
                    .overlay(alignment: .bottomLeading) {
                        if !titleBelow {
                            Text(item.content.title)
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                                .shadow(color: .black.opacity(0.55), radius: 1, y: 1)
                                .padding(.leading, 5)
                                .padding(.trailing, resumeSide + 7)
                                .padding(.bottom, showsProgressBar ? 10 : 6)
                        }
                    }
                    .overlay(alignment: .bottom) {
                        if showsProgressBar {
                            CoverProgressBar(progress: item.progress)
                                .padding(.horizontal, 5)
                                .padding(.bottom, 4)
                                .accessibilityHidden(true)
                        }
                    }
                    .clipShape(shape)
                    .background(shape.fill(.quaternary))
                    .contentShape(shape)
                    .detailsZoomSource(cornerRadius: AppShape.cover)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(UpNextText.accessibility(item))
            .accessibilityIdentifier("local.upNext.\(item.content.id)")

            Button(action: resume) {
                Image(systemName: video ? "play.fill" : "book.fill")
                    .font(.system(size: resumeSide * 0.45, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: resumeSide, height: resumeSide)
                    .background(.ultraThinMaterial, in: .circle)
                    .padding(5)
                    // The circle stays in the corner; the touch target reaches 44 points.
                    .frame(width: 44, height: 44, alignment: .bottomTrailing)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(runtime == nil)
            .accessibilityLabel(video ? String(localized: "继续播放：\(item.content.title)")
                                      : String(localized: "继续阅读：\(item.content.title)"))
            .accessibilityIdentifier("local.upNext.resume.\(item.content.id)")
        }
        .shadow(color: .black.opacity(0.08), radius: 4, y: 2)
        .coverHover(cornerRadius: AppShape.cover)
    }
}
