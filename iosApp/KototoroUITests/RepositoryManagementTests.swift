import XCTest

final class RepositoryManagementTests: XCTestCase {
    /// The ordinary entries (内容源 toolbar, Settings) open one page whose native segmented control swaps the
    /// three lists in place: repeated switching never pushes a screen, and one back leaves the page.
    @MainActor
    func testManagementTabsSwitchInPlaceAndOneBackReturns() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let entry = app.buttons["sources.repositories"]
        XCTAssertTrue(entry.waitForExistence(timeout: 30))
        entry.tap()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        // An ordinary entry opens the extensions list, with its 全部 / 已安装 / 更新 filter next to it.
        XCTAssertTrue(tabs.buttons["扩展"].isSelected)
        XCTAssertTrue(app.segmentedControls["extension.scope"].waitForExistence(timeout: 15), app.debugDescription)
        for (title, filter) in [("来源", "source.scope"), ("仓库", nil), ("扩展", "extension.scope"),
                                ("仓库", nil), ("来源", "source.scope"), ("扩展", "extension.scope")] {
            tabs.buttons[title].tap()
            XCTAssertTrue(tabs.buttons[title].isSelected, "\(title): \(app.debugDescription)")
            if let filter {
                let scope = app.segmentedControls[filter]
                XCTAssertTrue(scope.waitForExistence(timeout: 10), "\(title): \(app.debugDescription)")
                let language = app.descendants(matching: .any)["extension.language"].firstMatch
                XCTAssertTrue(language.waitForExistence(timeout: 5), app.debugDescription)
                XCTAssertGreaterThan(language.frame.minX, scope.frame.minX + 4, "Leave the rounded list edge clear")
                XCTAssertGreaterThan(language.frame.width, language.frame.height, "Keep the language label horizontal")
                if title == "来源" {
                    let screenshot = XCTAttachment(screenshot: app.screenshot())
                    screenshot.name = "Sources with language capsule"
                    screenshot.lifetime = .keepAlways
                    add(screenshot)
                }
            }
            // Switching lists never leaves the page: its own navigation bar stays on screen.
            XCTAssertTrue(app.navigationBars["仓库与扩展"].exists, app.debugDescription)
        }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Management tabs"
        shot.lifetime = .keepAlways
        add(shot)
        // One back returns to 内容源; the page opens again on 扩展.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForExistence(timeout: 10), app.debugDescription)
        entry.tap()
        XCTAssertTrue(tabs.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(tabs.buttons["扩展"].isSelected)
    }

