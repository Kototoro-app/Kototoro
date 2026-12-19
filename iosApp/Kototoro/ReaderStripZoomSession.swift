import Combine
import Foundation

/// Keeps asynchronous image/layout changes out of the native strip camera's temporary coordinate system.
@MainActor
final class ReaderStripZoomSession {
    @Published private(set) var isActive = false

    func begin() { isActive = true }

    func end() { isActive = false }

    func waitForLayout() async {
        guard isActive else { return }
        for await active in $isActive.values {
            if !active { return }
        }
    }
}

// MARK: - Ahead-of-decode measurement

/// Tracks ahead-of-decode size reads for one reader request generation. A page is reserved while
/// one read is running, completes only after its valid size is applied, and stops retrying after
/// a finite number of real failures. Interruptions release the reservation without spending a
/// failure so a later plan can try again, while late callbacks cannot affect a newer request.
struct ReaderAheadMeasureGate {
    enum Completion {
        case applied
        case failed
        case released
    }

    struct Attempt: Hashable {
        fileprivate let generation: UUID
        fileprivate let pageID: String
        fileprivate let serial: UInt64
    }

    private struct Entry {
        var succeeded = false
        var failures = 0
        var inFlight: UInt64?
    }

    private var generation: UUID?
    private var entries: [String: Entry] = [:]
    private var nextSerial: UInt64 = 0
    private let failureLimit: Int

    init(failureLimit: Int = 3) {
        self.failureLimit = max(1, failureLimit)
    }

    /// Reserves [pageID] under [generation], discarding state from an older request.
    /// Returns nil when the page already succeeded, is in flight, or exhausted its failure budget.
    mutating func reserve(generation: UUID, pageID: String) -> Attempt? {
        if self.generation != generation {
            self.generation = generation
            entries.removeAll(keepingCapacity: true)
            nextSerial = 0
        }
        var entry = entries[pageID] ?? Entry()
        guard !entry.succeeded, entry.inFlight == nil, entry.failures < failureLimit else { return nil }
        nextSerial += 1
        entry.inFlight = nextSerial
        entries[pageID] = entry
        return Attempt(generation: generation, pageID: pageID, serial: nextSerial)
    }

    /// Whether [attempt] still owns the page's in-flight slot in the current generation.
    func isCurrent(_ attempt: Attempt) -> Bool {
        guard attempt.generation == generation, let entry = entries[attempt.pageID] else { return false }
        return entry.inFlight == attempt.serial
    }

    /// Records a terminal result or releases an interrupted attempt. Late attempts are ignored.
    @discardableResult
    mutating func finish(_ attempt: Attempt, _ completion: Completion) -> Bool {
        guard isCurrent(attempt), var entry = entries[attempt.pageID] else { return false }
        entry.inFlight = nil
        switch completion {
        case .applied:
            entry.succeeded = true
        case .failed:
            entry.failures += 1
        case .released:
            break
        }
        entries[attempt.pageID] = entry
        return true
    }

    func hasSucceeded(_ pageID: String) -> Bool {
        entries[pageID]?.succeeded ?? false
    }

    func failureCount(for pageID: String) -> Int {
        entries[pageID]?.failures ?? 0
    }
}
