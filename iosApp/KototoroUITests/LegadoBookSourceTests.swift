import XCTest

/// Targeted UI tests for Legado (阅读) book sources on the embedded JVM preview build.
/// Measures per-step latency when importing a real catalog (XIU2 by default or `KOTOTORO_LEGADO_CATALOG_URL`).
final class LegadoBookSourceTests: XCTestCase {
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

    /// Imports a Legado source with `variableComment`, `loginUi`, `loginUrl` JS and `loginCheckJs`,
    /// then exercises its native SourceSettingsView form end-to-end.
    @MainActor
    func testLegadoSettingsVariablesAndLoginForm() throws {
        let sourceJSON = #"""
        [{
          "bookSourceName": "UI测试书源",
          "bookSourceUrl": "https://legado-ui-test.invalid",
          "bookSourceType": 0,
          "variableComment": "填写测试参数",
          "loginUrl": "function login() { source.setVariable('ok'); return '登录成功:' + source.get('账号'); }",
          "loginUi": "[{\"name\":\"账号\",\"type\":\"text\"},{\"name\":\"密码\",\"type\":\"password\"},{\"name\":\"立即登录\",\"type\":\"button\",\"action\":\"login()\"}]",
          "loginCheckJs": "source.getVariable() || 'empty'"
        }]
        """#
        importPastedCatalog(sourceJSON)

        let sourceButton = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "UI测试书源")).firstMatch
        scrollTo(sourceButton)
        XCTAssertTrue(sourceButton.waitForExistence(timeout: 20), app.debugDescription)
        sourceButton.tap()

        let settings = app.buttons["browse.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15), app.debugDescription)
        settings.tap()
        XCTAssertTrue(app.descendants(matching: .any)["sourceSettings"].waitForExistence(timeout: 10), app.debugDescription)

        // Variable comment & editable source variable
        let comment = app.staticTexts["填写测试参数"]
        XCTAssertTrue(comment.waitForExistence(timeout: 15), app.debugDescription)

        let userRow = app.buttons["sourceSettings.node.legado:loginField:0"]
        scrollTo(userRow)
        XCTAssertTrue(userRow.waitForExistence(timeout: 5), app.debugDescription)
        userRow.tap()
        let textField = app.descendants(matching: .any)["sourceSettings.text"].firstMatch
        XCTAssertTrue(textField.waitForExistence(timeout: 5), app.debugDescription)
        textField.tap()
        textField.typeText("alice")
        app.buttons["sourceSettings.save"].tap()
        XCTAssertTrue(app.buttons["sourceSettings.save"].waitForNonExistence(timeout: 10))

        // Secret password row uses SecureField
        let passRow = app.buttons["sourceSettings.node.legado:loginField:1"]
        scrollTo(passRow)
        passRow.tap()
        XCTAssertTrue(app.secureTextFields["sourceSettings.text"].waitForExistence(timeout: 5), app.debugDescription)
        app.buttons["取消"].tap()

        // Button executes loginUi action using loginUrl JS and surfaces result message
        let loginButton = app.buttons["sourceSettings.node.legado:loginButton:2"]
        scrollTo(loginButton)
        loginButton.tap()
        let alert = app.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(alert.label.contains("登录成功:alice") || alert.staticTexts["登录成功:alice"].exists, alert.debugDescription)
        alert.buttons["好"].tap()

        // Login check reflects updated sourceVariable
        let checkButton = app.buttons["sourceSettings.node.legado:loginCheck"]
        scrollTo(checkButton)
        checkButton.tap()
        let checkAlert = app.alerts.firstMatch
        XCTAssertTrue(checkAlert.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(checkAlert.label.contains("ok") || checkAlert.staticTexts["ok"].exists, checkAlert.debugDescription)
        checkAlert.buttons["好"].tap()

        // Clear removes stored login fields and sourceVariable
        let clearButton = app.buttons["sourceSettings.node.legado:loginClear"]
        scrollTo(clearButton)
        clearButton.tap()
        let clearAlert = app.alerts.firstMatch
        XCTAssertTrue(clearAlert.waitForExistence(timeout: 10), app.debugDescription)
        clearAlert.buttons["好"].tap()

        // The app's own rows: the User-Agent, and an address for when the site moves.
        XCTAssertTrue(app.buttons["sourceSettings.node.host:user_agent"].exists, app.debugDescription)
        let site = app.buttons["sourceSettings.node.host:domain"]
        scrollTo(site)
        let address = site.label.contains("moved-ui-test") ? "again-ui-test.invalid" : "moved-ui-test.invalid"
        site.tap()
        XCTAssertTrue(textField.waitForExistence(timeout: 5), app.debugDescription)
        // At its end, so that deleting clears an address left by an earlier run.
        textField.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
        let current = textField.value as? String ?? ""
        textField.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count) + address)
        app.buttons["sourceSettings.save"].tap()
        XCTAssertTrue(app.buttons["sourceSettings.save"].waitForNonExistence(timeout: 10))
        let moved = NSPredicate(format: "label CONTAINS %@", "https://\(address)")
        expectation(for: moved, evaluatedWith: site)
        waitForExpectations(timeout: 10)

        let screenshot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        screenshot.name = "Legado settings & login form"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }

    /// Imports a real Legado catalog (defaulting to XIU2/Yuedu), opens a source, opens a book, and reads a chapter,
    /// recording wall-clock latency for each step on the embedded Zero JVM.
    @MainActor
    func testLegadoRealCatalogBrowseAndRead() throws {
        let catalogURL = ProcessInfo.processInfo.environment["KOTOTORO_LEGADO_CATALOG_URL"]
            ?? "https://raw.githubusercontent.com/XIU2/Yuedu/master/shuyuan"
        var timings: [String] = []
        let tImport = Date()
        openImportSheet()
        let address = app.textFields["legado.address"]
        XCTAssertTrue(address.waitForExistence(timeout: 5), app.debugDescription)
        address.tap()
        address.typeText(catalogURL)
        app.buttons["legado.import"].tap()
        let importResult = app.descendants(matching: .any)["legado.result"].firstMatch
        let importError = app.descendants(matching: .any)["legado.error"].firstMatch
        waitForEither(importResult, importError, timeout: 60)
        guard importResult.exists else {
            throw XCTSkip("Catalog fetch failed in simulator environment: \(importError.label)")
        }
        timings.append(String(format: "import: %.2fs (%@)", Date().timeIntervalSince(tImport), importResult.label))
        app.buttons["完成"].tap()

        // Wait for the startup catalog load to settle before searching for freshly imported Legado sources.
        let deadlineSources = Date().addingTimeInterval(30)
        var sourceButton: XCUIElement?
        let preferred = ["酷我小说", "和图书", "阅友小说", "速读谷"]
        while Date() < deadlineSources && sourceButton == nil {
            sourceButton = preferred
                .map { app.buttons.matching(NSPredicate(format: "label CONTAINS %@", $0)).firstMatch }
                .first { $0.exists }
                ?? app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.JSON_LEGADO_")).firstMatch.takeIfExists
            if sourceButton == nil {
                app.swipeUp()
                RunLoop.current.run(until: Date().addingTimeInterval(0.4))
            }
        }
        guard let sourceButton else {
            XCTFail("No imported Legado sources appeared:\n\(app.debugDescription)")
            return
        }
        let sourceLabel = sourceButton.label

        let tList = Date()
        sourceButton.tap()
        let firstWork = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH %@", "source.content.")).firstMatch
        let listError = app.descendants(matching: .any)["sources.error"].firstMatch
        waitForEither(firstWork, listError, timeout: 90)
        if !firstWork.exists {
            throw XCTSkip("Source \(sourceLabel) list unavailable: \(listError.exists ? listError.label : "timeout")")
        }
        timings.append(String(format: "list(%@): %.2fs", sourceLabel, Date().timeIntervalSince(tList)))

        let tDetails = Date()
        firstWork.tap()
        let readButton = app.buttons["details.header.read"].firstMatch
        let readBarButton = app.buttons["details.read"].firstMatch
        let detailsError = app.staticTexts["details.error"].firstMatch
        let firstChapter = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "chapter.")).firstMatch
        let detailsDeadline = Date().addingTimeInterval(150)
        while Date() < detailsDeadline {
            if detailsError.exists || firstChapter.exists
                || (readButton.exists && readButton.isEnabled)
                || (readBarButton.exists && readBarButton.isEnabled) {
                break
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
        guard !detailsError.exists,
              firstChapter.exists || (readButton.exists && readButton.isEnabled) || (readBarButton.exists && readBarButton.isEnabled)
        else {
            timings.append(String(format: "details+toc(%@): FAILED after %.2fs (%@)", sourceLabel, Date().timeIntervalSince(tDetails), detailsError.exists ? detailsError.label : "timeout"))
            let report = timings.joined(separator: "\n")
            print("=== LEGADO ZERO TIMINGS (details incomplete) ===\n\(report)\n================================================")
            let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
            shot.name = "Legado details state"
            shot.lifetime = .keepAlways
            add(shot)
            throw XCTSkip("Source \(sourceLabel) details/TOC unavailable: \(detailsError.exists ? detailsError.label : "timeout")")
        }
        timings.append(String(format: "details+toc(%@): %.2fs", sourceLabel, Date().timeIntervalSince(tDetails)))

        let tChapter = Date()
        if firstChapter.exists && firstChapter.isHittable {
            firstChapter.tap()
        } else if readButton.exists && readButton.isEnabled {
            readButton.tap()
        } else if readBarButton.exists && readBarButton.isEnabled {
            readBarButton.tap()
        } else {
            firstChapter.tap()
        }
        let chapterError = app.descendants(matching: .any)["novel.error"].firstMatch
        let novelBody = app.descendants(matching: .any)["novel.firstParagraph"].firstMatch
        let readerError = app.descendants(matching: .any)["reader.error"].firstMatch
        let deadline = Date().addingTimeInterval(90)
        while Date() < deadline {
            if novelBody.exists || chapterError.exists || readerError.exists { break }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
        timings.append(String(format: "chapter(%@): %.2fs", sourceLabel, Date().timeIntervalSince(tChapter)))

        let report = timings.joined(separator: "\n")
        print("=== LEGADO ZERO TIMINGS ===\n\(report)\n===========================")
        let attachment = XCTAttachment(string: report)
        attachment.name = "Legado Zero JVM timings"
        attachment.lifetime = .keepAlways
        add(attachment)

        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = "Legado chapter reader"
        shot.lifetime = .keepAlways
        add(shot)
        XCTAssertTrue(novelBody.exists, "Chapter did not render body: error=\(chapterError.exists ? chapterError.label : readerError.exists ? readerError.label : "none")\n\(report)")
    }

    private func openImportSheet() {
        let actions = app.buttons["repository.actions"]
        XCTAssertTrue(actions.waitForExistence(timeout: 10), app.debugDescription)
        actions.tap()
        let entry = app.buttons["repository.importLegado"]
        XCTAssertTrue(entry.waitForExistence(timeout: 10), app.debugDescription)
        entry.tap()
    }

    private func importPastedCatalog(_ json: String) {
        openImportSheet()
        let origin = app.segmentedControls["legado.origin"]
        XCTAssertTrue(origin.waitForExistence(timeout: 5), app.debugDescription)
        origin.buttons["粘贴"].tap()
        let editor = app.textViews["legado.text"]
        XCTAssertTrue(editor.waitForExistence(timeout: 5), app.debugDescription)
        editor.tap()
        UIPasteboard.general.string = json
        editor.press(forDuration: 1.0)
        let paste = app.menuItems["粘贴"].firstMatch
        if paste.waitForExistence(timeout: 3) {
            paste.tap()
        } else {
            editor.typeText(json)
        }
        let importButton = app.buttons["legado.import"]
        XCTAssertTrue(importButton.waitForExistence(timeout: 5), app.debugDescription)
        // The paste may be dropped on a busy simulator, which leaves nothing to import.
        let filled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: importButton)
        if XCTWaiter.wait(for: [filled], timeout: 10) != .completed {
            editor.tap()
            editor.typeText(json)
        }
        // Wait out any transient SpringBoard paste banner before tapping the toolbar confirmation button.
        sleep(1)
        importButton.tap()
        let error = app.descendants(matching: .any)["legado.error"].firstMatch
        // Below the fold the result is not in the hierarchy; the cancel button turning into 完成 says the same. The
        // first import also waits for the embedded JVM, which can take over a minute on a busy simulator.
        let done = app.buttons["完成"]
        waitForEither(done, error, timeout: 180)
        XCTAssertTrue(done.exists, "Paste import failed: error=\(error.exists ? error.label : "none")\n\(app.debugDescription)")
        done.tap()
    }

    private func scrollTo(_ element: XCUIElement) {
        for _ in 0..<8 where !(element.exists && element.isHittable) {
            app.swipeUp()
        }
    }

    private func waitForEither(_ a: XCUIElement, _ b: XCUIElement, timeout: TimeInterval) {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if a.exists || b.exists { return }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
    }
}

private extension XCUIElement {
    var takeIfExists: XCUIElement? { exists ? self : nil }
}
