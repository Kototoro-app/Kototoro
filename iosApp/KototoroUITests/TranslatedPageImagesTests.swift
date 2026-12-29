import UIKit
import XCTest

final class TranslatedPageImagesTests: XCTestCase {
    /// Reading on holds the pages around the screen and no more, and a page that comes back can be shown again.
    func testReadingOnHoldsOnlyTheDecodedPages() {
        var images = TranslatedPageImages()
        let window = 6
        for page in 0..<200 {
            images.add(UIImage(), for: "\(page)")
            XCTAssertTrue(images.show(UIImage(), for: "\(page)"))
            _ = images.keep(only: Set((max(0, page - window + 1)...page).map(String.init)))
            XCTAssertLessThanOrEqual(images.sources.count, window)
            XCTAssertLessThanOrEqual(images.rendered.count, window)
        }
        XCTAssertNil(images.rendered["0"])
        images.add(UIImage(), for: "0")
        XCTAssertTrue(images.show(UIImage(), for: "0"))
        XCTAssertNotNil(images.rendered["0"])
    }

    func testACopyOfAPageThatWasLeftIsNotHeld() {
        var images = TranslatedPageImages()
        images.add(UIImage(), for: "a")
        XCTAssertTrue(images.keep(only: []))
        XCTAssertFalse(images.keep(only: []))
        XCTAssertFalse(images.show(UIImage(), for: "a"))
        XCTAssertTrue(images.sources.isEmpty && images.rendered.isEmpty)
    }
}
