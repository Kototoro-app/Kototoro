import XCTest

/// One real public Cloudstream plugin through the embedded JVM: add the official repository by URL, install the
/// plugin, then search, open details and play an episode on the simulator. Online; site availability is reported.
final class CloudstreamPluginTests: XCTestCase {
    private let repository = "https://raw.githubusercontent.com/recloudstream/extensions/master/repo.json"
    private let package = "InternetArchiveProvider"
    private let source = "CLOUDSTREAM_InternetArchiveProvider_Internet Archive"
    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication.isolated()
        app.launch()
        app.openSourceCatalog()
        if !app.staticTexts["sources.extensionRuntime"].waitForExistence(timeout: 15) {
            throw XCTSkip("This build has no embedded JVM")
        }
    }

    @MainActor
    func testRepositoryInstallThenSearchDetailsAndPlay() throws {
        installPlugin()
        openSource()
        let first = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        waitForEither(first, app.staticTexts["sources.error"], timeout: 120)
        XCTAssertTrue(first.exists, "Browse failed: \(app.debugDescription)")

        let queryField = revealSearchField()
        queryField.tap()
        queryField.typeText("Elda al Dia\n")
        let item = app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "Elda Al Dia")).firstMatch
        waitForEither(item, app.staticTexts["sources.error"], timeout: 120)
        XCTAssertTrue(item.exists, "Search failed: \(app.debugDescription)")
        item.tap()

        let chapter = revealChapter(in: app, timeout: 120)
        XCTAssertTrue(chapter.exists, "Details failed: \(app.debugDescription)")
        attach("Cloudstream details")
        chapter.tap()

        let position = app.staticTexts["player.position"]
        XCTAssertTrue(position.waitForExistence(timeout: 120), "Player failed: \(app.debugDescription)")
        let started = XCTNSPredicateExpectation(predicate: NSPredicate { [app] _, _ in
            guard let app else { return false }
            return (position.exists && position.label != "已播放 0 秒") || app.staticTexts["player.error"].exists
        }, object: nil)
        wait(for: [started], timeout: 180)
        XCTAssertFalse(app.staticTexts["player.error"].exists,
                       "Playback failed: \(app.staticTexts["player.error"].exists ? app.staticTexts["player.error"].label : "")")
        XCTAssertTrue(playerControl(app, "player.close").exists, app.debugDescription)
        attach("Cloudstream playback")
    }

    /// The source's User-Agent row keeps a chosen preset, and the extension's own row uninstalls it.
    @MainActor
    func testUserAgentSettingThenUninstallFromTheList() throws {
        installPlugin()
        openSource()
        let settings = app.buttons["browse.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 30), app.debugDescription)
        settings.tap()
        let agent = app.buttons["sourceSettings.node.host:user_agent"]
        XCTAssertTrue(agent.waitForExistence(timeout: 30), app.debugDescription)
        // Settings outlive the plugin, so an earlier run may have left one: pick the other.
        let choice = agent.label.contains("Windows Chrome") ? "Android Chrome" : "Windows Chrome"
        agent.tap()
        let preset = app.buttons["sourceSettings.uaPreset.\(choice)"]
        XCTAssertTrue(preset.waitForExistence(timeout: 10), app.debugDescription)
        preset.tap()
        app.buttons["sourceSettings.save"].tap()
        XCTAssertTrue(preset.waitForNonExistence(timeout: 15), app.debugDescription)
        let saved = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            agent.exists && agent.label.contains(choice)
        }, object: nil)
        wait(for: [saved], timeout: 15)
        attach("Cloudstream User-Agent setting")
        // The plugin's own address is offered; a bare host is stored as https.
        let site = app.buttons["sourceSettings.node.host:domain"]
        XCTAssertTrue(site.waitForExistence(timeout: 5), app.debugDescription)
        site.tap()
        let text = app.descendants(matching: .any)["sourceSettings.text"]
        XCTAssertTrue(text.waitForExistence(timeout: 10), app.debugDescription)
        attach("Cloudstream address editor")
        // At its end, so that deleting clears an address left by an earlier run.
        text.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
        let current = text.value as? String ?? ""
        text.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count) + "www.archive.org")
        app.buttons["sourceSettings.save"].tap()
        XCTAssertTrue(text.waitForNonExistence(timeout: 15), app.debugDescription)
        let moved = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            site.exists && site.label.contains("https://www.archive.org")
        }, object: nil)
        wait(for: [moved], timeout: 15)
        attach("Cloudstream address setting")
        app.buttons["sourceSettings.done"].tap()
        XCTAssertTrue(agent.waitForNonExistence(timeout: 10), app.debugDescription)

        app.terminate()
        app.launch()
        app.openSourceCatalog()
        app.openManagementTab("扩展")
        let row = app.descendants(matching: .any)["extension.row.CLOUDSTREAM:\(package)"]
        XCTAssertTrue(row.waitForExistence(timeout: 60), app.debugDescription)
        // A left swipe on the row turns the page to 仓库 and back, as anywhere on the page.
        row.swipeLeft()
        XCTAssertTrue(row.waitForNonExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(app.buttons["卸载"].exists, app.debugDescription)
        app.openManagementTab("扩展")
        XCTAssertTrue(row.waitForExistence(timeout: 15), app.debugDescription)
        // The long press and the menu behind 已安装 both offer the removal, which asks first.
        let confirm = app.buttons.matching(NSPredicate(format: "label == %@", "卸载"))
        let uninstall = app.buttons["卸载扩展"]
        row.press(forDuration: 1.2)
        XCTAssertTrue(uninstall.waitForExistence(timeout: 5), app.debugDescription)
        attach("Extension row long press")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)).tap()
        XCTAssertTrue(uninstall.waitForNonExistence(timeout: 5), app.debugDescription)
        app.buttons["extension.install.\(package)"].tap()
        XCTAssertTrue(uninstall.waitForExistence(timeout: 5), app.debugDescription)
        attach("Extension row menu")
        uninstall.tap()
        XCTAssertTrue(app.staticTexts["卸载此扩展？"].waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertTrue(row.exists, app.debugDescription)
        attach("Extension uninstall confirmation")
        confirm.firstMatch.tap()
        // Its repository is still there, so the package goes back to being offered for installation.
        let offered = app.buttons.matching(NSPredicate(format: "identifier == %@ AND label == %@",
                                                       "extension.install.\(package)", "安装")).firstMatch
        XCTAssertTrue(offered.waitForExistence(timeout: 60), app.debugDescription)
        attach("Extension uninstalled")
        XCTAssertFalse(app.staticTexts["repository.error"].exists, app.debugDescription)
    }

    private func installPlugin() {
        app.openManagementTab("仓库")
        let actions = app.buttons["repository.actions"]
        XCTAssertTrue(actions.waitForExistence(timeout: 30), app.debugDescription)
        actions.tap()
        XCTAssertTrue(app.buttons["repository.add"].waitForExistence(timeout: 5), app.debugDescription)
        app.buttons["repository.add"].tap()
        let address = app.textFields["repository.address"]
        XCTAssertTrue(address.waitForExistence(timeout: 10), app.debugDescription)
        address.tap()
        address.typeText(repository)
        app.buttons["repository.import"].tap()
        let status = app.staticTexts["repository.status"]
        XCTAssertTrue(status.waitForExistence(timeout: 60), app.debugDescription)
        XCTAssertTrue(status.label.contains("已添加") && status.label.contains("共 5 个扩展"), status.label)

        app.openManagementTab("扩展")
        let search = app.pageSearchField()
        search.tap()
        search.typeText(package)
        let row = app.descendants(matching: .any)["extension.row.CLOUDSTREAM:\(package)"]
        XCTAssertTrue(row.waitForExistence(timeout: 30), app.debugDescription)
        let install = app.buttons["extension.install.\(package)"]
        XCTAssertTrue(install.waitForExistence(timeout: 10), app.debugDescription)
        install.tap()
        let installed = app.buttons.matching(NSPredicate(format: "identifier == %@ AND label CONTAINS %@",
                                                         "extension.install.\(package)", "已安装")).firstMatch
        let error = app.staticTexts["repository.error"]
        let deadline = Date().addingTimeInterval(240)
        while !installed.exists && !error.exists && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        }
        XCTAssertFalse(error.exists, "Install failed: \(error.exists ? error.label : "")")
        XCTAssertTrue(installed.exists, "Plugin install did not finish: \(app.debugDescription)")
        attach("Cloudstream plugin installed")
    }

    private func openSource() {
        // Back to a fresh catalog view so the extension search does not filter the source list.
        if app.buttons["取消"].exists { app.buttons["取消"].tap() }
        if app.navigationBars["内容源"].buttons["BackButton"].exists {
            app.navigationBars["内容源"].buttons["BackButton"].tap()
        } else {
            app.navigationBars.buttons.element(boundBy: 0).tap()
        }
        if !app.navigationBars["内容源"].waitForNonExistence(timeout: 5) {
            app.navigationBars["内容源"].buttons["BackButton"].tap()
        }
        XCTAssertTrue(app.navigationBars["内容源"].waitForNonExistence(timeout: 15), app.debugDescription)
        app.openSourceCatalog()
        let sourceSearch = revealSearchField()
        sourceSearch.tap()
        sourceSearch.typeText("Internet Archive")
        let sourceButton = app.buttons["source.\(source)"]
        XCTAssertTrue(sourceButton.waitForExistence(timeout: 30), app.debugDescription)
        sourceButton.tap()
    }

    private func revealSearchField() -> XCUIElement {
        let field = app.pageSearchField()
        for _ in 0..<4 where !field.waitForExistence(timeout: 3) {
            app.collectionViews.firstMatch.swipeDown(velocity: .fast)
        }
        XCTAssertTrue(field.exists, app.debugDescription)
        return field
    }

    private func waitForEither(_ first: XCUIElement, _ second: XCUIElement, timeout: TimeInterval) {
        let done = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in first.exists || second.exists },
                                              object: nil)
        wait(for: [done], timeout: timeout)
    }

    private func attach(_ name: String) {
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = name
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }
}
