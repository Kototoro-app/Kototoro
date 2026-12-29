import SwiftUI

// How a work's states look wherever they appear, so one state never has two looks:
// - new chapters: a red count, as the system badges its tabs. Nothing else on a cover is red.
// - downloaded, finished and adult content: neutral, because nothing is asked of the reader.
// - a score: a star in the colour of its text.
// - reading progress: the accent, on one bar over covers.

/// The number of new chapters, on a cover. The caller spells it out for VoiceOver.
struct NewChapterBadge: View {
    let text: String

    init(text: String) { self.text = text }
    init(_ count: Int32) { text = "\(count)" }

    var body: some View {
        Text(verbatim: text)
            .font(.caption2.weight(.bold).monospacedDigit())
            .foregroundStyle(.white)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(Color.red.opacity(0.92), in: .capsule)
            .shadow(color: .black.opacity(0.22), radius: 2, y: 1)
            // A corner mark, so it stops growing before it covers the artwork.
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
}

/// A small mark on a cover: a glyph on a circle that stays legible over any artwork. Neutral, except for the heart of
/// a favourite.
struct CoverMark: View {
    private let symbol: String
    private let tint: Color
    /// Grows with Dynamic Type, but stays a corner mark that leaves the cover visible.
    @ScaledMetric(relativeTo: .caption2) private var side: CGFloat = 20

    /// The backing of everything on a cover that has no colour of its own, scores included.
    static let neutral = Color.black.opacity(0.66)

    init(symbol: String, tint: Color = CoverMark.neutral) {
        self.symbol = symbol
        self.tint = tint
    }

    var body: some View {
        let side = min(self.side, 28)
        Image(systemName: symbol)
            .font(.system(size: side / 2, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: side, height: side)
            .background(tint, in: .circle)
            // A dark circle alone disappears in busy or dark artwork; the ring keeps its edge.
            .overlay { Circle().strokeBorder(.white.opacity(0.85), lineWidth: 1) }
            .shadow(color: .black.opacity(0.22), radius: 2, y: 1)
    }
}

/// Marks adult content as a rating, like the App Store's age label: a neutral outline rather than a warning colour.
/// Over artwork the outline sits on the covers' neutral backing.
struct AdultBadge: View {
    var onCover = false

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: AppShape.mark, style: .continuous)
        Text(verbatim: "18+")
            .font(.caption2.weight(.semibold))
            .foregroundStyle(onCover ? AnyShapeStyle(Color.white) : AnyShapeStyle(.secondary))
            .padding(.horizontal, 4).padding(.vertical, 1)
            .background { if onCover { shape.fill(CoverMark.neutral) } }
            .overlay {
                shape.strokeBorder(onCover ? AnyShapeStyle(Color.white.opacity(0.7)) : AnyShapeStyle(.secondary),
                                   lineWidth: 1)
            }
            .accessibilityLabel("成人内容")
    }
}

/// A star hugging its score, in the colour of the text around it; `Label` puts a wide gap between icon and title,
/// which reads as two separate items.
struct StarScore: View {
    let value: String
    var spacing: CGFloat = 3
    var body: some View {
        HStack(spacing: spacing) {
            Image(systemName: "star.fill").imageScale(.small)
            Text(verbatim: value).monospacedDigit()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("评分 \(value)")
    }
}

/// How far a work has been read, along the bottom of its cover.
struct CoverProgressBar: View {
    let progress: Float
    var body: some View {
        ProgressView(value: Double(min(max(progress, 0), 1)))
            .progressViewStyle(CoverProgressStyle())
            .frame(height: 3)
    }
}

/// A thin capsule over artwork: the system linear style offers neither this height nor a light track.
private struct CoverProgressStyle: ProgressViewStyle {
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
