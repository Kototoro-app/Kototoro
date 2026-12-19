import UIKit
import XCTest

final class ProductFlowTests: XCTestCase {
    /// No network or extension fixture is needed: a pinned local novel source exercises the same value route.
    @MainActor
    func testBrowsePinOpensSourceAndReturnsDirectlyToHome() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN",
                               "-browse.local.choice", "local", "-space.enabled", "YES", "-space.kind", "NOVEL",
                               "-sources.layout", "list", "-sources.newOnly", "NO",
                               "-sources.hiddenEcosystems", "MIHON,TSUNDOKU,ANIYOMI,JAR,TVBOX"]
        app.launch()
        app.openSourceCatalog()
        let source = app.buttons["source.LOCAL_NOVEL"]
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription)
        let previouslyPinned = source.label.contains("已置顶")
        if !previouslyPinned {
            source.swipeRight()
            tapMenuItem(app, "置顶")
            let pinned = app.buttons.matching(NSPredicate(format: "identifier == %@ AND label CONTAINS %@",
                                                          "source.LOCAL_NOVEL", "已置顶")).firstMatch
            XCTAssertTrue(pinned.waitForExistence(timeout: 10), app.debugDescription)
        }
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let pin = app.buttons["browse.pin.LOCAL_NOVEL"]
        XCTAssertTrue(pin.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertFalse(app.buttons["browse.market"].exists)
        pin.tap()
        XCTAssertTrue(app.buttons["browse.importLocal"].waitForExistence(timeout: 15), app.debugDescription)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(pin.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertFalse(app.navigationBars["内容源"].exists)
        app.buttons["browse.pins.all"].tap()
        XCTAssertTrue(source.waitForExistence(timeout: 15), app.debugDescription)
        if !previouslyPinned {
            source.swipeRight()
            tapMenuItem(app, "取消置顶")
            app.navigationBars.buttons.element(boundBy: 0).tap()
            XCTAssertTrue(pin.waitForNonExistence(timeout: 10), app.debugDescription)
        }
    }

    /// The iPad sidebar lists favourites categories; they must never add tabs to the iPhone's bar.
    @MainActor
    func testPhoneTabBarKeepsMainTabsWithCategories() throws {
        try XCTSkipIf(UIDevice.current.userInterfaceIdiom != .phone, "iPhone tab bar only")
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN", "-space.enabled", "NO",
                               "-ui-testing"]
        app.launch()
        app.mainTab("作品库").tap()
        let name = "侧栏 \(UUID().uuidString.prefix(6))"
        app.openLibraryMenuItem("category.add")
        let field = app.textFields["category.title"]
        XCTAssertTrue(field.waitForExistence(timeout: 5), app.debugDescription)
        field.tap()
        field.typeText(name)
        app.buttons["category.save"].tap()
        XCTAssertTrue(field.waitForNonExistence(timeout: 10), app.debugDescription)
        for title in ["浏览", "作品库", "记录", "设置", "搜索"] {
            XCTAssertTrue(app.tabBars.buttons[title].exists, app.debugDescription)
        }
        XCTAssertFalse(app.tabBars.buttons[name].exists, app.debugDescription)
    }

    @MainActor
    func testEnglishRecordsAndDownloadsAreLocalized() {
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-space.enabled", "NO"]
        app.launch()
        app.tabBars.buttons["Records"].tap()
        let downloads = app.buttons["timeline.filter.downloads"]
        XCTAssertTrue(downloads.waitForExistence(timeout: 30), app.debugDescription)
        downloads.tap()
        let queue = app.buttons["records.downloads.queue"]
        XCTAssertTrue(queue.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(queue.label.contains("Download queue"), queue.label)
        XCTAssertTrue(queue.label.contains("Download tasks from all spaces"), queue.label)
    }

    @MainActor
    func testChineseRecordsAndDownloadsRemainLocalized() {
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN", "-space.enabled", "NO"]
        app.launch()
        app.tabBars.buttons["记录"].tap()
        let downloads = app.buttons["timeline.filter.downloads"]
        XCTAssertTrue(downloads.waitForExistence(timeout: 30), app.debugDescription)
        downloads.tap()
        let queue = app.buttons["records.downloads.queue"]
        XCTAssertTrue(queue.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(queue.label.contains("下载列表"), queue.label)
        XCTAssertTrue(queue.label.contains("所有内容空间的下载任务"), queue.label)
    }

    @MainActor
    func testEnglishSettingsPagesDoNotShowChineseInterfaceText() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-space.enabled", "NO"]
        app.launch()
        app.tabBars.buttons["Settings"].tap()

        func checkVisibleText(_ page: String) {
            let visible = app.collectionViews.firstMatch.staticTexts.allElementsBoundByIndex.filter(\.isHittable)
            XCTAssertFalse(visible.isEmpty, "No visible settings text on \(page)")
            let labels = visible
                .filter { $0.label.range(of: "[\u{3400}-\u{9FFF}]", options: .regularExpression) != nil }
                .map(\.label)
            XCTAssertTrue(labels.isEmpty, "\(page): \(labels)")
        }

        checkVisibleText("Settings")
        for id in ["settings.reader", "settings.translation", "settings.details", "settings.privacy", "settings.general"] {
            let entry = app.buttons[id]
            for _ in 0..<6 where !entry.isHittable { app.swipeUp() }
            XCTAssertTrue(entry.waitForExistence(timeout: 10), app.debugDescription)
            entry.tap()
            checkVisibleText(id)
            app.navigationBars.buttons.element(boundBy: 0).tap()
        }
    }

    @MainActor
    func testEnglishEmptyTextImportError() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-space.enabled", "NO",
                               "-sources.hiddenKinds", "", "-sources.hiddenEcosystems", "", "-sources.newOnly", "NO"]
        app.launch()
        app.tabBars.buttons["Browse"].tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 30), app.debugDescription)
        field.tap()
        field.typeText("Local novels")
        let source = app.buttons["source.LOCAL_NOVEL"]
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription)
        source.tap()
        app.buttons["browse.importLocal"].tap()
        pickFixture(app, name: "fixture_empty_localized")
        let alert = app.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 20), app.debugDescription)
        let message = alert.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "fixture_empty_localized.txt"))
            .firstMatch
        XCTAssertTrue(message.waitForExistence(timeout: 5), alert.debugDescription)
        XCTAssertTrue(message.label.contains("fixture_empty_localized.txt: Text file is empty"), message.label)
    }

    @MainActor
    private func pickFixture(_ app: XCUIApplication, name: String) {
        let pickerTabs = app.tabBars["DOC.browsingModeTabBar"]
        XCTAssertTrue(pickerTabs.waitForExistence(timeout: 20), app.debugDescription)
        pickerTabs.buttons.matching(NSPredicate(format: "label IN %@", ["Browse", "浏览"])).firstMatch.tap()
        let location = app.cells.matching(NSPredicate(format: "label CONTAINS %@ OR label CONTAINS %@ OR label CONTAINS %@",
                                                      "On My iPhone", "我的iPhone", "我的 iPhone")).firstMatch
        if location.waitForExistence(timeout: 5), location.isHittable { location.tap() }
        let picker = app.collectionViews.firstMatch
        let file = picker.cells.matching(NSPredicate(format: "label CONTAINS %@", name)).firstMatch
        for _ in 0..<8 where !file.exists { picker.swipeUp() }
        for _ in 0..<12 where !file.exists { picker.swipeDown() }
        XCTAssertTrue(file.waitForExistence(timeout: 5), "Stage the picker fixtures first: \(app.debugDescription)")
        for _ in 0..<6 where file.frame.midY < 185 || file.frame.midY > app.frame.maxY - 90 {
            if file.frame.midY < 185 { picker.swipeDown() } else { picker.swipeUp() }
        }
        for cell in picker.cells.allElementsBoundByIndex where cell.isSelected && cell.label != file.label {
            if cell.isHittable { cell.tap() }
        }
        var opened = false
        for _ in 0..<3 where !opened {
            if !file.isSelected { file.tap() }
            let open = app.buttons.matching(NSPredicate(format: "label IN %@", ["Open", "打开"])).firstMatch
            if open.waitForExistence(timeout: 3), open.isEnabled {
                open.tap()
                opened = true
                break
            }
            if pickerTabs.waitForNonExistence(timeout: 2) {
                opened = true
                break
            }
        }
        XCTAssertTrue(pickerTabs.waitForNonExistence(timeout: 15), app.debugDescription)
    }

    @MainActor
    func testEnglishLocalNovelGeneratedChapterTitle() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-space.enabled", "NO",
                               "-sources.hiddenKinds", "", "-sources.hiddenEcosystems", "", "-sources.newOnly", "NO"]
        app.launch()
        app.tabBars.buttons["Browse"].tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 30), app.debugDescription)
        field.tap(); field.typeText("Local novels")
        let source = app.buttons["source.LOCAL_NOVEL"]
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription)
        source.tap()
        app.buttons["browse.importLocal"].tap()
        pickFixture(app, name: "fixture_plain_english")
        let item = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                    "source.content.", "fixture_plain_english")).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 30), app.debugDescription)
        item.tap()
        let chapter = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "chapter.")).firstMatch
        for _ in 0..<6 where !chapter.exists { app.swipeUp() }
        XCTAssertTrue(chapter.waitForExistence(timeout: 20), app.debugDescription)
        let translated = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "Part 1"),
                                                    object: chapter)
        XCTAssertEqual(XCTWaiter.wait(for: [translated], timeout: 20), .completed, chapter.label)
    }

    @MainActor
    func testEnglishUnsupportedBackupError() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-space.enabled", "NO"]
        app.launch()
        app.tabBars.buttons["Settings"].tap()
        let backup = app.buttons["settings.backup"]
        for _ in 0..<6 where !backup.isHittable { app.swipeUp() }
        XCTAssertTrue(backup.waitForExistence(timeout: 10), app.debugDescription)
        backup.tap()
        let restore = app.buttons["backup.import"]
        XCTAssertTrue(restore.waitForExistence(timeout: 10), app.debugDescription)
        restore.tap()
        pickFixture(app, name: "fixture_future_backup")
        let error = app.staticTexts["backup.error"]
        XCTAssertTrue(error.waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertTrue(error.label.contains("This backup version is not supported"), error.label)
    }

    /// Needs at least one favourite. Selection starts from a work's menu and borrows the top bar; the library's
    /// other tools sit in its more menu; a source's listing searches with the field under its title.
    @MainActor
    func testLibrarySelectionFromMenuMoreMenuAndSourceSearchDrawer() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "NO"]
        app.launch()
        func shot(_ name: String) {
            let attachment = XCTAttachment(screenshot: app.screenshot()); attachment.name = name
            attachment.lifetime = .keepAlways; add(attachment)
        }
        app.mainTab("作品库").tap()
        let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite.")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 30), app.debugDescription)
        XCTAssertFalse(app.buttons["library.select"].exists, "Selection has no toolbar button of its own")
        work.press(forDuration: 0.8)
        // Context-menu actions keep only their label in the accessibility tree on iOS 27.
        let selectMany = app.buttons.matching(NSPredicate(format: "identifier == %@ OR label == %@",
                                                          "library.select", "选择多个")).firstMatch
        XCTAssertTrue(selectMany.waitForExistence(timeout: 5), app.debugDescription)
        selectMany.tap()
        let done = app.navigationBars.buttons["library.selectDone"]
        XCTAssertTrue(done.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertTrue(work.isSelected)
        // Batch actions move to the bottom toolbar, where the tabs were.
        XCTAssertTrue(app.toolbars.buttons["library.selection.unfavourite"].isEnabled)
        XCTAssertTrue(app.toolbars.buttons["library.selection.unfavourite"].isHittable,
                      "Nothing (tab bar, resume accessory) may cover the batch actions: \(app.debugDescription)")
        XCTAssertTrue(app.toolbars.buttons["library.selection.migrate"].exists)
        let linkTracker = app.toolbars.buttons["library.selection.linkTracker"]
        XCTAssertTrue(linkTracker.isHittable)
        linkTracker.tap()
        let aniList = app.buttons["library.catalogSite.2"]
        let bangumi = app.buttons["library.catalogSite.5"]
        let searchSites = app.buttons["library.searchTrackerSites"]
        XCTAssertTrue(aniList.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(searchSites.isEnabled, "No queries before sites are chosen")
        aniList.tap()
        bangumi.tap()
        XCTAssertTrue(aniList.isSelected)
        XCTAssertTrue(bangumi.isSelected)
        XCTAssertTrue(searchSites.isEnabled)
        app.buttons["关闭"].firstMatch.tap()
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        XCTAssertTrue(work.isSelected)
        XCTAssertFalse(app.mainTab("浏览").isHittable)
        XCTAssertFalse(app.buttons["library.more"].exists, "Selection replaces the toolbar's buttons")
        shot("Library selection toolbar")
        done.tap()
        XCTAssertTrue(app.buttons["library.more"].waitForExistence(timeout: 5))
        XCTAssertFalse(work.isSelected)
        XCTAssertTrue(app.mainTab("浏览").waitForExistence(timeout: 5))

        app.buttons["library.more"].tap()
        XCTAssertTrue(app.libraryMenuItem("library.migrate").waitForExistence(timeout: 5))
        XCTAssertTrue(app.libraryMenuItem("library.linkTracker").isEnabled)
        shot("Library more menu")
        app.libraryMenuItem("library.duplicates").tap()
        let empty = app.descendants(matching: .any)["duplicates.empty"]
        let merge = app.buttons["duplicates.merge"].firstMatch
        let found = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in empty.exists || merge.exists }, object: nil)
        XCTAssertEqual(XCTWaiter().wait(for: [found], timeout: 30), .completed, app.debugDescription)
        shot("Find duplicates")
        // Fuzzy matching reveals its threshold; a released slider searches again.
        let fuzzy = app.switches["duplicates.fuzzy"]
        XCTAssertTrue(fuzzy.waitForExistence(timeout: 5), app.debugDescription)
        if fuzzy.value as? String == "1" { fuzzy.switches.firstMatch.tap() }
        XCTAssertFalse(app.sliders["duplicates.threshold"].exists)
        fuzzy.switches.firstMatch.tap()
        let slider = app.sliders["duplicates.threshold"]
        XCTAssertTrue(slider.waitForExistence(timeout: 5), app.debugDescription)
        slider.adjust(toNormalizedSliderPosition: 0.2)
        XCTAssertEqual(XCTWaiter().wait(for: [XCTNSPredicateExpectation(
            predicate: NSPredicate { _, _ in empty.exists || merge.exists }, object: nil)], timeout: 30), .completed,
            app.debugDescription)
        shot("Find duplicates fuzzy")
        fuzzy.switches.firstMatch.tap()
        XCTAssertTrue(slider.waitForNonExistence(timeout: 5))
        app.navigationBars.buttons.element(boundBy: 0).tap()

        app.openSourceCatalog()
        let local = app.buttons["source.LOCAL"]
        for _ in 0..<5 where !local.waitForExistence(timeout: 3) { app.swipeUp() }
        XCTAssertTrue(local.exists, app.debugDescription)
        local.tap()
        XCTAssertFalse(app.navigationBars.buttons["搜索"].exists, "The listing has no toolbar search button")
        let field = app.pageSearchField()
        XCTAssertTrue(field.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertEqual(field.placeholderValue?.hasSuffix("中搜索"), true)
        field.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "The field should take focus")
        field.typeText("abc")
        shot("Source search drawer")
        // The drawer's close button: "关闭" beside the field on current systems, "取消" on earlier ones.
        let cancel = app.navigationBars.buttons.matching(NSPredicate(format: "label IN %@", ["关闭", "取消"])).firstMatch
        XCTAssertTrue(cancel.waitForExistence(timeout: 5), app.debugDescription)
        cancel.tap()
        // Closed, and still closed a moment later: the old toolbar search refocused itself right away.
        XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 3), "Cancel closes the search")
        sleep(1)
        XCTAssertFalse(app.keyboards.firstMatch.exists, "The search reopened")
        shot("Source search closed")
    }

    @MainActor
    func testBatchMigrationReviewsTwoWorksAndMissingSourceRecoverySurvivesRestart() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "NO", "-listMode.browse", "grid"]
        app.launch()
        let tag = String(UUID().uuidString.prefix(6))
        let categoryName = "迁移回归 \(tag)"
        let firstSource = "使用排序\(tag)甲"
        let secondSource = "使用排序\(tag)乙"
        app.mainTab("作品库").tap()
        app.openLibraryMenuItem("category.add")
        let field = app.textFields["category.title"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap(); field.typeText(categoryName)
        app.buttons["category.save"].tap()
        XCTAssertTrue(field.waitForNonExistence(timeout: 10))
        importVideoSite(app, url: "http://127.0.0.1:8765/usage-sites.json?run=\(tag)", title: nil)
        let search = app.pageSearchField()
        search.tap(); search.typeText(firstSource)
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                       "source.JSON_TVBOX_", firstSource)).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 15)); source.tap()
        for title in ["测试动画", "测试电影"] {
            let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                         "source.content.", title)).firstMatch
            XCTAssertTrue(work.waitForExistence(timeout: 15))
            work.press(forDuration: 0.8)
            app.buttons["browse.favourite"].tap()
            XCTAssertTrue(app.buttons["favourite.save"].waitForExistence(timeout: 10))
            let category = app.buttons.matching(NSPredicate(format: "identifier MATCHES %@", #"favourite\.category\.[0-9]+"#))
                .allElementsBoundByIndex.first { $0.isHittable }
            XCTAssertNotNil(category, app.debugDescription)
            category?.tap(); app.buttons["favourite.save"].tap()
            XCTAssertTrue(app.buttons["favourite.save"].waitForNonExistence(timeout: 10))
        }
        app.mainTab("作品库").tap()
        app.openLibraryMenuItem("library.migrate")
        XCTAssertTrue(app.segmentedControls["migration.scope"].waitForExistence(timeout: 10))
        let emptySearch = app.pageSearchField()
        emptySearch.tap(); emptySearch.typeText("no-migration-match-\(tag)")
        XCTAssertFalse(app.buttons["migration.selectVisible"].isEnabled,
                       "An empty search must not select invisible favourites")
        app.buttons["清除文本"].firstMatch.tap()
        let closeLibrarySearch = app.navigationBars.buttons["关闭"].firstMatch
        if closeLibrarySearch.exists { closeLibrarySearch.tap() }
        app.segmentedControls["migration.scope"].buttons["按原来源"].tap()
        let origin = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                       "migration.source.", firstSource)).firstMatch
        let originSearch = app.pageSearchField()
        originSearch.tap(); originSearch.typeText(firstSource)
        XCTAssertTrue(origin.waitForExistence(timeout: 10)); origin.tap()
        app.buttons["migration.sources"].tap()
        let done = app.buttons["sourceSelection.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 10))
        XCTAssertTrue(done.isEnabled, "The eligible sources stand selected until the picker is answered")
        app.buttons["sourceSelection.clear"].tap()
        XCTAssertFalse(done.isEnabled, "Clearing the selection must not quietly fall back to every source")
        let targetSearch = app.textFields["sourceSelection.query"]
        XCTAssertTrue(targetSearch.waitForExistence(timeout: 10))
        targetSearch.tap(); targetSearch.typeText(secondSource)
        let targetSource = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                             "sourceSelection.source.", secondSource)).firstMatch
        XCTAssertTrue(targetSource.waitForExistence(timeout: 10))
        XCTAssertFalse(targetSource.isSelected, "A cleared picker leaves every row unselected")
        targetSource.tap()
        XCTAssertTrue(targetSource.isSelected, app.debugDescription)
        done.tap()
        XCTAssertTrue(app.buttons["migration.search"].isEnabled, app.debugDescription)
        app.buttons["migration.search"].tap()
        let workRows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "migration.work."))
        XCTAssertTrue(workRows.firstMatch.waitForExistence(timeout: 10))
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: workRows.firstMatch)
        waitForExpectations(timeout: 30)
        XCTAssertEqual(workRows.count, 2)
        let skipped = workRows.firstMatch
        skipped.tap()
        app.buttons["migration.skip"].tap()
        app.buttons["migration.useExact"].tap()
        XCTAssertEqual(skipped.value as? String, "已跳过", "Bulk matching must respect an explicit skip")
        XCTAssertTrue(app.buttons["migration.execute"].label.contains("1 部"))
        skipped.tap()
        let candidate = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "migration.candidate.")).firstMatch
        XCTAssertTrue(candidate.waitForExistence(timeout: 10), app.debugDescription)
        candidate.tap()
        let execute = app.buttons["migration.execute"]
        for _ in 0..<5 where !execute.isHittable { app.swipeUp() }
        XCTAssertTrue(execute.isEnabled)
        // Selection alone never mutates the library; confirm explicitly, using the safer copy default.
        execute.tap()
        app.buttons["确认复制"].tap()
        let completed = NSPredicate(format: "label CONTAINS %@", "2 部成功")
        expectation(for: completed, evaluatedWith: app.staticTexts["migration.progress"])
        waitForExpectations(timeout: 30)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Batch migration completed with two reviewed targets"; shot.lifetime = .keepAlways; self.add(shot)
        app.terminate(); app.launch()
        app.openSourceCatalog()
        let browseSearch = app.pageSearchField()
        browseSearch.tap(); browseSearch.typeText(secondSource)
        let installedTarget = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                                "source.JSON_TVBOX_", secondSource)).firstMatch
        XCTAssertTrue(installedTarget.waitForExistence(timeout: 10))
        installedTarget.press(forDuration: 0.8)
        app.buttons["删除站点"].tap()
        XCTAssertTrue(installedTarget.waitForNonExistence(timeout: 10))
        // Native search owns keyboard focus and intercepts tab hit-testing until explicitly closed.
        let closeSearch = app.navigationBars.buttons["关闭"].firstMatch
        if closeSearch.waitForExistence(timeout: 3) { closeSearch.tap() }
        app.mainTab("作品库").tap()
        XCTAssertTrue(app.navigationBars["作品库"].waitForExistence(timeout: 10))
        let notice = app.buttons["recovery.notice"]
        XCTAssertTrue(notice.waitForExistence(timeout: 15), app.debugDescription); notice.tap()
        XCTAssertTrue(app.navigationBars["补齐缺失来源"].waitForExistence(timeout: 10))
        let recoverySearch = app.pageSearchField()
        recoverySearch.tap(); recoverySearch.typeText(secondSource)
        let missing = app.staticTexts[secondSource]
        for _ in 0..<8 {
            if missing.waitForExistence(timeout: 1) { break }
            app.swipeUp()
        }
        XCTAssertTrue(missing.waitForExistence(timeout: 10), app.debugDescription)
        let recovery = XCTAttachment(screenshot: app.screenshot())
        recovery.name = "Missing source shows affected library works and migration action"; recovery.lifetime = .keepAlways; self.add(recovery)
        app.terminate(); app.launch()
        app.mainTab("作品库").tap()
        XCTAssertTrue(app.buttons["recovery.notice"].waitForExistence(timeout: 15))
    }

    /// The change-source search shares its picker with batch migration: clearing the selection must stay cleared
    /// instead of silently searching every source again, and the search field narrows the candidate rows.
    @MainActor
    func testChangeSourcePickerRequiresASelectionAndFiltersByName() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "NO", "-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launch()
        let tag = String(UUID().uuidString.prefix(6))
        // The fixture names its two sites by the run tag, so each run imports a distinct pair.
        let originSource = "使用排序\(tag)甲"
        let targetSource = "使用排序\(tag)乙"
        importVideoSite(app, url: "http://127.0.0.1:8765/usage-sites.json?run=\(tag)&grid=1", title: nil)
        // The browse catalog reads imported sites on launch; searching right after the back navigation misses them.
        app.terminate(); app.launch()
        app.openSourceCatalog()
        let search = app.pageSearchField()
        search.tap(); search.typeText(originSource)
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", originSource)).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 15), app.debugDescription); source.tap()
        let work = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                  "source.content.", "测试动画")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 60), app.debugDescription)
        work.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 20), app.debugDescription)
        app.buttons["details.more"].tap()
        XCTAssertTrue(app.buttons["details.changeSource"].waitForExistence(timeout: 5), app.debugDescription)
        app.buttons["details.changeSource"].tap()
        let picker = app.buttons["sourceChange.sources"]
        XCTAssertTrue(picker.waitForExistence(timeout: 10), app.debugDescription)
        picker.tap()
        let done = app.buttons["sourceSelection.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(done.isEnabled, "Every other eligible source is searched until the picker is answered")
        app.buttons["sourceSelection.clear"].tap()
        XCTAssertFalse(done.isEnabled, "Clearing the picker must not fall back to every source")
        app.buttons["sourceSelection.selectVisible"].tap()
        XCTAssertTrue(done.isEnabled, "Selecting the visible rows must satisfy the requirement")

        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "sourceSelection.source."))
        XCTAssertGreaterThan(rows.count, 0, app.debugDescription)
        let query = app.textFields["sourceSelection.query"]
        XCTAssertTrue(query.waitForExistence(timeout: 5), app.debugDescription)
        query.tap(); query.typeText("no-such-source-\(tag)")
        XCTAssertTrue(rows.firstMatch.waitForNonExistence(timeout: 5), "The search field filters the rows")
        app.buttons["sourceSelection.query.clear"].tap()
        XCTAssertTrue(rows.firstMatch.waitForExistence(timeout: 5))
        query.tap(); query.typeText(targetSource)
        let target = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "sourceSelection.source.", targetSource)).firstMatch
        XCTAssertTrue(target.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertEqual(rows.count, 1, "Only the matching source remains listed")
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Change-source picker filters by name"; shot.lifetime = .keepAlways; self.add(shot)
        app.buttons["sourceSelection.clear"].tap()
        rows.firstMatch.tap()
        XCTAssertTrue(done.isEnabled, "The filtered row alone satisfies the requirement")
        done.tap()
        XCTAssertTrue(app.navigationBars["换源"].waitForExistence(timeout: 5), "Applying returns to the search page")
        XCTAssertTrue(app.staticTexts["在 1 个来源中检索可替换的作品"].waitForExistence(timeout: 5),
                      "The answered picker searches only the chosen source")
        app.buttons["sourceChange.sources"].tap()
        XCTAssertTrue(app.buttons["清空选择"].waitForExistence(timeout: 5), "Reopening keeps the answer")
        app.buttons["取消"].firstMatch.tap()
        XCTAssertTrue(app.navigationBars["换源"].waitForExistence(timeout: 5), "Cancelling keeps the search screen")

        let expand = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "sourceChange.expand.")).firstMatch
        XCTAssertTrue(expand.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertEqual(expand.label, "8 个结果")
        XCTAssertEqual(expand.value as? String, "已收起")
        func card(_ title: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                             "sourceChange.candidate.", title)).firstMatch
        }
        let first = card("测试动画 1")
        let second = card("测试动画 2")
        XCTAssertTrue(first.waitForExistence(timeout: 5))
        XCTAssertTrue(second.exists)
        XCTAssertEqual(first.frame.minY, second.frame.minY, accuracy: 4)
        XCTAssertFalse(card("测试动画 5").exists)
        let compact = XCTAttachment(screenshot: app.screenshot())
        compact.name = "Source change compact results"; compact.lifetime = .keepAlways; add(compact)

        expand.tap()
        let fourth = card("测试动画 4")
        let opened = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            expand.value as? String == "已展开" && first.exists && second.exists && fourth.exists &&
                abs(first.frame.minY - second.frame.minY) < 4 && fourth.frame.minY - first.frame.minY > 30
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [opened], timeout: 5), .completed, app.debugDescription)
        let expanded = XCTAttachment(screenshot: app.screenshot())
        expanded.name = "Source change expanded grid"; expanded.lifetime = .keepAlways; add(expanded)
        let last = card("测试动画 8")
        for _ in 0..<3 where !last.isHittable {
            app.swipeUp()
        }
        XCTAssertTrue(last.isHittable, "Vertical page scrolling reaches the last result")
        for _ in 0..<3 where !expand.isHittable {
            app.swipeDown()
        }
        XCTAssertTrue(expand.isHittable, app.debugDescription)
        expand.tap()
        XCTAssertTrue(card("测试动画 5").waitForNonExistence(timeout: 5))
        XCTAssertEqual(expand.value as? String, "已收起")
        first.tap()
        XCTAssertTrue(app.navigationBars["确认换源"].waitForExistence(timeout: 10), app.debugDescription)

    }

    /// The scheduled update check (BackgroundUpdates.run, started by KOTOTORO_RUN_UPDATE_REFRESH) opens the shared
    /// library and runtime on its own, checks the favourites and leaves its result on the records page.
    @MainActor
    func testScheduledUpdateCheckLeavesItsSummaryOnTheRecordsPage() async throws {
        guard (try? await URLSession.shared.data(from: URL(string: "http://127.0.0.1:8765/api.php/provide/vod/")!)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "NO", "-listMode.browse", "grid"]
        app.launch()
        let run = String(UUID().uuidString.prefix(6))
        let siteName = "后台更新 \(run)"
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/?updates=\(run)", title: siteName)
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10))
        search.tap(); search.typeText(siteName)
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", siteName)).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 20)); source.tap()
        let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 20), app.debugDescription)
        work.press(forDuration: 0.8)
        XCTAssertTrue(app.buttons["browse.favourite"].waitForExistence(timeout: 5))
        app.buttons["browse.favourite"].tap()
        // A category of its own, so the work is favourited even on a device with none yet.
        let newCategory = app.buttons["favourite.category.add"]
        XCTAssertTrue(newCategory.waitForExistence(timeout: 10), app.debugDescription)
        newCategory.tap()
        // An alert's field does not carry the identifier set in SwiftUI.
        let title = app.alerts.textFields.firstMatch
        XCTAssertTrue(title.waitForExistence(timeout: 5), app.debugDescription)
        title.typeText("后台更新 \(run)")
        app.alerts.buttons["创建"].tap()
        let category = app.buttons.matching(NSPredicate(format: "identifier MATCHES %@ AND label CONTAINS %@",
                                                        #"favourite\.category\.[0-9]+"#, run)).firstMatch
        for _ in 0..<10 where category.exists && !category.isHittable { app.swipeUp() }
        XCTAssertTrue(category.waitForExistence(timeout: 10), app.debugDescription)
        if category.value as? String == "未选中" { category.tap() }
        app.buttons["favourite.save"].tap()
        XCTAssertTrue(app.buttons["favourite.save"].waitForNonExistence(timeout: 10))

        app.terminate()
        app.launchArguments += ["-updates_background_enabled", "YES"]
        app.launchEnvironment["KOTOTORO_RUN_UPDATE_REFRESH"] = "1"
        app.launch()
        app.mainTab("记录").tap()
        let summary = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "已检查")).firstMatch
        XCTAssertTrue(summary.waitForExistence(timeout: 120), app.debugDescription)
        XCTAssertFalse(summary.label.hasPrefix("已检查 0 部"), summary.label)
        let attachment = XCTAttachment(screenshot: app.screenshot()); attachment.name = "Scheduled update check summary"
        attachment.lifetime = .keepAlways; add(attachment)
        app.buttons["updates.summary.dismiss"].tap()
        XCTAssertTrue(summary.waitForNonExistence(timeout: 5))
    }

    @MainActor
    func testBrowseAndDetailsShareMultiCategoryFavouritesAndBulkSelection() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "NO", "-listMode.browse", "grid"]
        app.launch()
        let run = String(UUID().uuidString.prefix(6))
        let names = ["待读 \(run)", "在读 \(run)", "合集 \(run)"]
        app.mainTab("作品库").tap()
        for name in names {
            app.openLibraryMenuItem("category.add")
            let field = app.textFields["category.title"]
            XCTAssertTrue(field.waitForExistence(timeout: 5))
            field.tap(); field.typeText(name)
            app.buttons["category.save"].tap()
            XCTAssertTrue(field.waitForNonExistence(timeout: 10))
        }
        let siteName = "收藏操作 \(run)"
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/?favourites=\(run)", title: siteName)
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10))
        search.tap(); search.typeText(siteName)
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", siteName)).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 20)); source.tap()
        func work(_ title: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                             "source.content.", title)).firstMatch
        }
        /// The dialog's list is lazy and test devices keep earlier runs' categories, so scroll the row into view.
        func category(_ title: String) -> XCUIElement {
            let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label == %@",
                                                       "favourite.category.", title)).firstMatch
            let any = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite.category.")).firstMatch
            guard any.waitForExistence(timeout: 10) else { return row }
            // The new categories are the last rows: drag the list upward until the row can be tapped.
            for _ in 0..<20 where !row.isHittable {
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
                    .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35)))
            }
            return row
        }
        func openCategories(_ title: String) {
            let item = work(title)
            XCTAssertTrue(item.waitForExistence(timeout: 20), app.debugDescription)
            item.press(forDuration: 0.8)
            XCTAssertTrue(app.buttons["browse.favourite"].waitForExistence(timeout: 5))
            app.buttons["browse.favourite"].tap()
            XCTAssertTrue(category(names[0]).waitForExistence(timeout: 10))
        }
        func save() {
            XCTAssertTrue(app.buttons["favourite.save"].isEnabled, app.debugDescription)
            app.buttons["favourite.save"].tap()
            XCTAssertTrue(app.buttons["favourite.save"].waitForNonExistence(timeout: 10))
        }
        openCategories("测试动画")
        XCTAssertEqual(category(names[0]).value as? String, "未选中")
        category(names[0]).tap()
        app.buttons["favourite.cancel"].tap()
        XCTAssertTrue(app.buttons["favourite.cancel"].waitForNonExistence(timeout: 5))
        openCategories("测试动画")
        XCTAssertEqual(category(names[0]).value as? String, "未选中", "Cancel must not favourite the work")
        category(names[0]).tap(); category(names[1]).tap(); save()

        // Exercise the same selection controls in rows after adding from the grid's context menu.
        app.buttons["list.mode"].tap()
        tapMenuItem(app, "列表")
        app.buttons["list.options.done"].tap()
        work("测试动画").press(forDuration: 0.8)
        XCTAssertTrue(app.buttons["browse.select"].waitForExistence(timeout: 5))
        app.buttons["browse.select"].tap()
        XCTAssertTrue(app.buttons["browse.selection.cancel"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["list.mode"].exists)
        XCTAssertFalse(app.buttons["browse.settings"].exists)
        work("测试电影").tap()
        XCTAssertTrue(work("测试动画").isSelected && work("测试电影").isSelected, app.debugDescription)
        let actionBar = XCTAttachment(screenshot: app.screenshot()); actionBar.name = "Browse bulk selection action bar"
        actionBar.lifetime = .keepAlways; add(actionBar)
        // The batch action sits in the bottom toolbar, in reach while the tabs are hidden.
        let bulkFavourite = app.toolbars.buttons["browse.selection.favourite"]
        XCTAssertTrue(bulkFavourite.waitForExistence(timeout: 5) && bulkFavourite.isHittable, app.debugDescription)
        XCTAssertFalse(app.mainTab("浏览").isHittable)
        bulkFavourite.tap()
        XCTAssertTrue(category(names[0]).waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertEqual(category(names[0]).value as? String, "部分选中")
        XCTAssertEqual(category(names[1]).value as? String, "部分选中")
        category(names[2]).tap()
        let dialog = XCTAttachment(screenshot: app.screenshot()); dialog.name = "Mixed memberships and multi-category selection"
        dialog.lifetime = .keepAlways; add(dialog)
        save()
        XCTAssertFalse(app.buttons["browse.selection.cancel"].exists)

        work("测试动画").tap()
        XCTAssertTrue(app.buttons["details.favourite"].waitForExistence(timeout: 20))
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: app.buttons["details.favourite"])
        waitForExpectations(timeout: 20)
        // A favourited work's heart unfavourites it in one tap; its categories are in the heart's context menu.
        func openDetailsCategories() {
            app.buttons["details.favourite"].press(forDuration: 1)
            let item = app.buttons["收藏分类"]
            XCTAssertTrue(item.waitForExistence(timeout: 5), app.debugDescription)
            item.tap()
        }
        openDetailsCategories()
        XCTAssertTrue(category(names[0]).waitForExistence(timeout: 10))
        for name in names { XCTAssertEqual(category(name).value as? String, "已选中") }
        category(names[1]).tap(); save()
        openDetailsCategories()
        XCTAssertTrue(category(names[0]).waitForExistence(timeout: 10))
        XCTAssertEqual(category(names[0]).value as? String, "已选中")
        XCTAssertEqual(category(names[1]).value as? String, "未选中")
        XCTAssertEqual(category(names[2]).value as? String, "已选中")
        app.buttons["favourite.cancel"].tap()
        XCTAssertTrue(app.buttons["favourite.cancel"].waitForNonExistence(timeout: 5))
        app.navigationBars.buttons.firstMatch.tap()
        openCategories("测试电影")
        XCTAssertEqual(category(names[0]).value as? String, "未选中")
        XCTAssertEqual(category(names[1]).value as? String, "未选中")
        XCTAssertEqual(category(names[2]).value as? String, "已选中")
        app.buttons["favourite.cancel"].tap()
        XCTAssertTrue(app.buttons["favourite.cancel"].waitForNonExistence(timeout: 5))

        // Swiping sideways across a library work switches category without opening that work.
        app.mainTab("作品库").tap()
        let all = app.buttons["category.all"]
        XCTAssertTrue(all.waitForExistence(timeout: 10))
        if !all.isSelected { all.tap() }
        let favourite = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                         "favourite.", "测试动画")).firstMatch
        XCTAssertTrue(favourite.waitForExistence(timeout: 10), app.debugDescription)
        let before = XCTAttachment(screenshot: app.screenshot()); before.name = "Library before swipe"
        before.lifetime = .keepAlways; add(before)
        let start = favourite.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: -220, dy: 0)))
        let after = XCTAttachment(screenshot: app.screenshot()); after.name = "Library after swipe"
        after.lifetime = .keepAlways; add(after)
        expectation(for: NSPredicate(format: "selected == false"), evaluatedWith: all)
        waitForExpectations(timeout: 5)
        XCTAssertFalse(app.buttons["details.favourite"].waitForExistence(timeout: 2),
                       "A swipe over a work must not open it: \(app.debugDescription)")
        XCTAssertTrue(all.isHittable)
        // A plain tap still opens the work.
        all.tap()
        XCTAssertTrue(favourite.waitForExistence(timeout: 10))
        favourite.tap()
        XCTAssertTrue(app.buttons["details.favourite"].waitForExistence(timeout: 20))
    }

    /// A repo hub "导入" link opens the app from outside, imports the repository and installs an APK whose manifest
    /// has no library marker (third-party repositories; Mihon reads the library from the version name).
    /// VomicMH is used because CopyManga is NSFW-flagged and hidden by default.
    @MainActor
    func testExternalRepositoryLinkImportsAndInstallsMarkerlessApk() throws {
        try installRepositoryExtension(packageName: "eu.kanade.tachiyomi.extension.zh.vomicmh")
    }

    @MainActor
    func testCopyMangaInitializesAndPersistsInstallation() throws {
        try installRepositoryExtension(packageName: "eu.kanade.tachiyomi.extension.zh.copymanga")
    }

    @MainActor
    func testMh1234InitializesAndPersistsInstallation() throws {
        try installRepositoryExtension(packageName: "eu.kanade.tachiyomi.extension.zh.mh1234",
            index: "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb", repositoryQuery: "Keiyoushi")
    }

    /// Tsundoku (novel) extension from the NovelSourcery repository: installs, survives relaunch and lists works.
    @MainActor
    func testTsundokuRepositoryInstallsAndBrowses() throws {
        // A Chinese source: only the system's languages are enabled by default, so an English one is not listed.
        try installRepositoryExtension(packageName: "eu.kanade.tachiyomi.novelextension.zh.qimao",
            // The app stores GitHub "raw" links under their raw.githubusercontent.com address.
            index: "https://raw.githubusercontent.com/NovelSourcery/extensions/repo/index.pb", repositoryQuery: "NovelSourcery",
            kind: "TSUNDOKU", sourceTitle: "Qimao")
    }

    /// Aniyomi (video) extension from the yuzono repository: installs, survives relaunch and lists works.
    @MainActor
    func testAniyomiRepositoryInstallsAndBrowses() throws {
        try installRepositoryExtension(packageName: "eu.kanade.tachiyomi.animeextension.zh.xfani",
            index: "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json", repositoryQuery: "anime-repo",
            kind: "ANIYOMI", sourceTitle: "稀饭动漫")
    }

    /// Opens an installed source from the browse list by its title and waits for its first works.
    private func assertSourceLists(_ app: XCUIApplication, ecosystem: String, title: String) {
        // A fresh launch starts on the source list itself rather than the extension management pushed over it.
        // Host stack traces of failed calls go to <data>/source-failures.log.
        app.terminate()
        app.launchEnvironment["KOTOTORO_SOURCE_DIAGNOSTICS"] = "1"
        app.launch()
        app.openSourceCatalog()
        XCTAssertTrue(app.buttons["source.MIHON_524579092615598717"].waitForExistence(timeout: 90))
        let search = app.pageSearchField()
        for _ in 0..<4 where !search.waitForExistence(timeout: 3) { app.collectionViews.firstMatch.swipeDown(velocity: .fast) }
        XCTAssertTrue(search.exists, app.debugDescription)
        search.tap(); search.typeText(title)
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS[c] %@",
                                                      "source.\(ecosystem)_", title)).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 30), "\(title) missing from browse: \(app.debugDescription)")
        source.tap()
        let first = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        let error = app.descendants(matching: .any)["sources.error"]
        _ = XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in first.exists || error.exists },
                                                             object: nil)], timeout: 180)
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = "\(title) listing"
        shot.lifetime = .keepAlways; add(shot)
        XCTAssertTrue(first.exists, "\(title) listing failed: \(error.exists ? error.label : app.debugDescription)")
    }

    @MainActor
    private func installRepositoryExtension(packageName: String,
        index: String = "https://raw.githubusercontent.com/LittleSurvival/copymanga-copy20/repo/index.min.json",
        repositoryQuery: String = "copymanga-copy20", kind: String = "MIHON", sourceTitle: String? = nil) throws {
        continueAfterFailure = false
        let app = XCUIApplication.isolated(); app.launch()
        app.openSourceCatalog()
        guard app.buttons["source.MIHON_524579092615598717"].waitForExistence(timeout: 90) else {
            throw XCTSkip("Requires the real API JVM profile (online)")
        }
        let encoded = index.addingPercentEncoding(withAllowedCharacters: .alphanumerics)!
        app.open(URL(string: "kototoro://add-repo?url=\(encoded)&kind=\(kind)")!)
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 30), "The link should open repositories: \(app.debugDescription)")
        let imported = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            let status = app.staticTexts["repository.status"]
            return (status.exists && status.label.contains("已添加")) || app.descendants(matching: .any)["repository.error"].exists
        }, object: nil)
        wait(for: [imported], timeout: 90)
        XCTAssertFalse(app.descendants(matching: .any)["repository.error"].exists, app.debugDescription)
        app.openManagementTab("仓库")
        let repositorySearch = app.pageSearchField()
        XCTAssertTrue(repositorySearch.waitForExistence(timeout: 10))
        repositorySearch.tap(); repositorySearch.typeText(repositoryQuery + "\n")
        let repository = app.buttons["repository.row.\(kind).\(index)"]
        XCTAssertTrue(repository.waitForExistence(timeout: 30), app.debugDescription)
        repository.tap()
        let extensionSearch = app.searchFields["搜索此仓库的扩展"]
        for _ in 0..<3 where !extensionSearch.exists { app.collectionViews.firstMatch.swipeDown() }
        XCTAssertTrue(extensionSearch.waitForExistence(timeout: 10))
        extensionSearch.tap(); extensionSearch.typeText(packageName + "\n")
        let install = app.buttons["extension.install.\(packageName)"]
        let showAdult = app.buttons["repository.showAdult"]
        if !install.waitForExistence(timeout: 5), showAdult.exists { showAdult.tap() }
        XCTAssertTrue(install.waitForExistence(timeout: 30), app.debugDescription)
        install.tap()
        let reinstall = app.buttons["重新安装"]
        if reinstall.waitForExistence(timeout: 3) { reinstall.tap() }
        let installed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            let status = app.staticTexts["repository.status"]
            return (status.exists && status.label.contains("已安装")) || app.descendants(matching: .any)["repository.error"].exists
        }, object: nil)
        wait(for: [installed], timeout: 300)
        let screenshot = XCTAttachment(screenshot: app.screenshot()); screenshot.lifetime = .keepAlways; add(screenshot)
        XCTAssertFalse(app.descendants(matching: .any)["repository.error"].exists, app.debugDescription)
        XCTAssertTrue(app.staticTexts["repository.status"].label.contains("已安装"))
        XCTAssertTrue(app.buttons["extension.details.\(kind):\(packageName)"].exists, app.debugDescription)
        app.terminate(); app.launch()
        app.openSourceCatalog()
        XCTAssertTrue(app.buttons["source.MIHON_524579092615598717"].waitForExistence(timeout: 90))
        app.buttons["sources.repositories"].tap()
        // Another test may have left the persisted ecosystem filter on a different runtime.
        let ecosystemFilter = app.buttons["extension.ecosystem.clear"]
        if ecosystemFilter.waitForExistence(timeout: 5) { ecosystemFilter.tap() }
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 30))
        search.tap(); search.typeText(packageName + "\n")
        XCTAssertTrue(app.buttons["extension.details.\(kind):\(packageName)"].waitForExistence(timeout: 30),
                      "Installed extension should survive relaunch: \(app.debugDescription)")
        if let sourceTitle { assertSourceLists(app, ecosystem: kind, title: sourceTitle) }
    }

    /// JAR parser repositories from the repo hub: legacy JSON indexes with a plugin.jar entry, and a GitHub
    /// release (UMA). Each shows a readable name and installs from the repository page.
    @MainActor
    func testJarRepositoryShowsNameAndInstallsPlugin() throws {
        let app = XCUIApplication.isolated(); app.launch()
        app.openSourceCatalog()
        let started = Date()
        guard app.buttons["source.MIHON_524579092615598717"].waitForExistence(timeout: 300) else {
            let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = "Extension runtime not ready"
            shot.lifetime = .keepAlways; add(shot)
            throw XCTSkip("Requires the real API JVM profile (online)")
        }
        print("Extension runtime ready after \(Int(Date().timeIntervalSince(started))) s")
        for (index, name) in [
            ("https://raw.githubusercontent.com/skepsun/kototoro-parsers/repo/index.min.json", "skepsun/kototoro-parsers"),
            ("https://raw.githubusercontent.com/skepsun/k-parsers-r/repo/index.min.json", "skepsun/k-parsers-r"),
            ("https://github.com/InvalidDavid/UMA", nil),
        ] {
            installJarRepository(app, index: index, name: name)
            app.terminate(); app.launch()
        }
    }

    @MainActor
    private func installJarRepository(_ app: XCUIApplication, index: String, name: String?) {
        let encoded = index.addingPercentEncoding(withAllowedCharacters: .alphanumerics)!
        app.open(URL(string: "kototoro://add-repo?url=\(encoded)&kind=JAR")!)
        let tabs = app.segmentedControls["repository.tabs"]
        XCTAssertTrue(tabs.waitForExistence(timeout: 30), app.debugDescription)
        let imported = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            let status = app.staticTexts["repository.status"]
            return (status.exists && status.label.contains("已添加")) || app.descendants(matching: .any)["repository.error"].exists
        }, object: nil)
        wait(for: [imported], timeout: 90)
        XCTAssertFalse(app.descendants(matching: .any)["repository.error"].exists, "\(index): \(app.debugDescription)")
        if let name { XCTAssertTrue(app.staticTexts["repository.status"].label.contains(name), app.staticTexts["repository.status"].label) }
        let later = app.buttons["稍后"]
        if later.waitForExistence(timeout: 2) { later.tap() }
        app.openManagementTab("仓库")
        let repository = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "repository.row.JAR.\(index)")).firstMatch
        XCTAssertTrue(repository.waitForExistence(timeout: 30), "\(index): \(app.debugDescription)")
        repository.tap()
        let install = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "extension.install.")).firstMatch
        // Adult plugins (k-parsers-r) are hidden by default; the repository page offers to show them.
        let showAdult = app.buttons["repository.showAdult"]
        if !install.waitForExistence(timeout: 15), showAdult.exists { showAdult.tap() }
        XCTAssertTrue(install.waitForExistence(timeout: 30), "\(index) should be installable: \(app.debugDescription)")
        install.tap()
        let installStarted = Date()
        let reinstall = app.buttons["重新安装"]
        if reinstall.waitForExistence(timeout: 3) { reinstall.tap() }
        let installed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            let status = app.staticTexts["repository.status"]
            return (status.exists && status.label.contains("已安装")) || app.descendants(matching: .any)["repository.error"].exists
        }, object: nil)
        // DEX-only plugins are converted by the interpreter-only embedded JVM (download, conversion and loading).
        wait(for: [installed], timeout: 900)
        print("JAR install \(index) finished after \(Int(Date().timeIntervalSince(installStarted))) s")
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = "JAR install \(index)"
        shot.lifetime = .keepAlways; add(shot)
        let error = app.staticTexts["repository.error"]
        XCTAssertFalse(error.exists, "\(index) install failed: \(error.exists ? error.label : "")")
    }

    @MainActor
    func testRepositoryLinkConvertsApkOnDeviceAndPersistsInstallation() throws {
        let app = XCUIApplication.isolated(); app.launch()
        app.openSourceCatalog()
        guard app.buttons["source.MIHON_524579092615598717"].waitForExistence(timeout: 90) else {
            throw XCTSkip("Requires the real API JVM profile and the local repository fixture")
        }
        app.buttons["sources.repositories"].tap()
        app.openManagementTab("扩展")
        let refreshing = app.descendants(matching: .any)["repository.refreshing"]
        let refreshed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !refreshing.exists }, object: nil)
        wait(for: [refreshed], timeout: 90)
        app.buttons["repository.actions"].tap()
        app.buttons["repository.add"].tap()
        let address = app.textFields["repository.address"]
        XCTAssertTrue(address.waitForExistence(timeout: 30))
        address.tap()
        address.typeText("kototoro://add-repo?url=http%3A%2F%2F127.0.0.1%3A8766%2Findex.min.json&kind=MIHON")
        app.buttons["repository.import"].tap()
        let added = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !address.exists }, object: nil)
        wait(for: [added], timeout: 30)
        app.openManagementTab("仓库")
        let repository = app.buttons["repository.row.MIHON.http://127.0.0.1:8766/index.min.json"]
        XCTAssertTrue(repository.waitForExistence(timeout: 30), app.debugDescription)
        repository.tap()
        let install = app.buttons["extension.install.eu.kanade.tachiyomi.extension.zh.zaimanhua"]
        XCTAssertTrue(install.waitForExistence(timeout: 30), app.debugDescription)
        install.tap()
        let reinstall = app.buttons["重新安装"]
        if reinstall.waitForExistence(timeout: 3) { reinstall.tap() }
        let installed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            let status = app.staticTexts["repository.status"]
            return (status.exists && status.label.contains("已安装")) || app.descendants(matching: .any)["repository.error"].exists
        }, object: nil)
        wait(for: [installed], timeout: 300)
        XCTAssertFalse(app.descendants(matching: .any)["repository.error"].exists, app.debugDescription)
        XCTAssertTrue(app.staticTexts["repository.status"].label.contains("已安装"))
        let screenshot = XCTAttachment(screenshot: app.screenshot()); screenshot.lifetime = .keepAlways; add(screenshot)
        app.terminate(); app.launch()
        app.openSourceCatalog()
        XCTAssertTrue(app.buttons["source.MIHON_524579092615598717"].waitForExistence(timeout: 90), app.debugDescription)
        app.buttons["sources.repositories"].tap()
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 30))
        search.tap()
        search.typeText("eu.kanade.tachiyomi.extension.zh.zaimanhua\n")
        XCTAssertTrue(app.buttons["extension.details.MIHON:eu.kanade.tachiyomi.extension.zh.zaimanhua"]
            .waitForExistence(timeout: 30), app.debugDescription)
        app.buttons["extension.details.MIHON:eu.kanade.tachiyomi.extension.zh.zaimanhua"].tap()
        XCTAssertTrue(app.staticTexts["再漫画"].firstMatch.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(app.buttons["extension.close"].exists)
    }

    @MainActor
    func testCmsFavouritesHistoryAndPlaybackResume() throws {
        let app = XCUIApplication.isolated(); app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/", title: "记录闭环测试")
        // The browse list is long with the real extensions installed; find the new site like a user would.
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap(); search.typeText("记录闭环测试")
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", "记录闭环测试")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription); source.tap()
        let item = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 30)); item.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 30))
        let favourite = app.buttons["details.favourite"]
        XCTAssertTrue(favourite.waitForExistence(timeout: 10))
        if favourite.label == "收藏" {
            favourite.tap()
            let category = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite.category.")).firstMatch
            XCTAssertTrue(category.waitForExistence(timeout: 10))
            category.tap()
            app.buttons["favourite.save"].tap()
            XCTAssertTrue(app.buttons["favourite.save"].waitForNonExistence(timeout: 10))
        }
        let chapter = revealChapter(in: app, timeout: 30)
        XCTAssertTrue(chapter.exists); chapter.tap()
        let position = app.staticTexts["player.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 30))
        let advanced = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            Int(position.label.components(separatedBy: " ").dropFirst().first ?? "") ?? 0 >= 5
        }, object: nil)
        wait(for: [advanced], timeout: 30)
        playerControl(app, "player.close").tap()
        app.terminate(); app.launch()
        app.tabBars.buttons["作品库"].tap()
        // Other tests favourite the same fixture title on other sites; this run's copy is the one with progress.
        let card = app.descendants(matching: .any).matching(NSPredicate(
            format: "identifier BEGINSWITH %@ AND label CONTAINS %@ AND label CONTAINS %@", "favourite.", "测试动画", "已读"))
            .firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 30)); card.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 30))
        let resume = app.detailsReadButton()
        XCTAssertTrue(resume.waitForExistence(timeout: 30), app.debugDescription)
        resume.tap()
        XCTAssertTrue(position.waitForExistence(timeout: 30))
        let resumed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            position.exists && position.label != "已播放 0 秒"
        }, object: nil)
        wait(for: [resumed], timeout: 15)
        playerControl(app, "player.close").tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.tabBars.buttons["记录"].tap()
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "history.")).firstMatch.waitForExistence(timeout: 30))
    }

    private static let largestText = ["-UIPreferredContentSizeCategoryName",
                                      "UICTContentSizeCategoryAccessibilityXXXL"]

    /// The lead and shelves of a work with real reading history, at the largest text size: the title stays clear of
    /// the resume button, the targets stay usable and the details page keeps its reading button.
    @MainActor
    func testLargestTextKeepsLocalHomeAndVideoDetailsUsable() throws {
        continueAfterFailure = false
        let app = XCUIApplication.isolated(); app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/", title: "大字适配测试")
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap(); search.typeText("大字适配测试")
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", "大字适配测试")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription); source.tap()
        let item = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 30)); item.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 30))
        let chapter = revealChapter(in: app, timeout: 30)
        XCTAssertTrue(chapter.exists); chapter.tap()
        let position = app.staticTexts["player.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 30))
        let advanced = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            Int(position.label.components(separatedBy: " ").dropFirst().first ?? "") ?? 0 >= 4
        }, object: nil)
        wait(for: [advanced], timeout: 30)
        playerControl(app, "player.close").tap()
        app.terminate()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN",
                               "-browse.local.choice", "local"] + Self.largestText
        app.launch()
        app.mainTab("浏览").tap()
        let resume = app.buttons["local.hero.resume"].firstMatch
        XCTAssertTrue(resume.waitForExistence(timeout: 30), app.debugDescription)
        for _ in 0..<4 where !resume.isHittable { app.swipeUp() }
        XCTAssertTrue(resume.isHittable, app.debugDescription)
        XCTAssertGreaterThanOrEqual(resume.frame.height, 44)
        let title = app.descendants(matching: .any).matching(identifier: "local.hero.title").firstMatch
        XCTAssertTrue(title.exists, app.debugDescription)
        XCTAssertFalse(title.frame.intersects(resume.frame), "The button moves under the title")
        keepScreenshot(app, "最大字号：头图")
        let history = app.buttons["local.history.all"]
        for _ in 0..<8 where !(history.exists && history.isHittable) { app.swipeUp() }
        XCTAssertTrue(history.isHittable, app.debugDescription)
        XCTAssertGreaterThanOrEqual(history.frame.height, 43.5)
        let card = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND NOT identifier BEGINSWITH %@",
                                                    "local.upNext.", "local.upNext.resume.")).firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(card.label.contains("测试"), card.label)
        for _ in 0..<4 where !card.isHittable { app.swipeUp() }
        keepScreenshot(app, "最大字号：历史卡片")
        card.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 30))
        let read = app.detailsReadButton()
        for _ in 0..<4 where !read.isHittable { app.swipeUp() }
        XCTAssertTrue(read.isHittable, app.debugDescription)
        XCTAssertLessThanOrEqual(read.frame.maxX, app.frame.maxX)
        keepScreenshot(app, "最大字号：视频详情")
    }

    /// The information strip of an imported novel pairs caption and value line by line at the largest text size.
    @MainActor
    func testLargestTextStacksDetailsInformation() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-space.enabled", "NO",
                               "-sources.hiddenKinds", "", "-sources.hiddenEcosystems", "",
                               "-sources.newOnly", "NO"] + Self.largestText
        app.launch()
        app.tabBars.buttons["Browse"].tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 30), app.debugDescription)
        field.tap(); field.typeText("Local novels")
        let source = app.buttons["source.LOCAL_NOVEL"]
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription)
        source.tap()
        app.buttons["browse.importLocal"].tap()
        pickFixture(app, name: "fixture_plain_english")
        let item = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                    "source.content.", "fixture_plain_english")).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 30), app.debugDescription)
        item.tap()
        let chapters = app.buttons["details.meta.chapters"]
        for _ in 0..<6 where !(chapters.exists && chapters.isHittable) { app.swipeUp() }
        XCTAssertTrue(chapters.isHittable, app.debugDescription)
        XCTAssertGreaterThanOrEqual(chapters.frame.height, 44)
        XCTAssertGreaterThan(chapters.frame.width, app.frame.width / 2, "Each item takes its own line")
        keepScreenshot(app, "最大字号：详情信息")
    }

    @MainActor private func keepScreenshot(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// The Kototoro entry of the browse menu: a work read and favourited shows in the lead and the history row.
    @MainActor
    func testLocalBrowseShowsReadingAndFavourites() throws {
        let app = XCUIApplication.isolated(); app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/", title: "本地页测试")
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap(); search.typeText("本地页测试")
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", "本地页测试")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription); source.tap()
        let item = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 30)); item.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 30))
        let chapter = revealChapter(in: app, timeout: 30)
        XCTAssertTrue(chapter.exists); chapter.tap()
        let position = app.staticTexts["player.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 30))
        let advanced = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            Int(position.label.components(separatedBy: " ").dropFirst().first ?? "") ?? 0 >= 4
        }, object: nil)
        wait(for: [advanced], timeout: 30)
        playerControl(app, "player.close").tap()
        app.terminate(); app.launch()
        // With reading history the browse page opens on Kototoro's own page, without a choice made.
        app.tabBars.buttons["浏览"].tap()
        XCTAssertTrue(app.buttons["local.hero.resume"].waitForExistence(timeout: 30), app.debugDescription)
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "local.upNext."))
            .firstMatch.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(app.buttons["local.history.all"].exists)
        XCTAssertTrue(app.buttons["local.suggestions.all"].waitForExistence(timeout: 10))
        keepScreenshot(app, "Kototoro 页：头图与历史")
        app.swipeUp()
        keepScreenshot(app, "Kototoro 页：下半部分")
    }

    /// The tab bar folds away on scrolling down unless the setting is turned off; it is on by default.
    @MainActor
    func testTabBarMinimizeSettingIsOnByDefault() throws {
        let app = XCUIApplication.isolated(); app.launch()
        app.tabBars.buttons["设置"].tap()
        let row = app.buttons["settings.tabBar"]
        XCTAssertTrue(row.waitForExistence(timeout: 20), app.debugDescription)
        row.tap()
        let toggle = app.switches["settings.tabBar.minimize"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertEqual(toggle.value as? String, "1", "Minimizing on scroll is on by default")
        func settles(on value: String) {
            let reached = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
                (toggle.value as? String) == value
            }, object: nil)
            XCTAssertEqual(XCTWaiter().wait(for: [reached], timeout: 5), .completed, "The switch should read \(value)")
        }
        // The row spans the width; its switch sits at the trailing end.
        func flip() { toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap() }
        flip()
        settles(on: "0")
        flip()
        settles(on: "1")
    }

    /// Resuming from the same details page that just played must continue, not restart (no relaunch in between).
    @MainActor
    func testCmsResumeFromSameDetailsAfterPlayback() throws {
        let app = XCUIApplication.isolated(); app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/", title: "同页续播测试")
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap(); search.typeText("同页续播测试")
        let source = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "source.JSON_TVBOX_", "同页续播测试")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription); source.tap()
        let item = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 30)); item.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 30))
        let chapter = revealChapter(in: app, timeout: 30)
        XCTAssertTrue(chapter.exists); chapter.tap()
        let position = app.staticTexts["player.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 30))
        let advanced = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            Int(position.label.components(separatedBy: " ").dropFirst().first ?? "") ?? 0 >= 6
        }, object: nil)
        wait(for: [advanced], timeout: 30)
        playerControl(app, "player.close").tap()
        let resume = app.detailsReadButton()
        XCTAssertTrue(resume.waitForExistence(timeout: 30), app.debugDescription)
        resume.tap()
        XCTAssertTrue(position.waitForExistence(timeout: 30))
        let resumed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            (Int(position.label.components(separatedBy: " ").dropFirst().first ?? "") ?? 0) >= 4
        }, object: nil)
        wait(for: [resumed], timeout: 3)
        playerControl(app, "player.close").tap()
    }

    /// Typing the start of an earlier search offers it under the field; one tap runs that search.
    @MainActor
    func testGlobalSearchSuggestsEarlierSearchesWhileTyping() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments += ["-search.recent", "建议测试作品\n其他搜索"]
        app.launch()
        XCTAssertTrue(app.tabBars.buttons["搜索"].waitForExistence(timeout: 30), app.debugDescription)
        app.tabBars.buttons["搜索"].tap()
        let field = app.pageSearchField()
        XCTAssertTrue(field.waitForExistence(timeout: 10), app.debugDescription)
        field.tap()
        field.typeText("建议")
        let suggestion = app.buttons["search.suggestion.建议测试作品"]
        XCTAssertTrue(suggestion.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(app.buttons["search.suggestion.其他搜索"].exists, "Only searches starting with the typed text")
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = "Search suggestions"
        shot.lifetime = .keepAlways; add(shot)
        suggestion.tap()
        XCTAssertTrue(app.staticTexts["search.progress"].waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertEqual(field.value as? String, "建议测试作品")
        XCTAssertFalse(suggestion.exists, "A submitted search no longer offers itself")
    }

    /// Work cells open their details from the library, from a source listing reached through details, and from search.
    /// Needs at least one favourite.
    @MainActor
    func testWorkLinksOpenDetailsFromLibraryAndGlobalSearch() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "NO"]
        app.launch()
        app.mainTab("作品库").tap()
        let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "favourite.")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 30), app.debugDescription)
        work.tap()
        let title = app.staticTexts["details.title"]
        XCTAssertTrue(title.waitForExistence(timeout: 20), app.debugDescription)
        let name = title.label
        // Details push the source's listing through their own destination; its works must open too.
        let source = app.buttons["details.source"]
        XCTAssertTrue(source.waitForExistence(timeout: 10), app.debugDescription)
        source.tap()
        let listed = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        XCTAssertTrue(listed.waitForExistence(timeout: 30), app.debugDescription)
        listed.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 20), app.debugDescription)
        for _ in 0..<3 where !work.exists { app.navigationBars.buttons["BackButton"].firstMatch.tap() }
        XCTAssertTrue(work.waitForExistence(timeout: 10))

        app.tabBars.buttons["搜索"].tap()
        let field = app.pageSearchField()
        XCTAssertTrue(field.waitForExistence(timeout: 10), app.debugDescription)
        field.tap()
        field.typeText(name + "\n")
        XCTAssertTrue(app.descendants(matching: .any)["search.library"].waitForExistence(timeout: 15), app.debugDescription)
        let result = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "search.result.")).firstMatch
        XCTAssertTrue(result.waitForExistence(timeout: 10), app.debugDescription)
        result.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertEqual(app.staticTexts["details.title"].label, name)
    }
}
