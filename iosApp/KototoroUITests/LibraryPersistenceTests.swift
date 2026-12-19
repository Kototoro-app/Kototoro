import XCTest

final class LibraryPersistenceTests: XCTestCase {
    @MainActor
    func testRecordsUsesTheLargeNavigationTitle() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("记录").tap()
        let title = app.navigationBars.staticTexts["记录"]
        XCTAssertTrue(title.waitForExistence(timeout: 10), app.debugDescription)
        // A main tab's large title, like the other tabs: leading, not centred as the former inline title was.
        XCTAssertLessThan(title.frame.minX, 40, app.debugDescription)
        XCTAssertTrue(app.buttons["space.menu"].exists)
    }

    @MainActor
    func testRecordsFiltersCompactStatsAndDownloadList() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        XCTAssertTrue(app.mainTab("记录").waitForExistence(timeout: 30))
        app.mainTab("记录").tap()
        let title = app.navigationBars.staticTexts["记录"]
        XCTAssertTrue(title.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertLessThan(title.frame.minX, 40, "The records tab uses a large title: \(app.debugDescription)")
        // "Mark all read" lives in this menu now that updates share the timeline.
        XCTAssertTrue(app.buttons["records.more"].exists)
        XCTAssertTrue(app.staticTexts["本期概览"].waitForExistence(timeout: 20), app.debugDescription)
        let compactTop = app.buttons["timeline.filter.all"].frame.minY
        app.selectRecordsFilter("reading")
        XCTAssertTrue(app.staticTexts["stats.duration"].waitForExistence(timeout: 10))
        let chart = app.descendants(matching: .any)["stats.activity"]
        XCTAssertFalse(chart.exists)
        XCTAssertLessThanOrEqual(abs(app.buttons["timeline.filter.reading"].frame.minY - compactTop), 16)
        app.buttons["stats.expand"].tap()
        XCTAssertTrue(chart.waitForExistence(timeout: 5))
        app.buttons["stats.expand"].tap()
        XCTAssertTrue(chart.waitForNonExistence(timeout: 5))
        let reading = XCTAttachment(screenshot: app.screenshot())
        reading.name = "Compact reading statistics"
        reading.lifetime = .keepAlways
        add(reading)
        for filter in ["updates", "downloads", "all"] {
            app.selectRecordsFilter(filter)
            XCTAssertTrue(app.buttons["timeline.filter.\(filter)"].isSelected)
            XCTAssertTrue(title.exists)
            let excluded = filter == "updates" ? ["timeline.read-", "timeline.download."]
                : filter == "downloads" ? ["timeline.read-", "timeline.update-"] : []
            for prefix in excluded {
                XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", prefix)).firstMatch.exists)
            }
        }
        app.selectRecordsFilter("downloads")
        let entry = app.buttons["records.downloads.queue"]
        XCTAssertTrue(entry.waitForExistence(timeout: 5))
        let downloads = XCTAttachment(screenshot: app.screenshot())
        downloads.name = "Download timeline and task list entry"
        downloads.lifetime = .keepAlways
        add(downloads)
        entry.tap()
        XCTAssertTrue(app.navigationBars["下载"].waitForExistence(timeout: 10), app.debugDescription)
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(title.waitForExistence(timeout: 10), app.debugDescription)
    }

    @MainActor
    func testCategoryOrderAndVisibilitySurviveRestartAndCancelDoesNotWrite() {
        continueAfterFailure = false
        let app = launchLibraryWithEveryCategory()
        let suffix = UUID().uuidString.prefix(6)
        let first = "待读 \(suffix)", second = "在读 \(suffix)"
        for title in [first, second] {
            app.openLibraryMenuItem("category.add")
            let field = app.textFields["category.title"]
            XCTAssertTrue(field.waitForExistence(timeout: 10))
            field.tap(); field.typeText(title)
            app.buttons["category.save"].tap()
            XCTAssertTrue(field.waitForNonExistence(timeout: 10))
        }

        func visibility(_ title: String) -> XCUIElement {
            app.switches.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label BEGINSWITH %@",
                                              "category.visibility.", title)).firstMatch
        }
        /// Earlier runs leave their categories behind, so the new ones can sit below the fold. The order button is
        /// in the list's header, which scrolls away with them: enter reordering while it is still at the top.
        func openManager(reordering: Bool = false) {
            app.openLibraryMenuItem("category.manage")
            XCTAssertTrue(app.navigationBars["管理分类"].waitForExistence(timeout: 10))
            if reordering {
                let reorder = app.buttons["category.reorder"]
                XCTAssertTrue(reorder.waitForExistence(timeout: 5) && reorder.isHittable, app.debugDescription)
                reorder.tap()
            }
            for _ in 0..<20 {
                if visibility(second).isHittable { break }
                app.collectionViews.firstMatch.swipeUp()
            }
            XCTAssertTrue(visibility(first).isHittable && visibility(second).isHittable, app.debugDescription)
        }
        func toggleVisibility(_ title: String) {
            // The editable row's accessibility frame includes the label and reorder handle; tap the switch thumb.
            visibility(title).coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)).tap()
        }

        openManager()
        toggleVisibility(first)
        XCTAssertEqual(visibility(first).value as? String, "0")
        app.buttons["category.manage.cancel"].tap()
        XCTAssertTrue(app.navigationBars["管理分类"].waitForNonExistence(timeout: 10))
        XCTAssertTrue(chip(first, in: app).exists)
        openManager(reordering: true)
        XCTAssertEqual(visibility(first).value as? String, "1", "Cancel must not write the hidden flag")
        let firstId = String(visibility(first).identifier.dropFirst("category.visibility.".count))
        let secondId = String(visibility(second).identifier.dropFirst("category.visibility.".count))
        let firstCell = app.cells.containing(.switch, identifier: "category.visibility.\(firstId)").firstMatch
        let secondCell = app.cells.containing(.switch, identifier: "category.visibility.\(secondId)").firstMatch
        XCTAssertTrue(firstCell.exists && secondCell.exists, app.debugDescription)
        secondCell.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).press(
            forDuration: 0.5, thenDragTo: firstCell.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.1)),
            withVelocity: .slow, thenHoldForDuration: 0.3)
        XCTAssertLessThan(visibility(second).frame.minY, visibility(first).frame.minY, "Dragging must reorder the rows")
        toggleVisibility(first)
        let edited = XCTAttachment(screenshot: app.screenshot()); edited.name = "Category order and shelf visibility"
        edited.lifetime = .keepAlways; add(edited)
        app.buttons["category.manage.save"].tap()
        XCTAssertTrue(app.navigationBars["管理分类"].waitForNonExistence(timeout: 10))
        XCTAssertFalse(chip(first, in: app).exists)
        XCTAssertTrue(chip(second, in: app).exists)

        app.terminate(); app.launch()
        app.openLibraryTab()
        XCTAssertFalse(chip(first, in: app).exists)
        openManager()
        XCTAssertLessThan(visibility(second).frame.minY, visibility(first).frame.minY)
        XCTAssertEqual(visibility(first).value as? String, "0")
        XCTAssertEqual(visibility(second).value as? String, "1")
        // Restore the hidden category through the same UI; both chips should become available again.
        toggleVisibility(first)
        app.buttons["category.manage.save"].tap()
        XCTAssertTrue(app.navigationBars["管理分类"].waitForNonExistence(timeout: 10))
        XCTAssertTrue(chip(first, in: app).exists)
        deleteCategories([first, second], in: app)
    }

    /// The library has only its own search (no inherited global field under the title), the categories scroll with
    /// the works, and swiping sideways over the works moves between categories.
    ///
    /// The page must be taller than the screen, so the test favourites a 20-work fixture site into its own category
    /// and deletes that category at the end, which also takes those works back out of the library.
    @MainActor
    func testCategoriesScrollWithWorksAndSwipeBetweenCategories() throws {
        try XCTSkipUnless((try? Data(contentsOf: URL(string: "http://127.0.0.1:8765/health")!)) != nil,
                          "Start serve-cms-fixture.py first")
        continueAfterFailure = false
        let app = launchLibraryWithEveryCategory()
        app.openLibraryTab()
        XCTAssertFalse(app.searchFields["搜索全部来源中的作品"].exists, "Global search leaked into the library")
        let title = "滑动 \(UUID().uuidString.prefix(6))"
        app.openLibraryMenuItem("category.add")
        let field = app.textFields["category.title"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap(); field.typeText(title)
        app.buttons["category.save"].tap()
        XCTAssertTrue(field.waitForNonExistence(timeout: 10))
        favouriteFixtureWorks(into: title, run: String(title.suffix(6)), in: app)
        app.mainTab("作品库").tap()

        let all = app.buttons["category.all"]
        XCTAssertTrue(all.waitForExistence(timeout: 10))
        if !all.isSelected { all.tap() }
        XCTAssertTrue(all.isSelected)
        // The categories are the page's first row: they scroll away with the works and come back at the top.
        let area = app.windows.firstMatch
        area.swipeUp()
        XCTAssertFalse(all.isHittable, "Categories should scroll away with the works: \(app.debugDescription)")
        area.swipeDown()
        expectation(for: NSPredicate(format: "hittable == true"), evaluatedWith: all)
        waitForExpectations(timeout: 5)
        assertSearchDrawer(in: app, stage: "before category swipes")
        // Start the first swipe on a real work card, where the old SwiftUI drag
        // could also deliver a tap to the NavigationLink when the finger lifted.
        func swipeAcrossCard(to x: CGFloat) {
            let card = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite."))
                .allElementsBoundByIndex
                .filter { $0.isHittable && $0.frame.midY > all.frame.maxY }
                .max { $0.frame.maxX < $1.frame.maxX }
            guard let card else { XCTFail("Expected a visible work card"); return }
            let origin = card.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5))
            let frame = area.frame
            let end = area.coordinate(withNormalizedOffset: CGVector(dx: x, dy: (card.frame.midY - frame.minY) / frame.height))
            origin.press(forDuration: 0.05, thenDragTo: end)
        }
        // A left swipe from All selects the next category without opening the card beneath it.
        swipeAcrossCard(to: 0.03)
        expectation(for: NSPredicate(format: "exists == true AND selected == false"), evaluatedWith: all)
        waitForExpectations(timeout: 5)
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = "Swiped to the next category"
        shot.lifetime = .keepAlways; add(shot)
        area.coordinate(withNormalizedOffset: CGVector(dx: 0.17, dy: 0.6))
            .press(forDuration: 0.05, thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.6)))
        expectation(for: NSPredicate(format: "exists == true AND selected == true"), evaluatedWith: all)
        waitForExpectations(timeout: 5)
        assertSearchDrawer(in: app, stage: "after returning to All")

        let card = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite."))
            .allElementsBoundByIndex.first { $0.isHittable && $0.frame.midY > all.frame.maxY }
        guard let card else { XCTFail("Expected a visible work card after returning to All"); return }
        card.tap()
        XCTAssertTrue(app.navigationBars.buttons["BackButton"].waitForExistence(timeout: 10), app.debugDescription)
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(all.waitForExistence(timeout: 10))
        deleteCategories([title], in: app)
    }

    /// The library's search field is the navigation-bar drawer: pulling down reveals it, scrolling up tucks it
    /// away, and pulling down again brings it back. Every run covers hide → reveal → hide even when the page
    /// already starts with the field visible, then returns to the top for the caller. [stage] names the paired
    /// screenshots (top with the field, scrolled without it) used to check the bar's scroll-edge transition.
    @MainActor
    private func assertSearchDrawer(in app: XCUIApplication, stage: String) {
        let search = app.searchFields["搜索作品库"]
        let area = app.windows.firstMatch
        func visible() -> Bool { search.exists && search.isHittable }
        /// Waits for [visibility], then requires it to hold for a moment so a running scroll animation settles.
        func settle(_ visibility: Bool, timeout: TimeInterval = 3) -> Bool {
            let deadline = Date().addingTimeInterval(timeout)
            var since: Date?
            while Date() < deadline {
                if visible() == visibility {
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
        func reveal(_ message: String) {
            for _ in 0..<4 where !visible() {
                area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4))
                    .press(forDuration: 0.05,
                           thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.82)))
                _ = settle(true, timeout: 2)
            }
            XCTAssertTrue(settle(true), "\(message): \(app.debugDescription)")
        }
        func hide(_ message: String) {
            for _ in 0..<4 where visible() {
                area.swipeUp()
                _ = settle(false, timeout: 2)
            }
            XCTAssertTrue(settle(false), "\(message): \(app.debugDescription)")
        }
        reveal("Pull down should reveal the library search")
        attach(app, "Library search drawer · \(stage) · top")
        hide("Swiping up should tuck the library search away")
        attach(app, "Library search drawer · \(stage) · scrolled")
        reveal("Pulling down again should bring the library search back")
        hide("Swiping up again should tuck the library search away")
        reveal("Pull down should restore the library search for the next step")
    }

    @MainActor
    private func attach(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// Imports a fixture site with 20 works under a run-specific address and favourites all of them into `category`.
    private func favouriteFixtureWorks(into category: String, run: String, in app: XCUIApplication) {
        let site = "滚动作品 \(run)"
        importVideoSite(app, url: "http://127.0.0.1:8765/recommendations/7/api.php/provide/vod/?scroll=\(run)",
                        title: site)
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10))
        search.tap(); search.typeText(site)
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", site)).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 20), app.debugDescription)
        source.tap()
        let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                    "source.content.", "测试动画")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 20), app.debugDescription)
        work.press(forDuration: 0.8)
        XCTAssertTrue(app.buttons["browse.select"].waitForExistence(timeout: 5), app.debugDescription)
        app.buttons["browse.select"].tap()
        let selectAll = app.buttons["browse.selection.all"]
        XCTAssertTrue(selectAll.waitForExistence(timeout: 5), app.debugDescription)
        selectAll.tap()
        let favourite = app.toolbars.buttons["browse.selection.favourite"]
        XCTAssertTrue(favourite.waitForExistence(timeout: 5) && favourite.isEnabled, app.debugDescription)
        favourite.tap()
        // The dialog's list is lazy and keeps earlier runs' categories; the new one is the last row.
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label == %@",
                                                   "favourite.category.", category)).firstMatch
        let anyRow = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite.category.")).firstMatch
        XCTAssertTrue(anyRow.waitForExistence(timeout: 10), app.debugDescription)
        for _ in 0..<20 where !row.isHittable {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35)))
        }
        XCTAssertTrue(row.isHittable, app.debugDescription)
        row.tap()
        let save = app.buttons["favourite.save"]
        XCTAssertTrue(save.isEnabled, app.debugDescription)
        save.tap()
        XCTAssertTrue(save.waitForNonExistence(timeout: 10), app.debugDescription)
        // Selection hides the tab bar; leave it so the caller can switch tabs.
        let cancel = app.buttons["browse.selection.cancel"]
        if cancel.exists { cancel.tap() }
        XCTAssertTrue(cancel.waitForNonExistence(timeout: 5), app.debugDescription)
    }

    @MainActor
    func testCategorySurvivesAppRestart() {
        let app = launchLibraryWithEveryCategory()
        app.openLibraryMenuItem("category.add")
        let field = app.textFields["category.title"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["category.save"].isEnabled)
        let title = "iOS Persistence \(UUID().uuidString.prefix(8))"
        field.tap()
        field.typeText(title)
        app.buttons["category.save"].tap()
        XCTAssertTrue(field.waitForNonExistence(timeout: 10))
        XCTAssertTrue(reveal(chip(title, in: app), in: app), app.debugDescription)
        app.terminate()
        app.launch()
        app.openLibraryTab()
        XCTAssertTrue(reveal(chip(title, in: app), in: app), app.debugDescription)
    }

    /// The library hides categories with no works of the current content space or kind, so a fresh category
    /// would depend on whatever space an earlier test left behind. Spaces off and no kind filter list them all.
    private func launchLibraryWithEveryCategory() -> XCUIApplication {
        let app = XCUIApplication.isolated()
        app.launchArguments += ["-space.enabled", "NO", "-library.kind", ""]
        app.launch()
        return app
    }

    /// Removes the categories a test made (keeping their works) so runs do not pile up rows in the manager.
    private func deleteCategories(_ titles: [String], in app: XCUIApplication) {
        app.openLibraryMenuItem("category.manage")
        XCTAssertTrue(app.navigationBars["管理分类"].waitForExistence(timeout: 10))
        for title in titles {
            let row = app.switches.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label BEGINSWITH %@",
                                                        "category.visibility.", title)).firstMatch
            for _ in 0..<20 where !(row.exists && row.isHittable) { app.collectionViews.firstMatch.swipeUp() }
            XCTAssertTrue(row.isHittable, app.debugDescription)
            let id = String(row.identifier.dropFirst("category.visibility.".count))
            let delete = app.buttons["category.delete.\(id)"]
            XCTAssertTrue(delete.waitForExistence(timeout: 5), app.debugDescription)
            delete.tap()
            let keepWorks = app.buttons["仅删除分类"]
            XCTAssertTrue(keepWorks.waitForExistence(timeout: 5), app.debugDescription)
            keepWorks.tap()
            XCTAssertTrue(row.waitForNonExistence(timeout: 10), app.debugDescription)
        }
        app.buttons["category.manage.cancel"].tap()
        XCTAssertTrue(app.navigationBars["管理分类"].waitForNonExistence(timeout: 10))
    }

    /// Category chips are labelled "title count".
    private func chip(_ title: String, in app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label BEGINSWITH %@", "category.", title)).firstMatch
    }

    /// Chips are not lazy: every category exists in the bar even when scrolled out of view.
    private func reveal(_ element: XCUIElement, in app: XCUIApplication) -> Bool {
        element.waitForExistence(timeout: 15)
    }
}
