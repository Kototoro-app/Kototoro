import XCTest

final class RepositoryManagementTests: XCTestCase {
    /// serve-repository-fixture.py's adult-free 24-entry catalog for the scrolling regressions.
    private static let scrollRepository = "http://127.0.0.1:8766/ui/scroll/repo.json"
    /// The address a saved repository is listed under: saving strips the `/repo.json` index suffix, so the
    /// `repository.row.<KIND>.<url>` identifiers use this base address rather than the imported one.
    private static let scrollRepositoryBaseURL = "http://127.0.0.1:8766/ui/scroll"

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

    /// Every management list is long enough to scroll: pulling down reveals its search drawer, scrolling up
    /// tucks the drawer away again, and pulling down brings it back with the active tab's own prompt.
    @MainActor
    func testManagementSearchDrawerRevealsAndHidesOnEveryTab() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start iosApp/Scripts/serve-cms-fixture.py first")
        }
        let repositoryFixture = URLRequest(url: URL(string: Self.scrollRepository)!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: repositoryFixture)) != nil else {
            throw XCTSkip("Start iosApp/Scripts/serve-repository-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        // isolated() keeps the simulator's saved defaults: pin every list filter to its unfiltered value so a
        // filter left behind by another run cannot shorten the lists. Adult entries stay hidden (the default);
        // the scroll catalog has none.
        app.launchArguments += ["-extensions.filter.scope", "all", "-extensions.filter.ecosystem", "",
                                "-extensions.filter.languages", "<>", "-sources.showAdult", "NO"]
        app.launch()
        // 256 CMS sites make both 来源 and 仓库 longer than one screen.
        importVideoSite(app, url: "http://127.0.0.1:8765/recommendation-sites.json", title: nil)
        app.openSourceCatalog()
        let entry = app.buttons["sources.repositories"]
        XCTAssertTrue(entry.waitForExistence(timeout: 30), app.debugDescription)
        entry.tap()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        // The 24-entry, adult-free scroll catalog in three ecosystems gives 扩展 72 rows, longer than any screen.
        let kinds = [("Mihon", "MIHON"), ("Tsundoku", "TSUNDOKU"), ("Aniyomi", "ANIYOMI")]
        for (title, kind) in kinds {
            addRepository(in: app, address: Self.scrollRepository, kind: title, expectedKind: kind)
        }
        // Each import is saved under the ecosystem that was picked, not an automatically detected one.
        app.openManagementTab("仓库")
        for (_, kind) in kinds {
            let row = app.buttons["repository.row.\(kind).\(Self.scrollRepositoryBaseURL)"]
            // Repositories kept from earlier runs on a reused simulator may push this row below the fold.
            for _ in 0..<8 where !row.exists { app.windows.firstMatch.swipeUp() }
            XCTAssertTrue(row.waitForExistence(timeout: 10), "\(kind) repository missing: \(app.debugDescription)")
        }
        assertUnfilteredExtensions(in: app, kinds: kinds.map(\.1))
        verifySearchDrawer(on: "扩展", rows: ["extension.row."], in: app)
        verifySearchDrawer(on: "来源", rows: ["source.toggle.", "source.site.toggle."], in: app)
        verifySearchDrawer(on: "仓库", rows: ["repository.row.", "site."], in: app)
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

    /// The 扩展 tab opens on 全部 status, every type and every language, without adult entries, and lists the
    /// scroll catalog's first package in each imported ecosystem.
    @MainActor
    private func assertUnfilteredExtensions(in app: XCUIApplication, kinds: [String]) {
        app.openManagementTab("扩展")
        let scope = app.segmentedControls["extension.scope"]
        XCTAssertTrue(scope.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(scope.buttons["全部"].isSelected, "Extension status should be 全部: \(app.debugDescription)")
        XCTAssertFalse(app.buttons["extension.ecosystem.clear"].exists,
                       "A saved ecosystem filter is still active: \(app.debugDescription)")
        let filters = app.buttons["extension.filters"]
        XCTAssertTrue(filters.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertTrue(filters.label.contains("全部类型") && !filters.label.contains("含成人"),
                      "Type filter should be 全部类型 without adult entries: \(filters.label)")
        let language = app.descendants(matching: .any)["extension.language"].firstMatch
        XCTAssertTrue(language.waitForExistence(timeout: 5), app.debugDescription)
        // Whether the `<>` launch argument really clears a saved language set is unproven on device, so any
        // language filter still showing is cleared through the menu's own 全部语言 item.
        if !language.label.contains("全部语言") {
            language.tap()
            let all = app.buttons["extension.language.all"]
            XCTAssertTrue(all.waitForExistence(timeout: 5), "全部语言 item missing: \(app.debugDescription)")
            all.tap()
            // The menu keeps itself open after a choice (menuActionDismissBehavior(.disabled)): tap outside it.
            if all.exists {
                app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.04)).tap()
            }
            let cleared = NSPredicate(format: "label CONTAINS %@", "全部语言")
            let wait = XCTNSPredicateExpectation(predicate: cleared, object: language)
            XCTAssertEqual(XCTWaiter().wait(for: [wait], timeout: 5), .completed,
                           "Language filter did not return to 全部语言: \(language.label)")
        }
        XCTAssertTrue(language.label.contains("全部语言"), "Language filter should be 全部语言: \(language.label)")
        XCTAssertFalse(app.buttons["extension.language.reset"].exists,
                       "A saved language filter is still active: \(app.debugDescription)")
        for kind in kinds {
            let row = app.descendants(matching: .any)["extension.row.\(kind):fixture.scroll.e00"]
            for _ in 0..<12 where !row.exists { app.windows.firstMatch.swipeUp() }
            XCTAssertTrue(row.waitForExistence(timeout: 5), "\(kind) catalog rows missing: \(app.debugDescription)")
        }
    }

    /// Opens [title], checks its list really is longer than the screen (rows whose identifiers start with one of
    /// [rows]), then covers hide → reveal → hide of the search drawer, even when the page opens with the field
    /// already showing. The top and scrolled states are attached as a pair for checking the bar's scroll edge.
    @MainActor
    private func verifySearchDrawer(on title: String, rows: [String], in app: XCUIApplication) {
        app.openManagementTab(title)
        let prompt = switch title {
        case "扩展": "搜索扩展、来源或语言"
        case "来源": "搜索来源"
        default: "搜索仓库"
        }
        let search = app.searchFields[prompt]
        let area = app.windows.firstMatch
        func visible() -> Bool { search.exists && search.isHittable }
        func pullDown() {
            area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.42))
                .press(forDuration: 0.05,
                       thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.82)))
        }
        func pushUp() {
            area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.78))
                .press(forDuration: 0.05,
                       thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)))
        }
        func reveal(_ message: String) {
            for _ in 0..<6 where !visible() {
                pullDown()
                _ = waitForSearch(search, visible: true, timeout: 2)
            }
            XCTAssertTrue(waitForSearch(search, visible: true), "\(message) (\(title)): \(app.debugDescription)")
        }
        func hide(_ message: String) {
            for _ in 0..<6 where visible() {
                pushUp()
                _ = waitForSearch(search, visible: false, timeout: 2)
            }
            XCTAssertTrue(waitForSearch(search, visible: false), "\(message) (\(title)): \(app.debugDescription)")
        }
        let matching = app.descendants(matching: .any).matching(NSCompoundPredicate(orPredicateWithSubpredicates:
            rows.map { NSPredicate(format: "identifier BEGINSWITH %@", $0) }))
        func visibleRows() -> [String] {
            matching.allElementsBoundByIndex.filter { $0.exists && $0.isHittable }.map(\.identifier)
        }

        reveal("Pull down should reveal the search")
        // Back at the top of the list (pull down until the first rows stop changing); 扩展 may have been
        // scrolled deep while checking each ecosystem's rows.
        var top = visibleRows()
        for _ in 0..<30 {
            pullDown()
            let now = visibleRows()
            if now == top { break }
            top = now
        }
        XCTAssertGreaterThanOrEqual(top.count, 3, "\(title) shows too few rows: \(app.debugDescription)")
        attach(app, "Management search drawer · \(title) · top")
        hide("Swiping up should tuck the search away")
        attach(app, "Management search drawer · \(title) · scrolled")
        // The list moved: the first row on screen at the top is gone, so the page is longer than one screen.
        let scrolled = visibleRows()
        XCTAssertFalse(scrolled.isEmpty, "\(title) rows vanished after scrolling: \(app.debugDescription)")
        XCTAssertNotEqual(scrolled.first, top.first,
                          "\(title) list did not scroll; it may be shorter than the screen: \(app.debugDescription)")
        reveal("Pulling down again should bring the search back")
        hide("Swiping up again should tuck the search away")
        reveal("Pull down should restore the search for the next tab")
    }

    @MainActor
    private func attach(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    @MainActor
    private func addRepository(in app: XCUIApplication, address: String, kind: String, expectedKind: String) {
        let actions = app.buttons["repository.actions"]
        XCTAssertTrue(actions.waitForExistence(timeout: 15), "\(kind): \(app.debugDescription)")
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: actions)
        XCTAssertEqual(XCTWaiter().wait(for: [enabled], timeout: 30), .completed, "\(kind): \(app.debugDescription)")
        actions.tap()
        app.buttons["repository.add"].tap()
        let field = app.textFields["repository.address"]
        XCTAssertTrue(field.waitForExistence(timeout: 10), "\(kind): \(app.debugDescription)")
        let picker = app.buttons["repository.kind"]
        XCTAssertTrue(picker.waitForExistence(timeout: 5), "\(kind): \(app.debugDescription)")
        picker.tap()
        let option = app.buttons[kind].firstMatch
        XCTAssertTrue(option.waitForExistence(timeout: 5), "\(kind): \(app.debugDescription)")
        option.tap()
        field.tap()
        field.typeText(address)
        let importButton = app.buttons["repository.import"]
        importButton.tap()
        if !field.waitForNonExistence(timeout: 3), importButton.exists, importButton.isEnabled {
            importButton.tap()
        }
        XCTAssertTrue(field.waitForNonExistence(timeout: 30), "\(kind) import did not finish: \(app.debugDescription)")
        let status = app.staticTexts["repository.status"]
        XCTAssertTrue(status.waitForExistence(timeout: 10), "\(expectedKind): \(app.debugDescription)")
        // The catalog was read in full: the status names the scroll catalog's 24 entries.
        XCTAssertTrue(status.label.contains("已添加") && status.label.contains("共 24 个扩展"),
                      "\(expectedKind): \(status.label)")
    }

    /// Waits until the field's visibility is [visible] and stays so for 0.6 s, letting a scroll settle; false if it
    /// does not hold that long before [timeout].
    @MainActor
    private func waitForSearch(_ search: XCUIElement, visible: Bool, timeout: TimeInterval = 4) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        var since: Date?
        while Date() < deadline {
            if (search.exists && search.isHittable) == visible {
                if let since, Date().timeIntervalSince(since) >= 0.6 { return true }
                since = since ?? Date()
            } else {
                since = nil
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        // Timing out means the visibility never held for the full settle window: not a success.
        return false
    }
}
