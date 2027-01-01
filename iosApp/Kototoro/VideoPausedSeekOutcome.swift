/// A recovery is not settled by either AVPlayer callback alone. Keep the previous confirmed position until
/// both native seek and preroll complete successfully and the player's current time agrees with the target.
struct VideoPausedSeekOutcome {
    enum Resolution: Equatable {
        case waiting
        case recovered(Double)
        case failed(Double?)
        case cancelled(Double?)
        case ignored
    }

    let target: Double
    let origin: Double?
    private(set) var nativeTime: Double?
    private var prerollSucceeded = false
    private var terminal = false

    mutating func nativeFinished(success: Bool, actual: Double, playerTime: Double) -> Resolution {
        guard !terminal else { return .ignored }
        guard success, actual.isFinite else { return fail() }
        nativeTime = actual
        return resolve(playerTime: playerTime)
    }

    mutating func prerollFinished(success: Bool, playerTime: Double) -> Resolution {
        guard !terminal else { return .ignored }
        guard success else { return fail() }
        prerollSucceeded = true
        return resolve(playerTime: playerTime)
    }

    mutating func fail() -> Resolution {
        guard !terminal else { return .ignored }
        terminal = true
        return .failed(origin)
    }

    mutating func cancel() -> Resolution {
        guard !terminal else { return .ignored }
        terminal = true
        return .cancelled(origin)
    }

    private mutating func resolve(playerTime: Double) -> Resolution {
        guard prerollSucceeded, let nativeTime else { return .waiting }
        guard playerTime.isFinite, abs(playerTime - nativeTime) <= 0.1,
              abs(nativeTime - target) <= 0.35 else { return fail() }
        terminal = true
        return .recovered(nativeTime)
    }
}
