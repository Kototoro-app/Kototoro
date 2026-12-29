import SwiftUI

// The sizes every page shares, so a cover, a card or a gap looks the same wherever it appears. Buttons are capsules or
// circles and need no radius; icon plates keep a radius in proportion to their size.

/// Corner radii, from the smallest shape to the largest.
enum AppShape {
    /// Labels on a cover and covers too small for a real corner, up to 24 points wide.
    static let mark: CGFloat = 4
    /// Covers beside text in rows.
    static let thumbnail: CGFloat = 6
    /// Covers in grids and shelves, and highlights or boxes inside a card.
    static let cover: CGFloat = 10
    /// Cards on the page. With 12 points of padding, a shape of `cover` inside one is concentric with it.
    static let card: CGFloat = 22
    /// Glass panels over a reader.
    static let panel: CGFloat = 28
}

/// Distances between things on a page. Gaps inside a control or a row stay with that view.
enum AppSpacing {
    /// Between a heading and what it introduces, and between covers of a dense grid.
    static let group: CGFloat = 8
    /// Between cards or covers of one section.
    static let item: CGFloat = 12
    /// From the edge of the page to its content.
    static let page: CGFloat = 16
    /// Between the sections of a page.
    static let section: CGFloat = 24
}

extension Font {
    /// The heading of a section on a page outside a list.
    static var sectionTitle: Font { .title3.weight(.semibold) }
}
