import XCTest

final class DetailsChapterPreviewTests: XCTestCase {
    func testUnreadWorkStartsAtTheBeginningOfTheDisplayedOrder() {
        XCTAssertEqual(preview(current: nil), ["0", "1", "2", "3", "4"])
        let reversed = (0..<10).reversed().map(String.init)
        XCTAssertEqual(Array(DetailsChapterPreview.items(reversed, currentID: nil, id: { $0 })),
                       ["9", "8", "7", "6", "5"])
    }

    func testCurrentChapterStaysInTheMiddleAndAtTheBookEnds() {
        XCTAssertEqual(preview(current: "5"), ["3", "4", "5", "6", "7"])
        XCTAssertEqual(preview(current: "0"), ["0", "1", "2", "3", "4"])
        XCTAssertEqual(preview(current: "9"), ["5", "6", "7", "8", "9"])
    }

    func testMissingCurrentChapterUsesTheSelectedBranchWithoutAddingOtherChapters() {
        let branch = ["b1", "b2"]
        XCTAssertEqual(Array(DetailsChapterPreview.items(branch, currentID: "a1", id: { $0 })), branch)
        XCTAssertTrue(DetailsChapterPreview.items([String](), currentID: "a1", id: { $0 }).isEmpty)
    }

    func testVideoPreviewCanShowEightEpisodesAndRejectsEmptyLimits() {
        let episodes = (0..<100).map(String.init)
        XCTAssertEqual(Array(DetailsChapterPreview.items(episodes, currentID: "50", id: { $0 }, limit: 8)),
                       (46..<54).map(String.init))
        XCTAssertTrue(DetailsChapterPreview.items(episodes, currentID: nil, id: { $0 }, limit: 0).isEmpty)
    }

    func testTrackingIndexKeepsTheFirstPositiveEpisodeOfARoundedNumber() {
        let episodes: [(name: String, number: Float)] = [("zero", 0), ("first", 1), ("again", 1.2), ("two", 1.6)]
        let index = TrackingEpisodeNumberIndex(episodes: episodes) { $0.number }
        XCTAssertEqual(index.match(number: Float(1))?.name, "first")
        XCTAssertEqual(index.match(number: Float(2))?.name, "two")
        XCTAssertNil(index.match(number: Float(0)))
        XCTAssertNil(index.match(number: Float(3)))
    }

    func testTrackingIndexIgnoresNonFiniteEpisodeNumbers() {
        let episodes: [(name: String, number: Double)] = [
            ("nan", .nan), ("infinity", .infinity), ("negative", -.infinity), ("huge", 1e30), ("first", 1),
        ]
        let index = TrackingEpisodeNumberIndex(episodes: episodes) { $0.number }
        XCTAssertEqual(index.match(number: 1.0)?.name, "first")
        for number in [Double.nan, .infinity, -.infinity, 1e30] {
            XCTAssertNil(index.match(number: number))
        }
    }

    func testOfflineValidationRejectsMissingAndDamagedManifests() throws {
        let root = try temporaryDirectory()
        func state(_ id: String, _ kind: String, local: Bool = false, book: Bool = false) -> ChapterOfflineState? {
            ChapterOfflineValidator.evaluate(candidate(id, local: local, book: book), contentID: "work",
                                             mediaKind: kind, downloadsRoot: root)
        }
        XCTAssertNil(state("absent", "MANGA"))
        XCTAssertNil(state("absent", "VIDEO"))
        XCTAssertEqual(state("absent", "MANGA", local: true), .local)
        try write("{}", "chapter.json", chapter: "manga", root: root)
        try write("{}", "novel.json", chapter: "novel", root: root)
        XCTAssertEqual(state("manga", "MANGA"), .downloaded)
        XCTAssertEqual(state("novel", "NOVEL"), .downloaded)
        XCTAssertNil(state("manga", "MANGA", book: true))

        let manifest = #"{"version":1,"file":"video.mp4","kind":"progressive","bytes":1,"url":"u","quality":1,"subtitles":[]}"#
        try write(manifest, "video.json", chapter: "video", root: root)
        XCTAssertNil(state("video", "VIDEO"), "The media file is missing")
        try write("x", "video.mp4", chapter: "video", root: root)
        XCTAssertEqual(state("video", "VIDEO"), .downloaded)
        try write("{broken", "video.json", chapter: "video", root: root)
        XCTAssertNil(state("video", "VIDEO"))
    }

