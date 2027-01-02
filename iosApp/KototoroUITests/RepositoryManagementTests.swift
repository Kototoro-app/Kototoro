import XCTest

final class RepositoryManagementTests: XCTestCase {
    /// serve-repository-fixture.py's adult-free 24-entry catalog for the scrolling regressions.
    private static let scrollRepository = "http://127.0.0.1:8766/ui/scroll/repo.json"
    /// The address a saved repository is listed under: saving strips the `/repo.json` index suffix, so the
    /// `repository.row.<KIND>.<url>` identifiers use this base address rather than the imported one.
    private static let scrollRepositoryBaseURL = "http://127.0.0.1:8766/ui/scroll"

    @MainActor
    func testTypeFilterKeepsMenuOpenAcrossSelections() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()

        let filters = app.buttons["extension.filters"]
        filters.tap()
        // iOS 27 drops identifiers from menu rows: match the type's name.
        func option(_ name: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name + " ·")).firstMatch
        }
        let mihon = option("Mihon")
        let aniyomi = option("Aniyomi")
        XCTAssertTrue(mihon.waitForExistence(timeout: 5), app.debugDescription)
        mihon.tap()
        XCTAssertTrue(aniyomi.waitForExistence(timeout: 2) && aniyomi.isHittable,
                      "The filter menu should still be open after the first type: \(app.debugDescription)")
        aniyomi.tap()
        XCTAssertTrue(mihon.waitForExistence(timeout: 2) && mihon.isHittable,
                      "The filter menu should still be open after the second type")
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Two selected extension types"
        screenshot.lifetime = .keepAlways
        add(screenshot)

        // The first tap outside an open menu (left of it, the menu hangs from the trailing bar button) only closes it.
        app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.12, dy: 0.75)).tap()
        XCTAssertTrue(mihon.waitForNonExistence(timeout: 3), "Tapping outside should close the menu")
        XCTAssertTrue(app.buttons["extension.filters.clear"].waitForExistence(timeout: 3), app.debugDescription)
        // The row under the status switch names the filters in effect.
        let summary = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@",
                                                           "Mihon", "Aniyomi")).firstMatch
        XCTAssertTrue(summary.waitForExistence(timeout: 3), app.debugDescription)
    }

    /// The browse 显示 menu: its toggles keep it open (several filters in one go, the filter badge appearing on the
    /// button as they narrow the list), while a single choice such as the layout closes it.
    @MainActor
    func testSourceDisplayMenuStaysOpenOnlyForToggles() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        resetBrowseFilters(app)
        func toggle(_ title: String) -> XCUIElement {
            app.switches[title].exists ? app.switches[title].firstMatch : app.buttons[title].firstMatch
        }
        openBrowseMenu(app)
        XCTAssertTrue(toggle("仅本版本新增").waitForExistence(timeout: 5), app.debugDescription)
        tapMenuItem(app, "仅本版本新增")
        XCTAssertTrue(toggle("显示成人来源").waitForExistence(timeout: 2) && toggle("显示成人来源").isHittable,
                      "A filter toggle should keep the menu open: \(app.debugDescription)")
        tapMenuItem(app, "显示成人来源")
        attach(app, "显示菜单连续切换")
        tapMenuItem(app, "显示成人来源")
        XCTAssertTrue(toggle("仅本版本新增").isHittable, "The menu should stay open across toggles")
        // Closed with 仅本版本新增 still on: the button carries the filter badge.
        dismissMenu(app)
        XCTAssertFalse(browseMenuIsOpen(app))
        attach(app, "显示按钮的已筛选角标")
        openBrowseMenu(app)
        tapMenuItem(app, "仅本版本新增")
        XCTAssertTrue(toggle("仅本版本新增").isHittable, "The menu should stay open across toggles")
        tapMenuItem(app, "网格")
        XCTAssertTrue(toggle("仅本版本新增").waitForNonExistence(timeout: 3), "A layout choice should close the menu")
        openBrowseMenu(app)
        tapMenuItem(app, "列表")
        XCTAssertTrue(toggle("仅本版本新增").waitForNonExistence(timeout: 3), "A layout choice should close the menu")
        // A choice in a submenu closes the whole menu too.
        for grouping in ["不分组", "按来源类型"] {
            openBrowseMenu(app)
            tapMenuItem(app, "分组")
            tapMenuItem(app, grouping)
            XCTAssertTrue(toggle("仅本版本新增").waitForNonExistence(timeout: 3), "A grouping choice should close the menu")
        }
    }

    /// The browse home's 内容源 entry opens one page whose tabs, in the navigation bar, swap the three lists in place
    /// (来源 first): repeated switching never pushes a screen, and one back leaves the page.
    @MainActor
    func testManagementTabsSwitchInPlaceAndOneBackReturns() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        // The ordinary entry opens the installed sources, the former 内容源 page.
        XCTAssertTrue(tabs.buttons["来源"].isSelected, app.debugDescription)
        // The tabs sit in the navigation bar itself, not in a bar under it.
        XCTAssertTrue(app.navigationBars["内容源"].segmentedControls["repository.tabs"].exists, app.debugDescription)
        for title in ["扩展", "仓库", "来源", "仓库", "扩展", "来源"] {
            tabs.buttons[title].tap()
            XCTAssertTrue(tabs.buttons[title].isSelected, "\(title): \(app.debugDescription)")
            if title == "扩展" {
                // 全部 / 可安装 / 已安装 stay on the list (全部 lists updates first); the other filters are in the bar's
                // 筛选 menu.
                let scope = app.segmentedControls["extension.scope"]
                XCTAssertTrue(scope.waitForExistence(timeout: 10), app.debugDescription)
                XCTAssertEqual(scope.buttons.allElementsBoundByIndex.map(\.label), ["全部", "可安装", "已安装"])
                XCTAssertTrue(app.buttons["extension.filters"].exists, app.debugDescription)
            } else {
                XCTAssertFalse(app.segmentedControls["extension.scope"].exists, "\(title): \(app.debugDescription)")
            }
            // Switching lists never leaves the page: its own navigation bar stays on screen.
            XCTAssertTrue(app.navigationBars["内容源"].exists, app.debugDescription)
        }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Management tabs"
        shot.lifetime = .keepAlways
        add(shot)
        // One back returns to the browse home; the page opens again on 来源.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForNonExistence(timeout: 10), app.debugDescription)
        app.openSourceCatalog()
        XCTAssertTrue(tabs.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(tabs.buttons["来源"].isSelected)
    }

    /// Swipes move between adjacent tabs: 来源's grid on to 扩展 (its list keeps horizontal swipes for the rows),
    /// 扩展 both ways, 仓库 back only. A swipe back on 来源 is the navigation's.
    @MainActor
    func testManagementPagesSwipeInExistingTabOrder() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        // The grid, for this run only (the argument domain is not saved).
        app.launchArguments += ["-sources.layout", "grid"]
        app.launch()
        app.openSourceCatalog()

        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(tabs.buttons["来源"].isSelected)
        let area = app.windows.firstMatch
        func swipe(from start: CGFloat, to end: CGFloat, selects title: String) {
            area.coordinate(withNormalizedOffset: CGVector(dx: start, dy: 0.58))
                .press(forDuration: 0.04,
                       thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: end, dy: 0.58)))
            expectation(for: NSPredicate(format: "selected == true"), evaluatedWith: tabs.buttons[title])
            waitForExpectations(timeout: 8)
            XCTAssertTrue(app.navigationBars["内容源"].exists, app.debugDescription)
        }
        swipe(from: 0.84, to: 0.15, selects: "扩展")
        XCTAssertTrue(app.segmentedControls["extension.scope"].waitForExistence(timeout: 5))
        swipe(from: 0.84, to: 0.15, selects: "仓库")
        swipe(from: 0.16, to: 0.85, selects: "扩展")
        swipe(from: 0.16, to: 0.85, selects: "来源")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForNonExistence(timeout: 10))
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
                                "-extensions.filter.languages", "<>", "-sources.showAdult", "NO",
                                "-sources.layout", "list"]
        app.launch()
        // 256 CMS sites make both 来源 and 仓库 longer than one screen.
        importVideoSite(app, url: "http://127.0.0.1:8765/recommendation-sites.json", title: nil)
        app.openSourceCatalog()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        app.openManagementTab("扩展")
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
        verifySearchDrawer(on: "扩展", rows: ["extension.row.", "source.disclosure."], in: app)
        verifySearchDrawer(on: "来源", rows: ["source."], in: app)
        verifySearchDrawer(on: "仓库", rows: ["repository.row.", "site."], in: app)
    }

    @MainActor
    func testManagementTabsKeepTheActiveSearchQuery() {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(tabs.buttons["来源"].isSelected)
        let query = "MangaDex"
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText(query)

        for title in ["扩展", "仓库", "来源"] {
            tabs.buttons[title].tap()
            XCTAssertTrue(tabs.buttons[title].isSelected, app.debugDescription)
            let matchingSearch = app.searchFields.matching(NSPredicate(format: "value == %@", query)).firstMatch
            XCTAssertTrue(matchingSearch.waitForExistence(timeout: 5),
                          "Switching to \(title) must preserve the search text")
        }
    }

    @MainActor
    func testSingleSourceExtensionHasIndependentDetailsAndSwitch() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()
        guard app.descendants(matching: .any)["repository.fixtureRuntime"].waitForExistence(timeout: 5) else {
            throw XCTSkip("Requires the embedded JVM fixture profile")
        }
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText("MIHON_9007199254740993")
        let toggle = app.switches["source.toggle.MIHON_9007199254740993"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 10), app.debugDescription)
        let details = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "extension.details.")).firstMatch
        XCTAssertTrue(details.exists, app.debugDescription)
        XCTAssertEqual(details.frame.midY, toggle.frame.midY, accuracy: 3)
        XCTAssertFalse(app.buttons["source.expandAll"].exists)
        XCTAssertFalse(app.buttons["source.collapseAll"].exists)

        let initial = try XCTUnwrap(toggle.value as? String)
        func flip() {
            let control = toggle.switches.firstMatch
            if control.exists { control.tap() } else { toggle.tap() }
        }
        flip()
        func waitForValue(_ value: String) {
            let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", value), object: toggle)
            XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 5), .completed)
        }
        waitForValue(initial == "1" ? "0" : "1")
        XCTAssertFalse(app.navigationBars["扩展详情"].exists)
        flip()
        waitForValue(initial)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Single-source extension"
        screenshot.lifetime = .keepAlways
        add(screenshot)
        details.tap()
        XCTAssertTrue(app.navigationBars["扩展详情"].waitForExistence(timeout: 5), app.debugDescription)
    }

    /// 选择 picks providers, a single source or a whole group, and switches all their shown sources at once;
    /// 完成 leaves the mode with every switch where the bar put it.
    @MainActor
    func testExtensionSelectionSwitchesPickedSourcesAtOnce() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()
        let select = app.buttons["extension.select"]
        guard select.waitForExistence(timeout: 15) else { throw XCTSkip("Requires an installed visible source") }
        select.tap()
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "extension.select.row."))
        XCTAssertTrue(rows.firstMatch.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(app.buttons["extension.filters"].exists, "完成 takes the filter menu's place")
        XCTAssertFalse(app.switches.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.toggle."))
            .firstMatch.exists, "Selecting lists providers, not switches")
        let disable = app.buttons["extension.select.disable"], enable = app.buttons["extension.select.enable"]
        XCTAssertFalse(disable.isEnabled, "Nothing picked yet")

        let row = rows.firstMatch
        let key = row.identifier
        row.tap()
        XCTAssertTrue(app.buttons[key].isSelected, app.debugDescription)
        XCTAssertTrue(app.staticTexts["extension.select.count"].label.contains("1"), app.debugDescription)
        disable.tap()
        let off = XCTNSPredicateExpectation(predicate: NSPredicate(
            format: "label CONTAINS %@ OR label CONTAINS %@", "已关闭", "已开启 0/"), object: app.buttons[key])
        XCTAssertEqual(XCTWaiter.wait(for: [off], timeout: 5), .completed, app.debugDescription)
        enable.tap()
        let on = XCTNSPredicateExpectation(predicate: NSPredicate(
            format: "NOT (label CONTAINS %@) AND NOT (label CONTAINS %@)", "已关闭", "已开启 0/"), object: app.buttons[key])
        XCTAssertEqual(XCTWaiter.wait(for: [on], timeout: 5), .completed, app.debugDescription)

        // 全选 picks every row; a second tap clears them.
        let all = app.buttons["extension.select.all"]
        all.tap()
        XCTAssertTrue(rows.allElementsBoundByIndex.filter(\.exists).allSatisfy(\.isSelected), app.debugDescription)
        all.tap()
        XCTAssertFalse(app.buttons[key].isSelected)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Extension selection"
        shot.lifetime = .keepAlways
        add(shot)

        app.buttons["extension.select.done"].tap()
        XCTAssertTrue(app.buttons["extension.filters"].waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(rows.firstMatch.exists)
    }

    /// A search or a status that hides picked providers drops them: 全选, a search down to one, 取消全选 and a
    /// cleared search leave nothing picked, so 关闭 cannot reach sources that were out of sight. 可安装, which has
    /// nothing to switch, ends the mode.
    @MainActor
    func testExtensionSelectionKeepsOnlyShownProviders() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()
        let select = app.buttons["extension.select"]
        guard select.waitForExistence(timeout: 15) else { throw XCTSkip("Requires an installed visible source") }
        select.tap()
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "extension.select.row."))
        XCTAssertTrue(rows.firstMatch.waitForExistence(timeout: 5), app.debugDescription)
        let total = rows.count
        guard total > 1 else { throw XCTSkip("Needs two providers to hide one") }
        let all = app.buttons["extension.select.all"], disable = app.buttons["extension.select.disable"]
        let count = app.staticTexts["extension.select.count"]
        // The header's number, whatever the language ("已选 3 个扩展", "3 extensions selected").
        func waitForCount(_ value: Int, _ line: UInt = #line) {
            let deadline = Date().addingTimeInterval(5)
            func picked() -> Int? { Int(count.label.filter(\.isNumber)) }
            while picked() != value && Date() < deadline { usleep(200_000) }
            XCTAssertEqual(picked(), value, count.label, line: line)
        }
        all.tap()
        waitForCount(total)

        let query = "MIHON_9007199254740993"
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText(query)
        let narrowed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "count == 1"), object: rows)
        XCTAssertEqual(XCTWaiter.wait(for: [narrowed], timeout: 10), .completed, app.debugDescription)
        waitForCount(1)
        all.tap()
        waitForCount(0)
        search.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: query.count))
        let restored = XCTNSPredicateExpectation(predicate: NSPredicate(format: "count == %d", total), object: rows)
        XCTAssertEqual(XCTWaiter.wait(for: [restored], timeout: 10), .completed, app.debugDescription)
        waitForCount(0)
        XCTAssertFalse(rows.allElementsBoundByIndex.contains(where: \.isSelected), "Hidden providers stay unpicked")
        XCTAssertFalse(disable.isEnabled, "Nothing picked, nothing to switch off")

        // 可安装 has nothing to switch: the mode ends and the filter menu is back.
        app.segmentedControls["extension.scope"].buttons["可安装"].tap()
        XCTAssertTrue(app.buttons["extension.filters"].waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(app.buttons["extension.select.done"].exists)
        XCTAssertFalse(disable.exists)
        app.resetExtensionFilters()
    }

    /// Missing sources are reached from the add menu, not a card on the list.
    @MainActor
    func testMissingSourcesAreInTheAddMenu() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()
        // Menu items lose their identifier on iOS 27: the entry is found by its (localized) title.
        let recovery = app.buttons.matching(NSPredicate(
            format: "identifier == %@ OR label BEGINSWITH %@ OR label BEGINSWITH %@ OR label BEGINSWITH %@",
            "repository.recovery", "补齐缺失来源", "補齊缺失來源", "Restore missing sources"
        )).firstMatch
        XCTAssertFalse(recovery.exists, "The list no longer carries the missing-sources card")
        let addMenu = app.buttons["repository.actions"]
        XCTAssertTrue(addMenu.waitForExistence(timeout: 10), app.debugDescription)
        // The library counts missing sources after it loads; until then the menu has no such entry.
        var found = false
        for _ in 0..<4 where !found {
            addMenu.tap()
            found = recovery.waitForExistence(timeout: 3)
            if !found {
                let outside = app.otherElements["PopoverDismissRegion"]
                if outside.exists { outside.tap() } else {
                    app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.06)).tap()
                }
                sleep(3)
            }
        }
        guard found else { throw XCTSkip("No missing sources in this profile") }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Add menu with missing sources"
        shot.lifetime = .keepAlways
        add(shot)
        recovery.tap()
        let page = app.navigationBars.matching(NSPredicate(
            format: "identifier IN %@", ["补齐缺失来源", "補齊缺失來源", "Restore missing sources"])).firstMatch
        XCTAssertTrue(page.waitForExistence(timeout: 5), app.debugDescription)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(addMenu.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertGreaterThan(addMenu.label.count, "添加".count, "The add button names the missing sources: \(addMenu.label)")
    }

    /// 扩展's groups start folded. Opening and folding them, one or all, never changes a switch, and each source's
    /// switch and menu act on that source alone, also two to a row.
    @MainActor
    func testSourceGroupCollapsesAndRestoresWithoutChangingSwitch() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()
        let switches = app.switches.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.toggle."))
        let header = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.disclosure.")).firstMatch
        let expandAll = app.buttons["source.expandAll"], collapseAll = app.buttons["source.collapseAll"]
        guard expandAll.waitForExistence(timeout: 15) else { throw XCTSkip("Requires a collapsible source group") }
        XCTAssertTrue(expandAll.isEnabled, app.debugDescription)
        XCTAssertFalse(collapseAll.isEnabled)
        for _ in 0..<8 where !header.isHittable { app.swipeUp() }
        XCTAssertTrue(header.isHittable, app.debugDescription)

        // One group.
        let standalone = Set(switches.allElementsBoundByIndex.map(\.identifier))
        let disclosure = app.buttons[header.identifier]
        disclosure.tap()
        let grouped = switches.matching(NSPredicate(format: "NOT (identifier IN %@)", Array(standalone)))
        XCTAssertTrue(grouped.firstMatch.waitForExistence(timeout: 5), app.debugDescription)
        let shown = grouped.allElementsBoundByIndex.prefix(2).map(\.identifier)
        let values = shown.map { app.switches[$0].value as? String }
        disclosure.tap()
        XCTAssertTrue(app.switches[shown[0]].waitForNonExistence(timeout: 5), app.debugDescription)

        // All of them, across a tab switch.
        for _ in 0..<8 where !expandAll.isHittable { app.swipeDown() }
        expandAll.tap()
        for _ in 0..<8 where !app.switches[shown[0]].exists { app.swipeUp() }
        XCTAssertTrue(app.switches[shown[0]].waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertEqual(shown.map { app.switches[$0].value as? String }, values)
        for _ in 0..<8 where !collapseAll.isHittable { app.swipeDown() }
        collapseAll.tap()
        XCTAssertTrue(app.switches[shown[0]].waitForNonExistence(timeout: 5), app.debugDescription)
        app.openManagementTab("来源")
        app.openManagementTab("扩展")
        XCTAssertFalse(app.switches[shown[0]].exists, "Folding should survive a tab switch")
        expandAll.tap()
        for _ in 0..<8 where !app.switches[shown[0]].exists { app.swipeUp() }
        XCTAssertTrue(app.switches[shown[0]].waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertEqual(shown.map { app.switches[$0].value as? String }, values,
                       "Opening and folding groups must not change any switch")
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Expanded source groups"
        shot.lifetime = .keepAlways
        add(shot)

        guard shown.count == 2 else { return }
        let first = app.switches[shown[0]], second = app.switches[shown[1]]
        // Clear of the floating continue-reading bar and tab bar at the bottom, which would take the taps.
        let window = app.windows.firstMatch.frame
        for _ in 0..<6 where max(first.frame.maxY, second.frame.maxY) > window.midY {
            app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
                .press(forDuration: 0.05, thenDragTo: app.windows.firstMatch
                    .coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35)))
        }
        // The knob, at the trailing end: the label does not switch, in one column or two.
        func flip(_ toggle: XCUIElement) { toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap() }
        flip(first)
        expectation(for: NSPredicate(format: "value != %@", values[0] ?? ""), evaluatedWith: first)
        waitForExpectations(timeout: 5)
        XCTAssertEqual(second.value as? String, values[1], "Switching one source must leave its neighbour alone")
        flip(first)
        expectation(for: NSPredicate(format: "value == %@", values[0] ?? ""), evaluatedWith: first)
        waitForExpectations(timeout: 5)
        XCTAssertEqual(second.value as? String, values[1])
        // Each source's own menu, from a long press on its name.
        for (toggle, value) in [(second, values[1]), (first, values[0])] {
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.25, dy: 0.5)).press(forDuration: 1.2)
            let migrate = app.buttons["迁移此来源的收藏与历史"]
            if migrate.waitForExistence(timeout: 5) {
                app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.06)).tap()
                XCTAssertTrue(migrate.waitForNonExistence(timeout: 5), app.debugDescription)
            }
            XCTAssertEqual(toggle.value as? String, value, "A long press must not switch")
        }
    }

    /// The status switch: 可安装 lists what is not installed yet with its install button and no installed groups,
    /// 已安装 the installed groups only. 已开启 / 已关闭 narrow installed sources, so picking 可安装 clears them, and
    /// picking one of them leaves 可安装 for 全部.
    @MainActor
    func testExtensionStatusListsInstallableAndClearsSourceState() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        app.resetExtensionFilters()
        let scope = app.segmentedControls["extension.scope"]
        let groups = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.disclosure."))
        // An installed package's status menu shares the identifier; a one-source package's row is always shown.
        let installable = app.buttons.matching(NSPredicate(
            format: "identifier BEGINSWITH %@ AND NOT (label ENDSWITH %@)", "extension.install.", "已安装"
        ))
        scope.buttons["可安装"].tap()
        XCTAssertTrue(scope.buttons["可安装"].isSelected)
        XCTAssertTrue(groups.firstMatch.waitForNonExistence(timeout: 5), "可安装 lists no installed group")
        if installable.firstMatch.waitForExistence(timeout: 30) {
            // Shown, not used: installing would reach a real repository.
            XCTAssertTrue(installable.firstMatch.isHittable, app.debugDescription)
        } else {
            print("No repository with installable extensions on this simulator; only the empty state is checked")
        }
        scope.buttons["已安装"].tap()
        XCTAssertTrue(installable.firstMatch.waitForNonExistence(timeout: 5), "已安装 lists no installable row")
        let installed = app.buttons.matching(NSPredicate(
            format: "identifier BEGINSWITH %@ OR identifier BEGINSWITH %@", "source.disclosure.", "extension.details."
        )).firstMatch
        guard installed.waitForExistence(timeout: 10) else { throw XCTSkip("Requires an installed source") }

        // 已关闭 from the bar's menu, then 可安装 clears it.
        func chooseSourceState(_ title: String) {
            app.buttons["extension.filters"].tap()
            let state = app.buttons["source.scope"].firstMatch
            XCTAssertTrue(state.waitForExistence(timeout: 5), app.debugDescription)
            state.tap()
            let option = app.buttons[title].firstMatch
            XCTAssertTrue(option.waitForExistence(timeout: 5), app.debugDescription)
            option.tap()
            XCTAssertTrue(option.waitForNonExistence(timeout: 5), "Source state is a single choice")
        }
        let clear = app.buttons["extension.filters.clear"]
        chooseSourceState("已关闭")
        XCTAssertTrue(clear.waitForExistence(timeout: 5), app.debugDescription)
        scope.buttons["可安装"].tap()
        XCTAssertTrue(clear.waitForNonExistence(timeout: 5), "可安装 should clear 已关闭")
        chooseSourceState("已开启")
        XCTAssertTrue(clear.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertTrue(scope.buttons["全部"].isSelected, "已开启 should leave 可安装 for 全部")
        XCTAssertTrue(installed.waitForExistence(timeout: 5), app.debugDescription)
        app.resetExtensionFilters()
    }

    /// The 来源 tab's “已关闭 · 去开启” opens 扩展 on the same page, narrowed to switched-off sources whatever status
    /// or search was left before; clearing the filter shows everything again.
    @MainActor
    func testSourceManagementEntryOpensTheSourceTab() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        // A status that would hide installed sources, left behind on 扩展.
        app.openManagementTab("扩展")
        app.segmentedControls["extension.scope"].buttons["可安装"].tap()
        app.openManagementTab("来源")
        let manage = app.buttons["sources.manage"]
        for _ in 0..<8 where !manage.exists { app.swipeUp() }
        guard manage.waitForExistence(timeout: 10) else {
            app.openManagementTab("扩展")
            app.resetExtensionFilters()
            throw XCTSkip("The fixture profile has every source enabled, so the 内容源 footer is absent")
        }
        manage.tap()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.buttons["扩展"].waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(tabs.buttons["扩展"].isSelected, app.debugDescription)
        XCTAssertTrue(app.segmentedControls["extension.scope"].buttons["全部"].isSelected, app.debugDescription)
        let clear = app.buttons["extension.filters.clear"]
        XCTAssertTrue(clear.waitForExistence(timeout: 10), app.debugDescription)
        // The chip names the filters in its own label, read as one element.
        XCTAssertTrue(clear.label.contains("已关闭"), clear.label)
        // Hidden when only one-source packages (flat rows) are left.
        let expandAll = app.buttons["source.expandAll"]
        if expandAll.exists && expandAll.isEnabled { expandAll.tap() }
        let switches = app.switches.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.toggle."))
        XCTAssertTrue(switches.firstMatch.waitForExistence(timeout: 10), "A switched-off source should be listed")
        XCTAssertTrue(switches.allElementsBoundByIndex.filter(\.exists).allSatisfy { $0.value as? String == "0" })
        clear.tap()
        XCTAssertTrue(clear.waitForNonExistence(timeout: 5), app.debugDescription)
        app.openManagementTab("来源")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForNonExistence(timeout: 10), app.debugDescription)
    }

    /// The add menu on 来源: a repository saved there continues on 扩展, which shows its status and the offer to
    /// install (nothing is installed here).
    @MainActor
    func testRepositoryAddedFromSourcesShowsItsResultOnExtensions() async throws {
        let repositoryFixture = URLRequest(url: URL(string: Self.scrollRepository)!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: repositoryFixture)) != nil else {
            throw XCTSkip("Start iosApp/Scripts/serve-repository-fixture.py first")
        }
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.buttons["来源"].isSelected)
        // addRepository checks the status line, which only 扩展 and 仓库 show.
        addRepository(in: app, address: Self.scrollRepository, kind: "Mihon", expectedKind: "MIHON")
        XCTAssertTrue(tabs.buttons["扩展"].isSelected, app.debugDescription)
        let later = app.buttons["market.installLater"]
        if later.waitForExistence(timeout: 3) { later.tap() }
        XCTAssertTrue(app.staticTexts["repository.status"].exists, "The first fetch must keep the status")
    }

    /// Closing the file picker opened from 来源 is not a failure: the page stays on 来源 with nothing to report.
    @MainActor
    func testCancelledFileImportStaysOnSources() throws {
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        app.buttons["repository.actions"].tap()
        let importFile = app.buttons["repository.importFile"]
        XCTAssertTrue(importFile.waitForExistence(timeout: 5), app.debugDescription)
        guard importFile.isEnabled else { throw XCTSkip("Installing from a file is off in the fixture runtime") }
        importFile.tap()
        let cancel = app.buttons.matching(NSPredicate(format: "label IN %@", ["取消", "Cancel"])).firstMatch
        XCTAssertTrue(cancel.waitForExistence(timeout: 10), app.debugDescription)
        cancel.tap()
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(tabs.buttons["来源"].isSelected, "Cancelling must not change tabs")
        XCTAssertFalse(app.descendants(matching: .any)["repository.error"].exists, app.debugDescription)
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
    /// scroll catalog's first package in each imported ecosystem, after the installed groups; 可安装 lists them first.
    @MainActor
    private func assertUnfilteredExtensions(in app: XCUIApplication, kinds: [String]) {
        app.openManagementTab("扩展")
        let scope = app.segmentedControls["extension.scope"]
        XCTAssertTrue(scope.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(scope.buttons["全部"].isSelected, "Extension status should be 全部: \(app.debugDescription)")
        // Any type, language or source-state choice in the bar's menu names itself in a line with 清除筛选.
        // Whether the `<>` launch argument really clears a saved language set is unproven on device, so a filter
        // still showing is cleared through that line.
        let clear = app.buttons["extension.filters.clear"]
        if clear.exists { clear.tap() }
        XCTAssertTrue(clear.waitForNonExistence(timeout: 5), "A saved filter is still active: \(app.debugDescription)")
        let filters = app.buttons["extension.filters"]
        XCTAssertTrue(filters.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertEqual(filters.value as? String ?? "", "", "No filter should narrow 扩展: \(app.debugDescription)")
        for kind in kinds {
            let row = app.descendants(matching: .any)["extension.row.\(kind):fixture.scroll.e00"]
            for _ in 0..<16 where !row.exists { app.windows.firstMatch.swipeUp() }
            XCTAssertTrue(row.waitForExistence(timeout: 5), "\(kind) catalog rows missing: \(app.debugDescription)")
        }
        // 可安装: the same packages near the top, with their install buttons, and no installed group.
        for _ in 0..<12 where !scope.isHittable { app.windows.firstMatch.swipeDown() }
        scope.buttons["可安装"].tap()
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.disclosure."))
            .firstMatch.exists, app.debugDescription)
        let install = app.buttons["extension.install.fixture.scroll.e00"].firstMatch
        XCTAssertTrue(install.waitForExistence(timeout: 10), "可安装 should offer the install button: \(app.debugDescription)")
        scope.buttons["全部"].tap()
        XCTAssertTrue(scope.buttons["全部"].isSelected)
    }

    /// Opens [title], checks its list really is longer than the screen (rows whose identifiers start with one of
    /// [rows]), then covers hide → reveal → hide of the search drawer, even when the page opens with the field
    /// already showing. The top and scrolled states are attached as a pair for checking the bar's scroll edge.
    @MainActor
    private func verifySearchDrawer(on title: String, rows: [String], in app: XCUIApplication) {
        app.openManagementTab(title)
        let prompt = switch title {
        case "扩展": "搜索扩展、来源或语言"
        case "来源": "搜索源"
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
        // A short swipe up may or may not tuck the drawer away; either way the tabs keep their place in the bar
        // and their selection once the list settles.
        let tabs = app.segmentedControls["repository.tabs"]
        let tabsFrame = tabs.frame
        area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.62))
            .press(forDuration: 0.05, thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55)))
        RunLoop.current.run(until: Date().addingTimeInterval(1))
        XCTAssertTrue(tabs.isHittable && tabs.buttons[title].isSelected, "\(title): \(app.debugDescription)")
        XCTAssertEqual(tabs.frame.midY, tabsFrame.midY, accuracy: 1, "The tabs moved after a short swipe on \(title)")
        reveal("Pull down should reveal the search after a short swipe")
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
