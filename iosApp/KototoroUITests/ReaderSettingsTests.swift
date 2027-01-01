import Foundation
import SwiftUI
import XCTest

final class ReaderSettingsTests: XCTestCase {
    func testEdgeSwipeBackMigratesAndPersistsWithoutChangingPageLayout() throws {
        let legacy = try JSONDecoder().decode(ReaderPreferences.self, from: Data("{}".utf8))
        XCTAssertTrue(legacy.edgeSwipeBack)
        var disabled = legacy
        disabled.edgeSwipeBack = false
        let restored = try JSONDecoder().decode(ReaderPreferences.self, from: JSONEncoder().encode(disabled))
        XCTAssertFalse(restored.edgeSwipeBack)
        XCTAssertEqual(restored, disabled)
        XCTAssertTrue(legacy.hasSameLayout(as: restored), "A navigation preference must preserve the page position")
    }

    func testBubbleZoomIsOptInAndDoesNotInvalidateThePageLayout() throws {
        let old = try JSONDecoder().decode(ReaderPreferences.self, from: Data("{}".utf8))
        XCTAssertFalse(old.bubbleZoom)
        XCTAssertFalse(ReaderPreferences().bubbleZoom)
        var enabled = old
        enabled.bubbleZoom = true
        XCTAssertTrue(old.hasSameLayout(as: enabled))
        XCTAssertEqual(try JSONDecoder().decode(ReaderPreferences.self, from: JSONEncoder().encode(enabled)), enabled)
    }

    func testDefaultPagedReaderIsRightToLeftAndSavedChoicesAreRetained() throws {
        XCTAssertEqual(ReaderPreferences().mode, 1)
        XCTAssertTrue(ReaderPreferences().readsRightToLeft)
        XCTAssertTrue(ReaderPreferences().doublePage)
        let missing = try JSONDecoder().decode(ReaderPreferences.self, from: Data("{}".utf8))
        XCTAssertEqual(missing.mode, 1)
        XCTAssertFalse(missing.doublePage)
        let saved = try JSONDecoder().decode(ReaderPreferences.self,
            from: Data("{\"mode\":0,\"doublePage\":false}".utf8))
        XCTAssertEqual(saved.mode, 0)
        XCTAssertFalse(saved.doublePage)
        let enabled = try JSONDecoder().decode(ReaderPreferences.self,
            from: Data("{\"mode\":1,\"doublePage\":true}".utf8))
        XCTAssertTrue(enabled.doublePage)
        XCTAssertTrue(enabled.layout(for: CGSize(width: 844, height: 390), wideWindow: false).doublePage)
        XCTAssertFalse(enabled.layout(for: CGSize(width: 390, height: 844), wideWindow: false).doublePage)
    }

    func testAutomaticSpreadsFollowAvailableWindowAndKeepSavedPreference() {
        let portrait = CGSize(width: 390, height: 844)
        let landscape = CGSize(width: 844, height: 390)
        let expanded = CGSize(width: 744, height: 1000)
        var preferences = ReaderPreferences()
        preferences.doublePage = true
        XCTAssertFalse(preferences.layout(for: portrait, wideWindow: false).doublePage)
        XCTAssertTrue(preferences.layout(for: landscape, wideWindow: false).doublePage)
        XCTAssertTrue(preferences.layout(for: expanded, wideWindow: true).doublePage)
        XCTAssertFalse(preferences.layout(for: expanded, wideWindow: false).doublePage)
        XCTAssertTrue(preferences.doublePage, "Portrait must not overwrite the saved automatic-spread preference")
        for mode in [3, 4] {
            preferences.mode = mode
            XCTAssertFalse(preferences.layout(for: landscape, wideWindow: true).doublePage)
        }
        preferences.mode = 1
        preferences.doublePage = false
        XCTAssertFalse(preferences.layout(for: landscape, wideWindow: true).doublePage)
    }

    func testNewHorizontalReaderDefaultsToLeftToRight() {
        var preferences = ReaderPreferences()
        preferences.mode = 4
        XCTAssertFalse(preferences.horizontalReversed)
        XCTAssertFalse(preferences.readsRightToLeft)
    }

