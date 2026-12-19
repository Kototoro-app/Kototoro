import XCTest

final class BatchSelectionTests: XCTestCase {
    func testSelectingSearchResultsPreservesChoicesOutsideTheFilter() {
        XCTAssertEqual(BatchSelection.toggling(visible: ["visible-a", "visible-b"], in: ["hidden", "visible-a"]),
                       ["hidden", "visible-a", "visible-b"])
    }

    func testDeselectingSearchResultsLeavesHiddenChoicesSelected() {
        XCTAssertEqual(BatchSelection.toggling(visible: ["visible-a", "visible-b"],
                                             in: ["hidden", "visible-a", "visible-b"]), ["hidden"])
    }

    func testEmptySearchResultsNeverSelectOrClearHiddenWorks() {
        XCTAssertEqual(BatchSelection.toggling(visible: [], in: ["hidden"]), ["hidden"])
        XCTAssertEqual(BatchSelection.toggling(visible: [], in: []), [])
    }

    func testSelectAllOnlyAddsVisibleWorksAndKeepsHiddenChoices() {
        let selected = BatchSelection.toggling(visible: ["visible-a", "visible-b"],
                                               in: ["other-page", "hidden"])
        XCTAssertEqual(selected, ["visible-a", "visible-b", "other-page", "hidden"])
        XCTAssertFalse(selected.contains("unshown-hidden"))
        let summary = LibrarySelectionScope.summary(visible: ["visible-a", "visible-b"],
                                                    selected: selected, key: { $0 })
        XCTAssertEqual(summary.selected, 2)
        XCTAssertEqual(summary.other, 2)
    }

}
