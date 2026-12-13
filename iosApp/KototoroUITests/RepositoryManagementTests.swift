import XCTest

final class RepositoryManagementTests: XCTestCase {
    @MainActor
    func testMarketHasDirectManagementAndPreservesSearchOnReturn() {
        let app = XCUIApplication()
        app.launch()
        app.openSourceCatalog()
        let market = app.buttons["sources.repositories"]
        XCTAssertTrue(market.waitForExistence(timeout: 30))
        market.tap()
        let search = app.descendants(matching: .any)["market.search"]
        XCTAssertTrue(search.waitForExistence(timeout: 15))
        search.tap()
        search.typeText("Komiic\n")
        XCTAssertFalse(app.segmentedControls["repository.tabs"].exists)
        app.openPluginManagement()
        let close = app.buttons["market.management.close"]
        XCTAssertTrue(close.waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["repository.add"].exists)
        XCTAssertTrue(app.buttons["repository.importFile"].exists)
        XCTAssertFalse(app.buttons["market.installedSources"].exists)
        close.tap()
        XCTAssertTrue(search.waitForExistence(timeout: 15))
        XCTAssertEqual(search.value as? String, "Komiic")
    }

    @MainActor
    func testAutomaticCMSRecognitionWaitsForConfirmation() {
        let app = XCUIApplication()
        app.launch()
        app.openSourceCatalog()
        app.buttons["sources.repositories"].tap()
        app.openPluginManagement()
        app.buttons["repository.add"].tap()
        let address = app.textFields["repository.address"]
        let title = app.textFields["repository.title"]
        XCTAssertTrue(address.waitForExistence(timeout: 15))
        XCTAssertFalse(title.exists)
        let url = "https://example.org/api.php/provide/vod/"
        address.tap()
        address.typeText(url)
        app.buttons["repository.import"].tap()
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        XCTAssertEqual(address.value as? String, url)
        XCTAssertTrue(app.buttons["repository.import"].isEnabled)
        XCTAssertFalse(app.descendants(matching: .any)["repository.error"].exists)
    }

    @MainActor
    func testRepositoryImportRejectsMalformedAddressAndKeepsManagementOpen() {
        let app = XCUIApplication()
        app.launch()
        app.openSourceCatalog()
        app.buttons["sources.repositories"].tap()
        app.openPluginManagement()
        app.buttons["repository.add"].tap()
        let address = app.textFields["repository.address"]
        XCTAssertTrue(address.waitForExistence(timeout: 15))
        address.tap()
        address.typeText("not-a-repository")
        app.buttons["repository.import"].tap()
        XCTAssertTrue(app.descendants(matching: .any)["repository.error"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["稍后"].exists)
        app.buttons["取消"].tap()
        XCTAssertTrue(app.buttons["market.management.close"].waitForExistence(timeout: 15))
        app.openPluginRepositories()
        XCTAssertTrue(app.navigationBars["仓库管理"].waitForExistence(timeout: 10))
    }
}