    func testLegacyHorizontalPreferencesKeepTheirPreviousDirection() throws {
        let horizontal = try JSONDecoder().decode(ReaderPreferences.self, from: Data("{\"mode\":4}".utf8))
        XCTAssertTrue(horizontal.horizontalReversed)
        XCTAssertTrue(horizontal.readsRightToLeft)
        let vertical = try JSONDecoder().decode(ReaderPreferences.self, from: Data("{\"mode\":3}".utf8))
        XCTAssertFalse(vertical.horizontalReversed)
    }

    func testExplicitHorizontalDirectionSurvivesRestart() throws {
        var preferences = ReaderPreferences()
        preferences.mode = 4
        for reversed in [false, true] {
            preferences.horizontalReversed = reversed
            let saved = try JSONEncoder().encode(preferences)
            XCTAssertEqual(try JSONDecoder().decode(ReaderPreferences.self, from: saved), preferences)
        }
    }

    func testOnlyAnActiveDirectionChangeRequiresLayout() {
        var before = ReaderPreferences()
        before.mode = 3
        var after = before
        after.horizontalReversed = true
        XCTAssertTrue(before.hasSameLayout(as: after))
        before.mode = 4
        after.mode = 4
        XCTAssertFalse(before.hasSameLayout(as: after))
        XCTAssertEqual(before.continuousForwardSign, 1)
        XCTAssertEqual(after.continuousForwardSign, -1)
    }

    func testLandscapeDoublePagePreservesReadingDirection() {
        let landscape = CGSize(width: 844, height: 390)
        var preferences = ReaderPreferences()
        preferences.doublePage = true
        preferences.mode = 1 // Right to left
        let layout = preferences.layout(for: landscape, wideWindow: false)
        XCTAssertTrue(layout.doublePage)
        XCTAssertTrue(layout.readsRightToLeft)
        XCTAssertEqual(layout.mode, 1)
    }

    @MainActor
    func testContinuousAdjustmentsCoalesceUntilEditingEnds() async throws {
        let store = try makeStore()
        let settings = store.settings("work-a")
        settings.beginContinuousEditing()
        settings.value.brightness = 0.1
        settings.value.brightness = 0.3
        settings.value.contrast = 1.4
        settings.value.autoSpeed = 0.6
        XCTAssertEqual(settings.workSaveCount, 0)
        XCTAssertEqual(try store.files(), [])
        settings.endContinuousEditing()
        XCTAssertEqual(settings.workSaveCount, 1)
        XCTAssertEqual(try store.storedPreferences(), settings.value)
        settings.endContinuousEditing()
        XCTAssertEqual(settings.workSaveCount, 1)
    }

    @MainActor
    func testFlushPersistsFinalValueAndSingleStepChangesSaveImmediately() async throws {
        let store = try makeStore()
        let settings = store.settings("work-a")
        settings.beginContinuousEditing()
        settings.value.brightness = -0.2
        settings.value.brightness = 0.4
        XCTAssertEqual(settings.workSaveCount, 0)
        settings.flush()
        XCTAssertEqual(settings.workSaveCount, 1)
        XCTAssertEqual(try store.storedPreferences(), settings.value)
        settings.flush()
        settings.endContinuousEditing()
        XCTAssertEqual(settings.workSaveCount, 1)
        settings.value.brightness = 0.25
        XCTAssertEqual(settings.workSaveCount, 2)
        settings.beginContinuousEditing()
        settings.value.mode = 4
        XCTAssertEqual(settings.workSaveCount, 3)
        XCTAssertEqual(try store.storedPreferences(), settings.value)
    }

    @MainActor
    func testWorkChangesStaySeparateFromSavedDefault() async throws {
        let store = try makeStore()
        let settings = store.settings("work-a")
        settings.saveAsDefault()
        let defaultData = try XCTUnwrap(store.defaults.data(forKey: "reader.defaults"))
        let savedDefault = try JSONDecoder().decode(ReaderPreferences.self, from: defaultData)
        settings.beginContinuousEditing()
        settings.value.brightness = 0.35
        settings.endContinuousEditing()
        settings.value.background = 2
        XCTAssertEqual(store.defaults.writeCounts["reader.defaults"] ?? 0, 1)
        XCTAssertNil(store.defaults.writeCounts["reader.work.work-a"], "Overrides no longer go to UserDefaults")
        XCTAssertEqual(settings.workSaveCount, 2)
        XCTAssertEqual(try JSONDecoder().decode(ReaderPreferences.self,
            from: XCTUnwrap(store.defaults.data(forKey: "reader.defaults"))), savedDefault)
        XCTAssertEqual(store.settings("work-b").value, savedDefault)
        XCTAssertEqual(store.settings("work-a").value, settings.value)
        XCTAssertNotEqual(settings.value, savedDefault)
    }

