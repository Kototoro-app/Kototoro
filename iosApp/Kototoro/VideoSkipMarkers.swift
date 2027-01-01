import Foundation

/// Like Android: the opening marker is an absolute end time; the ending marker an absolute start time.
/// Settings belong to one source/work, not to a stream, chapter or tracking-site title.
struct VideoSkipMarkers: Codable, Equatable {
    var introEnd: Double?
    var outroStart: Double?

    enum Kind { case intro, outro }

    static func key(source: String, work: String) -> String {
        "player.skip.v1." + Data(source.utf8).base64EncodedString() + "." + Data(work.utf8).base64EncodedString()
    }
    static func read(key: String, defaults: UserDefaults = .standard) -> Self {
        guard let data = defaults.data(forKey: key), let value = try? JSONDecoder().decode(Self.self, from: data)
        else { return .init() }
        return value
    }
    func write(key: String, defaults: UserDefaults = .standard) {
        if introEnd == nil && outroStart == nil { defaults.removeObject(forKey: key) }
        else if let data = try? JSONEncoder().encode(self) { defaults.set(data, forKey: key) }
    }

    func value(for kind: Kind) -> Double? { kind == .intro ? introEnd : outroStart }

    func canToggle(_ kind: Kind, position: Double, duration: Double) -> Bool {
        if value(for: kind) != nil { return true } // Even when the current episode is short or unseekable.
        guard duration.isFinite, position.isFinite, position > 0, position < duration else { return false }
        switch kind {
        case .intro: return outroStart.map { position < $0 } ?? true
        case .outro: return introEnd.map { position > $0 } ?? true
        }
    }
    mutating func toggle(_ kind: Kind, position: Double, duration: Double) {
        guard canToggle(kind, position: position, duration: duration) else { return }
        let new = value(for: kind) == nil ? position : nil
        switch kind { case .intro: introEnd = new; case .outro: outroStart = new }
    }
}

struct VideoSkipSession {
    var evaluatedOpening = false
    var evaluatedEnding = false

    mutating func opening(markers: VideoSkipMarkers, start: Double, duration: Double) -> Double? {
        guard !evaluatedOpening, duration.isFinite, duration > 0 else { return nil }
        evaluatedOpening = true
        guard let end = markers.introEnd, end > start, end < duration else { return nil }
        return end
    }
    mutating func reachedEnding(markers: VideoSkipMarkers, position: Double, duration: Double) -> Bool {
        guard !evaluatedEnding, let start = markers.outroStart, start > 0, duration.isFinite,
              start < duration, position >= start else { return false }
        evaluatedEnding = true
        return true
    }
}