    func testLegacyDirectoryDisambiguatesCollidingChaptersUsingRequestPayload() throws {
        let root = try temporaryDirectory()
        let sharedLegacyID = "123456"
        let ch17URL = "https://komga.example/api/v1/books/0S5MR89VZZ00P"
        let ch28URL = "https://komga.example/api/v1/books/0S5MR89VZZ011"
        try write("{}", "chapter.json", chapter: sharedLegacyID, root: root)

        let ch17 = ChapterOfflineCandidate(
            chapterID: "900000000017",
            directoryChapterID: "900000000017",
            isLocal: false,
            isBookChapter: false,
            legacyDirectoryChapterIDs: [sharedLegacyID],
            chapterURL: ch17URL,
            sharedLegacyDirectoryChapterIDs: [sharedLegacyID]
        )
        let ch28 = ChapterOfflineCandidate(
            chapterID: "900000000028",
            directoryChapterID: "900000000028",
            isLocal: false,
            isBookChapter: false,
            legacyDirectoryChapterIDs: [sharedLegacyID],
            chapterURL: ch28URL,
            sharedLegacyDirectoryChapterIDs: [sharedLegacyID]
        )

        // Without request.json, neither colliding chapter claims the unverified shared legacy folder.
        XCTAssertNil(ChapterOfflineValidator.evaluate(ch17, contentID: "work", mediaKind: "MANGA", downloadsRoot: root))
        XCTAssertNil(ChapterOfflineValidator.evaluate(ch28, contentID: "work", mediaKind: "MANGA", downloadsRoot: root))

        // With request.json identifying chapter 28's URL, only chapter 28 matches the legacy folder.
        let payload = #"{"version":1,"chapter":{"url":"https://komga.example/api/v1/books/0S5MR89VZZ011"}}"#
        try write(payload, "request.json", chapter: sharedLegacyID, root: root)
        XCTAssertNil(ChapterOfflineValidator.evaluate(ch17, contentID: "work", mediaKind: "MANGA", downloadsRoot: root))
        XCTAssertEqual(
            ChapterOfflineValidator.evaluate(ch28, contentID: "work", mediaKind: "MANGA", downloadsRoot: root),
            .downloaded
        )

        // A non-colliding legacy download without request.json remains recognized.
        let uniqueLegacyID = "654321"
        try write("{}", "chapter.json", chapter: uniqueLegacyID, root: root)
        let unique = ChapterOfflineCandidate(
            chapterID: "900000000001",
            directoryChapterID: "900000000001",
            isLocal: false,
            isBookChapter: false,
            legacyDirectoryChapterIDs: [uniqueLegacyID],
            chapterURL: "https://komga.example/api/v1/books/0S5MR89VZZ001",
            sharedLegacyDirectoryChapterIDs: []
        )
        XCTAssertEqual(
            ChapterOfflineValidator.evaluate(unique, contentID: "work", mediaKind: "MANGA", downloadsRoot: root),
            .downloaded
        )
    }

    @MainActor
    func testOfflineIndexChecksOnlyRowsOnScreenAndRevalidatesThem() async throws {
        let root = try temporaryDirectory()
        let context = ChapterOfflineIndex.Context(contentID: "work", mediaKind: "MANGA", downloadsRoot: root)
        try write("{}", "chapter.json", chapter: "1", root: root)
        try write("{}", "chapter.json", chapter: "3", root: root)
        let index = ChapterOfflineIndex()
        index.refresh(context)
        index.appeared(candidate("1"))
        index.appeared(candidate("2"))
        try await eventually { index.states == ["1": .downloaded] }

        // Chapter 2 finishes and chapter 1 is removed outside the app: the count of downloads is unchanged.
        try write("{}", "chapter.json", chapter: "2", root: root)
        try FileManager.default.removeItem(at: directory("1", root: root))
        index.refresh(context)
        try await eventually { index.states == ["2": .downloaded] }

        // A row that left the screen is forgotten and only read again when it returns.
        index.disappeared("2")
        index.refresh(context)
        XCTAssertTrue(index.states.isEmpty)
        index.appeared(candidate("3"))
        try await eventually { index.states == ["3": .downloaded] }
    }

    private func candidate(_ id: String, local: Bool = false, book: Bool = false) -> ChapterOfflineCandidate {
        ChapterOfflineCandidate(chapterID: id, directoryChapterID: id, isLocal: local, isBookChapter: book)
    }

    private func temporaryDirectory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: directory) }
        return directory
    }

    private func directory(_ chapter: String, root: URL) -> URL {
        ChapterOfflineValidator.directory(contentID: "work", directoryChapterID: chapter, downloadsRoot: root)
    }

    private func write(_ text: String, _ name: String, chapter: String, root: URL) throws {
        let target = directory(chapter, root: root)
        try FileManager.default.createDirectory(at: target, withIntermediateDirectories: true)
        try Data(text.utf8).write(to: target.appendingPathComponent(name))
    }

    @MainActor
    private func eventually(_ predicate: () -> Bool, file: StaticString = #filePath, line: UInt = #line) async throws {
        for _ in 0..<200 {
            if predicate() { return }
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTFail("Offline marks did not reach the expected state", file: file, line: line)
    }

    private func preview(current: String?) -> [String] {
        Array(DetailsChapterPreview.items((0..<10).map(String.init), currentID: current, id: { $0 }))
    }
}
