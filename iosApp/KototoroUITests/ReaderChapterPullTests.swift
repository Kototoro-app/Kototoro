import XCTest

final class ReaderChapterPullTests: XCTestCase {
    func testForwardPullReleasesOnlyOnce() {
        var pull = ReaderChapterPull()
        pull.begin(chapterID: "one", atStart: false, atEnd: true, enabled: true)
        pull.update(offset: 460, limit: 400, reversed: false, enabled: true)
        XCTAssertEqual(pull.release(chapterID: "one", enabled: true, extent: 400), .next)
        XCTAssertNil(pull.release(chapterID: "one", enabled: true, extent: 400))
    }

    func testRtlReadingUsesPhysicalOffsetsForBothBoundaries() {
        var pull = ReaderChapterPull()
        pull.begin(chapterID: "one", atStart: false, atEnd: true, enabled: true)
        pull.update(offset: -60, limit: 400, reversed: true, enabled: true)
        XCTAssertEqual(pull.release(chapterID: "one", enabled: true, extent: 400), .next)
        pull.begin(chapterID: "one", atStart: true, atEnd: false, enabled: true)
        pull.update(offset: 460, limit: 400, reversed: true, enabled: true)
        XCTAssertEqual(pull.release(chapterID: "one", enabled: true, extent: 400), .previous)
    }

    func testShortChapterCanPullInEitherDirection() {
        var pull = ReaderChapterPull()
        for offset in [CGFloat(-100), CGFloat(100)] {
            pull.begin(chapterID: "short", atStart: true, atEnd: true, enabled: true)
            pull.update(offset: offset, limit: 0, reversed: false, enabled: true)
            XCTAssertEqual(pull.release(chapterID: "short", enabled: true, extent: 800),
                           offset < 0 ? .previous : .next)
        }
    }

    func testRetractionBeforeReleaseCancelsNavigation() {
        var pull = ReaderChapterPull()
        pull.begin(chapterID: "one", atStart: false, atEnd: true, enabled: true)
        pull.update(offset: 500, limit: 400, reversed: false, enabled: true)
        pull.update(offset: 410, limit: 400, reversed: false, enabled: true)
        XCTAssertNil(pull.release(chapterID: "one", enabled: true, extent: 400))
    }

    func testNormalPagingToTheBoundaryDoesNotCountAsAnotherChapterPull() {
        var pull = ReaderChapterPull()
        pull.begin(chapterID: "one", atStart: false, atEnd: false, enabled: true)
        pull.update(offset: 500, limit: 400, reversed: false, enabled: true)
        XCTAssertNil(pull.release(chapterID: "one", enabled: true, extent: 400))
    }

    func testProgrammaticAndInertialOffsetsCannotStartAPull() {
        var pull = ReaderChapterPull()
        pull.update(offset: 500, limit: 400, reversed: false, enabled: true)
        XCTAssertNil(pull.release(chapterID: "one", enabled: true, extent: 400))
    }

    func testZoomOrLoadingCancelsAnExistingPull() {
        var pull = ReaderChapterPull()
        pull.begin(chapterID: "one", atStart: true, atEnd: true, enabled: true)
        pull.update(offset: -100, limit: 0, reversed: false, enabled: false)
        XCTAssertNil(pull.release(chapterID: "one", enabled: true, extent: 400))
        pull.begin(chapterID: "one", atStart: true, atEnd: true, enabled: false)
        pull.update(offset: 100, limit: 0, reversed: false, enabled: true)
        XCTAssertFalse(pull.isTracking)
    }

    func testChapterReplacementInvalidatesThePull() {
        var pull = ReaderChapterPull()
        pull.begin(chapterID: "old", atStart: false, atEnd: true, enabled: true)
        pull.update(offset: 500, limit: 400, reversed: false, enabled: true)
        XCTAssertNil(pull.release(chapterID: "new", enabled: true, extent: 400))
    }

    func testCustomPagerRequiresActualTravelAtItsFirstOrLastSlot() {
        let threshold = ReaderChapterPull.threshold(extent: 400)
        XCTAssertNil(ReaderChapterPull.resolve(distance: 10, atStart: false, atEnd: true, threshold: threshold))
        XCTAssertEqual(ReaderChapterPull.resolve(distance: 100, atStart: false, atEnd: true, threshold: threshold), .next)
        XCTAssertEqual(ReaderChapterPull.resolve(distance: -100, atStart: true, atEnd: false, threshold: threshold),
                       .previous)
    }

