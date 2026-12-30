import XCTest

final class TrackingSitesTests: XCTestCase {

    @MainActor
    func testSourceScoresRequireSeparateConsent() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSettings("settings.sourceScores")
        let download = app.switches["scores.download"]
        let upload = app.switches["scores.upload"]
        XCTAssertTrue(download.waitForExistence(timeout: 10))
        XCTAssertEqual(download.value as? String, "0")
        XCTAssertEqual(upload.value as? String, "0")
        upload.switches.firstMatch.tap()
        let prompt = app.alerts.firstMatch
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        prompt.buttons.matching(NSPredicate(format: "label IN %@", ["取消", "Cancel"])).firstMatch.tap()
        XCTAssertEqual(upload.value as? String, "0")
        XCTAssertEqual(download.value as? String, "0")
    }


    @MainActor
    func testExperimentalProgressSyncSettingStartsOffAndPersists() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSettings("settings.tracking.progressSync")
        // The outer element spans the whole row, whose centre is the label; the control itself is nested in it.
        let toggle = app.switches["tracking.progressSync.enabled"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        defer {
            if toggle.exists, toggle.value as? String == "1" { toggle.switches.firstMatch.tap() }
        }
        XCTAssertEqual(toggle.value as? String, "0")
        toggle.switches.firstMatch.tap()
        XCTAssertEqual(toggle.value as? String, "1")
        app.terminate()
        app.launch()
        app.openSettings("settings.tracking.progressSync")
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.value as? String, "1")
        toggle.switches.firstMatch.tap()
        XCTAssertEqual(toggle.value as? String, "0")
    }
    /// The tracking lead at the largest text size, with whatever today's Bangumi schedule returns (skipped offline).
    @MainActor
    func testLargestTextKeepsTrackingLeadReachable() throws {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN", "-space.enabled", "NO",
                               "-browse.local.choice", "site", "-tracking.preferredSite", "5",
                               "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        app.launch()
        app.mainTab("浏览").tap()
        app.showSiteBrowse()
        let details = app.buttons["browse.hero.details"]
        try XCTSkipUnless(details.waitForExistence(timeout: 30), "The schedule needs the network")
        XCTAssertTrue(details.label.hasPrefix("查看《") && details.label.hasSuffix("》详情"), details.label)
        XCTAssertGreaterThanOrEqual(details.frame.height, 44)
        XCTAssertLessThanOrEqual(details.frame.maxX, app.frame.maxX)
        let title = app.descendants(matching: .any).matching(identifier: "browse.hero.title").firstMatch
        XCTAssertTrue(title.exists, app.debugDescription)
        XCTAssertFalse(title.frame.intersects(details.frame), "The button moves under the title")
        let section = app.buttons["browse.hero.all"]
        if section.exists { XCTAssertGreaterThanOrEqual(section.frame.height, 43.5) }
        for _ in 0..<4 where !details.isHittable { app.swipeUp() }
        XCTAssertTrue(details.isHittable, app.debugDescription)
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = "最大字号：追踪头图"; image.lifetime = .keepAlways; add(image)
    }

    @MainActor
    func testSourceSuggestionManagementConfirmsOnlySelectedSources() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("设置").tap()
        let entry = app.buttons["settings.tracking.suggestions"]
        for _ in 0..<6 where !entry.isHittable { app.swipeUp() }
        XCTAssertTrue(entry.waitForExistence(timeout: 10))
        entry.tap()
        let sources = app.buttons["tracking.suggestions.sources"]
        XCTAssertTrue(sources.waitForExistence(timeout: 10))
        sources.tap()
        let selectAll = app.buttons["tracking.suggestions.sources.selectAll"]
        XCTAssertTrue(selectAll.waitForExistence(timeout: 60), app.debugDescription)
        let batch = app.buttons["tracking.suggestions.sources.batch"]
        XCTAssertFalse(batch.isEnabled)
        selectAll.tap()
        XCTAssertTrue(batch.isEnabled)
        batch.tap()
        app.buttons["为来源关闭"].tap()
        let confirm = app.alerts["批量设置自动推荐"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        XCTAssertTrue(confirm.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "其他来源不会改变")).firstMatch.exists)
        confirm.buttons["取消"].tap()
        selectAll.tap()
        XCTAssertFalse(batch.isEnabled)
    }

    @MainActor
    func testTurningOffAutomaticSuggestionsDoesNotHideManualSearch() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("设置").tap()
        let entry = app.buttons["settings.tracking.suggestions"]
        for _ in 0..<6 where !entry.isHittable { app.swipeUp() }
        XCTAssertTrue(entry.waitForExistence(timeout: 10))
        entry.tap()
        let toggle = app.switches["tracking.suggestions.enabled"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        let wasEnabled = toggle.value as? String == "1"
        if wasEnabled { toggle.switches.firstMatch.tap() }
        XCTAssertEqual(toggle.value as? String, "0")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let tracker = app.buttons["settings.tracking"]
        if !tracker.isHittable { app.swipeDown() }
        XCTAssertTrue(tracker.waitForExistence(timeout: 10))
        tracker.tap()
        XCTAssertTrue(app.textFields["tracking.query"].waitForExistence(timeout: 10))
        app.navigationBars.buttons.element(boundBy: 0).tap()
        if !entry.isHittable { app.swipeUp() }
        entry.tap()
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.value as? String, "0")
        if wasEnabled { toggle.switches.firstMatch.tap() }
    }

    @MainActor
    func testBangumiCustomConnectionRejectsInsecureAddresses() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        // The page opens on the manga catalogue, whose own site choice decides whether Bangumi's settings show.
        app.launchArguments += ["-browse.tracking.site.MANGA", "5"]
        app.launch()
        app.mainTab("设置").tap()
        app.buttons["settings.tracking"].tap()
        let connection = app.buttons["tracking.connection"]
        XCTAssertTrue(connection.waitForExistence(timeout: 20))
        if !connection.isHittable { app.swipeUp() }
        connection.tap()
        app.buttons["tracking.bangumi.endpoint"].tap()
        app.buttons["自定义"].tap()
        let address = app.textFields["tracking.bangumi.customEndpoint"]
        XCTAssertTrue(address.waitForExistence(timeout: 5))
        address.tap()
        let current = address.value as? String ?? ""
        address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count + 2))
        address.typeText("http://insecure.invalid")
        app.buttons["使用此接口"].tap()
        XCTAssertTrue(app.staticTexts["请输入完整的 HTTPS 接口地址。"].waitForExistence(timeout: 5))
        app.buttons["tracking.bangumi.endpoint"].tap()
        app.buttons["Bangumi 官方"].tap()
    }

    @MainActor
    func testSevenAccountsAreDiscoverableAndConnectionDoesNotRequireCredentialsForBrowsing() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.openBrowseSection("browse.site.all")
        let entry = app.buttons["sources.tracking"]
        XCTAssertTrue(entry.waitForExistence(timeout: 20))
        entry.tap()
        let tabs = app.segmentedControls["tracking.section"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 20))
        XCTAssertTrue(app.textFields["tracking.query"].exists)
        tabs.buttons["我的账号"].tap()
        for id in [5, 2, 3, 4, 1, 6, 7, 9] {
            let account = app.buttons["tracking.account.\(id)"]
            if !account.isHittable { app.swipeUp() }
            XCTAssertTrue(account.exists, "Missing site \(id)")
        }
        for id in [10] {
            XCTAssertFalse(app.buttons["tracking.account.\(id)"].exists,
                           "Discovery-only site \(id) must not show an account login row")
        }
        app.swipeDown()
        let bangumi = app.buttons["tracking.account.5"]
        if !bangumi.isHittable { app.swipeDown() }
        bangumi.tap()
        XCTAssertTrue(app.navigationBars["Bangumi"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["tracking.connect"].exists)
        app.buttons["使用访问令牌连接"].tap()
        XCTAssertTrue(app.secureTextFields["tracking.token"].waitForExistence(timeout: 5))
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = "追踪账号连接"; image.lifetime = .keepAlways; add(image)
    }

    @MainActor
    func testComickAccountUsesBrowserAuthorizationWithoutTokenEntry() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.openBrowseSection("browse.site.all")
        let entry = app.buttons["sources.tracking"]
        XCTAssertTrue(entry.waitForExistence(timeout: 20))
        entry.tap()
        let tabs = app.segmentedControls["tracking.section"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 20))
        tabs.buttons["我的账号"].tap()
        let comick = app.buttons["tracking.account.11"]
        for _ in 0..<6 where !comick.isHittable { app.swipeUp() }
        XCTAssertTrue(comick.waitForExistence(timeout: 10))
        comick.tap()
        XCTAssertTrue(app.navigationBars["ComicK"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["tracking.connect"].exists)
        XCTAssertFalse(app.secureTextFields["tracking.token"].exists)
        XCTAssertFalse(app.switches["tracking.automatic"].exists)
    }

    @MainActor
    func testCatalogFiltersWebsitesByMediaTypeAndKeepsSearchVisible() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("设置").tap()
        app.buttons["settings.tracking"].tap()
        XCTAssertTrue(app.buttons["tracking.mediaKind"].waitForExistence(timeout: 20))
        XCTAssertFalse(app.buttons["tracking.site.7"].exists, "SIMKL cannot search manga")
        XCTAssertFalse(app.buttons["tracking.site.9"].exists, "TMDB cannot search manga")
        app.buttons["tracking.mediaKind"].tap()
        app.buttons["动画 / 影视"].tap()
        XCTAssertFalse(app.buttons["tracking.site.6"].exists, "MangaUpdates cannot search video")
        let query = app.textFields["tracking.query"]
        XCTAssertTrue(query.exists)
        query.tap(); query.typeText("test-search")
        app.buttons["tracking.search"].tap()
        XCTAssertTrue(app.buttons["清除搜索，浏览榜单"].waitForExistence(timeout: 5))
        app.buttons["清除搜索，浏览榜单"].tap()
        XCTAssertTrue(app.segmentedControls["tracking.ranking"].waitForExistence(timeout: 5))
        XCTAssertEqual(query.value as? String, "搜索作品名称")
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = "追踪网站发现与类型筛选"; image.lifetime = .keepAlways; add(image)
    }
}
