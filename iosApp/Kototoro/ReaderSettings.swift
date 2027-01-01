import Foundation
import Combine
import SwiftUI

struct ReaderPreferences: Codable, Equatable {
    var mode = 1
    var fit = 0
    /// New readers get automatic spreads on wide windows; see the decoder for saved choices.
    var doublePage = true
    var cover = true
    var splitWidePages = false
    var cropMargins = false
    var animation = 0
    var background = 0
    var inverted = false
    var grayscale = false
    var brightness = 0.0
    var contrast = 1.0
    var bookEffect = false
    var bookmarkButton = true
    var bottomPanels = false
    var autoSpeed = 0.24
    var floatingActions = ["bookmark"]
    var tapZones = true
    var reverseTaps = false
    var bubbleZoom = false
    var edgeSwipeBack = true
    var keepScreenOn = true
    var horizontalReversed = false

    init() {}

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        mode = try container.decodeIfPresent(Int.self, forKey: .mode) ?? 1
        fit = try container.decodeIfPresent(Int.self, forKey: .fit) ?? 0
        // Saved preferences without the field predate the automatic default and keep single pages.
        doublePage = try container.decodeIfPresent(Bool.self, forKey: .doublePage) ?? false
        cover = try container.decodeIfPresent(Bool.self, forKey: .cover) ?? true
        splitWidePages = try container.decodeIfPresent(Bool.self, forKey: .splitWidePages) ?? false
        cropMargins = try container.decodeIfPresent(Bool.self, forKey: .cropMargins) ?? false
        animation = try container.decodeIfPresent(Int.self, forKey: .animation) ?? 0
        background = try container.decodeIfPresent(Int.self, forKey: .background) ?? 0
        inverted = try container.decodeIfPresent(Bool.self, forKey: .inverted) ?? false
        grayscale = try container.decodeIfPresent(Bool.self, forKey: .grayscale) ?? false
        brightness = try container.decodeIfPresent(Double.self, forKey: .brightness) ?? 0.0
        contrast = try container.decodeIfPresent(Double.self, forKey: .contrast) ?? 1.0
        bookEffect = try container.decodeIfPresent(Bool.self, forKey: .bookEffect) ?? false
        bookmarkButton = try container.decodeIfPresent(Bool.self, forKey: .bookmarkButton) ?? true
        bottomPanels = try container.decodeIfPresent(Bool.self, forKey: .bottomPanels) ?? false
        autoSpeed = try container.decodeIfPresent(Double.self, forKey: .autoSpeed) ?? 0.24
        floatingActions = try container.decodeIfPresent([String].self, forKey: .floatingActions) ?? ["bookmark"]
        tapZones = try container.decodeIfPresent(Bool.self, forKey: .tapZones) ?? true
        reverseTaps = try container.decodeIfPresent(Bool.self, forKey: .reverseTaps) ?? false
        bubbleZoom = try container.decodeIfPresent(Bool.self, forKey: .bubbleZoom) ?? false
        edgeSwipeBack = try container.decodeIfPresent(Bool.self, forKey: .edgeSwipeBack) ?? true
        keepScreenOn = try container.decodeIfPresent(Bool.self, forKey: .keepScreenOn) ?? true
        // Existing horizontal works used RTL before the independent direction setting was introduced.
        horizontalReversed = try container.decodeIfPresent(Bool.self, forKey: .horizontalReversed) ?? (mode == 4)
    }

    func hasSameLayout(as other: ReaderPreferences) -> Bool {
        mode == other.mode && fit == other.fit && doublePage == other.doublePage && cover == other.cover &&
            splitWidePages == other.splitWidePages &&
            (mode != 4 || horizontalReversed == other.horizontalReversed)
    }

    var readsRightToLeft: Bool { mode == 1 || mode == 4 && horizontalReversed }

    /// The page view adjusts the image's colours (the UIKit page view then hosts the SwiftUI one, which applies them;
    /// the book shadow alone it draws itself).
    var hasColorAdjustments: Bool {
        inverted || grayscale || brightness != 0 || contrast != 1
    }
    var continuousForwardSign: CGFloat { mode == 4 && horizontalReversed ? -1 : 1 }

    /// A regular-width window covers expanded displays, including iPhone Duo; compact portrait stays single-page.
    func layout(for size: CGSize, wideWindow: Bool) -> Self {
        var result = self
        result.doublePage = doublePage && mode < 3 && (wideWindow || size.width > size.height)
        return result
    }
}

/// The manga page background. The raw values are what [ReaderPreferences.background] stores.
enum ReaderBackground: Int, CaseIterable {
    case black = 0, white = 1, sepia = 2
    /// Follows the light or dark appearance.
    case system = 3

    func color(for colorScheme: ColorScheme) -> Color {
        switch self {
        case .black: .black
        case .white: .white
        case .sepia: Color(red: 0.93, green: 0.88, blue: 0.77)
        case .system: colorScheme == .dark ? .black : .white
        }
    }
}