    @MainActor
    func testManagementPagesSwipeInExistingTabOrder() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let entry = app.buttons["sources.repositories"]
        XCTAssertTrue(entry.waitForExistence(timeout: 30))
        entry.tap()

        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(tabs.buttons["扩展"].isSelected)
        let area = app.windows.firstMatch
        func swipe(from start: CGFloat, to end: CGFloat, selects title: String) {
            area.coordinate(withNormalizedOffset: CGVector(dx: start, dy: 0.58))
                .press(forDuration: 0.04,
                       thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: end, dy: 0.58)))
            expectation(for: NSPredicate(format: "selected == true"), evaluatedWith: tabs.buttons[title])
            waitForExpectations(timeout: 8)
            XCTAssertTrue(app.navigationBars["仓库与扩展"].exists, app.debugDescription)
        }
        swipe(from: 0.84, to: 0.15, selects: "来源")
        XCTAssertTrue(app.segmentedControls["source.scope"].waitForExistence(timeout: 5))
        swipe(from: 0.84, to: 0.15, selects: "仓库")
        swipe(from: 0.16, to: 0.85, selects: "来源")
        swipe(from: 0.16, to: 0.85, selects: "扩展")
        XCTAssertTrue(app.segmentedControls["extension.scope"].waitForExistence(timeout: 5))
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForExistence(timeout: 10))
    }

    @MainActor
    func testManagementTabsKeepTheActiveSearchQuery() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let entry = app.buttons["sources.repositories"]
        XCTAssertTrue(entry.waitForExistence(timeout: 30), app.debugDescription)
        entry.tap()

        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(tabs.buttons["扩展"].isSelected)
        let query = "MangaDex"
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText(query)

        for title in ["来源", "仓库", "扩展"] {
            tabs.buttons[title].tap()
            XCTAssertTrue(tabs.buttons[title].isSelected, app.debugDescription)
            let matchingSearch = app.searchFields.matching(NSPredicate(format: "value == %@", query)).firstMatch
            XCTAssertTrue(matchingSearch.waitForExistence(timeout: 5),
                          "Switching to \(title) must preserve the search text")
        }
    }

    @MainActor
    func testSourceGroupCollapsesAndRestoresWithoutChangingSwitch() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let entry = app.buttons["sources.repositories"]
        XCTAssertTrue(entry.waitForExistence(timeout: 30))
        entry.tap()
        app.openManagementTab("来源")
        let first = app.switches.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.toggle.")).firstMatch
        guard first.waitForExistence(timeout: 15) else { throw XCTSkip("Requires an installed visible source") }
        let row = app.switches[first.identifier]
        let value = row.value as? String
        let header = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.disclosure.")).firstMatch
        XCTAssertTrue(header.waitForExistence(timeout: 5), app.debugDescription)
        let disclosure = app.buttons[header.identifier]
        disclosure.tap()
        XCTAssertTrue(row.waitForNonExistence(timeout: 5), app.debugDescription)
        app.openManagementTab("扩展")
        app.openManagementTab("来源")
        XCTAssertFalse(row.exists)
        disclosure.tap()
        XCTAssertTrue(row.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertEqual(row.value as? String, value)
    }

    /// A special entry keeps its own destination: the 内容源 footer opens the 来源 list directly.
    @MainActor
    func testSourceManagementEntryOpensTheSourceTab() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let manage = app.buttons["sources.manage"]
        for _ in 0..<8 where !manage.exists { app.swipeUp() }
        guard manage.waitForExistence(timeout: 10) else {
            throw XCTSkip("The fixture profile has every source enabled, so the 内容源 footer is absent")
        }
        manage.tap()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(tabs.buttons["来源"].isSelected, app.debugDescription)
        XCTAssertTrue(app.segmentedControls["source.scope"].waitForExistence(timeout: 10), app.debugDescription)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForExistence(timeout: 10), app.debugDescription)
    }

    /// The add-repository link is another entry into the same page; it keeps its 完成 control and the
    /// extensions list, so the flattened page did not change the link's route.
    @MainActor
    func testIncomingRepositoryLinkOpensTheSamePage() {
        let app = XCUIApplication.isolated()
        app.launch()
        let address = "not-a-repository".addingPercentEncoding(withAllowedCharacters: .alphanumerics)!
        app.open(URL(string: "kototoro://add-repo?url=\(address)&kind=MIHON")!)
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 30), app.debugDescription)
        XCTAssertTrue(tabs.buttons["扩展"].isSelected)
        XCTAssertTrue(app.buttons["完成"].waitForExistence(timeout: 10), app.debugDescription)
        app.buttons["完成"].tap()
        XCTAssertTrue(tabs.waitForNonExistence(timeout: 10))
    }

    @MainActor
    func testAutomaticCMSRecognitionWaitsForConfirmation() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.buttons["sources.repositories"].tap()
        let actions = app.buttons["repository.actions"]
        XCTAssertTrue(actions.waitForExistence(timeout: 15), app.debugDescription)
        actions.tap()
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
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.buttons["sources.repositories"].tap()
        app.buttons["repository.actions"].tap()
        app.buttons["repository.add"].tap()
        let address = app.textFields["repository.address"]
        XCTAssertTrue(address.waitForExistence(timeout: 15))
        address.tap()
        address.typeText("not-a-repository")
        app.buttons["repository.import"].tap()
        XCTAssertTrue(app.descendants(matching: .any)["repository.error"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["稍后"].exists)
        app.buttons["取消"].tap()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15))
        app.openManagementTab("仓库")
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10))
    }
}