    @MainActor
    func testNewReaderGetsAutomaticSpreadsAndSavedSinglePagesAreKept() async throws {
        let fresh = try makeStore()
        XCTAssertTrue(fresh.settings("new-work").value.doublePage)
        XCTAssertEqual(try fresh.files(), [], "Opening a work must not create an override")

        for saved in ["{\"mode\":1,\"doublePage\":false}", "{\"mode\":1}"] {
            let global = try makeStore()
            global.defaults.set(Data(saved.utf8), forKey: "reader.defaults")
            XCTAssertFalse(global.settings("work").value.doublePage, saved)
            let work = try makeStore()
            work.defaults.set(Data(saved.utf8), forKey: "reader.work.work")
            XCTAssertFalse(work.settings("work").value.doublePage, saved)
            XCTAssertFalse(work.settings("work").value.doublePage, "After moving to a file: \(saved)")
        }
    }

    @MainActor
    func testLegacyWorkKeyMovesToAFileOnce() async throws {
        let store = try makeStore()
        var legacy = ReaderPreferences()
        legacy.mode = 3
        legacy.background = 2
        let data = try JSONEncoder().encode(legacy)
        // Source identifiers hold separators and can be longer than a file name may be.
        let id = "source:https://example.com/a/../b?c=" + String(repeating: "长", count: 300)
        store.defaults.set(data, forKey: "reader.work.\(id)")

        let settings = store.settings(id)
        XCTAssertEqual(settings.value, legacy)
        XCTAssertNil(store.defaults.data(forKey: "reader.work.\(id)"))
        XCTAssertEqual(try store.files().count, 1)
        XCTAssertEqual(try store.storedPreferences(), legacy)
        XCTAssertEqual(store.settings(id).value, legacy)
        XCTAssertNil(store.defaults.data(forKey: "reader.defaults"), "Migration must not touch the default")

        // A key left behind (an older build ran again) never overrides the file, and is cleared.
        store.defaults.set(try JSONEncoder().encode(ReaderPreferences()), forKey: "reader.work.\(id)")
        XCTAssertEqual(store.settings(id).value, legacy)
        XCTAssertNil(store.defaults.data(forKey: "reader.work.\(id)"))
    }

    @MainActor
    func testFailedMigrationAndSaveKeepTheSettingsForALaterRetry() async throws {
        let store = try makeStore()
        // A plain file where the directory should be makes every write fail.
        try Data().write(to: store.directory)
        var legacy = ReaderPreferences()
        legacy.mode = 2
        store.defaults.set(try JSONEncoder().encode(legacy), forKey: "reader.work.work")
        let settings = store.settings("work")
        XCTAssertEqual(settings.value, legacy)
        settings.value.background = 1
        XCTAssertEqual(settings.workSaveCount, 0)
        XCTAssertNotNil(store.defaults.data(forKey: "reader.work.work"))

        try FileManager.default.removeItem(at: store.directory)
        settings.flush()
        XCTAssertEqual(settings.workSaveCount, 1)
        XCTAssertNil(store.defaults.data(forKey: "reader.work.work"))
        XCTAssertEqual(try store.storedPreferences(), settings.value)
    }

