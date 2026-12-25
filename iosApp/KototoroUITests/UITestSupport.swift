import XCTest

extension XCUIApplication {
    /// The app under test, marked so that it keeps no window state and indexes nothing (`AutomatedRun`).
    static func isolated() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchEnvironment["KOTOTORO_UI_TEST"] = "1"
        return app
    }

    /// The readers' back control: the navigation bar's back button, or the reader's own button when its controls sit
    /// at the bottom.
    var readerBackButton: XCUIElement {
        for id in ["reader.back", "novel.back"] where buttons[id].exists { return buttons[id] }
        return navigationBars.buttons["BackButton"]
    }

    /// Opens Settings and follows [path], the identifiers of the entries to tap, scrolling each page to its entry.
    func openSettings(_ path: String..., file: StaticString = #filePath, line: UInt = #line) {
        mainTab("设置").tap()
        for id in path {
            let entry = buttons[id]
            for _ in 0..<6 where !(entry.exists && entry.isHittable) { swipeUp() }
            XCTAssertTrue(entry.waitForExistence(timeout: 10), debugDescription, file: file, line: line)
            entry.tap()
        }
    }

    /// Browse → 内容源: the installed sources, one tap behind the browse home's toolbar. A resumed work's cover is
    /// closed first, as it would hide the browse page.
    func openSourceCatalog(file: StaticString = #filePath, line: UInt = #line) {
        mainTab("浏览").tap()
        if navigationBars.buttons["关闭"].exists { navigationBars.buttons["关闭"].tap() }
        if navigationBars["内容源"].exists {
            // The page may have been left on its 扩展 or 仓库 tab.
            if segmentedControls["repository.tabs"].exists { openManagementTab("来源", file: file, line: line) }
            return
        }
        let entry = buttons["browse.sources"]
        XCTAssertTrue(entry.waitForExistence(timeout: 30), debugDescription, file: file, line: line)
        entry.tap()
        // Right after an install the home is still filling in and can drop the toolbar tap; retry it once.
        if !navigationBars["内容源"].waitForExistence(timeout: 5), entry.isHittable { entry.tap() }
        XCTAssertTrue(navigationBars["内容源"].waitForExistence(timeout: 10), debugDescription, file: file, line: line)
    }

    /// Browse home → a section's “全部” (`browse.hero.all` the lead's section, `browse.site.all` the first rail
    /// below the lead, `browse.site.all.<sectionId>` subsequent rails),
    /// scrolling the lazy home until the entry is materialized and can be tapped.
    func openBrowseSection(_ identifier: String, file: StaticString = #filePath, line: UInt = #line) {
        mainTab("浏览").tap()
        showSiteBrowse(file: file, line: line)
        let entry = buttons[identifier]
        if !entry.waitForExistence(timeout: identifier == "browse.hero.all" ? 30 : 8) {
            for _ in 0..<12 where !entry.exists { swipeUp() }
        }
        XCTAssertTrue(entry.waitForExistence(timeout: 20), debugDescription, file: file, line: line)
        for _ in 0..<10 where !entry.isHittable { swipeUp() }
        entry.tap()
    }

    /// Browse → the Kototoro entry of the site menu → the “为你推荐” section's “全部”, the full suggestions page.
    func openSuggestions(file: StaticString = #filePath, line: UInt = #line) {
        showLocalBrowse(file: file, line: line)
        let entry = buttons["local.suggestions.all"]
        if !entry.waitForExistence(timeout: 8) {
            for _ in 0..<12 where !entry.exists { swipeUp() }
        }
        XCTAssertTrue(entry.waitForExistence(timeout: 20), debugDescription, file: file, line: line)
        for _ in 0..<10 where !entry.isHittable { swipeUp() }
        entry.tap()
    }

    /// Browse with the site menu on a tracking site, when an earlier step left it on Kototoro's own page.
    func showSiteBrowse(site: String = "Bangumi", file: StaticString = #filePath, line: UInt = #line) {
        let menu = buttons["browse.site"]
        guard menu.waitForExistence(timeout: 30), menu.label.contains("Kototoro") else { return }
        menu.tap()
        let item = buttons[site]
        XCTAssertTrue(item.waitForExistence(timeout: 10), debugDescription, file: file, line: line)
        item.tap()
    }

    /// Browse with the site menu set to Kototoro's own page (reading, library, community), not a tracking site.
    func showLocalBrowse(file: StaticString = #filePath, line: UInt = #line) {
        mainTab("浏览").tap()
        let menu = buttons["browse.site"]
        XCTAssertTrue(menu.waitForExistence(timeout: 30), debugDescription, file: file, line: line)
        if !(menu.label.contains("Kototoro")) {
            menu.tap()
            let item = buttons["Kototoro"]
            XCTAssertTrue(item.waitForExistence(timeout: 10), debugDescription, file: file, line: line)
            item.tap()
        }
    }

    /// Records → Bookmarks → the notes overview of every work.
    func openNotes(file: StaticString = #filePath, line: UInt = #line) {
        mainTab("记录").tap()
        let filter = buttons["timeline.filter.bookmarks"]
        XCTAssertTrue(filter.waitForExistence(timeout: 15), debugDescription, file: file, line: line)
        filter.tap()
        let entry = buttons["records.notes"]
        XCTAssertTrue(entry.waitForExistence(timeout: 10), debugDescription, file: file, line: line)
        entry.tap()
    }

    /// All record kinds stay on the same timeline.
    func selectRecordsFilter(_ filter: String) {
        buttons["timeline.filter.\(filter)"].tap()
    }

    /// Titles of the library More menu's actions. On iOS 27 the items of a SwiftUI `Menu` reach the
    /// accessibility tree with their label only (the `accessibilityIdentifier` is dropped), so they are
    /// matched by identifier or by this title.
    private static let libraryMenuTitles = [
        "category.add": "新建分类",
        "category.manage": "管理分类",
        "library.select": "选择",
        "library.migrate": "换源 / 迁移",
        "library.linkTracker": "批量关联追踪网站",
        "library.duplicates": "查找重复",
    ]

    /// An action of the open library More menu, found by identifier or by its title.
    func libraryMenuItem(_ identifier: String) -> XCUIElement {
        guard let title = Self.libraryMenuTitles[identifier] else { return buttons[identifier] }
        return buttons.matching(NSPredicate(format: "identifier == %@ OR label == %@", identifier, title)).firstMatch
    }

    /// The app launches on 浏览 (the first tab); this selects 作品库 and waits for its toolbar.
    @discardableResult
    func openLibraryTab(file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let tab = mainTab("作品库")
        XCTAssertTrue(tab.waitForExistence(timeout: 30), debugDescription, file: file, line: line)
        if !tab.isSelected { tab.tap() }
        let more = buttons["library.more"]
        XCTAssertTrue(more.waitForExistence(timeout: 30), debugDescription, file: file, line: line)
        return more
    }

    /// Opens an action nested inside the library's top-right More menu (e.g. category.add / category.manage),
    /// selecting the library tab first since the app launches on 浏览.
    /// Actions stay disabled while the library loads; the menu shows the state it opened with, so it is
    /// closed and reopened until the action is enabled.
    func openLibraryMenuItem(_ identifier: String, file: StaticString = #filePath, line: UInt = #line) {
        let more = openLibraryTab(file: file, line: line)
        XCTAssertTrue(more.waitForExistence(timeout: 30), debugDescription, file: file, line: line)
        let item = libraryMenuItem(identifier)
        let deadline = Date().addingTimeInterval(30)
        while true {
            more.tap()
            XCTAssertTrue(item.waitForExistence(timeout: 10), debugDescription, file: file, line: line)
            if item.isEnabled || Date() >= deadline { break }
            more.tap()
            XCTAssertTrue(item.waitForNonExistence(timeout: 5), debugDescription, file: file, line: line)
            RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        }
        XCTAssertTrue(item.isEnabled, debugDescription, file: file, line: line)
        item.tap()
    }

    /// The source search on a tracking work's page, before a source work is known.
    func trackingSourceSearch(timeout: TimeInterval = 15) -> XCUIElement {
        let search = buttons["tracking.searchWork"]
        _ = search.waitForExistence(timeout: timeout)
        return search
    }

    /// Reading stays in the header until it scrolls away, then moves to the native toolbar.
    func detailsReadButton() -> XCUIElement {
        let toolbar = buttons["details.read"]
        return toolbar.isHittable ? toolbar : buttons["details.header.read"]
    }

    /// The inline directory link remains available when the bottom toolbar is hidden.
    func openDetailsChapters(file: StaticString = #filePath, line: UInt = #line) {
        let toolbar = buttons["details.chapters.all"]
        let inline = buttons["details.chapters.showAll"]
        for _ in 0..<8 {
            if toolbar.isHittable { toolbar.tap(); return }
            if inline.isHittable { inline.tap(); return }
            collectionViews.firstMatch.swipeUp(velocity: .slow)
        }
        XCTFail("The details directory must remain reachable", file: file, line: line)
    }

    /// iOS can collapse the tab bar while scrolling; tapping the remaining selected tab expands it again.
    func mainTab(_ title: String) -> XCUIElement {
        let tab = tabBars.buttons[title]
        if !tab.exists {
            let collapsed = tabBars.buttons.matching(NSPredicate(format: "value == %@", "已折叠")).firstMatch
            if collapsed.exists {
                collapsed.tap()
                _ = tab.waitForExistence(timeout: 5)
            }
        } else if tab.value as? String == "已折叠" {
            // Scrolled down, the bar shows only the current tab, and the first tap merely expands it.
            tab.tap()
            let expanded = NSPredicate { _, _ in tab.exists && tab.value as? String != "已折叠" }
            _ = XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: expanded, object: nil)], timeout: 5)
        }
        return tab
    }

    /// The page's own system search field. Hidden tabs keep their views (and fields) alive, so only a hittable
    /// field belongs to this page; a field tucked under the title is pulled back into view, and a page that keeps
    /// search in its toolbar opens it from there.
    func pageSearchField(timeout: TimeInterval = 10) -> XCUIElement {
        func visible() -> XCUIElement? { searchFields.allElementsBoundByIndex.first { $0.exists && $0.isHittable } }
        _ = searchFields.firstMatch.waitForExistence(timeout: 2)
        if let field = visible() { return field }
        let scroll = scrollViews.allElementsBoundByIndex.first { $0.isHittable } ?? collectionViews.firstMatch
        if scroll.exists { scroll.swipeDown() }
        if let field = visible() { return field }
        let button = navigationBars.buttons["搜索"].firstMatch
        if button.waitForExistence(timeout: timeout) { button.tap() }
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let field = visible() { return field }
            RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        }
        return searchFields.firstMatch
    }
}


