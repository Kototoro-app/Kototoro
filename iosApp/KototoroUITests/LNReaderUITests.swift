import XCTest

/// End-to-end flow for a local LNReader plugin served by `iosApp/Scripts/serve-lnreader-fixture.py`:
/// add repository -> install plugin -> browse via `fetchViaWebview` -> change `pluginSettings` ->
/// details through a redirect using the web view's cookie -> read a cheerio-cleaned chapter.
final class LNReaderUITests: XCTestCase {
    private let repositoryURL = "http://127.0.0.1:8791/plugins.min.json"
    private let sourceID = "JSON_LNREADER_1063133F"

    @MainActor
    func testAddInstallSettingsBrowseDetailsAndReadFixturePlugin() throws {
        continueAfterFailure = false
        let app = XCUIApplication.isolated()
        app.launchArguments += ["-space.enabled", "NO"]
        app.launch()
        app.openSourceCatalog()

        // Navigate to LNReader plugins screen from the 内容源 + menu.
        let actions = app.buttons["repository.actions"]
        XCTAssertTrue(actions.waitForExistence(timeout: 30), app.debugDescription)
        actions.tap()
        let entry = menuItem(app, id: "repository.lnreader", label: "LNReader 小说插件…")
        XCTAssertTrue(entry.waitForExistence(timeout: 10), app.debugDescription)
        entry.tap()
        XCTAssertTrue(app.navigationBars["LNReader 插件"].waitForExistence(timeout: 10), app.debugDescription)

        // Add the local fixture repository.
        let addButton = app.buttons["lnreader.add"]
        XCTAssertTrue(addButton.waitForExistence(timeout: 10), app.debugDescription)
        addButton.tap()
        let addRepo = menuItem(app, id: "lnreader.addRepository", label: "添加插件仓库…")
        XCTAssertTrue(addRepo.waitForExistence(timeout: 10), app.debugDescription)
        addRepo.tap()
        let alert = app.alerts["添加插件仓库"]
        XCTAssertTrue(alert.waitForExistence(timeout: 10), app.debugDescription)
        let field = alert.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5), app.debugDescription)
        field.tap()
        field.typeText(repositoryURL)
        let confirmAdd = alert.buttons["添加"]
        XCTAssertTrue(confirmAdd.waitForExistence(timeout: 5), app.debugDescription)
        confirmAdd.tap()
        if !alert.waitForNonExistence(timeout: 3) {
            confirmAdd.tap()
            XCTAssertTrue(alert.waitForNonExistence(timeout: 5), app.debugDescription)
        }

        // Install the fixture plugin from the catalog.
        let install = app.buttons["lnreader.install.\(sourceID)"]
        XCTAssertTrue(install.waitForExistence(timeout: 30), app.debugDescription)
        install.tap()
        let status = app.descendants(matching: .any)["lnreader.status"]
        XCTAssertTrue(status.waitForExistence(timeout: 30), app.debugDescription)
        let installedShot = XCTAttachment(screenshot: app.screenshot())
        installedShot.name = "LNReader fixture plugin installed"
        installedShot.lifetime = .keepAlways
        add(installedShot)

        // Return to 内容源 and open the installed plugin source.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["内容源"].waitForExistence(timeout: 10), app.debugDescription)
        let search = app.pageSearchField()
        XCTAssertTrue(search.waitForExistence(timeout: 10), app.debugDescription)
        search.tap()
        search.typeText("Fixture Novels")
        let source = app.buttons["source.\(sourceID)"]
        XCTAssertTrue(source.waitForExistence(timeout: 30), app.debugDescription)
        source.tap()

        // Browse runs fetchViaWebview + waitForSelector(".ready") and sets a cookie.
        let initialItem = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@",
                        "source.content.", "First Tale (WebView) p1")
        ).firstMatch
        XCTAssertTrue(initialItem.waitForExistence(timeout: 30), app.debugDescription)
        let browseShot = XCTAttachment(screenshot: app.screenshot())
        browseShot.name = "LNReader browse via fetchViaWebview"
        browseShot.lifetime = .keepAlways
        add(browseShot)

        // Open native SwiftUI pluginSettings form, verify all declared setting types, toggle marker ON.
        let settings = app.buttons["browse.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15), app.debugDescription)
        settings.tap()
        XCTAssertTrue(app.navigationBars["来源设置"].waitForExistence(timeout: 10), app.debugDescription)
        let markerSwitch = app.switches["sourceSettings.node.marker"]
        XCTAssertTrue(markerSwitch.waitForExistence(timeout: 20), app.debugDescription)
        XCTAssertTrue(app.buttons["sourceSettings.node.greeting"].exists, app.debugDescription)
        XCTAssertTrue(app.descendants(matching: .any)["sourceSettings.node.mode"].exists, app.debugDescription)
        XCTAssertTrue(app.buttons["sourceSettings.node.tags"].exists, app.debugDescription)
        // The app's own rows, after the plugin's.
        let address = app.buttons["sourceSettings.node.host:domain"]
        if !address.isHittable { app.swipeUp() }
        XCTAssertTrue(address.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertTrue(app.buttons["sourceSettings.node.host:user_agent"].exists, app.debugDescription)
        app.swipeDown()
        let settingsShot = XCTAttachment(screenshot: app.screenshot())
        settingsShot.name = "LNReader pluginSettings form"
        settingsShot.lifetime = .keepAlways
        add(settingsShot)

        // Toggle the Switch inside the Form row.
        if markerSwitch.switches.firstMatch.exists {
            markerSwitch.switches.firstMatch.tap()
        } else {
            markerSwitch.tap()
        }
        // Also edit the Text setting (greeting) to verify Text persistence alongside Switch.
        app.buttons["sourceSettings.node.greeting"].tap()
        let greetingField = app.textViews["sourceSettings.text"].waitForExistence(timeout: 5)
            ? app.textViews["sourceSettings.text"]
            : app.textFields["sourceSettings.text"]
        XCTAssertTrue(greetingField.waitForExistence(timeout: 5), app.debugDescription)
        greetingField.tap()
        greetingField.typeText("!")
        app.buttons["sourceSettings.save"].tap()
        // Wait briefly for preference persistence to settle before closing.
        RunLoop.current.run(until: Date().addingTimeInterval(0.6))
        app.buttons["sourceSettings.done"].tap()

        // Browse reloads with the saved settings visible via @libs/storage; untouched defaults stay undefined
        // (matching LNReader's own pluginSettings contract).
        let updatedItem = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@ AND label CONTAINS %@ AND label CONTAINS %@",
                        "source.content.", "[", "!", "|undefined|]")
        ).firstMatch
        XCTAssertTrue(updatedItem.waitForExistence(timeout: 30), app.debugDescription)

        // Open details (follows redirect, verifies final URL, sends the cookie obtained by WKWebView).
        updatedItem.tap()
        let chapter = revealChapter(in: app, timeout: 30)
        XCTAssertTrue(chapter.exists, app.debugDescription)
        let detailsShot = XCTAttachment(screenshot: app.screenshot())
        detailsShot.name = "LNReader details after redirect with webview cookie"
        detailsShot.lifetime = .keepAlways
        add(detailsShot)

        // Open chapter and verify cheerio-cleaned content appears in the novel reader.
        chapter.tap()
        let firstLine = app.descendants(matching: .any).matching(
            NSPredicate(format: "label CONTAINS %@", "It was a dark night.")
        ).firstMatch
        XCTAssertTrue(firstLine.waitForExistence(timeout: 30), app.debugDescription)
        let adLine = app.descendants(matching: .any).matching(
            NSPredicate(format: "label CONTAINS %@", "BUY")
        ).firstMatch
        XCTAssertFalse(adLine.exists, "Ad element should have been removed by cheerio")
        let readerShot = XCTAttachment(screenshot: app.screenshot())
        readerShot.name = "LNReader chapter in novel reader"
        readerShot.lifetime = .keepAlways
        add(readerShot)
    }

    private func menuItem(_ app: XCUIApplication, id: String, label: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier == %@ OR label == %@", id, label)).firstMatch
    }
}
