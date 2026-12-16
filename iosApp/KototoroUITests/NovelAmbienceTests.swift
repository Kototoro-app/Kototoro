import Foundation
import XCTest

final class NovelAmbienceTests: XCTestCase {
    @MainActor private final class Output: NovelAmbienceOutput {
        var plays = 0
        var running = false
        var fails = false
        func play(_ mix: NovelAmbienceMix, volume: Double) throws {
            plays += 1
            running = true
            if fails { throw CocoaError(.fileReadUnknown) }
        }
        func stop() { running = false }
    }

    @MainActor
    func testOnlyOptedInBookResumesAndNeverAutoplays() throws {
        let suite = UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let output = Output()
        let first = NovelAmbience(book: "book-a", defaults: defaults, output: output)
        first.setForeground(true)
        XCTAssertEqual(first.volume, 0.35)
        first.choose(.rain)
        first.changeVolume(0.22)
        first.change(.thunder, level: 0.42)
        XCTAssertNil(NovelAmbience(book: "book-a", defaults: defaults, output: output).saved)
        first.remember(true)
        first.stop()
        XCTAssertFalse(output.running)
        let second = NovelAmbience(book: "book-b", defaults: defaults, output: output)
        XCTAssertEqual(second.volume, 0.22)
        XCTAssertNil(second.saved)
        let reopened = NovelAmbience(book: "book-a", defaults: defaults, output: output)
        reopened.setForeground(true)
        XCTAssertFalse(output.running)
        XCTAssertNil(reopened.selection)
        XCTAssertEqual(reopened.saved?.levels[.thunder], 0.42)
        reopened.resume()
        XCTAssertTrue(output.running)
        XCTAssertEqual(reopened.selection?.scene, .rain)
        reopened.remember(false)
        XCTAssertTrue(output.running)
        XCTAssertNil(NovelAmbience(book: "book-a", defaults: defaults, output: output).saved)
        let privateReader = NovelAmbience(book: nil, defaults: defaults, output: Output())
        privateReader.setForeground(true)
        privateReader.choose(.sea)
        privateReader.remember(true)
        privateReader.changeVolume(0)
        XCTAssertTrue(privateReader.isMuted)
        XCTAssertEqual(NovelAmbience(book: "book-a", defaults: defaults, output: Output()).volume, 0.22)
        XCTAssertNil(privateReader.saved)
    }

    @MainActor
    func testBackgroundSpeechAndInterruptionsRequireManualResume() {
        let output = Output()
        let reader = NovelAmbience(book: nil, output: output)
        reader.choose(.rain)
        XCTAssertEqual(output.plays, 0)
        reader.setForeground(true)
        reader.choose(.fireplace)
        XCTAssertEqual(reader.selection?.levels[.fire], 0.74)
        reader.setSpeechActive(true)
        XCTAssertFalse(output.running)
        reader.choose(.sea)
        reader.resume()
        reader.setSpeechActive(false)
        XCTAssertEqual(reader.state, .paused)
        XCTAssertEqual(output.plays, 1)
        reader.resume()
        XCTAssertTrue(output.running)
        reader.setForeground(false)
        XCTAssertFalse(output.running)
        reader.setForeground(true)
        reader.change(.fire, level: 2)
        XCTAssertEqual(reader.selection?.levels[.fire], 1)
        XCTAssertEqual(output.plays, 2)
        reader.resume()
        reader.pause()
        reader.pause()
        XCTAssertFalse(output.running)
        XCTAssertEqual(output.plays, 3)
        reader.stop()
        XCTAssertEqual(reader.state, .off)
    }

    @MainActor
    func testFailureStopsAllTracksAndDoesNotOverwriteLastWorkingScene() throws {
        let suite = UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let output = Output()
        let reader = NovelAmbience(book: "book", defaults: defaults, output: output)
        reader.setForeground(true)
        reader.choose(.sea)
        reader.remember(true)
        output.fails = true
        reader.choose(.fireplace)
        XCTAssertEqual(reader.state, .failed)
        XCTAssertFalse(output.running)
        reader.change(.fire, level: 0.2)
        XCTAssertEqual(reader.saved?.scene, .sea)
        output.fails = false
        reader.resume()
        XCTAssertTrue(output.running)
        XCTAssertEqual(reader.saved?.scene, .fireplace)
    }
}