/// One finger of a synthesized multi-touch event, in screen points and seconds from the event start.
struct SyntheticTouch {
    let down: CGPoint
    let at: Double
    var moves: [(CGPoint, Double)] = []
    let liftAt: Double
}

/// XCUICoordinate drives one straight drag. Paths that turn mid-contact, or several fingers at once, go through
/// XCTest's own event synthesis, the private API WebDriverAgent uses for multi-touch actions.
func synthesizeTouches(_ touches: [SyntheticTouch], file: StaticString = #filePath, line: UInt = #line) {
    typealias Alloc = @convention(c) (AnyClass, Selector) -> Unmanaged<AnyObject>
    typealias InitPath = @convention(c) (AnyObject, Selector, CGPoint, Double) -> Unmanaged<AnyObject>
    typealias Move = @convention(c) (AnyObject, Selector, CGPoint, Double) -> Void
    typealias Lift = @convention(c) (AnyObject, Selector, Double) -> Void
    typealias InitRecord = @convention(c) (AnyObject, Selector, NSString, Int) -> Unmanaged<AnyObject>
    typealias Add = @convention(c) (AnyObject, Selector, AnyObject) -> Void
    typealias Synthesize = @convention(c) (AnyObject, Selector, UnsafeMutablePointer<NSError?>?) -> Bool
    guard let pathClass = NSClassFromString("XCPointerEventPath"),
          let recordClass = NSClassFromString("XCSynthesizedEventRecord") else {
        return XCTFail("XCTest event synthesis is unavailable", file: file, line: line)
    }
    /// An instance method of [cls], or a class method when [meta] is set.
    func method<T>(_ cls: AnyClass, _ name: String, as type: T.Type, meta: Bool = false) -> (T, Selector) {
        let selector = NSSelectorFromString(name)
        let owner: AnyClass = meta ? object_getClass(cls)! : cls
        return (unsafeBitCast(class_getMethodImplementation(owner, selector), to: type), selector)
    }
    func alloc(_ cls: AnyClass) -> AnyObject {
        let (fn, sel) = method(cls, "alloc", as: Alloc.self, meta: true)
        return fn(cls, sel).takeUnretainedValue()
    }
    let (initRecord, initRecordSel) = method(recordClass, "initWithName:interfaceOrientation:", as: InitRecord.self)
    let record = initRecord(alloc(recordClass), initRecordSel, "multi-touch", 1).takeRetainedValue()
    let (initPath, initPathSel) = method(pathClass, "initForTouchAtPoint:offset:", as: InitPath.self)
    let (move, moveSel) = method(pathClass, "moveToPoint:atOffset:", as: Move.self)
    let (lift, liftSel) = method(pathClass, "liftUpAtOffset:", as: Lift.self)
    let (add, addSel) = method(recordClass, "addPointerEventPath:", as: Add.self)
    // Paths in landing order: a later path listed first lands a phantom touch at its start point at offset zero.
    for touch in touches.sorted(by: { $0.at < $1.at }) {
        let path = initPath(alloc(pathClass), initPathSel, touch.down, touch.at).takeRetainedValue()
        for (point, offset) in touch.moves { move(path, moveSel, point, offset) }
        lift(path, liftSel, touch.liftAt)
        add(record, addSel, path)
    }
    var error: NSError?
    let (synthesize, synthesizeSel) = method(recordClass, "synthesizeWithError:", as: Synthesize.self)
    XCTAssertTrue(synthesize(record, synthesizeSel, &error), "\(error.map(String.init(describing:)) ?? "")",
                  file: file, line: line)
}

extension XCUIApplication {
    /// 内容源's tabs in its navigation bar (来源 / 扩展 / 仓库), which swap the list in place without pushing a
    /// page. Narrow bars show the tabs as symbols; their accessibility labels keep the names.
    func openManagementTab(_ title: String, file: StaticString = #filePath, line: UInt = #line) {
        let tabs = segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 30), debugDescription, file: file, line: line)
        tabs.buttons[title].tap()
        XCTAssertTrue(tabs.buttons[title].isSelected, debugDescription, file: file, line: line)
    }

    /// 扩展's persisted status (全部) and filter menu choices, which another test may have left narrowed.
    func resetExtensionFilters(file: StaticString = #filePath, line: UInt = #line) {
        let scope = segmentedControls["extension.scope"]
        XCTAssertTrue(scope.waitForExistence(timeout: 10), debugDescription, file: file, line: line)
        if !scope.buttons["全部"].isSelected { scope.buttons["全部"].tap() }
        let clear = buttons["extension.filters.clear"]
        if clear.waitForExistence(timeout: 1) { clear.tap() }
        XCTAssertTrue(clear.waitForNonExistence(timeout: 5), debugDescription, file: file, line: line)
    }
}
