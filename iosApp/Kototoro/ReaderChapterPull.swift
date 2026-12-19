import Foundation

/// A chapter pull belongs to one user interaction, starting at a chapter boundary.
/// Inertial/programmatic scrolling never starts an interaction and cannot dispatch navigation.
struct ReaderChapterPull: Equatable {
    enum Direction { case previous, next }

    private var chapterID: String?
    private var atStart = false
    private var atEnd = false
    private(set) var distance: CGFloat = 0

    var isTracking: Bool { chapterID != nil }
    var direction: Direction? { Self.resolve(distance: distance, atStart: atStart, atEnd: atEnd, threshold: 0.1) }

    mutating func begin(chapterID: String, atStart: Bool, atEnd: Bool, enabled: Bool) {
        self = ReaderChapterPull()
        guard enabled else { return }
        self.chapterID = chapterID
        self.atStart = atStart
        self.atEnd = atEnd
    }

    mutating func update(offset: CGFloat, limit: CGFloat, reversed: Bool, enabled: Bool) {
        guard isTracking else { return }
        guard enabled, offset.isFinite, limit.isFinite else { distance = 0; return }
        let end = max(0, limit)
        let outside = offset < 0 ? offset : offset > end ? offset - end : 0
        let value = reversed ? -outside : outside
        distance = Self.resolve(distance: value, atStart: atStart, atEnd: atEnd, threshold: 0.1) == nil ? 0 : value
    }

    mutating func release(chapterID: String, enabled: Bool, extent: CGFloat) -> Direction? {
        defer { self = ReaderChapterPull() }
        guard self.chapterID == chapterID, enabled else { return nil }
        return Self.resolve(distance: distance, atStart: atStart, atEnd: atEnd, threshold: Self.threshold(extent: extent))
    }

    static func threshold(extent: CGFloat) -> CGFloat { max(40, min(80, extent * 0.08)) }

    static func resolve(distance: CGFloat, atStart: Bool, atEnd: Bool, threshold: CGFloat) -> Direction? {
        guard distance.isFinite, abs(distance) >= threshold else { return nil }
        if distance < 0 && atStart { return .previous }
        if distance > 0 && atEnd { return .next }
        return nil
    }
}

/// Pure decisions for the paged progress slider: dragging previews locally and commits only a changed destination.
struct ReaderScrubPolicy {
    static func clamp(_ page: Int, pageCount: Int) -> Int {
        min(max(page, 0), max(0, pageCount - 1))
    }

    static func canScrub(pageCount: Int, isLoading: Bool) -> Bool {
        pageCount > 1 && !isLoading
    }

    static func commitTarget(preview: Int?, current: Int, pageCount: Int) -> Int? {
        guard let preview else { return nil }
        let target = clamp(preview, pageCount: pageCount)
        return target == current ? nil : target
    }
}

/// Hardware keys the reader understands, independent of SwiftUI's keyboard types so the rules stay pure.
enum ReaderKeyboardKey: Equatable {
    case left, right, up, down, pageUp, pageDown, space, escape
}

/// The same forward/backward intent as a tap, resolved before it reaches `turn(forward:size:)`.
enum ReaderKeyboardAction: Equatable {
    case turn(forward: Bool)
    case closePanel
}

/// Keyboard priority and direction rules. Physical left/right follow the reading direction (`readsRightToLeft`);
/// vertical, page and space keys express reading progress directly. Focused controls and system shortcuts win,
/// repeats are ignored (one press turns one page), and Escape only closes an open panel.
enum ReaderKeyboardPolicy {
    static func readsRightToLeft(mode: Int, horizontalReversed: Bool) -> Bool {
        mode == 1 || (mode == 4 && horizontalReversed)
    }

    static func action(for key: ReaderKeyboardKey, mode: Int, horizontalReversed: Bool = false,
                       panelOpen: Bool = false, hasModifiers: Bool = false,
                       controlFocused: Bool = false, isRepeat: Bool = false) -> ReaderKeyboardAction? {
        guard !hasModifiers, !isRepeat else { return nil }
        if key == .escape { return panelOpen ? .closePanel : nil }
        guard !panelOpen, !controlFocused else { return nil }
        switch key {
        case .left:
            return .turn(forward: readsRightToLeft(mode: mode, horizontalReversed: horizontalReversed))
        case .right:
            return .turn(forward: !readsRightToLeft(mode: mode, horizontalReversed: horizontalReversed))
        case .up:
            return .turn(forward: false)
        case .down, .pageDown, .space:
            return .turn(forward: true)
        case .pageUp:
            return .turn(forward: false)
        case .escape:
            return nil
        }
    }
}

/// VoiceOver's scroll gestures, independent of UIKit's `UIAccessibilityScrollDirection`.
enum ReaderScrollGesture: Equatable {
    case left, right, up, down, next, previous
}

/// Which way a VoiceOver scroll reads. A swipe names the way the content moves, the opposite of an arrow key: swiping
/// left brings the next page in left-to-right reading. Continuous modes leave the cross axis to the native scroll view
/// (panning a zoomed strip); vertical ones also never turn on a horizontal swipe.
enum ReaderAccessibilityScrollPolicy {
    static func forward(for gesture: ReaderScrollGesture, mode: Int, horizontalReversed: Bool = false) -> Bool? {
        let rightToLeft = ReaderKeyboardPolicy.readsRightToLeft(mode: mode, horizontalReversed: horizontalReversed)
        switch gesture {
        case .next: return true
        case .previous: return false
        case .left: return mode == 2 || mode == 3 ? nil : !rightToLeft
        case .right: return mode == 2 || mode == 3 ? nil : rightToLeft
        case .up: return mode == 4 ? nil : true
        case .down: return mode == 4 ? nil : false
        }
    }
}