/// Work-specific settings override a user-controlled global default. Only the default lives in `UserDefaults`;
/// each work's override is a file of its own, so that domain does not grow with the library.
@MainActor
final class ReaderSettings: ObservableObject {
    @Published var value: ReaderPreferences {
        didSet {
            guard value != oldValue, !isResetting else { return }
            if isContinuousEditing && onlyContinuousFieldsChanged(from: oldValue) {
                needsSave = true
            } else {
                save()
            }
        }
    }
    private static let defaultKey = "reader.defaults"
    private let file: URL
    private let legacyKey: String
    private let defaults: UserDefaults
    private var isContinuousEditing = false
    private var isResetting = false
    private var needsSave = false
    /// Successful writes of this work's override.
    private(set) var workSaveCount = 0

    init(contentID: String, defaults: UserDefaults = .standard, directory: URL? = nil) {
        file = Self.workFile(contentID: contentID, directory: directory)
        legacyKey = Self.legacyKey(contentID: contentID)
        self.defaults = defaults
        value = Self.workPreferences(file: file, legacyKey: legacyKey, defaults: defaults)
            ?? Self.defaultPreferences(defaults)
    }

    /// Forgets a work's override, for when the work itself is removed.
    static func removeWorkSettings(contentID: String, defaults: UserDefaults = .standard, directory: URL? = nil) {
        defaults.removeObject(forKey: legacyKey(contentID: contentID))
        try? FileManager.default.removeItem(at: workFile(contentID: contentID, directory: directory))
    }

    /// Drops this work's override and returns to the global default.
    func resetToDefault() {
        needsSave = false
        isContinuousEditing = false
        defaults.removeObject(forKey: legacyKey)
        try? FileManager.default.removeItem(at: file)
        isResetting = true
        value = Self.defaultPreferences(defaults)
        isResetting = false
    }

    private static func legacyKey(contentID: String) -> String { "reader.work.\(contentID)" }

    /// Content identifiers can hold separators and exceed a file name's length, so the name is their FNV-1a hash.
    private static func workFile(contentID: String, directory: URL?) -> URL {
        let hash = contentID.utf8.reduce(0xcbf2_9ce4_8422_2325 as UInt64) { ($0 ^ UInt64($1)) &* 0x100_0000_01b3 }
        let directory = directory
            ?? URL.applicationSupportDirectory.appendingPathComponent("reader-work-settings", isDirectory: true)
        return directory.appendingPathComponent("\(String(hash, radix: 16)).json", isDirectory: false)
    }

    private static func decode(_ data: Data?) -> ReaderPreferences? {
        data.flatMap { try? JSONDecoder().decode(ReaderPreferences.self, from: $0) }
    }

    private static func defaultPreferences(_ defaults: UserDefaults) -> ReaderPreferences {
        decode(defaults.data(forKey: defaultKey)) ?? ReaderPreferences()
    }

    /// Reads the override, moving one that is still in `UserDefaults` into its file. The old key is removed only
    /// once the file holds the settings, so a failed write is retried the next time.
    private static func workPreferences(file: URL, legacyKey: String, defaults: UserDefaults) -> ReaderPreferences? {
        if let stored = decode(try? Data(contentsOf: file)) {
            defaults.removeObject(forKey: legacyKey)
            return stored
        }
        guard let data = defaults.data(forKey: legacyKey), let legacy = decode(data) else { return nil }
        // The original bytes, not a re-encoding, so nothing saved is lost on the way.
        if write(data, to: file) { defaults.removeObject(forKey: legacyKey) }
        return legacy
    }

    private static func write(_ data: Data, to file: URL) -> Bool {
        do {
            try FileManager.default.createDirectory(at: file.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true)
            try data.write(to: file, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    /// Continuous controls defer writes while dragging, keeping the UI updates live without encoding each tick.
    func beginContinuousEditing() {
        isContinuousEditing = true
    }

    /// Persists the final value when a continuous gesture ends, or when the view leaves or backgrounds.
    func endContinuousEditing() {
        finishContinuousEditing()
    }

    /// Saves any deferred continuous changes immediately, without waiting for a delayed callback.
    func flush() {
        finishContinuousEditing()
    }

    private func finishContinuousEditing() {
        isContinuousEditing = false
        if needsSave { save() }
    }

    private func onlyContinuousFieldsChanged(from previous: ReaderPreferences) -> Bool {
        var candidate = previous
        candidate.brightness = value.brightness
        candidate.contrast = value.contrast
        candidate.autoSpeed = value.autoSpeed
        return candidate == value
    }

    private func save() {
        // A failed write stays pending, so the next flush tries again.
        needsSave = true
        guard let data = try? JSONEncoder().encode(value), Self.write(data, to: file) else { return }
        needsSave = false
        workSaveCount += 1
        defaults.removeObject(forKey: legacyKey)
    }

    func saveAsDefault() {
        if let data = try? JSONEncoder().encode(value) { defaults.set(data, forKey: Self.defaultKey) }
    }
    func background(for colorScheme: ColorScheme) -> Color {
        (ReaderBackground(rawValue: value.background) ?? .black).color(for: colorScheme)
    }
}