    func testScrubClampsPagesAndDisablesWhenThereIsNothingToScrub() {
        XCTAssertEqual(ReaderScrubPolicy.clamp(-3, pageCount: 8), 0)
        XCTAssertEqual(ReaderScrubPolicy.clamp(3, pageCount: 8), 3)
        XCTAssertEqual(ReaderScrubPolicy.clamp(20, pageCount: 8), 7)
        XCTAssertEqual(ReaderScrubPolicy.clamp(4, pageCount: 0), 0)
        XCTAssertTrue(ReaderScrubPolicy.canScrub(pageCount: 2, isLoading: false))
        XCTAssertFalse(ReaderScrubPolicy.canScrub(pageCount: 1, isLoading: false))
        XCTAssertFalse(ReaderScrubPolicy.canScrub(pageCount: 2, isLoading: true))
    }

    func testScrubCommitsOnlyAChangedPreview() {
        XCTAssertNil(ReaderScrubPolicy.commitTarget(preview: nil, current: 2, pageCount: 8))
        XCTAssertNil(ReaderScrubPolicy.commitTarget(preview: 2, current: 2, pageCount: 8))
        XCTAssertEqual(ReaderScrubPolicy.commitTarget(preview: 5, current: 2, pageCount: 8), 5)
        XCTAssertEqual(ReaderScrubPolicy.commitTarget(preview: 99, current: 2, pageCount: 8), 7)
        XCTAssertEqual(ReaderScrubPolicy.commitTarget(preview: -1, current: 2, pageCount: 8), 0)
    }

    func testHorizontalArrowsFollowTheReadingDirection() {
        func forward(_ key: ReaderKeyboardKey, mode: Int, reversed: Bool = false) -> ReaderKeyboardAction? {
            ReaderKeyboardPolicy.action(for: key, mode: mode, horizontalReversed: reversed)
        }
        // Left-to-right paged, right-to-left paged, both strip directions.
        XCTAssertEqual(forward(.right, mode: 0), .turn(forward: true))
        XCTAssertEqual(forward(.left, mode: 0), .turn(forward: false))
        XCTAssertEqual(forward(.left, mode: 1), .turn(forward: true))
        XCTAssertEqual(forward(.right, mode: 1), .turn(forward: false))
        XCTAssertEqual(forward(.right, mode: 4), .turn(forward: true))
        XCTAssertEqual(forward(.left, mode: 4, reversed: true), .turn(forward: true))
        // The reversal setting only applies to the horizontal strip.
        XCTAssertEqual(forward(.right, mode: 0, reversed: true), .turn(forward: true))
    }

    func testVerticalPageAndSpaceKeysExpressProgressInEveryMode() {
        for mode in 0...4 {
            for key in [ReaderKeyboardKey.down, .pageDown, .space] {
                XCTAssertEqual(ReaderKeyboardPolicy.action(for: key, mode: mode, horizontalReversed: true),
                               .turn(forward: true))
            }
            for key in [ReaderKeyboardKey.up, .pageUp] {
                XCTAssertEqual(ReaderKeyboardPolicy.action(for: key, mode: mode), .turn(forward: false))
            }
        }
    }

    func testKeyboardYieldsToPanelsControlsSystemShortcutsAndRepeats() {
        XCTAssertNil(ReaderKeyboardPolicy.action(for: .space, mode: 0, panelOpen: true))
        XCTAssertNil(ReaderKeyboardPolicy.action(for: .space, mode: 0, controlFocused: true))
        XCTAssertNil(ReaderKeyboardPolicy.action(for: .left, mode: 0, hasModifiers: true))
        XCTAssertNil(ReaderKeyboardPolicy.action(for: .right, mode: 0, isRepeat: true))
        XCTAssertNil(ReaderKeyboardPolicy.action(for: .escape, mode: 0))
        XCTAssertNil(ReaderKeyboardPolicy.action(for: .escape, mode: 0, panelOpen: true, hasModifiers: true))
        XCTAssertEqual(ReaderKeyboardPolicy.action(for: .escape, mode: 0, panelOpen: true, controlFocused: true),
                       .closePanel)
    }

    func testAccessibilityScrollMapsSwipesToReadingProgress() {
        typealias Policy = ReaderAccessibilityScrollPolicy
        XCTAssertEqual(Policy.forward(for: .left, mode: 0), true)
        XCTAssertEqual(Policy.forward(for: .right, mode: 0), false)
        XCTAssertEqual(Policy.forward(for: .left, mode: 1), false)
        XCTAssertEqual(Policy.forward(for: .right, mode: 1), true)
        XCTAssertEqual(Policy.forward(for: .up, mode: 3), true)
        XCTAssertEqual(Policy.forward(for: .down, mode: 3), false)
        XCTAssertNil(Policy.forward(for: .left, mode: 3))
        XCTAssertNil(Policy.forward(for: .up, mode: 4))
        XCTAssertEqual(Policy.forward(for: .right, mode: 4, horizontalReversed: true), true)
        XCTAssertEqual(Policy.forward(for: .next, mode: 4, horizontalReversed: true), true)
        XCTAssertEqual(Policy.forward(for: .previous, mode: 1), false)
    }
}
