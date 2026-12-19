import Foundation
import XCTest

@MainActor
final class ReaderStripZoomSessionTests: XCTestCase {
    func testLateImagesCannotPublishGeometryUntilTheFinalViewportIsInstalled() async {
        let session = ReaderStripZoomSession()
        var events: [String] = []
        session.begin()
        let waiting = expectation(description: "image completion reached the zoom barrier")
        let image = Task {
            waiting.fulfill()
            await session.waitForLayout()
            events.append("image geometry")
        }
        await fulfillment(of: [waiting], timeout: 1)
        await Task.yield()
        XCTAssertTrue(events.isEmpty)
        events.append("final viewport")
        session.end()
        await image.value
        XCTAssertEqual(events, ["final viewport", "image geometry"])
    }

    func testAnInterruptingPinchKeepsTheSameSessionAndDetachReleasesAllWaiters() async {
        let session = ReaderStripZoomSession()
        session.begin()
        let entered = expectation(description: "both image loads reached the zoom barrier")
        entered.expectedFulfillmentCount = 2
        var released = 0
        let first = Task {
            entered.fulfill()
            await session.waitForLayout()
            released += 1
        }
        session.begin()
        let second = Task {
            entered.fulfill()
            await session.waitForLayout()
            released += 1
        }
        await fulfillment(of: [entered], timeout: 1)
        await Task.yield()
        XCTAssertTrue(session.isActive)
        XCTAssertEqual(released, 0)
        session.end()
        await first.value
        await second.value
        XCTAssertEqual(released, 2)
        XCTAssertFalse(session.isActive)
        await session.waitForLayout()
    }

    func testCancellingAnImageLoadDoesNotWaitForTheGestureToFinish() async {
        let session = ReaderStripZoomSession()
        session.begin()
        let entered = expectation(description: "image load entered")
        let cancelled = expectation(description: "cancelled load released")
        let image = Task {
            entered.fulfill()
            await session.waitForLayout()
            XCTAssertTrue(Task.isCancelled)
            cancelled.fulfill()
        }
        await fulfillment(of: [entered], timeout: 1)
        image.cancel()
        await fulfillment(of: [cancelled], timeout: 1)
        session.end()
        await image.value
    }

    func testAheadMeasureRetriesAfterFailureAndStopsAfterSuccess() async throws {
        var gate = ReaderAheadMeasureGate()
        let generation = UUID()
        let first = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertTrue(gate.finish(first, .failed))
        XCTAssertEqual(gate.failureCount(for: "page"), 1)
        let retry = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertTrue(gate.finish(retry, .applied))
        XCTAssertTrue(gate.hasSucceeded("page"))
        XCTAssertNil(gate.reserve(generation: generation, pageID: "page"))
    }

    func testAheadMeasureDeduplicatesConcurrentReads() async throws {
        var gate = ReaderAheadMeasureGate()
        let generation = UUID()
        let first = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertNil(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertTrue(gate.finish(first, .released))
        XCTAssertNotNil(gate.reserve(generation: generation, pageID: "page"))
    }

    func testAheadMeasureZoomInterruptionReleasesWithoutFailureAndInFlightStaysDeduplicated() async throws {
        var gate = ReaderAheadMeasureGate()
        let generation = UUID()
        let interrupted = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
        // While the previous I/O is still running, neither a zoom nor its end may start a duplicate read.
        XCTAssertNil(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertTrue(gate.finish(interrupted, .released))
        XCTAssertEqual(gate.failureCount(for: "page"), 0)
        let retry = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertFalse(gate.finish(interrupted, .failed))
        XCTAssertEqual(gate.failureCount(for: "page"), 0)
        XCTAssertTrue(gate.finish(retry, .applied))
        XCTAssertTrue(gate.hasSucceeded("page"))
    }

    func testAheadMeasureLateChapterCallbackCannotAffectNewGeneration() async throws {
        var gate = ReaderAheadMeasureGate()
        let oldGeneration = UUID()
        let newGeneration = UUID()
        let old = try XCTUnwrap(gate.reserve(generation: oldGeneration, pageID: "page"))
        let current = try XCTUnwrap(gate.reserve(generation: newGeneration, pageID: "page"))
        XCTAssertFalse(gate.finish(old, .failed))
        XCTAssertEqual(gate.failureCount(for: "page"), 0)
        XCTAssertTrue(gate.isCurrent(current))
        XCTAssertNil(gate.reserve(generation: newGeneration, pageID: "page"))
        XCTAssertTrue(gate.finish(current, .applied))
        XCTAssertTrue(gate.hasSucceeded("page"))
    }

    func testAheadMeasureStopsAfterFiniteFailures() async throws {
        var gate = ReaderAheadMeasureGate(failureLimit: 2)
        let generation = UUID()
        let released = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertTrue(gate.finish(released, .released))
        XCTAssertEqual(gate.failureCount(for: "page"), 0)
        for expected in 1...2 {
            let attempt = try XCTUnwrap(gate.reserve(generation: generation, pageID: "page"))
            XCTAssertTrue(gate.finish(attempt, .failed))
            XCTAssertEqual(gate.failureCount(for: "page"), expected)
        }
        XCTAssertNil(gate.reserve(generation: generation, pageID: "page"))
        XCTAssertNotNil(gate.reserve(generation: UUID(), pageID: "page"))
    }
}