    @MainActor
    func testResetAndRemovalDeleteOnlyThatWorksRecord() async throws {
        let store = try makeStore()
        let first = store.settings("work-a")
        first.value.background = 1
        first.saveAsDefault()
        first.value.background = 2
        let second = store.settings("work-b")
        second.value.mode = 3
        XCTAssertEqual(try store.files().count, 2)

        store.defaults.set(Data("{}".utf8), forKey: "reader.work.work-a")
        first.beginContinuousEditing()
        first.value.brightness = 0.2
        first.resetToDefault()
        first.flush()
        XCTAssertEqual(first.value.background, 1)
        XCTAssertEqual(first.value.brightness, 0)
        XCTAssertEqual(try store.files().count, 1)
        XCTAssertNil(store.defaults.data(forKey: "reader.work.work-a"))
        XCTAssertNotNil(store.defaults.data(forKey: "reader.defaults"))

        store.defaults.set(Data("{}".utf8), forKey: "reader.work.work-b")
        ReaderSettings.removeWorkSettings(contentID: "work-b", defaults: store.defaults, directory: store.directory)
        ReaderSettings.removeWorkSettings(contentID: "work-b", defaults: store.defaults, directory: store.directory)
        XCTAssertEqual(try store.files(), [])
        XCTAssertNil(store.defaults.data(forKey: "reader.work.work-b"))
        XCTAssertEqual(store.settings("work-b").value.background, 1)
    }

    @MainActor
    func testResetWithoutASavedDefaultRestoresTheFactorySettingsAndKeepsSaving() async throws {
        let store = try makeStore()
        let settings = store.settings("work-a")
        settings.value.mode = 3
        settings.resetToDefault()
        XCTAssertEqual(settings.value, ReaderPreferences())
        XCTAssertEqual(try store.files(), [], "A reset must not leave an override behind")
        settings.value.background = 2
        XCTAssertEqual(try store.storedPreferences(), settings.value)
        XCTAssertNil(store.defaults.data(forKey: "reader.defaults"))
    }

    func testBackgroundKeepsStoredValuesAndCanFollowTheAppearance() throws {
        XCTAssertEqual(ReaderBackground.allCases.map(\.rawValue), [0, 1, 2, 3])
        XCTAssertEqual(ReaderPreferences().background, ReaderBackground.black.rawValue)
        for background in ReaderBackground.allCases {
            let saved = try JSONDecoder().decode(ReaderPreferences.self,
                from: Data("{\"background\":\(background.rawValue)}".utf8))
            XCTAssertEqual(ReaderBackground(rawValue: saved.background), background)
            XCTAssertEqual(try JSONDecoder().decode(ReaderPreferences.self, from: JSONEncoder().encode(saved)), saved)
        }
        XCTAssertEqual(ReaderBackground.system.color(for: .dark), Color.black)
        XCTAssertEqual(ReaderBackground.system.color(for: .light), Color.white)
        for scheme in [ColorScheme.dark, .light] {
            XCTAssertEqual(ReaderBackground.black.color(for: scheme), Color.black)
            XCTAssertEqual(ReaderBackground.white.color(for: scheme), Color.white)
        }
    }

    /// Isolated defaults and override directory, both removed after the test.
    @MainActor
    private func makeStore() throws -> ReaderSettingsStore {
        let suite = "ReaderSettingsTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(RecordingUserDefaults(suiteName: suite))
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(suite, isDirectory: true)
        addTeardownBlock {
            UserDefaults.standard.removePersistentDomain(forName: suite)
            try? FileManager.default.removeItem(at: directory)
        }
        return ReaderSettingsStore(defaults: defaults, directory: directory)
    }
}

@MainActor
private struct ReaderSettingsStore {
    let defaults: RecordingUserDefaults
    let directory: URL

    func settings(_ contentID: String) -> ReaderSettings {
        ReaderSettings(contentID: contentID, defaults: defaults, directory: directory)
    }

    func files() throws -> [String] {
        guard FileManager.default.fileExists(atPath: directory.path) else { return [] }
        return try FileManager.default.contentsOfDirectory(atPath: directory.path)
    }

    /// The only override on disk.
    func storedPreferences() throws -> ReaderPreferences {
        let names = try files()
        XCTAssertEqual(names.count, 1)
        let data = try Data(contentsOf: directory.appendingPathComponent(XCTUnwrap(names.first)))
        return try JSONDecoder().decode(ReaderPreferences.self, from: data)
    }
}

private final class RecordingUserDefaults: UserDefaults {
    private(set) var writeCounts: [String: Int] = [:]

    override func set(_ value: Any?, forKey defaultName: String) {
        writeCounts[defaultName, default: 0] += 1
        super.set(value, forKey: defaultName)
    }
}
