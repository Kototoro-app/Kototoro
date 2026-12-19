import Foundation
import Combine
import SwiftUI

struct ReaderPreferences: Codable, Equatable {
    var mode = 1
    var fit = 0
    var doublePage = false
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
    var edgeSwipeBack = true
    var keepScreenOn = true
    var horizontalReversed = false

    init() {}

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        mode = try container.decodeIfPresent(Int.self, forKey: .mode) ?? 1
        fit = try container.decodeIfPresent(Int.self, forKey: .fit) ?? 0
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

/// Work-specific settings override a user-controlled global default.
@MainActor
final class ReaderSettings: ObservableObject {
    @Published var value: ReaderPreferences {
        didSet {
            guard value != oldValue else { return }
            if isContinuousEditing && onlyContinuousFieldsChanged(from: oldValue) {
                needsSave = true
            } else {
                save()
            }
        }
    }
    private let key: String
    private let defaults: UserDefaults
    private var isContinuousEditing = false
    private var needsSave = false

    init(contentID: String, defaults: UserDefaults = .standard) {
        key = "reader.work.\(contentID)"
        self.defaults = defaults
        let data = defaults.data(forKey: key) ?? defaults.data(forKey: "reader.defaults")
        value = data.flatMap { try? JSONDecoder().decode(ReaderPreferences.self, from: $0) } ?? ReaderPreferences()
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
        needsSave = false
        if let data = try? JSONEncoder().encode(value) { defaults.set(data, forKey: key) }
    }
    func saveAsDefault() {
        if let data = try? JSONEncoder().encode(value) { defaults.set(data, forKey: "reader.defaults") }
    }
    var background: Color { value.background == 1 ? .white : value.background == 2 ? Color(red: 0.93, green: 0.88, blue: 0.77) : .black }
}
