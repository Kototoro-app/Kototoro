import XCTest

final class BubbleQATests: XCTestCase {
    func testHoldMagnifiesAndReleaseDismisses() {
        checkTwoBalloons(wide: false)
    }

    func testWiderPageStillMagnifiesAfterMaskPaddingIsRemoved() {
        checkTwoBalloons(wide: true)
    }

    private func checkTwoBalloons(wide: Bool) {
        let app = XCUIApplication()
        if wide { app.launchArguments += ["--wide"] }
        app.launch()
        let image = app.descendants(matching: .any).matching(identifier: "reader.image").firstMatch
        let canvas = image.exists ? image : app.images["reader.image"]
        XCTAssertTrue(canvas.waitForExistence(timeout: 10))
        let point = canvas.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.20))
        let destination = canvas.coordinate(withNormalizedOffset: CGVector(dx: 0.50, dy: 0.71))
        point.press(forDuration: 5, thenDragTo: destination, withVelocity: .slow, thenHoldForDuration: 4)
        let status = app.staticTexts["qa.status"]
        XCTAssertTrue(status.waitForExistence(timeout: 2))
        XCTAssertTrue(status.label.contains("seen=true"), status.label)
        XCTAssertTrue(status.label.contains("hidden=true"), status.label)
        XCTAssertTrue(status.label.contains("geom=true"), "Top-left quadrants and clipped resident tiles must map correctly: \(status.label)")
        let maskCount = status.label.components(separatedBy: "masks=").last?.split(separator: " ").first.flatMap { Int($0) } ?? 0
        XCTAssertGreaterThanOrEqual(maskCount, 2, "Dragging must switch between two detected balloon outlines, not just generic loupe crops: \(status.label)")
    }
}
