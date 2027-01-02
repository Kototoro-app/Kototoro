import XCTest
import UIKit

final class SuggestionsTests: XCTestCase {
    private func fixtureAiringID(offset: Int = 0, index: Int = 1) -> Int {
        let calendar = Calendar.current
        let day = calendar.date(byAdding: .day, value: offset, to: Date())!
        return ((calendar.component(.weekday, from: day) + 5) % 7 + 1) * 100 + index
    }

    private func fixtureDate(offset: Int = 0) -> String {
        let day = Calendar.current.date(byAdding: .day, value: offset, to: Date())!
        return day.formatted(Date.ISO8601FormatStyle(timeZone: .current).year().month().day())
    }

    @MainActor
    func testWebsiteSearchKeepsItsTitleAndSearchContext() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "YES", "-space.kind", "VIDEO",
            "-sources.layout", "list",
            "-browse.tracking.site.VIDEO", "5", "-browse.tracking.category", "calendar",
            "-tracking.cache.reset", "YES",
            "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launch()
        app.openBrowseSection("browse.hero.all")
        let work = app.buttons["tracking.preview.\(fixtureAiringID())"]
        XCTAssertTrue(work.waitForExistence(timeout: 20))
        work.tap()
        // The work opens as a full details page that already names its site and matches sources on its own; once a
        // source work is bound to it (by an earlier test), the same page opens on that work and searches in its sheet.
        let landing = app.descendants(matching: .any)["tracking.preview.title"]
        let converged = app.buttons["details.switchSource"]
        let opened = NSPredicate { _, _ in landing.exists || converged.exists }
        wait(for: [XCTNSPredicateExpectation(predicate: opened, object: nil)], timeout: 15)
        if landing.exists {
            XCTAssertTrue(app.descendants(matching: .any)["tracking.work.linkedSite"].waitForExistence(timeout: 10),
                          app.debugDescription)
            XCTAssertTrue(app.buttons["tracking.match.menu"].exists, app.debugDescription)
        }
        // A work bound by an earlier test changes its source in the shared panel, which searches by its own title.
        if !landing.exists {
            converged.tap()
            XCTAssertTrue(app.navigationBars["换源"].waitForExistence(timeout: 10), app.debugDescription)
            return
        }
        let searchWork = app.trackingSourceSearch()
        for _ in 0..<4 where !(searchWork.exists && searchWork.isHittable) { app.swipeUp() }
        XCTAssertTrue(searchWork.waitForExistence(timeout: 10))
        searchWork.tap()
        let field = app.searchFields["搜索全部来源中的作品"]
        let found = field.waitForExistence(timeout: 5)
        attach(app, "网站关联搜索上下文")
        XCTAssertTrue(found, app.debugDescription)
        XCTAssertEqual(field.value as? String, "放送作品 \(fixtureAiringID())")
    }

    /// The app lock covers the app while locked, explains when the device has no authentication to offer, and the
    /// background update switch persists (after the system notification prompt).
    @MainActor
    func testAppLockAndBackgroundUpdateSettings() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-app_lock_enabled", "YES"]
        app.launch()
        let lock = app.descendants(matching: .any)["appLock.screen"]
        XCTAssertTrue(lock.waitForExistence(timeout: 15), app.debugDescription)
        // The simulator has no passcode: authentication fails and the app stays covered.
        XCTAssertTrue(app.buttons["appLock.unlock"].waitForExistence(timeout: 10))
        attach(app, "应用锁")
        app.terminate()

        app.launchArguments = []
        app.launch()
        XCTAssertFalse(lock.waitForExistence(timeout: 3))
        app.openSettings("settings.privacy")
        let toggle = app.switches["settings.appLock"]
        for _ in 0..<4 where !toggle.exists { app.swipeUp() }
        XCTAssertTrue(toggle.waitForExistence(timeout: 10), app.debugDescription)
        toggle.tap()
        // Without a passcode or enrolled biometrics the lock cannot be turned on: either the app explains that, or
        // the system authentication fails (or is cancelled) and the switch stays off.
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        if app.alerts["无法开启应用锁"].waitForExistence(timeout: 5) { app.alerts.buttons["好"].tap() }
        let cancel = springboard.buttons.matching(NSPredicate(format: "label IN %@", ["取消", "Cancel"])).firstMatch
        if cancel.waitForExistence(timeout: 2) { cancel.tap() }
        Thread.sleep(forTimeInterval: 1)
        XCTAssertEqual(toggle.value as? String, "0", "The lock is not enabled without a successful authentication")

        app.terminate()
        app.launch()
        app.openSettings("settings.general")
        let updates = app.switches["settings.backgroundUpdates"]
        for _ in 0..<5 where !updates.isHittable { app.swipeUp() }
        // The switch sits at the trailing end of a wide row.
        func flip() { updates.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap() }
        if updates.value as? String == "1" { flip() }
        flip()
        let allow = springboard.buttons.matching(NSPredicate(format: "label IN %@", ["允许", "Allow"])).firstMatch
        if allow.waitForExistence(timeout: 5) { allow.tap() }
        XCTAssertEqual(updates.value as? String, "1")
        app.terminate()
        app.launch()
        app.openSettings("settings.general")
        XCTAssertTrue(updates.waitForExistence(timeout: 10))
        XCTAssertEqual(updates.value as? String, "1", "The background update switch survives a relaunch")
        flip()
    }

    /// Settings is a list of entries only; each opens its page, and Back returns to the list.
    @MainActor
    func testSettingsRootEntriesOpenTheirPages() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("设置").tap()
        XCTAssertTrue(app.buttons["settings.extensions"].waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertFalse(app.switches.firstMatch.exists, "The settings root holds no controls of its own")
        attach(app, "设置首页")
        let pages = [("settings.reader", "阅读器"), ("settings.translation", "翻译"),
                     ("settings.contentSpaces", "内容空间"), ("settings.details", "详情页"),
                     ("settings.downloads", "下载"), ("settings.storage", "存储管理"),
                     ("settings.backup", "备份与同步"), ("settings.tracking", "追踪网站"),
                     ("settings.privacy", "隐私与安全"), ("settings.general", "通用"), ("settings.about", "关于")]
        for (id, title) in pages {
            let entry = app.buttons[id]
            for _ in 0..<4 where !(entry.exists && entry.isHittable) { app.swipeUp() }
            XCTAssertTrue(entry.waitForExistence(timeout: 10), app.debugDescription)
            entry.tap()
            XCTAssertTrue(app.navigationBars[title].waitForExistence(timeout: 10), "\(id): \(app.debugDescription)")
            if id == "settings.backup" {
                XCTAssertTrue(app.buttons["settings.googleDrive"].exists, app.debugDescription)
                XCTAssertTrue(app.buttons["settings.webdav"].exists, app.debugDescription)
            }
            attach(app, title)
            app.navigationBars[title].buttons.element(boundBy: 0).tap()
            XCTAssertTrue(app.navigationBars["设置"].waitForExistence(timeout: 10), app.debugDescription)
        }
    }

    /// The GitHub mirror choice persists and the reachability test reports every mirror (time or timeout).
    @MainActor
    func testGitHubMirrorChoicePersistsAndProbes() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        func openMirrors() {
            app.openSettings("settings.general", "settings.githubMirror")
        }
        openMirrors()
        let mirror = app.buttons["mirror.gh_proxy_com"]
        XCTAssertTrue(mirror.waitForExistence(timeout: 10), app.debugDescription)
        mirror.tap()
        XCTAssertTrue(mirror.isSelected)
        app.terminate()
        app.launch()
        openMirrors()
        XCTAssertTrue(mirror.waitForExistence(timeout: 10))
        XCTAssertTrue(mirror.isSelected, "The mirror choice survives a relaunch")
        let probe = app.buttons["mirror.probe"]
        for _ in 0..<3 where !probe.isHittable { app.swipeUp() }
        probe.tap()
        // The probe row may scroll out of the lazily drawn list; the reported times are what counts.
        let reported = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.staticTexts.matching(NSPredicate(format: "label ENDSWITH %@ OR label CONTAINS %@ OR label == %@",
                                                 " ms", " ms ·", "超时")).count > 0
        }, object: nil)
        wait(for: [reported], timeout: 30)
        attach(app, "GitHub 镜像测速")
        app.swipeDown(); app.swipeDown()
        app.buttons["mirror.native"].tap()
    }

    /// WebDAV backup against Scripts/serve-webdav-fixture.py: connect with Basic credentials, upload under Android's
    /// name, list it, and merge it back through the backup preview.
    @MainActor
    func testWebDavBackupUploadsListsAndRestores() async throws {
        guard (try? await URLSession.shared.data(from: URL(string: "http://127.0.0.1:8766/__files")!)) != nil else {
            throw XCTSkip("Start serve-webdav-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.openSettings("settings.backup", "settings.webdav")
        func fill(_ id: String, _ text: String) {
            let field = app.descendants(matching: .any)[id]
            XCTAssertTrue(field.waitForExistence(timeout: 5), app.debugDescription)
            field.tap()
            if let value = field.value as? String, !value.isEmpty, value != field.placeholderValue {
                field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: value.count))
            }
            field.typeText(text)
        }
        fill("webdav.server", "http://127.0.0.1:8766")
        fill("webdav.path", "backups")
        fill("webdav.user", "kototoro")
        fill("webdav.password", "secret")
        app.buttons["webdav.test"].tap()
        let message = app.staticTexts["webdav.message"]
        XCTAssertTrue(message.waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertEqual(message.label, "连接成功", app.debugDescription)
        app.buttons["webdav.upload"].tap()
        let uploaded = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "已上传 kototoro-v3-work-v1-")).firstMatch
        XCTAssertTrue(uploaded.waitForExistence(timeout: 60), app.debugDescription)
        let file = app.buttons.matching(identifier: "webdav.file").firstMatch
        for _ in 0..<4 where !file.isHittable { app.swipeUp() }
        XCTAssertTrue(file.waitForExistence(timeout: 10), app.debugDescription)
        attach(app, "WebDAV 备份")
        file.tap()
        let restore = app.buttons["webdav.restore"]
        for _ in 0..<4 where !restore.exists { app.swipeDown() }
        XCTAssertTrue(restore.waitForExistence(timeout: 30), app.debugDescription)
        restore.tap()
        let merged = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "已合并")).firstMatch
        XCTAssertTrue(merged.waitForExistence(timeout: 60), app.debugDescription)
    }

    /// Android's tag blacklist: catalog tags and free-form titles are hidden, kept across launches and cleared.
    @MainActor
    func testTagBlacklistSelectsCatalogAndCustomTagsAndPersists() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-global_tag_blacklist", "()"]
        app.launch()
        openTagBlacklist(app)
        let search = app.searchFields["搜索标签"]
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText("恐怖")
        let horror = app.buttons["tags.blacklist.genre.horror"]
        XCTAssertTrue(horror.waitForExistence(timeout: 5), app.debugDescription)
        horror.tap()
        XCTAssertTrue(horror.isSelected, app.debugDescription)
        search.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 2) + "测试自定义词")
        let addRaw = app.buttons["tags.blacklist.addRaw"]
        XCTAssertTrue(addRaw.waitForExistence(timeout: 5), app.debugDescription)
        addRaw.tap()
        attach(app, "标签黑名单")

        app.terminate()
        app.launchArguments = []
        app.launch()
        openTagBlacklist(app)
        let count = app.descendants(matching: .any)["tags.blacklist.count"]
        XCTAssertTrue(count.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(count.label.contains("2") || (count.value as? String) == "2", count.debugDescription)
        XCTAssertTrue(app.staticTexts["测试自定义词"].exists || app.buttons["测试自定义词"].exists, app.debugDescription)
        app.navigationBars.buttons["清空"].tap()
        app.buttons.matching(NSPredicate(format: "label == %@", "清空")).allElementsBoundByIndex.last?.tap()
        XCTAssertTrue(app.navigationBars.buttons["清空"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.navigationBars.buttons["清空"].isEnabled, app.debugDescription)
    }

    private func openTagBlacklist(_ app: XCUIApplication) {
        app.openSettings("settings.privacy", "settings.tagBlacklist")
    }

    @MainActor
    func testGlobalSearchFiltersRemainVisibleWhileTyping() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("搜索").tap()
        let filter = app.buttons["search.filter"]
        XCTAssertTrue(filter.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(filter.isHittable)
        let search = app.pageSearchField()
        search.tap(); search.typeText("测试")
        XCTAssertTrue(app.keyboards.firstMatch.exists)
        XCTAssertTrue(filter.isHittable, "Filters must remain reachable while the system search is active")
        filter.tap()
        XCTAssertTrue(app.switches["仅搜索置顶来源"].exists || app.buttons["仅搜索置顶来源"].exists)
        attach(app, "全局搜索可见筛选")
    }

    /// The search filter's toggles keep its menu open, also once a filter puts a badge on the button.
    @MainActor
    func testGlobalSearchFilterTogglesKeepMenuOpen() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launch()
        app.mainTab("搜索").tap()
        let filter = app.buttons["search.filter"]
        XCTAssertTrue(filter.waitForExistence(timeout: 10), app.debugDescription)
        filter.tap()
        func toggle(_ title: String) -> XCUIElement {
            app.switches[title].exists ? app.switches[title].firstMatch : app.buttons[title].firstMatch
        }
        let pinned = toggle("仅搜索置顶来源")
        XCTAssertTrue(pinned.waitForExistence(timeout: 5), app.debugDescription)
        pinned.tap()
        let adult = toggle("显示成人来源")
        XCTAssertTrue(adult.waitForExistence(timeout: 2) && adult.isHittable,
                      "A filter toggle should keep the menu open: \(app.debugDescription)")
        adult.tap()
        adult.tap()
        XCTAssertTrue(toggle("仅搜索置顶来源").isHittable, "The menu should stay open across toggles")
        attach(app, "全局搜索筛选连续切换")
        // Closed with 仅搜索置顶来源 still on: the button carries the filter badge.
        app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.45)).tap()
        XCTAssertTrue(adult.waitForNonExistence(timeout: 3), app.debugDescription)
        attach(app, "全局搜索按钮的已筛选角标")
        filter.tap()
        XCTAssertTrue(toggle("仅搜索置顶来源").waitForExistence(timeout: 5), app.debugDescription)
        toggle("仅搜索置顶来源").tap()
        XCTAssertTrue(toggle("显示成人来源").isHittable, "The menu should stay open across toggles")
    }

    @MainActor
    func testGlobalSearchNoResultsOffersFilterRetryAndSources() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        // Hide every content type so the search has no target sources and reaches the no-results state deterministically.
        app.launchArguments = ["-search.kinds", "MANGA,NOVEL,VIDEO"]
        app.launch()
        app.mainTab("搜索").tap()
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText("没有结果的作品P1测试\n")
        let noResults = app.descendants(matching: .any)["search.noResults"].firstMatch
        XCTAssertTrue(noResults.waitForExistence(timeout: 10), app.debugDescription)
        let filter = app.descendants(matching: .any)["search.noResults.filter"].firstMatch
        let retry = app.descendants(matching: .any)["search.noResults.retry"].firstMatch
        let sources = app.descendants(matching: .any)["search.noResults.sources"].firstMatch
        if app.keyboards.firstMatch.exists { app.swipeDown() }
        XCTAssertTrue(filter.waitForExistence(timeout: 5) && filter.isHittable, app.debugDescription)
        XCTAssertTrue(retry.exists && retry.isHittable, app.debugDescription)
        XCTAssertTrue(sources.exists && sources.isHittable, app.debugDescription)

        filter.tap()
        XCTAssertTrue(app.switches["仅搜索置顶来源"].waitForExistence(timeout: 5)
                      || app.buttons["仅搜索置顶来源"].waitForExistence(timeout: 5))
        app.navigationBars.firstMatch.tap()
        XCTAssertTrue(retry.waitForExistence(timeout: 5))
        retry.tap()
        XCTAssertTrue(noResults.waitForExistence(timeout: 10), app.debugDescription)

        sources.tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForExistence(timeout: 10), app.debugDescription)
        attach(app, "全局搜索无结果入口")
    }

    @MainActor
    func testWebsiteDetailsSearchesSourcesAndOpensTheBoundWork() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list",
            "-search.pinnedOnly", "NO", "-browse.tracking.site.VIDEO", "5",
            "-browse.tracking.category", "calendar", "-tracking.cache.reset", "YES",
            "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/binding/api.php/provide/vod/", title: "关联搜索测试源")
        app.terminate(); app.launch()
        app.openBrowseSection("browse.hero.all")
        let work = app.buttons["tracking.preview.\(fixtureAiringID())"]
        XCTAssertTrue(work.waitForExistence(timeout: 20))
        work.tap()
        // An earlier run leaves the work bound, and it then opens on its source work: undo that and start over.
        let landing = app.descendants(matching: .any)["tracking.preview.title"]
        let bound = app.buttons["details.switchSource"]
        let opened = NSPredicate { _, _ in landing.exists || bound.exists }
        wait(for: [XCTNSPredicateExpectation(predicate: opened, object: nil)], timeout: 15)
        if !landing.exists {
            let binding = app.buttons["tracking.display.5"]
            for _ in 0..<4 where !(binding.exists && binding.isHittable) { app.swipeUp() }
            binding.press(forDuration: 1.2)
            let unbind = app.buttons["解除关联"]
            XCTAssertTrue(unbind.waitForExistence(timeout: 5), app.debugDescription)
            unbind.tap()
            XCTAssertTrue(binding.waitForNonExistence(timeout: 10), app.debugDescription)
            app.navigationBars.buttons["BackButton"].tap()
            XCTAssertTrue(work.waitForExistence(timeout: 10), app.debugDescription)
            work.tap()
        }
        let searchWork = app.trackingSourceSearch()
        XCTAssertTrue(searchWork.waitForExistence(timeout: 15), app.debugDescription)
        attach(app, "网站作品详情信息卡")
        for _ in 0..<4 where !searchWork.isHittable { app.swipeUp() }
        searchWork.tap()
        let search = app.searchFields["搜索全部来源中的作品"]
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertEqual(search.value as? String, "放送作品 \(fixtureAiringID())")
        search.tap()
        search.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: "放送作品 \(fixtureAiringID())".count))
        // The 256 sites the large catalog test leaves behind all answer “测试动画”; none of them has this work.
        search.typeText("测试电影\n")
        let source = app.staticTexts.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label == %@",
            "search.source.", "关联搜索测试源")).firstMatch
        // Results append in the order sources answer, so this one may sit below rows the lazy list has not built yet.
        let searched = NSPredicate(format: "label BEGINSWITH %@", "已搜索")
        XCTAssertTrue(app.staticTexts["search.progress"].waitForExistence(timeout: 30), app.debugDescription)
        wait(for: [XCTNSPredicateExpectation(predicate: searched, object: app.staticTexts["search.progress"])], timeout: 120)
        for _ in 0..<12 where !source.exists { app.scrollViews.firstMatch.swipeUp() }
        XCTAssertTrue(source.exists, app.debugDescription)
        let sourceName = String(source.identifier.dropFirst("search.source.".count))
        let result = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
            "search.result.\(sourceName).", "测试电影")).firstMatch
        for _ in 0..<6 where !result.isHittable { app.scrollViews.firstMatch.swipeUp() }
        XCTAssertTrue(result.isHittable)
        attach(app, "从网站作品搜索来源")
        result.tap()
        let chosen = app.descendants(matching: .any)["tracking.chosenWork"].firstMatch
        XCTAssertTrue(chosen.waitForExistence(timeout: 10))
        let bind = app.buttons["tracking.bind"]
        XCTAssertTrue(bind.isEnabled)
        attach(app, "确认来源作品关联")
        bind.tap()
        let title = app.staticTexts["details.title"]
        XCTAssertTrue(title.waitForExistence(timeout: 20), app.debugDescription)
        // The page opens under the source's own title and takes the website's once its metadata has loaded.
        let websiteTitle = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label == %@", "放送作品 \(fixtureAiringID())"), object: title)
        XCTAssertEqual(XCTWaiter().wait(for: [websiteTitle], timeout: 10), .completed,
                       "The chosen source work must use the bound website metadata, shows \(title.label)")
        attach(app, "关联后打开来源作品")
        // The work loaded on the same page, which keeps the way to another source, and one step back leaves it.
        XCTAssertTrue(app.buttons["details.switchSource"].waitForExistence(timeout: 10), app.debugDescription)
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(work.waitForExistence(timeout: 10), "Choosing a source must not push a second details page")
        // Opened again, the bound work is found locally and shown at once, without searching sources.
        work.tap()
        XCTAssertTrue(title.waitForExistence(timeout: 20), app.debugDescription)
        let reopenedTitle = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label == %@", "放送作品 \(fixtureAiringID())"), object: title)
        XCTAssertEqual(XCTWaiter().wait(for: [reopenedTitle], timeout: 10), .completed, "Shows \(title.label)")
        XCTAssertFalse(app.descendants(matching: .any)["tracking.preview.title"].exists)
        attach(app, "再次打开直接进入已关联作品")
    }

    @MainActor
    func testManualWebsiteRefreshBypassesFreshCache() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        func requestCount() async throws -> Int {
            let (data, _) = try await URLSession.shared.data(for: health)
            return try XCTUnwrap((JSONSerialization.jsonObject(with: data) as? [String: Any])?["calendarRequests"] as? Int)
        }
        guard (try? await requestCount()) != nil else {
            throw XCTSkip("Start the updated serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list",
            "-browse.tracking.site.VIDEO", "5", "-browse.tracking.category", "calendar",
            "-tracking.cache.reset", "YES",
            "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launch()
        app.openBrowseSection("browse.hero.all")
        XCTAssertTrue(app.buttons["tracking.preview.\(fixtureAiringID())"].waitForExistence(timeout: 20))
        let before = try await requestCount()
        app.buttons["discovery.menu"].tap()
        let refresh = app.buttons["discovery.refresh"]
        XCTAssertTrue(refresh.isEnabled)
        refresh.tap()
        let deadline = Date().addingTimeInterval(10)
        var after = before
        while Date() < deadline && after == before {
            try await Task.sleep(for: .milliseconds(100))
            after = try await requestCount()
        }
        XCTAssertGreaterThan(after, before, "Manual refresh must reach the server inside the cache window")
        XCTAssertTrue(app.buttons["tracking.preview.\(fixtureAiringID())"].exists, "Keep the results visible while refreshing")
    }

    @MainActor
    func testSourceSearchAndFiltersPreserveDraftChoicesUntilSave() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "NO", "-sources.layout", "list"]
        app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/", title: "推荐筛选测试")
        app.terminate()
        app.launch()
        app.openSuggestions()
        app.buttons["suggestions.settings"].tap()
        let tags = app.textFields["suggestions.preferredTags"]
        XCTAssertTrue(tags.waitForExistence(timeout: 10))
        tags.tap()
        if let text = tags.value as? String, text != tags.placeholderValue {
            tags.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: text.count))
        }
        tags.typeText("source-draft")
        app.buttons["suggestions.sources"].tap()
        let search = app.pageSearchField()
        XCTAssertTrue(search.exists)
        search.tap(); search.typeText("推荐筛选测试")
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
            "suggestions.source.", "推荐筛选测试")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), app.debugDescription)
        let identifier = row.identifier
        row.tap(); app.buttons["优先推荐"].tap()
        func filterChoice(_ title: String) {
            app.buttons["suggestions.sources.filter"].tap()
            app.buttons["推荐状态"].tap()
            app.buttons[title].tap()
        }
        filterChoice("不推荐")
        XCTAssertFalse(app.buttons[identifier].exists, "Filtering must hide the preferred source")
        filterChoice("优先推荐")
        XCTAssertTrue(app.buttons[identifier].waitForExistence(timeout: 5), "Filtering must preserve the draft choice")
        attach(app, "推荐来源搜索与状态筛选")
        if !app.navigationBars.buttons["推荐偏好"].exists {
            let close = app.buttons["关闭"].firstMatch
            if close.exists { close.tap() } else { app.buttons["取消"].tap() }
        }
        app.navigationBars.buttons["推荐偏好"].tap()
        XCTAssertEqual(tags.value as? String, "source-draft", "Returning must not reload the unsaved draft")
        app.buttons["suggestions.save"].tap()
        app.buttons["suggestions.settings"].tap()
        app.buttons["suggestions.sources"].tap()
        filterChoice("优先推荐")
        let saved = app.buttons[identifier]
        XCTAssertTrue(saved.waitForExistence(timeout: 10), "Saving must retain a choice hidden by other filters")
        saved.tap(); app.buttons["不推荐"].tap()
        app.navigationBars.buttons["推荐偏好"].tap()
        app.buttons["取消"].tap()
        app.buttons["suggestions.settings"].tap()
        app.buttons["suggestions.sources"].tap()
        filterChoice("优先推荐")
        XCTAssertTrue(app.buttons[identifier].waitForExistence(timeout: 5), "Cancel must discard the new draft")
    }

    @MainActor
    func testRecommendationPagesKeepDisplayModesSeparate() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "NO",
            "-browse.tracking.site", "5", "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launch()
        // Both full pages are reached from the browse home's “全部”; each keeps its own display mode.
        func personal() { app.openSuggestions() }
        func website() { app.openBrowseSection("browse.site.all") }
        personal()
        func choose(_ mode: String) {
            app.buttons["list.mode"].tap()
            let option = app.buttons["list.options.mode.\(mode)"]
            XCTAssertTrue(option.waitForExistence(timeout: 5))
            option.tap()
            app.buttons["list.options.done"].tap()
        }
        choose("list")
        website()
        choose("grid")
        personal()
        app.buttons["list.mode"].tap()
        XCTAssertTrue(app.buttons["list.options.mode.list"].isSelected)
        app.buttons["list.options.done"].tap()
        website()
        app.buttons["list.mode"].tap()
        XCTAssertTrue(app.buttons["list.options.mode.grid"].isSelected)
    }

    @MainActor
    func testWebsiteCalendarSelectionAndRecommendationPagesFollowSpace() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        let common = ["-suggestions", "YES", "-suggestions_preferred_tags", "动画",
                      "-sources.layout", "list", "-space.enabled", "YES",
                      "-browse.tracking.site.VIDEO", "5", "-browse.tracking.site.MANGA", "5", "-browse.tracking.site.NOVEL", "5",
                      "-browse.tracking.category", "calendar", "-tracking.cache.reset", "YES",
                      "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launchArguments = common + ["-space.kind", "VIDEO"]
        app.launch()
        func showWebsiteShelf() {
            app.openBrowseSection("browse.hero.all")
        }
        showWebsiteShelf()
        let calendarWork = app.buttons["tracking.preview.\(fixtureAiringID())"]
        XCTAssertTrue(calendarWork.waitForExistence(timeout: 25), app.debugDescription)
        XCTAssertTrue(app.buttons["tracking.preview.\(fixtureAiringID(index: 2))"].exists)
        attach(app, "视频空间网站放送")
        app.buttons["sources.tracking"].tap()
        let calendar = app.segmentedControls["tracking.ranking"].buttons["每日放送"]
        XCTAssertTrue(calendar.waitForExistence(timeout: 10))
        XCTAssertTrue(calendar.isSelected)
        XCTAssertTrue(app.buttons["tracking.result.\(fixtureAiringID())"].waitForExistence(timeout: 15))
        app.terminate()

        app.launchArguments = common + ["-space.kind", "MANGA"]
        app.launch()
        showWebsiteShelf()
        // The manga home leads with Bangumi's new volumes; its other sections sit in the discovery page's section bar.
        XCTAssertTrue(app.buttons["tracking.preview.3901"].waitForExistence(timeout: 25), app.debugDescription)
        XCTAssertTrue(app.buttons["discovery.section.new_releases"].isSelected)
        app.buttons["discovery.section.recent_heat"].tap()
        let manga = app.buttons["tracking.preview.901"]
        XCTAssertTrue(manga.waitForExistence(timeout: 25), app.debugDescription)
        XCTAssertTrue(manga.label.contains("推荐漫画"))
        XCTAssertFalse(app.buttons["tracking.preview.\(fixtureAiringID())"].exists, "Video calendar must disappear in manga space")
        app.openSuggestions()
        XCTAssertTrue(app.buttons["suggestions.settings"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                      "suggestion.", "测试动画")).firstMatch.exists)
        showWebsiteShelf()
        XCTAssertTrue(app.buttons["discovery.section.rating"].waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertFalse(app.buttons["discovery.section.calendar"].exists, "Calendar is unavailable outside video")
        XCTAssertFalse(app.buttons["内容类型"].exists, "Media type is controlled by Space")
        attach(app, "漫画空间与网站分区选择")
        app.terminate()
        app.launchArguments = common + ["-space.kind", "", "-browse.tracking.kind", "NOVEL"]
        app.launch()
        showWebsiteShelf()
        XCTAssertTrue(app.buttons["tracking.preview.4901"].waitForExistence(timeout: 20), app.debugDescription)
        app.buttons["discovery.section.recent_heat"].tap()
        XCTAssertTrue(app.buttons["tracking.preview.1901"].waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertFalse(app.buttons["tracking.preview.901"].exists)
        XCTAssertFalse(app.buttons["tracking.preview.2901"].exists)
        attach(app, "全部空间小说榜单")
    }

    @MainActor
    func testBrowsePagesFollowTodayAndExactSelectedDate() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "YES", "-space.kind", "",
            "-browse.tracking.kind", "VIDEO", "-browse.tracking.site.VIDEO", "5",
            "-tracking.cache.reset", "YES",
            "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launch()
        app.mainTab("浏览").tap()
        // The position sits in the page's own top line; only the page on screen carries the identifier.
        let position = app.staticTexts["browse.hero.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 20), app.debugDescription)
        // Accept either the localized accessibility label or its compact visible form.
        let firstPagePattern = #"[^0-9]*1[^0-9]+12[^0-9]*"#
        let secondPagePattern = #"[^0-9]*2[^0-9]+12[^0-9]*"#
        XCTAssertNotNil(position.label.range(of: firstPagePattern, options: .regularExpression),
                        "Expected page 1 of the 12 fixture works, got: \(position.label)")
        // The plain identifiers follow the current work, the one the artwork and tint behind the lead are drawn from:
        // a swipe that only moved the pages would leave them (and the cover) on the first work.
        let heroTitle = app.descendants(matching: .any).matching(identifier: "browse.hero.title").firstMatch
        let heroDetails = app.buttons["browse.hero.details"].firstMatch
        let firstWork = "放送作品 \(fixtureAiringID(index: 1))"
        let secondWork = "放送作品 \(fixtureAiringID(index: 2))"
        XCTAssertTrue(heroTitle.label.contains(firstWork), "Expected \(firstWork), got: \(heroTitle.label)")
        app.scrollViews["browse.hero.pages"].swipeLeft()
        let turned = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label MATCHES %@", secondPagePattern), object: position
        )
        await fulfillment(of: [turned], timeout: 5)
        XCTAssertTrue(heroTitle.label.contains(secondWork), "Expected \(secondWork), got: \(heroTitle.label)")
        XCTAssertTrue(heroDetails.label.contains(secondWork), "Expected \(secondWork), got: \(heroDetails.label)")
        heroDetails.tap()
        let search = app.buttons["tracking.searchWork"]
        XCTAssertTrue(search.waitForExistence(timeout: 15), app.debugDescription)
        for _ in 0..<4 where !search.isHittable { app.swipeUp() }
        search.tap()
        let field = app.searchFields["搜索全部来源中的作品"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        XCTAssertEqual(field.value as? String, "放送作品 \(fixtureAiringID(index: 2))")

        app.terminate()
        app.launch()
        app.openBrowseSection("browse.hero.all")
        XCTAssertTrue(app.buttons["tracking.preview.\(fixtureAiringID())"].waitForExistence(timeout: 20))
        let day1 = app.buttons["discovery.day.\(fixtureDate(offset: 1))"]
        XCTAssertTrue(day1.waitForExistence(timeout: 10), app.debugDescription)
        day1.tap()
        let day6 = app.buttons["discovery.day.\(fixtureDate(offset: 6))"]
        for _ in 0..<3 where !(day6.exists && day6.isHittable) { day1.swipeLeft() }
        XCTAssertTrue(day6.waitForExistence(timeout: 5), app.debugDescription)
        day6.tap()
        let lastDateWork = app.buttons["tracking.preview.\(fixtureAiringID(offset: 6))"]
        XCTAssertTrue(lastDateWork.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertFalse(app.buttons["tracking.preview.\(fixtureAiringID(offset: 1))"].exists)
        app.buttons["sources.tracking"].tap()
        XCTAssertTrue(app.buttons["tracking.result.\(fixtureAiringID(offset: 6))"].waitForExistence(timeout: 15))
    }

    /// The home previews two of the site's native sections; each “全部” opens that section on the discovery page, whose
    /// notes, option sections and section memory follow the selection.
    @MainActor
    func testHomeSectionsOpenTheirDiscoverySections() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list",
            "-browse.tracking.site.VIDEO", "5", "-tracking.discovery.sections", "", "-tracking.discovery.options", "",
            "-tracking.cache.reset", "YES",
            "-tracking.bangumi.apiBase", "http://127.0.0.1:8765/tracking"]
        app.launch()
        app.mainTab("浏览").tap()
        // Bangumi's video home: today's airing calendar leads at the top (`browse.hero.all`) and stays below as the
        // first rail with its day strip (`browse.site.all`), followed by recent heat (`browse.site.all.recent_heat`).
        XCTAssertTrue(app.buttons["browse.hero.all"].waitForExistence(timeout: 30), app.debugDescription)
        let calendar = app.buttons["browse.site.all"]
        XCTAssertTrue(calendar.waitForExistence(timeout: 30), app.debugDescription)
        for _ in 0..<6 where !calendar.isHittable { app.swipeUp() }
        XCTAssertTrue(app.buttons["browse.schedule.day.1"].exists, "The calendar rail must keep its day strip")
        let first = app.buttons["browse.site.all.recent_heat"]
        for _ in 0..<6 where !first.exists { app.swipeUp() }
        XCTAssertTrue(first.exists, app.debugDescription)
        XCTAssertTrue(app.staticTexts["browse.site.note.recent_heat"].exists, app.debugDescription)
        XCTAssertTrue(app.buttons["browse.site.2901"].waitForExistence(timeout: 20), app.debugDescription)
        for _ in 0..<6 where !first.isHittable { app.swipeUp() }
        attach(app, "浏览首页的两个站点分区")
        first.tap()
        XCTAssertTrue(app.buttons["discovery.section.recent_heat"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["discovery.section.recent_heat"].isSelected)
        XCTAssertTrue(app.buttons["tracking.preview.2901"].waitForExistence(timeout: 20), app.debugDescription)

        // All-time charts say so.
        app.buttons["discovery.section.rating"].tap()
        let note = app.descendants(matching: .any)["discovery.note"].firstMatch
        XCTAssertTrue(note.waitForExistence(timeout: 10))
        XCTAssertTrue(note.label.contains("全时期"), note.label)

        // A tag section waits for a choice, then loads that tag.
        app.buttons["discovery.section.tag"].tap()
        let option = app.buttons["discovery.option.原创"]
        XCTAssertTrue(option.waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["tracking.preview.2901"].exists, "A tag section must not load before a tag is chosen")
        option.tap()
        XCTAssertTrue(app.buttons["tracking.preview.2901"].waitForExistence(timeout: 20), app.debugDescription)
        attach(app, "发现页标签分区")

        // The lead's “全部” opens its own section, today's airing calendar.
        app.navigationBars.buttons["BackButton"].tap()
        app.openBrowseSection("browse.hero.all")
        XCTAssertTrue(app.buttons["discovery.section.calendar"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["discovery.section.calendar"].isSelected)
        XCTAssertTrue(app.buttons["tracking.preview.\(fixtureAiringID())"].waitForExistence(timeout: 20))
    }

    @MainActor
    func testBrowseEntryPreservesMainTabsAndPreferencesCanBeSaved() {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "NO", "-sources.layout", "list"]
        app.launch()
        // The app opens on 浏览, the first tab, without a tap.
        let browseTab = app.mainTab("浏览")
        XCTAssertTrue(browseTab.waitForExistence(timeout: 30), app.debugDescription)
        XCTAssertTrue(browseTab.isSelected, "The app should launch on the browse tab")
        XCTAssertTrue(app.buttons["browse.sources"].waitForExistence(timeout: 30), app.debugDescription)
        let frames = ["浏览", "作品库", "记录", "设置"].map { app.tabBars.buttons[$0].frame }
        // A bottom tab bar lays tabs out in a row; a sidebar (iPad) stacks them in the same order top to bottom.
        let positions = Set(frames.map(\.minY)).count == 1 ? frames.map(\.minX) : frames.map(\.minY)
        XCTAssertEqual(positions, positions.sorted(), "浏览 should lead the tab bar")
        for title in ["浏览", "作品库", "记录", "设置"] { XCTAssertTrue(app.tabBars.buttons[title].exists) }
        XCTAssertFalse(app.tabBars.buttons["为你推荐"].exists)
        XCTAssertFalse(app.buttons["local.suggestions.all"].exists, "A tracking site's page has no local suggestions")
        app.showLocalBrowse()
        let entry = app.buttons["local.suggestions.all"]
        if !entry.waitForExistence(timeout: 8) {
            for _ in 0..<12 where !entry.exists { app.swipeUp() }
        }
        XCTAssertTrue(entry.waitForExistence(timeout: 20), app.debugDescription)
        for _ in 0..<10 where !entry.isHittable { app.swipeUp() }
        attach(app, "Kototoro 页推荐入口")
        entry.tap()
        XCTAssertTrue(app.buttons["suggestions.enable"].waitForExistence(timeout: 10))
        app.buttons["suggestions.settings"].tap()
        let preferred = app.textFields["suggestions.preferredTags"]
        XCTAssertTrue(preferred.waitForExistence(timeout: 10))
        preferred.tap()
        if let text = preferred.value as? String, text != preferred.placeholderValue {
            preferred.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: text.count))
        }
        preferred.typeText("奇幻, 冒险")
        app.buttons["suggestions.save"].tap()
        app.buttons["suggestions.settings"].tap()
        XCTAssertEqual(app.textFields["suggestions.preferredTags"].value as? String, "奇幻, 冒险")
        attach(app, "推荐偏好")
        // The adult-content page belongs to the draft too: Cancel drops what was chosen there.
        let adult = app.buttons["suggestions.adult"]
        XCTAssertTrue(adult.label.contains("不会推荐"), app.debugDescription)
        adult.tap()
        let shown = app.buttons["adult.choice.shown"]
        XCTAssertTrue(shown.waitForExistence(timeout: 5), app.debugDescription)
        shown.tap()
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(adult.waitForExistence(timeout: 5) && !adult.label.contains("不会推荐"), app.debugDescription)
        app.buttons["取消"].tap()
        app.buttons["suggestions.settings"].tap()
        XCTAssertTrue(adult.waitForExistence(timeout: 5) && adult.label.contains("不会推荐"), app.debugDescription)
        app.buttons["取消"].tap()
    }

    @MainActor
    func testLargeRecommendationCatalogKeepsDetailsUsable() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "YES", "-suggestions_preferred_tags", "动画",
                               "-suggestions_exclude_tags", "", "-suggestions.updatedAt", "0",
                               "-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list"]
        app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/recommendation-sites.json", title: nil)
        app.terminate(); app.launch()
        app.openSuggestions()
        let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "suggestion.")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 60), app.debugDescription)
        let openedAt = Date()
        work.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 10))
        XCTAssertLessThan(Date().timeIntervalSince(openedAt), 5,
                          "A large recommendation catalog must not block details navigation")
        for _ in 0..<3 {
            let startedAt = Date()
            app.buttons["details.more"].tap()
            XCTAssertLessThan(Date().timeIntervalSince(startedAt), 5,
                              "The recommendation catalog must not block controls on the details screen")
            XCTAssertTrue(app.buttons["details.changeSource"].waitForExistence(timeout: 3))
            app.navigationBars.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.08, dy: 0.15)).tap()
            XCTAssertTrue(app.buttons["details.changeSource"].waitForNonExistence(timeout: 3))
        }
        attach(app, "大量推荐进入视频详情")
    }

    @MainActor
    func testRecommendationsFromNativeSourceOpenDetails() async throws {
        // The fixture also exercises the unfiltered fallback for sources with no matching preference tag.
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "YES", "-suggestions_preferred_tags", "动画",
                               "-suggestions_exclude_tags", "", "-suggestions.updatedAt", "0",
                               "-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list"]
        app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/api.php/provide/vod/", title: "推荐测试来源")
        app.terminate()
        app.launch()
        app.openSuggestions()
        let work = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                    "suggestion.", "测试动画")).firstMatch
        XCTAssertTrue(work.waitForExistence(timeout: 90), app.debugDescription)
        attach(app, "为你推荐作品列表")
        let openedAt = Date()
        work.tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertEqual(app.staticTexts["details.title"].label, "测试动画")
        XCTAssertLessThan(Date().timeIntervalSince(openedAt), 5, "Opening a cached recommendation must stay responsive")
        let episodeProgress = app.buttons.matching(NSPredicate(format: "label MATCHES %@", "全部剧集，[0-9]+/[0-9]+"))
            .firstMatch
        XCTAssertTrue(episodeProgress.waitForExistence(timeout: 10),
                      "Video details keep the Android episode progress row above the summary")
        for _ in 0..<3 {
            let startedAt = Date()
            app.buttons["details.more"].tap()
            XCTAssertLessThan(Date().timeIntervalSince(startedAt), 5,
                              "Opening a details control must stay responsive after navigation")
            XCTAssertTrue(app.buttons["details.changeSource"].waitForExistence(timeout: 3))
            app.navigationBars.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.08, dy: 0.15)).tap()
            XCTAssertTrue(app.buttons["details.changeSource"].waitForNonExistence(timeout: 3))
        }
        attach(app, "推荐视频详情控件")
        let line = app.descendants(matching: .any)["details.line"].firstMatch
        XCTAssertTrue(line.waitForExistence(timeout: 5))
        line.tap(); tapMenuItem(app, "备用")
        let episodes = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "chapter."))
        XCTAssertEqual(episodes.count, 1, "The backup line has only one episode")
        line.tap(); tapMenuItem(app, "高清")
        XCTAssertEqual(episodes.count, 2)
        let firstEpisode = episodes.firstMatch
        for _ in 0..<3 where !firstEpisode.isHittable { app.collectionViews.firstMatch.swipeUp() }
        XCTAssertTrue(firstEpisode.isHittable)
        firstEpisode.tap()
        let position = app.staticTexts["player.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 20))
        let advancing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label != %@ AND label != %@",
            "已播放 0 秒", ""), object: position)
        XCTAssertEqual(XCTWaiter.wait(for: [advancing], timeout: 20), .completed)
        XCTAssertFalse(app.staticTexts["player.error"].exists)
        playerControl(app, "player.close").tap()
        XCTAssertTrue(app.staticTexts["details.title"].waitForExistence(timeout: 10))
        attach(app, "视频选集播放后返回详情")
    }

    /// Swiping the Kototoro page's lead makes the page on screen the current work, both ways: its position, title and
    /// button carry the plain identifiers, and the artwork behind the lead is drawn from that same work. The pages used
    /// to move while the current work (and so the cover) stayed on the first one.
    @MainActor
    func testLocalHeroSwipeTurnsTheCurrentWork() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        // Works only this run has, so the lead's “为你推荐” pages are several and none was opened before.
        let run = String(UUID().uuidString.prefix(6))
        let prefix = "回位\(run) "
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "YES", "-suggestions_preferred_tags", "",
                               "-suggestions_exclude_tags", "动画,电影", "-suggestions.updatedAt", "0",
                               "-browse.local.choice", "local", "-community_enabled", "NO",
                               "-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list"]
        app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/browse-return/\(run)/sites.json", title: nil)
        app.terminate()
        app.launch()
        // The full page generates the cache the browse page reads.
        app.openSuggestions()
        let generated = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                         "suggestion.", prefix)).firstMatch
        XCTAssertTrue(generated.waitForExistence(timeout: 90), app.debugDescription)
        app.navigationBars.buttons["BackButton"].tap()

        app.showLocalBrowse()
        let position = app.staticTexts["local.hero.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 30), app.debugDescription)
        let title = app.descendants(matching: .any).matching(identifier: "local.hero.title").firstMatch
        let details = app.buttons["local.hero.details"].firstMatch
        let firstPage = #"[^0-9]*1[^0-9]+[0-9]+[^0-9]*"#
        let secondPage = #"[^0-9]*2[^0-9]+[0-9]+[^0-9]*"#
        XCTAssertNotNil(position.label.range(of: firstPage, options: .regularExpression),
                        "Expected the first page, got: \(position.label)")
        XCTAssertTrue(title.exists, app.debugDescription)
        let firstWork = title.label
        XCTAssertFalse(firstWork.isEmpty, app.debugDescription)

        app.scrollViews["local.hero.pages"].swipeLeft()
        let turned = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", secondPage),
                                               object: position)
        await fulfillment(of: [turned], timeout: 5)
        let secondWork = title.label
        XCTAssertNotEqual(secondWork, firstWork, "The current work must turn with the page")
        // Recommendations have no history, so the page's button opens the work's details and names it.
        XCTAssertTrue(details.exists, app.debugDescription)
        XCTAssertTrue(details.label.contains(secondWork), "Expected \(secondWork), got: \(details.label)")
        attach(app, "Kototoro 页头图翻到第 2 部")

        app.scrollViews["local.hero.pages"].swipeRight()
        let back = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", firstPage),
                                             object: position)
        await fulfillment(of: [back], timeout: 5)
        XCTAssertEqual(title.label, firstWork, "Swiping back must make the first work current again")
    }

    /// Opening a work from the Kototoro page's “为你推荐” records the source's use, which used to empty the grid for a
    /// moment: the page came back blank until scrolled, or jumped to the top. The card is picked deep in the grid,
    /// past the first revealed batch, so a page that went back to the top cannot pass for one that stayed put.
    @MainActor
    func testBrowseSuggestionsKeepPositionAfterReturningFromDetails() async throws {
        let health = URLRequest(url: URL(string: "http://127.0.0.1:8765/health")!, timeoutInterval: 2)
        guard (try? await URLSession.shared.data(for: health)) != nil else {
            throw XCTSkip("Start serve-cms-fixture.py first")
        }
        continueAfterFailure = false
        // Three sites of 20 works each whose titles and IDs only this run has: nothing earlier runs opened (and so
        // left in the library or the grid) can be mistaken for them. The other fixtures' 动画/电影 works are
        // blacklisted so they cannot take this run's places; the fixture's earlier-run sites list nothing.
        let run = String(UUID().uuidString.prefix(6))
        let prefix = "回位\(run) "
        let batch = 24
        let app = XCUIApplication.isolated()
        app.launchArguments = ["-suggestions", "YES", "-suggestions_preferred_tags", "",
                               "-suggestions_exclude_tags", "动画,电影", "-suggestions.updatedAt", "0",
                               "-browse.local.choice", "local", "-community_enabled", "NO",
                               "-space.enabled", "YES", "-space.kind", "VIDEO", "-sources.layout", "list"]
        app.launch()
        importVideoSite(app, url: "http://127.0.0.1:8765/browse-return/\(run)/sites.json", title: nil)
        app.terminate()
        app.launch()
        // The full page generates the cache the browse page reads.
        app.openSuggestions()
        let generated = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                                                         "suggestion.", prefix)).firstMatch
        XCTAssertTrue(generated.waitForExistence(timeout: 90), app.debugDescription)
        app.navigationBars.buttons["BackButton"].tap()

        app.showLocalBrowse()
        let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label BEGINSWITH %@",
                                                     "local.suggestion.", prefix))
        let more = app.buttons["local.suggestions.more"]
        let sectionEntry = app.buttons["local.suggestions.all"]
        let heroTitle = app.descendants(matching: .any)["local.hero.title"]
        func onScreen(_ element: XCUIElement) -> Bool { element.exists && element.isHittable }
        func scrollDown() {
            // Held at the end so the list does not fling on: every step moves the page by the drag alone.
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.38)),
                       withVelocity: .default, thenHoldForDuration: 0.3)
        }
        /// This run's cards on screen now, in the grid's reading order.
        func visibleCards() -> [XCUIElement] {
            cards.allElementsBoundByIndex.filter { $0.exists && $0.isHittable }
                .sorted { ($0.frame.minY, $0.frame.minX) < ($1.frame.minY, $1.frame.minX) }
        }
        func settledMinY(_ element: XCUIElement) async throws -> CGFloat {
            var last = element.frame.minY
            for _ in 0..<10 {
                try await Task.sleep(for: .milliseconds(300))
                let now = element.frame.minY
                if abs(now - last) < 0.5 { return now }
                last = now
            }
            return last
        }

        // Scroll the grid down step by step until it has revealed everything (the “more” button only follows the
        // last batch), noting this run's cards in the order they come into view.
        if !cards.firstMatch.waitForExistence(timeout: 10) {
            for _ in 0..<12 where !cards.firstMatch.exists { scrollDown() }
        }
        XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 20), app.debugDescription)
        var order: [String] = []
        for _ in 0..<60 {
            for card in visibleCards() where !order.contains(card.identifier) { order.append(card.identifier) }
            if onScreen(more) { break }
            scrollDown()
        }
        XCTAssertTrue(onScreen(more), "The grid never revealed its last batch. \(app.debugDescription)")
        XCTAssertGreaterThan(order.count, batch, "Expected more than one batch of this run's works, got \(order.count)")

        // The lowest of this run's cards fully above the “more” button: well past the first batch.
        let candidates = visibleCards().filter { $0.frame.maxY < more.frame.minY && $0.frame.minY > 120 }
        guard let pick = candidates.last else {
            XCTFail("No card above the more button. \(app.debugDescription)")
            return
        }
        let index = try XCTUnwrap(order.firstIndex(of: pick.identifier))
        XCTAssertGreaterThanOrEqual(index, batch, "The picked card must come after the first \(batch)")
        let card = app.buttons[pick.identifier]
        XCTAssertFalse(onScreen(sectionEntry), "The section header must be scrolled away. \(app.debugDescription)")
        XCTAssertFalse(onScreen(heroTitle), "The page top must be scrolled away. \(app.debugDescription)")
        let settled = try await settledMinY(card)
        XCTAssertTrue(card.isHittable, app.debugDescription)
        attach(app, "Kototoro 页为你推荐第 \(index + 1) 张卡片")

        enum ReturnWay { case backButton, edgeSwipe, immediate }
        for way in [ReturnWay.backButton, .edgeSwipe, .immediate] {
            card.tap()
            let title = app.staticTexts["details.title"]
            let back = app.navigationBars.buttons["BackButton"]
            XCTAssertTrue(title.waitForExistence(timeout: 20), "\(way): \(app.debugDescription)")
            if way != .immediate {
                // The episode list follows `load()`, which runs right after the source's use is recorded; the
                // records and the source settings are refreshed straight after it.
                let episodes = app.buttons["details.chapters.all"]
                let ready = NSPredicate(format: "exists == true AND enabled == true")
                let listed = XCTNSPredicateExpectation(predicate: ready, object: episodes)
                await fulfillment(of: [listed], timeout: 20)
                let loading = app.descendants(matching: .any)["details.loading"]
                XCTAssertTrue(loading.waitForNonExistence(timeout: 10),
                              "\(way): \(app.debugDescription)")
                try await Task.sleep(for: .seconds(1))
            }
            switch way {
            case .backButton, .immediate:
                back.tap()
            case .edgeSwipe:
                let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.01, dy: 0.5))
                let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.5))
                start.press(forDuration: 0.05, thenDragTo: end)
            }
            // The details page's back button leaves with the transition; check at once, before any reread could
            // fill a blank grid back in.
            XCTAssertTrue(back.waitForNonExistence(timeout: 10), "\(way): \(app.debugDescription)")
            XCTAssertFalse(title.exists, "\(way): still on the details page")
            XCTAssertTrue(card.exists, "\(way): the grid came back empty. \(app.debugDescription)")
            XCTAssertTrue(card.isHittable, "\(way): the card must be on screen without scrolling")
            XCTAssertLessThan(abs(card.frame.minY - settled), 8,
                              "\(way): the page moved from \(settled) to \(card.frame.minY)")
            XCTAssertFalse(onScreen(sectionEntry), "\(way): the page jumped back up")
            attach(app, "返回后推荐位置 \(way)")
            // Again once the reread the visit triggered has had time to land.
            try await Task.sleep(for: .seconds(1.8))
            XCTAssertTrue(card.exists && card.isHittable,
                          "\(way): the card left after the reread. \(app.debugDescription)")
            XCTAssertLessThan(abs(card.frame.minY - settled), 8,
                              "\(way): after the reread the page moved from \(settled) to \(card.frame.minY)")
            XCTAssertFalse(onScreen(sectionEntry), "\(way): the page jumped back up after the reread")
        }
    }

    @MainActor private func attach(_ app: XCUIApplication, _ name: String) {
        let screenshot = app.screenshot()
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
        // Keep local copies for visual QA alongside the XCTest attachments.
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("suggestions-\(name).png")
        try? screenshot.pngRepresentation.write(to: file)
    }
}
