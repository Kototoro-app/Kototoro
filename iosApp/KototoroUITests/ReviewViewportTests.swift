import XCTest

final class ReviewViewportTests: XCTestCase {
    private let bounds = CGRect(x: 0, y: 0, width: 300, height: 600)

    func testStripKeepsOnlyFullyVisibleLettering() throws {
        let area = try XCTUnwrap(ReviewViewport.imageRect(
            size: CGSize(width: 600, height: 1200), scale: 1, segment: 0, bounds: bounds,
            visible: CGRect(x: 0, y: 200, width: 300, height: 250)))
        XCTAssertTrue(area.contains(CGRect(x: 20, y: 400, width: 45, height: 40)))
        XCTAssertFalse(area.contains(CGRect(x: 20, y: 380, width: 45, height: 40)))
        XCTAssertFalse(area.contains(CGRect(x: 20, y: 900, width: 45, height: 40)))
    }

    func testSpreadClipsLetterboxAndOffscreenPage() {
        let size = CGSize(width: 600, height: 800)
        XCTAssertEqual(ReviewViewport.imageRect(size: size, scale: 1, segment: 0, bounds: bounds, visible: bounds),
                       CGRect(origin: .zero, size: size))
        for clip in [CGRect(x: 0, y: 0, width: 300, height: 80), bounds.offsetBy(dx: 310, dy: 0), .null] {
            XCTAssertNil(ReviewViewport.imageRect(size: size, scale: 1, segment: 0, bounds: bounds, visible: clip))
        }
    }

    func testSplitDoesNotIncludeOppositeHalfOrOddMiddlePixel() {
        let size = CGSize(width: 600.5, height: 600)
        XCTAssertEqual(ReviewViewport.imageRect(size: size, scale: 2, segment: 1, bounds: bounds, visible: bounds),
                       bounds)
        XCTAssertEqual(ReviewViewport.imageRect(size: size, scale: 2, segment: 2, bounds: bounds, visible: bounds),
                       bounds.offsetBy(dx: 300.5, dy: 0))
    }
}
