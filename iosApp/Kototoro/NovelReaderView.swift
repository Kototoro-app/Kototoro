import Combine
import CoreText
import ImageIO
import KototoroShared
import OSLog
import SwiftUI
import Translation

/// One block of a chapter: a paragraph of text or an illustration.
enum NovelBlock: Hashable {
    case text(String)
    case image(URL)
}

extension NovelBlock {
    /// The chapter's lines and illustrations, converted from its HTML by the shared reader-novel module.
    static func blocks(from text: IosChapterText) -> [NovelBlock] { blocks(from: text.document()) }

    /// One block per document line, so indices stay those the shared position rules use.
    static func blocks(from document: IosNovelDocument) -> [NovelBlock] {
        document.blocks.map { block in
            if let url = block.imageUrl.flatMap({ URL(string: $0) }) { return .image(url) }
            return .text(block.text ?? "")
        }
    }
}

/// A position the reader is asked to show; each request is distinct even when it repeats a position.
struct NovelReadingTarget: Equatable {
    let id = UUID()
    let block: Int
    /// History value with the position within the line; 0 when only [block] is known.
    let scroll: Float
    let atEnd: Bool
}

/// A row of the scrolling reader. It names the chapter and whether translation is on, so another chapter's or the
/// other text's paragraph at the same index never inherits this one's view state.
struct NovelBlockScrollID: Hashable {
    let chapter: String
    let translated: Bool
    /// The block's index; -1 is the title above the first block.
    let index: Int
}

/// The rows on screen. Rows of a chapter or text no longer shown are dropped, so one that went away without reporting
/// it cannot hold the reading position back.
struct NovelVisibleBlocks {
    private var rows = Set<NovelBlockScrollID>()

    /// Notes [row]'s visibility and returns the first block on screen.
    mutating func update(_ row: NovelBlockScrollID, isVisible: Bool, chapter: String, translated: Bool) -> Int? {
        if isVisible { rows.insert(row) } else { rows.remove(row) }
        rows = rows.filter { $0.chapter == chapter && $0.translated == translated }
        return rows.map(\.index).min()
    }
}

/// A reading position remembered in memory before an explicit jump.
struct NovelReturnOrigin {
    let chapter: IosSourceChapter
    let block: Int
    let scroll: Float?
}

@MainActor
final class NovelReaderModel: NSObject, ObservableObject {
    private lazy var activity = ReadingActivityRecorder(content: content)

    func setReadingActive(_ value: Bool) {
        activity.setActive(value)
        if !value { Task { await activity.flush() } }
    }

    func finishReadingActivity() async {
        activity.setActive(false)
        await activity.flush()
    }
    @Published private(set) var chapter: IosSourceChapter {
        didSet {
            displayTitle = chapter.title
            refreshStorageDirectories()
        }
    }
    /// Cached storage directory IDs for the active chapter so SwiftUI body updates avoid disk checks.
    private(set) var storageDirectories: Set<String> = []

    private func refreshStorageDirectories() {
        var ids: Set<String> = [ReaderStorageMetadata.directoryID(contentID: content.id, chapterID: chapter.id)]
        if let resolved = try? ReaderDownloads.directory(content: content, chapter: chapter) {
            ids.insert(resolved.lastPathComponent)
        }
        storageDirectories = ids
    }
    /// The chapter title after the title replacement rules.
    @Published private(set) var displayTitle = ""
    @Published private(set) var blocks: [NovelBlock] = []
    /// The chapter shown: the converted chapter, or it with its translations; maps blocks to the chapter progress
    /// Android also reads and writes (a translated copy keeps the original's positions).
    private var document: IosNovelDocument?
    /// The converted chapter without translations.
    private(set) var sourceDocument: IosNovelDocument?
    /// The reader translates chapters as they open (Android's translate action, kept for the session).
    @Published private(set) var translationEnabled = false
    /// Translations of the current chapter's lines, by block index.
    @Published private(set) var translations: [Int: String] = [:]
    @Published var translationStatus = NovelTranslationStatus.idle
    /// “3 / 24” in the paged mode, once the chapter is laid out.
    @Published var pagePosition: String?
    /// Starts the view's translation task; a new value (or `invalidate()`) translates what is still missing.
    @Published var translationConfiguration: TranslationSession.Configuration?
    private(set) var translationBilingual = UserDefaults.standard.bool(forKey: NovelTranslationSettings.bilingualKey)
    private(set) var translationTarget = NovelTranslationSettings.target(
        UserDefaults.standard.string(forKey: NovelTranslationSettings.targetKey) ?? "")
    /// The original language chosen in the settings; nil recognizes it from the chapter.
    private var translationSource = NovelTranslationSettings.chosenSource(
        UserDefaults.standard.string(forKey: NovelTranslationSettings.sourceKey) ?? "")
    var translationKey: String {
        NovelTranslationCache.key(content: content.id, chapter: chapter.id, target: translationTarget,
                                  source: translationSource, engine: ModelTranslation.cacheTag)
    }
    /// The running AI translation of the open chapter (the system translator runs in the view's task instead).
    var aiTranslationTask: Task<Void, Never>?
    @Published private(set) var bookmarks: [IosBookmark] = []
    private(set) var text: IosChapterText?
    /// Downloaded pictures of the current chapter, by their original URL.
    private(set) var localImages: [String: URL] = [:]
    /// The chapter on screen was read from its download.
    @Published private(set) var isOffline = false
    @Published private(set) var error: String?
    /// The last failure was a browser challenge (Cloudflare): the error offers the in-app browser.
    @Published private(set) var challenge: IosChallenge?
    @Published private(set) var isLoading = false
    let runtime: IosSources
    @Published private(set) var content: IosSourceContent {
        didSet {
            refreshStorageDirectories()
        }
    }
    private var request: UUID?
    private var bookListingTask: Task<IosSourceContent, Never>?
    private var booksListed = false
    private var offlineReadRequest: UUID?
    private var offlineReadTask: Task<(IosChapterText, [String: URL])?, Error>?
    var library: IosLibrary?
    /// An incognito session (`IncognitoGate`) records no history, progress, statistics or tracker updates.
    var incognito = false
    @Published private(set) var resumeIndex = 0
    @Published private(set) var visibleIndex = 0
    @Published private(set) var returnOrigin: NovelReturnOrigin?
    /// Where the reader should go: the restored position after a load, a bookmark, or the end of the previous chapter.
    @Published private(set) var target = NovelReadingTarget(block: 0, scroll: 0, atEnd: false)
    /// Increases whenever a chapter finishes loading, so the paged reader lays the new text out.
    @Published private(set) var revision = 0
    private var visibleBlocks = NovelVisibleBlocks()
    private var saveTask: Task<Void, Never>?
    /// The paged reader's position within a line; the scrolling reader saves line starts.
    private var pagedScroll: Float?
    private var openAtEnd = false
    private var initialBookmark: IosBookmark?
    private var initialIndex: Int?
    private var pageCache: (indent: Bool, spacing: Int, bookStyles: Bool, revision: Int, pages: IosNovelPages)?
    private var lineStyleCache: [Int: (runs: [NovelRun], layout: NovelLineLayout?)] = [:]

    init(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
         initialBookmark: IosBookmark? = nil, initialIndex: Int? = nil) {
        self.runtime = runtime
        self.content = content
        let listed = content.listedChapter(chapter: chapter)
        self.chapter = listed
        self.displayTitle = listed.title
        self.initialBookmark = initialBookmark
        self.initialIndex = initialIndex
        super.init()
        refreshStorageDirectories()
        speech.onLine = { [weak self] index in self?.follow(index) }
        speech.onRemoteSkip = { [weak self] delta in self?.skipSpeech(delta) }
        speech.onChapterEnd = { [weak self] in
            guard let self, let next = self.next else { return false }
            await self.move(to: next, continueSpeech: true)
            self.startSpeech(from: 0)
            return true
        }
    }

    /// Reading aloud; follows the reader into the next chapter.
    let speech = NovelSpeech()
    // Incognito is applied just after the reader model is created, before its first appearance.
    lazy var ambience = NovelAmbience(book: incognito ? nil : String(describing: content.id))

    /// Highlights of the current chapter (Android's novel markings), and where they lie in its text.
    @Published private(set) var markings: [IosNovelMarking] = []
    @Published private(set) var markingRanges: [IosTextRange] = []

    func loadMarkings() async {
        guard let library, let document = sourceDocument else { markings = []; markingRanges = []; return }
        markings = (try? await library.markings.forChapter(content: content, chapter: chapter)) ?? []
        markingRanges = document.markingRanges(markings: markings)
    }

    /// Highlights `start until end` of the chapter text, or removes the highlights the range touches.
    func toggleMarking(start: Int, end: Int) async {
        guard let library, end > start else { return }
        let touched = markingRanges.filter { $0.start < Int32(end) && Int32(start) < $0.end }
        if touched.isEmpty {
            _ = await addMarking(start: start, end: end)
            return
        }
        for range in touched { try? await library.markings.delete(id: range.id) }
        await refreshMarkings()
    }

    /// Highlights `start until end` with the current color and shape, opening the note editor when [withNote].
    @discardableResult
    func addMarking(start: Int, end: Int, withNote: Bool = false) async -> IosNovelMarking? {
        guard let library, let document = sourceDocument, end > start else { return nil }
        let text = (document.text(start: Int32(start), end: Int32(end)) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        let exists = markings.contains { $0.start == Int32(start) && $0.end == Int32(end) }
        if !exists {
            _ = try? await library.markings.toggle(content: content, chapter: chapter, start: Int32(start), end: Int32(end),
                                                   text: text, color: Int32(NovelMarkingDefaults.color.rawValue),
                                                   style: Int32(NovelMarkingDefaults.line.rawValue))
        }
        await refreshMarkings()
        let added = markings.first { $0.start == Int32(start) && $0.end == Int32(end) }
        if withNote { editingMarking = added }
        return added
    }

    /// The saved highlight with [id] in this chapter.
    func marking(_ id: Int64) -> IosNovelMarking? { markings.first { $0.id == id } }

    /// A highlight being given a note (the reader shows its editor).
    @Published var editingMarking: IosNovelMarking?

    /// Changes a highlight's color and shape; new highlights take them too (Android keeps the last ones chosen).
    func restyleMarking(_ id: Int64, color: NovelMarkingColor, line: NovelMarkingLine) async {
        guard let library else { return }
        NovelMarkingDefaults.color = color
        NovelMarkingDefaults.line = line
        try? await library.markings.updateStyle(id: id, color: Int32(color.rawValue), style: Int32(line.rawValue))
        await refreshMarkings()
    }

    func saveMarkingNote(_ id: Int64, note: String) async {
        guard let library else { return }
        try? await library.markings.updateNote(id: id, note: note.trimmingCharacters(in: .whitespacesAndNewlines))
        await refreshMarkings()
    }

    func deleteMarking(_ id: Int64) async {
        guard let library else { return }
        try? await library.markings.delete(id: id)
        await refreshMarkings()
    }

    /// Reads the highlights again and redraws them where the reader is: highlights never change the layout, so the
    /// paged reader keeps its page and the scrolling reader its offset.
    private func refreshMarkings() async {
        await loadMarkings()
        revision += 1
    }

    /// [ranges] with each highlight's color and shape.
    func decorated(_ ranges: [IosTextRange]) -> [NovelHighlight] {
        guard !ranges.isEmpty else { return [] }
        return ranges.compactMap { range in
            guard let marking = marking(range.id) else { return nil }
            return NovelHighlight(id: range.id, start: Int(range.start), end: Int(range.end),
                                  color: .of(marking.color), line: .of(marking.style))
        }
    }

    /// Highlights within line [index] (the scrolling reader).
    func lineHighlights(_ index: Int) -> [IosTextRange] {
        guard !markingRanges.isEmpty, let document else { return [] }
        return document.lineHighlights(index: Int32(index), ranges: markingRanges)
    }

    /// The chapter offset of [offset] in line [index], or nil when the line cannot hold highlights (a translation or
    /// a line rewritten by a replacement rule).
    func chapterOffset(line index: Int, offset: Int) -> Int? {
        guard translation(index) == nil, let range = document?.lineRange(index: Int32(index)) else { return nil }
        return Int(range.start) + min(max(0, offset), Int(range.end - range.start))
    }

    /// Highlights or clears the whole of line [index] (the scrolling reader's long press).
    func toggleLineMarking(_ index: Int) async {
        guard let range = document?.lineRange(index: Int32(index)) else { return }
        await toggleMarking(start: Int(range.start), end: Int(range.end))
    }

    /// The lines as shown, for searching the chapter: a translated line is found by either text.
    var searchableLines: [(Int, String)] {
        blocks.indices.compactMap { index in
            guard case .text(let text) = blocks[index] else { return nil }
            return (index, translation(index).map { text + "\n" + $0 } ?? text)
        }
    }

    /// The lines as shown (translations replace their lines), for reading aloud.
    private var spokenTexts: [(Int, String)] {
        blocks.indices.compactMap { index in
            guard case .text(let text) = blocks[index] else { return nil }
            return (index, translation(index) ?? text)
        }
    }

    /// Starts reading aloud from line [index], in the chapter's language unless a voice is chosen.
    func startSpeech(from index: Int) {
        let texts = spokenTexts
        let language: Locale.Language? = translations.isEmpty || !translationEnabled
            ? translationSource ?? NovelTranslationSettings.source(of: texts.prefix(40).map(\.1)) : translationTarget
        speech.nowPlayingTitle = "\(content.title) · \(displayTitle)"
        // Release the ambient session before speech adopts its own playback category.
        ambience.pause()
        speech.start(texts, from: index, language: language.flatMap(Self.speechLanguage))
    }

    /// Skips [delta] lines from the one being spoken.
    func skipSpeech(_ delta: Int) {
        let texts = spokenTexts.map(\.0)
        guard let current = speech.current ?? Optional(visibleIndex),
              let position = texts.firstIndex(where: { $0 >= current }) else { return }
        let target = texts[min(max(0, position + delta), texts.count - 1)]
        startSpeech(from: target)
    }

    /// An `AVSpeechSynthesisVoice` language tag ("zh-CN") for a recognized language.
    private static func speechLanguage(_ language: Locale.Language) -> String? {
        let maximal = Locale.Language(identifier: language.maximalIdentifier)
        guard let code = maximal.languageCode?.identifier else { return nil }
        return maximal.region.map { "\(code)-\($0.identifier)" } ?? code
    }

    /// Keeps the spoken line in view without a save per line beyond the usual debounce.
    private func follow(_ index: Int) {
        guard blocks.indices.contains(index), index != visibleIndex else { return }
        seek(to: index)
    }

    var previous: IosSourceChapter? { content.adjacentChapter(chapter: chapter, forward: false) }
    var next: IosSourceChapter? { content.adjacentChapter(chapter: chapter, forward: true) }
    var isBookmarked: Bool { bookmarks.contains { $0.chapterId == chapter.id && Int($0.index) == visibleIndex } }

    /// Shared history stores progress in 1/10,000 units; the controls display a normalized fraction.
    var progress: Double {
        let units = pagedScroll ?? document?.scroll(index: Int32(visibleIndex)) ?? 0
        return units.isFinite ? min(1, max(0, Double(units) / 10_000)) : 0
    }

    func load() async {
        activity.pause()
        await activity.flush()
        let request = UUID()
        self.request = request
        isLoading = true
        visibleBlocks = NovelVisibleBlocks()
        error = nil; challenge = nil
        defer { if self.request == request { isLoading = false } }
        do {
            if !booksListed {
                let listed = await listedBooks()
                try Task.checkCancellation()
                guard self.request == request else { return }
                if listed !== content { content = listed }
                booksListed = true
                bookListingTask = nil
                // Downloaded books are read by their chapters; a download listed that way opens at the first of them.
                let resolved = content.listedChapter(chapter: chapter)
                if resolved.id != chapter.id { chapter = resolved }
            }
            let selected = chapter
            // A downloaded chapter reads offline; a damaged download falls back to the source.
            let offline: (IosChapterText, [String: URL])?
            do {
                offline = try await offlineText(content: content, chapter: selected)
            } catch {
                if Task.isCancelled || self.request != request { return }
                offline = nil
            }
            try Task.checkCancellation()
            guard self.request == request else { return }
            let text = if let offline { offline.0 } else { try await onlineText(selected) }
            try Task.checkCancellation()
            guard self.request == request else { return }
            // Parsing large chapters off the main actor keeps scrolling responsive.
            self.text = text
            localImages = offline?.1 ?? [:]
            isOffline = offline != nil
            var document: IosNovelDocument? = if let text {
                await Task.detached(priority: .userInitiated) { text.document() }.value
            } else { nil }
            // Android's text replacement rules, on the lines and the chapter title.
            var replacementTitle: String?
            if let converted = document, let library {
                document = (try? await library.replaceRules.apply(document: converted, content: content)) ?? converted
                replacementTitle = (try? await library.replaceRules.title(title: selected.title, content: content)) ?? selected.title
            }
            guard !Task.isCancelled, self.request == request else { return }
            if let replacementTitle { displayTitle = replacementTitle }
            self.sourceDocument = document
            self.document = document
            translations = [:]
            translationStatus = .idle
            if translationEnabled { restoreTranslations() }
            lineStyleCache.removeAll(keepingCapacity: true)
            blocks = document.map(NovelBlock.blocks(from:)) ?? []
            var scroll: Float = 0
            if let bookmark = initialBookmark, bookmark.chapterId == selected.id {
                resumeIndex = min(max(0, Int(document?.bookmarkIndex(bookmark: bookmark, content: content)
                    ?? bookmark.index)), max(0, blocks.count - 1))
                self.initialBookmark = nil
            } else if let initialIndex {
                resumeIndex = min(max(0, initialIndex), max(0, blocks.count - 1))
                self.initialIndex = nil
            } else if let library {
                let position = try await library.position(content: content)
                guard !Task.isCancelled, self.request == request else { return }
                if let position, position.chapterId == selected.id {
                    // The stored chapter progress also places positions saved by Android; the line index is the fallback.
                    resumeIndex = Int(document?.index(scroll: position.scroll, index: position.index) ?? 0)
                    scroll = position.scroll
                } else {
                    resumeIndex = openAtEnd ? max(0, blocks.count - 1) : 0
                }
            } else { resumeIndex = openAtEnd ? max(0, blocks.count - 1) : 0 }
            visibleIndex = resumeIndex
            pagedScroll = scroll > 0 ? scroll : nil
            target = NovelReadingTarget(block: resumeIndex, scroll: scroll, atEnd: openAtEnd)
            openAtEnd = false
            revision += 1
            await persist()
            await refreshBookmarks()
            await loadMarkings()
        } catch {
            if !Task.isCancelled, self.request == request {
                self.error = SourceErrorText.describe(error)
                challenge = SourceErrorText.challenge(error)
            }
        }
    }

    /// Expands downloaded books once on the first load; concurrent loads share the same background scan.
    private func listedBooks() async -> IosSourceContent {
        if let task = bookListingTask { return await task.value }
        let base = content
        let task = Task { await NovelDownloads.listingBooks(base) }
        bookListingTask = task
        return await task.value
    }

    /// Reads the chapter's download off the main actor; a newer load cancels the previous read.
    private func offlineText(content: IosSourceContent, chapter: IosSourceChapter)
        async throws -> (IosChapterText, [String: URL])? {
        offlineReadTask?.cancel()
        let readRequest = UUID()
        let read = Task { try await NovelDownloads.offline(content: content, chapter: chapter) }
        offlineReadRequest = readRequest
        offlineReadTask = read
        defer { if offlineReadRequest == readRequest { offlineReadTask = nil; offlineReadRequest = nil } }
        return try await withTaskCancellationHandler {
            try await read.value
        } onCancel: {
            read.cancel()
        }
    }

    /// A downloaded book's chapter whose download is gone reads its part of the book from the source.
    private func onlineText(_ chapter: IosSourceChapter) async throws -> IosChapterText? {
        let book = content.bookOf(chapter: chapter)
        let text = if incognito { try await runtime.chapterText(chapter: book ?? chapter) }
            else { try await runtime.readerText(chapter: book ?? chapter) }
        return book == nil ? text : text?.section(index: content.bookIndex(chapter: chapter))
    }

    /// Opens another chapter at its start, or at its end when going back a page from the first one.
    func move(to target: IosSourceChapter, atEnd: Bool = false, continueSpeech: Bool = false) async {
        if !continueSpeech { speech.stop() }
        await persist()
        chapter = target
        lineStyleCache.removeAll()
        blocks = []
        document = nil
        sourceDocument = nil
        openAtEnd = atEnd
        await load()
    }

    func jump(to target: Int) async {
        guard blocks.indices.contains(target) else { return }
        seek(to: target)
        saveTask?.cancel()
        await persist()
    }

    /// Records the current position once for an explicit jump; ordinary page turns and speech never call this.
    func recordOrigin() {
        guard !isLoading, error == nil, blocks.indices.contains(visibleIndex) else { return }
        returnOrigin = NovelReturnOrigin(chapter: chapter, block: visibleIndex, scroll: pagedScroll)
    }

    var canReturnToOrigin: Bool {
        guard let returnOrigin else { return false }
        return returnOrigin.chapter.id != chapter.id
            || returnOrigin.block != visibleIndex
            || returnOrigin.scroll != pagedScroll
    }

    /// Returns to the remembered position; another chapter is loaded first and validated before restoring the offset.
    func returnToOrigin() async {
        guard !isLoading, let origin = returnOrigin else { return }
        if origin.chapter.id != chapter.id {
            let target = content.chapters.first(where: { $0.id == origin.chapter.id }) ?? origin.chapter
            await move(to: target)
            guard !Task.isCancelled else { return }
            guard let current = returnOrigin,
                  current.chapter.id == origin.chapter.id,
                  current.block == origin.block,
                  current.scroll == origin.scroll else { return }
        }
        guard chapter.id == origin.chapter.id, error == nil, document != nil,
              blocks.indices.contains(origin.block) else { return }
        restore(origin)
        returnOrigin = nil
    }

    /// Same-chapter restoration keeps the paged scroll offset so the reader lands on the exact page.
    private func restore(_ origin: NovelReturnOrigin) {
        guard blocks.indices.contains(origin.block) else { return }
        seek(to: origin.block)
        pagedScroll = origin.scroll
        let scroll = origin.scroll ?? document?.scroll(index: Int32(origin.block)) ?? 0
        target = NovelReadingTarget(block: origin.block, scroll: scroll, atEnd: false)
    }

    /// Update the reading target immediately, including accessibility slider adjustments; debounce disk writes.
    func seek(to target: Int) {
        guard blocks.indices.contains(target) else { return }
        resumeIndex = target
        visibleIndex = target
        visibleBlocks = NovelVisibleBlocks()
        pagedScroll = nil
        self.target = NovelReadingTarget(block: target, scroll: 0, atEnd: false)
        saveTask?.cancel()
        saveTask = Task { try? await Task.sleep(for: .milliseconds(600)); if !Task.isCancelled { await persist() } }
    }

    /// The shared document locates the paragraph at the requested chapter percentage.
    func seek(progress: Double) {
        guard let document else { return }
        let units = Float(min(1, max(0, progress)) * 10_000)
        seek(to: Int(document.index(scroll: units, index: 0)))
    }

    /// The chapter laid out for the paged reader with the current paragraph settings.
    func pages(indent: Bool, spacing: Int, bookStyles: Bool) -> IosNovelPages? {
        guard let document else { return nil }
        if let cache = pageCache, cache.indent == indent, cache.spacing == spacing, cache.bookStyles == bookStyles,
           cache.revision == revision {
            return cache.pages
        }
        let pages = document.pages(indent: indent, spacingLines: Int32(spacing), bookStyles: bookStyles)
        pageCache = (indent, spacing, bookStyles, revision, pages)
        return pages
    }

    /// The book's styles of line [index] for the scrolling reader.
    func lineStyle(_ index: Int) -> (runs: [NovelRun], layout: NovelLineLayout?) {
        if let cached = lineStyleCache[index] { return cached }
        guard let document else { return ([], nil) }
        let value = (document.lineStyles(index: Int32(index)).map(NovelRun.init),
                     document.lineParagraph(index: Int32(index)).map(NovelLineLayout.init))
        lineStyleCache[index] = value
        return value
    }

    /// The paged reader turned to a page starting in [block]; [scroll] is the history value of the page start.
    func showPage(block: Int, scroll: Float) {
        guard !isLoading, blocks.indices.contains(block) else { return }
        guard visibleIndex != block || pagedScroll != scroll else { return }
        visibleIndex = block
        pagedScroll = scroll
        saveTask?.cancel()
        saveTask = Task { try? await Task.sleep(for: .milliseconds(600)); if !Task.isCancelled { await persist() } }
    }

    func scrollID(_ index: Int) -> NovelBlockScrollID {
        NovelBlockScrollID(chapter: chapter.id, translated: translationEnabled, index: index)
    }

    func visible(_ row: NovelBlockScrollID, isVisible: Bool) {
        let first = visibleBlocks.update(row, isVisible: isVisible, chapter: chapter.id, translated: translationEnabled)
        guard !isLoading, let first, blocks.indices.contains(first), visibleIndex != first else { return }
        visibleIndex = first
        pagedScroll = nil
        saveTask?.cancel()
        saveTask = Task { try? await Task.sleep(for: .milliseconds(600)); if !Task.isCancelled { await persist() } }
    }

    /// Turns translation on (cached lines show at once, the rest are translated) or back to the original text.
    func toggleTranslation() {
        translationEnabled.toggle()
        if translationEnabled {
            restoreTranslations()
        } else {
            translationConfiguration = nil
            aiTranslationTask?.cancel(); aiTranslationTask = nil
            translationStatus = .idle
            translations = [:]
            showTranslations()
        }
    }

    /// The AI interface or its style changed: translate the chapter again with it (cached lines of other settings
    /// are not reused).
    func aiTranslationSettingsChanged() {
        guard translationEnabled else { return }
        aiTranslationTask?.cancel(); aiTranslationTask = nil
        translationConfiguration = nil
        translationStatus = .idle
        restoreTranslations()
    }

    /// The reader's translation settings changed: re-show (display mode) or re-translate (target or original
    /// language).
    func updateTranslationSettings(bilingual: Bool, target: String, source: String) {
        let language = NovelTranslationSettings.target(target)
        let original = NovelTranslationSettings.chosenSource(source)
        let retarget = language.minimalIdentifier != translationTarget.minimalIdentifier
            || original?.minimalIdentifier != translationSource?.minimalIdentifier
        translationBilingual = bilingual
        translationTarget = language
        translationSource = original
        guard translationEnabled else { return }
        if retarget {
            translationConfiguration = nil
            restoreTranslations()
        } else {
            showTranslations()
        }
    }

    /// Shows the current chapter's cached translations and asks the view's task to translate the rest.
    private func restoreTranslations() {
        aiTranslationTask?.cancel(); aiTranslationTask = nil
        guard sourceDocument != nil else { return }
        translations = NovelTranslationCache.load(translationKey)
        showTranslations()
        let lines = sourceDocument?.translatableTexts.sorted { $0.key.intValue < $1.key.intValue }.map(\.value) ?? []
        let source = translationSource ?? NovelTranslationSettings.source(of: lines)
        // UI tests: the system translator is unavailable in the simulator, so lines are "translated" by tagging them.
        if ProcessInfo.processInfo.environment["KOTOTORO_TRANSLATION_FIXTURE"] == "1" {
            let tag = "[" + (translationSource.map { "\($0.minimalIdentifier)→" } ?? "")
                + "\(translationTarget.minimalIdentifier)] "
            applyTranslations(Dictionary(uniqueKeysWithValues: (sourceDocument?.translatableTexts ?? [:])
                .map { ($0.key.intValue, tag + $0.value) }))
            return
        }
        if let source, NovelTranslationSettings.matches(source, translationTarget) {
            translationConfiguration = nil
            translationStatus = .sameLanguage
            return
        }
        if ModelTranslation.isActive {
            translationConfiguration = nil
            translateWithAI(source: source)
            return
        }
        if translationConfiguration?.source == source,
           translationConfiguration?.target?.minimalIdentifier == translationTarget.minimalIdentifier {
            translationConfiguration?.invalidate()
        } else {
            translationConfiguration = TranslationSession.Configuration(source: source, target: translationTarget)
        }
    }

    /// Whether the chapter is translated by a language model, so that a changed glossary is worth translating again.
    var followsGlossary: Bool { translationEnabled && ModelTranslation.isActive }

    /// Translates the open chapter again after the glossary changed, instead of showing its cached lines.
    func retranslate() {
        guard followsGlossary else { return }
        aiTranslationTask?.cancel(); aiTranslationTask = nil
        NovelTranslationCache.save(translationKey, [:])
        translationStatus = .idle
        restoreTranslations()
    }

    func applyTranslations(_ update: [Int: String]) {
        guard !update.isEmpty else { return }
        translations.merge(update) { _, new in new }
        showTranslations()
    }

    /// Re-lays the chapter out with [translations], keeping the line being read in place.
    private func showTranslations() {
        guard let sourceDocument else { return }
        let values = Dictionary(uniqueKeysWithValues: translations.map { (KotlinInt(int: Int32($0.key)), $0.value) })
        document = values.isEmpty ? sourceDocument : sourceDocument.translated(translations: values, bilingual: translationBilingual)
        lineStyleCache.removeAll(keepingCapacity: true)
        target = NovelReadingTarget(block: visibleIndex, scroll: pagedScroll ?? document?.scroll(index: Int32(visibleIndex)) ?? 0,
                                    atEnd: false)
        revision += 1
    }

    /// The translation of line [index] when shown, and whether the original stays above it.
    func translation(_ index: Int) -> String? { translationEnabled ? translations[index] : nil }

    func persist() async {
        guard !incognito else { return }
        guard !blocks.isEmpty, let library else { return }
        activity.update(library: library, chapter: chapter, index: visibleIndex, count: blocks.count,
                        scroll: pagedScroll ?? document?.scroll(index: Int32(visibleIndex)) ?? 0)
        await activity.flush()
        do { try await library.recordPosition(content: content, chapter: chapter, index: Int32(visibleIndex),
                                              count: Int32(blocks.count),
                                              scroll: pagedScroll ?? document?.scroll(index: Int32(visibleIndex)) ?? 0) }
        catch { self.error = error.localizedDescription }
    }

    func refreshBookmarks() async {
        do { bookmarks = try await library?.bookmarks(content: content) ?? [] }
        catch { self.error = error.localizedDescription }
    }

    func toggleBookmark() async {
        guard let library, blocks.indices.contains(visibleIndex) else { return }
        let preview: String
        switch blocks[visibleIndex] {
        case .text(let value): preview = value
        case .image: preview = ""
        }
        do {
            try await library.toggleNovelBookmark(content: content, chapter: chapter,
                                                  index: Int32(visibleIndex), count: Int32(blocks.count), preview: preview)
            await refreshBookmarks()
        } catch { self.error = error.localizedDescription }
    }

    /// The line a bookmark of the current chapter points at, located by its excerpt as on Android.
    func index(of bookmark: IosBookmark) -> Int {
        Int(document?.bookmarkIndex(bookmark: bookmark, content: content) ?? 0)
    }

    func removeBookmark(_ bookmark: IosBookmark) async {
        do { try await library?.removeBookmark(content: content, bookmark: bookmark); await refreshBookmarks() }
        catch { self.error = error.localizedDescription }
    }
}

private enum NovelReaderAction: String, CaseIterable, Identifiable {
    case bookmark, speak, translate, chapters, typography, downloads
    var id: String { rawValue }
    var title: String {
        switch self {
        case .bookmark: String(localized: "书签")
        case .translate: String(localized: "翻译")
        case .speak: String(localized: "朗读")
        case .chapters: String(localized: "目录与书签")
        case .typography: String(localized: "阅读设置")
        case .downloads: String(localized: "下载队列")
        }
    }
    var symbol: String {
        switch self {
        case .translate: "translate"
        case .speak: "speaker.wave.2"
        case .bookmark: "bookmark"
        case .chapters: "list.bullet"
        case .typography: "textformat.size"
        case .downloads: "arrow.down.circle"
        }
    }
    static func selected(_ raw: String) -> [Self] {
        let ids = Set(raw.split(separator: ",").map(String.init))
        return allCases.filter { ids.contains($0.rawValue) }
    }
}

struct NovelReaderView: View {
    private let controlDiameter: CGFloat = 44
    private enum ReaderSheet: String, Identifiable {
        case settings, downloads, search, glossary
        var id: String { rawValue }
    }
    @Environment(LibraryModel.self) private var library
    @EnvironmentObject private var downloads: ReaderDownloadQueue
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.appUnlocked) private var appUnlocked
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.legibilityWeight) private var legibilityWeight
    @AppStorage(NovelStyle.Key.followSystemSize) private var followSystemSize = false
    @State private var turnRequest: NovelTurnRequest?
    @Namespace private var chrome
    @StateObject private var model: NovelReaderModel
    @AppStorage(NovelStyle.Key.mode) private var mode = NovelStyle.Default.mode
    @AppStorage(NovelStyle.Key.theme) private var theme = NovelStyle.Default.theme
    @AppStorage(NovelStyle.Key.font) private var font = NovelStyle.Default.font
    @AppStorage(NovelStyle.Key.fontSize) private var fontSize = NovelStyle.Default.fontSize
    @AppStorage(NovelStyle.Key.lineSpacing) private var lineSpacing = NovelStyle.Default.lineSpacing
    @AppStorage(NovelStyle.Key.paragraphSpacing) private var paragraphSpacing = 0
    @AppStorage(NovelStyle.Key.indent) private var indent = true
    @AppStorage(NovelStyle.Key.marginHorizontal) private var marginHorizontal = NovelStyle.Default.margin
    @AppStorage(NovelStyle.Key.marginVertical) private var marginVertical = NovelStyle.Default.margin
    @AppStorage(NovelStyle.Key.bookStyles) private var bookStyles = true
    @AppStorage(NovelStyle.Key.pageTurn) private var pageTurn = "SLIDE"
    @AppStorage(NovelStyle.Key.floatingActions) private var floatingActions = "bookmark"
    @AppStorage(NovelTranslationSettings.bilingualKey) private var translationBilingual = false
    @AppStorage(NovelTranslationSettings.targetKey) private var translationTarget = ""
    @AppStorage(NovelTranslationSettings.sourceKey) private var translationSource = ""
    @AppStorage(AITranslationSettings.enabledKey) private var aiEnabled = false
    @AppStorage(OfflineTranslationSettings.enabledKey) private var offlineEnabled = false
    @AppStorage(OfflineTranslationModel.selectedKey) private var offlineModel = OfflineTranslationModel.standard.rawValue
    @AppStorage(AITranslationSettings.styleKey) private var aiStyle = AITranslationStyle.standardID
    @AppStorage(AITranslationSettings.customStylesKey) private var aiCustomStyles = Data()
    @AppStorage(ReplaceRulesRevision.key) private var replaceRulesRevision = 0
    @State private var activeSheet: ReaderSheet?
    @State private var sheetTab = 0
    /// Downloaded books folded away in the chapter list; books open expanded, as on Android.
    @State private var collapsedBooks = Set<String>()
    @State private var downloadError: String?
    @State private var chromeHidden = false
    @State private var showingMore = false
    @State private var showingAmbience = false
    /// The contents and bookmarks panel, grown in place of the top controls as the more panel is.
    @State private var showingChapters = false
    @State private var chapterQuery = ""
    @State private var moreTab = 0
    @State private var scrubPosition: Double?
    @State private var isScrubbing = false
    @State private var scrubStartPosition: Double?
    @State private var scrubChapter: IosSourceChapter?
    @State private var scrollParagraph: NovelBlockScrollID?
    @State private var isReaderVisible = false

    init(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter,
         initialBookmark: IosBookmark? = nil, initialIndex: Int? = nil, incognito: Bool = false) {
        _model = StateObject(wrappedValue: {
            let model = NovelReaderModel(runtime: runtime, content: content, chapter: chapter,
                                         initialBookmark: initialBookmark, initialIndex: initialIndex)
            model.incognito = incognito
            return model
        }())
    }

    private var style: NovelStyle {
        NovelStyle(fontSize: NovelStyle.effectiveFontSize(fontSize, followsSystem: followSystemSize,
                                                          category: UIContentSizeCategory(dynamicTypeSize)),
                   lineSpacing: lineSpacing, paragraphSpacing: paragraphSpacing, indent: indent,
                   marginHorizontal: Double(marginHorizontal), marginVertical: Double(marginVertical), font: font,
                   colors: NovelColors(theme: theme, dark: colorScheme == .dark), bookStyles: bookStyles,
                   pageTurn: pageTurn, boldText: legibilityWeight == .bold)
    }

    /// The reading canvas takes hardware keys while no sheet, alert or scrub is above it.
    private var keysActive: Bool {
        scenePhase == .active && activeSheet == nil && model.editingMarking == nil && downloadError == nil
            && !isScrubbing
    }

    private func perform(key action: NovelKeyAction) {
        switch action {
        case .close: closePanels()
        case .previous: turnRequest = NovelTurnRequest(forward: false)
        case .next: turnRequest = NovelTurnRequest(forward: true)
        }
    }

    /// The "阅读" menu's commands, only while this reader is in front, unlocked, with nothing presented over it
    /// and no scrub.
    private var menuActions: ReaderMenuActions? {
        guard isReaderVisible, scenePhase == .active, appUnlocked == true, !isScrubbing,
              activeSheet == nil, model.editingMarking == nil, downloadError == nil else { return nil }
        return ReaderMenuActions(
            hasPreviousChapter: model.previous != nil && !model.isLoading,
            hasNextChapter: model.next != nil && !model.isLoading,
            controlsVisible: !chromeHidden,
            context: "\(model.content.id)|\(model.chapter.id)|\(reduceMotion)"
        ) { performMenu($0) }
    }

    private func performMenu(_ command: ReaderMenuCommand) {
        switch command {
        case .nextPage, .previousPage:
            if panelOpen { closePanels() }
            perform(key: command == .nextPage ? .next : .previous)
        case .nextChapter, .previousChapter:
            guard !model.isLoading,
                  let target = command == .nextChapter ? model.next : model.previous else { return }
            Task { await model.move(to: target) }
        case .contents:
            cancelScrub()
            withAnimation(chromeAnimation) { chromeHidden = false }
            perform(.chapters)
        case .settings:
            perform(.typography)
        case .toggleControls:
            toggleChrome()
        }
    }

    private func crossChapter(forward: Bool) {
        guard !model.isLoading else { return }
        if forward, let next = model.next { Task { await model.move(to: next) } }
        else if !forward, let previous = model.previous { Task { await model.move(to: previous, atEnd: true) } }
    }

    /// Assistive technologies need the controls to stay.
    private var assistiveRunning: Bool {
        UIAccessibility.isVoiceOverRunning || UIAccessibility.isSwitchControlRunning
    }

    private func restoreAssistiveChrome() {
        if assistiveRunning { chromeHidden = false }
    }

    private var isPaged: Bool { mode == "PAGED" }

    var body: some View {
        let style = style
        GeometryReader { geometry in
            ZStack {
                if isPaged && !model.blocks.isEmpty && model.error == nil {
                    NovelPagedReader(model: model, style: style, turnRequest: turnRequest, onToggleChrome: toggleChrome)
                } else {
                    scrollReader(style, width: geometry.size.width)
                        .ignoresSafeArea(edges: .bottom)
                        .simultaneousGesture(SpatialTapGesture().onEnded { tap in
                            if tap.location.x > geometry.size.width / 3,
                               tap.location.x < geometry.size.width * 2 / 3,
                               tap.location.y > geometry.size.height / 3,
                               tap.location.y < geometry.size.height * 2 / 3 {
                                // A tap on a highlight opens its menu instead; the text view sees it in the same pass.
                                DispatchQueue.main.async { if !NovelTextView.tappedHighlightRecently { toggleChrome() } }
                            }
                        })
                }
                if !chromeHidden { chrome(height: geometry.size.height).transition(.opacity) }
                else {
                    // Reading aloud keeps its controls while the reading controls are hidden.
                    NovelSpeechBarIfActive(speech: model.speech) { model.skipSpeech($0) }
                        .frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, 24)
                }
            }
        }
        .background {
            NovelKeyCatcher(active: keysActive, panelOpen: panelOpen,
                            token: "\(model.chapter.id)|\(isPaged ? model.visibleIndex : 0)") { perform(key: $0) }
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
        }
        .background(style.colors.background.ignoresSafeArea())
        .onAppear { isReaderVisible = true; restoreAssistiveChrome() }
        .focusedSceneValue(\.readerMenuActions, menuActions)
        .onReceive(NotificationCenter.default.publisher(for: UIAccessibility.voiceOverStatusDidChangeNotification)) { _ in
            restoreAssistiveChrome()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIAccessibility.switchControlStatusDidChangeNotification)) { _ in
            restoreAssistiveChrome()
        }
        .scrollEdgeEffectStyle(.soft, for: .top)
        .toolbar(.hidden, for: .tabBar)
        // The top controls live in the system navigation bar, as on the details page, so they sit where its controls
        // do and the bar hands its back button over when the reader is popped. The more panel takes the top instead.
        .toolbar(!chromeHidden && !panelOpen ? .visible : .hidden, for: .navigationBar)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Button { perform(.chapters) } label: {
                    Label(model.displayTitle, systemImage: "list.bullet").labelStyle(.titleAndIcon).font(.subheadline)
                        .lineLimit(1).padding(.horizontal, 14).padding(.vertical, 10)
                        .contentShape(.hoverEffect, .capsule)
                        .hoverEffect(.highlight)
                }
                // The title item gets no glass of its own; keep it legible over any page, like the bar's buttons.
                .buttonStyle(.plain).readerGlass(in: .capsule)
                .accessibilityIdentifier("novel.chapters")
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button("更多", systemImage: "ellipsis") {
                    withAnimation(chromeAnimation) {
                        moreTab = 0
                        showingAmbience = false
                        showingChapters = false
                        showingMore = true
                    }
                }
                .accessibilityIdentifier("novel.more")
            }
        }
        .statusBarHidden(chromeHidden)
        .persistentSystemOverlays(chromeHidden ? .hidden : .automatic)
        .sheet(item: $activeSheet) { sheet in
            switch sheet {
            case .settings: NovelReaderSettingsSheet()
            case .downloads: ReaderDownloadsSheet()
            case .glossary:
                if let glossary = library.library?.glossary {
                    BookGlossarySheet(store: glossary, content: model.content,
                                      onRetranslate: model.followsGlossary ? { model.retranslate() } : nil)
                }
            case .search:
                NovelChapterSearchSheet(lines: model.searchableLines) { index in
                    activeSheet = nil
                    model.recordOrigin()
                    Task { await model.jump(to: index) }
                }
            }
        }
        .sheet(item: $model.editingMarking) { marking in
            NovelMarkingNoteSheet(marking: marking) { note in
                Task { await model.saveMarkingNote(marking.id, note: note) }
            }
        }
        .alert("无法下载", isPresented: Binding(get: { downloadError != nil }, set: { if !$0 { downloadError = nil } })) {
            Button("好") { downloadError = nil }
        } message: { Text(downloadError ?? "") }
        .task {
            model.library = library.library
            await model.load()
        }
        .modifier(NovelAmbienceLifecycle(speech: model.speech.$isActive, ambience: model.ambience))
        .onAppear { model.setReadingActive(scenePhase == .active) }
        .onChange(of: scenePhase) { _, phase in
            model.setReadingActive(phase == .active)
            if phase != .active { cancelScrub() }
            Task { await model.persist() }
        }
        .onDisappear {
            isReaderVisible = false
            cancelScrub()
            model.speech.stop()
            model.setReadingActive(false)
            Task {
                await model.persist()
                await model.finishReadingActivity()
                await library.refresh()
                if !model.incognito {
                    await library.trackingAccounts.syncAfterReading(model.content, tracking: library.library?.tracking)
                }
            }
        }
        .onChange(of: model.chapter.id) { _, _ in
            showingMore = false; showingChapters = false; cancelScrub()
        }
        .translationTask(model.translationConfiguration) { session in await model.translate(using: session) }
        .onChange(of: replaceRulesRevision) { _, _ in
            // Edited rules apply to the open chapter at the line being read.
            Task { await model.persist(); await model.load() }
        }
        .onChange(of: "\(aiEnabled)|\(offlineEnabled)|\(offlineModel)|\(aiStyle)|\(aiCustomStyles.count)") { _, _ in
            model.aiTranslationSettingsChanged()
        }
        .onChange(of: "\(translationBilingual)|\(translationTarget)|\(translationSource)") { _, _ in
            model.updateTranslationSettings(bilingual: translationBilingual, target: translationTarget,
                                            source: translationSource)
        }
        .readerPresence(directories: model.storageDirectories)
    }

    private var chromeAnimation: Animation? { reduceMotion ? nil : .spring }

    private func toggleChrome() {
        withAnimation(chromeAnimation) {
            chromeHidden = !chromeHidden && !assistiveRunning
            showingMore = false
            showingChapters = false
        }
    }

    private var panelOpen: Bool { showingMore || showingChapters }

    private func closePanels() {
        withAnimation(chromeAnimation) { showingMore = false; showingChapters = false }
    }

    private func cancelScrub() {
        isScrubbing = false
        scrubPosition = nil
        scrubStartPosition = nil
        scrubChapter = nil
    }

    private func perform(_ action: NovelReaderAction) {
        switch action {
        case .bookmark: Task { await model.toggleBookmark() }
        case .translate: model.toggleTranslation()
        case .speak:
            withAnimation(chromeAnimation) {
                showingMore = false
                if model.speech.isActive { model.speech.togglePause() } else { model.startSpeech(from: model.visibleIndex) }
            }
        case .chapters:
            chapterQuery = ""
            withAnimation(chromeAnimation) { showingMore = false; showingChapters = true }
        case .typography: showingMore = false; activeSheet = .settings
        case .downloads: showingMore = false; activeSheet = .downloads
        }
    }

    private func chrome(height: CGFloat) -> some View {
        GlassEffectContainer(spacing: 8) {
            VStack(spacing: 12) {
                if showingMore {
                    morePanel.frame(maxHeight: min(460, max(100, height - 88)))
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.96, anchor: .topTrailing)))
                } else if showingChapters {
                    chapterPanel.frame(height: min(540, max(240, height - 170)))
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.96, anchor: .top)))
                }
                Spacer(minLength: 0)
                let actions = NovelReaderAction.selected(floatingActions)
                let status = model.translationEnabled ? model.translationStatus.text : nil
                if !panelOpen && (status != nil || !actions.isEmpty) {
                    ReaderControlRow(status: status, statusIdentifier: "novel.translationStatus") {
                        if !actions.isEmpty {
                            HStack(spacing: 0) {
                                ForEach(actions) { action in
                                    // Only a switched-on action takes the accent, as in the manga reader.
                                    let active = action == .bookmark && model.isBookmarked
                                        || action == .translate && model.translationEnabled
                                        || action == .speak && model.speech.isActive
                                    ReaderActionButton(symbol: action == .bookmark && model.isBookmarked
                                                           ? "bookmark.fill" : action.symbol,
                                                       active: active) { perform(action) }
                                        .disabled(action == .bookmark && (model.blocks.isEmpty || model.isLoading))
                                        .accessibilityLabel(action.title)
                                        .accessibilityValue(action == .bookmark ? (model.isBookmarked ? "已添加" : "未添加")
                                                            : action == .translate ? (model.translationEnabled ? "已开启" : "已关闭") : "")
                                        .accessibilityIdentifier("novel.floating.\(action.rawValue)")
                                }
                            }
                            .readerActionBar()
                        }
                    }
                }
                if !panelOpen {
                    NovelSpeechBarIfActive(speech: model.speech, glassNamespace: chrome) { model.skipSpeech($0) }
                }
                if !panelOpen, model.canReturnToOrigin {
                    Button("返回原位", systemImage: "arrow.uturn.backward") {
                        Task { await model.returnToOrigin() }
                    }
                    .font(.subheadline.weight(.semibold))
                    .buttonStyle(.glass)
                    .buttonBorderShape(.capsule)
                    .background(ReaderPlate.color, in: .capsule)
                    .disabled(model.isLoading)
                    .accessibilityLabel("返回原位")
                    .accessibilityIdentifier("novel.returnOrigin")
                }
                progressControl
            }.padding(12)
        }
    }

    private var progressControl: some View {
        HStack(spacing: 12) {
            Button("上一章", systemImage: "backward.end.fill") {
                if let previous = model.previous { Task { await model.move(to: previous) } }
            }.buttonStyle(ReaderCircleButtonStyle())
                .frame(width: controlDiameter, height: controlDiameter).disabled(model.previous == nil || model.isLoading)
                .accessibilityIdentifier("novel.previousChapter")
            HStack(spacing: 8) {
                let position = scrubPosition ?? model.progress
                Text("\(Int((position * 100).rounded()))%")
                    .font(.subheadline.weight(.semibold).monospacedDigit()).fixedSize()
                Slider(value: Binding(
                    get: { isScrubbing ? (scrubPosition ?? model.progress) : model.progress },
                    set: { value in
                        if isScrubbing {
                            scrubPosition = value
                        } else {
                            let current = model.progress
                            guard abs(value - current) > 1e-9 else { return }
                            model.recordOrigin()
                            model.seek(progress: value)
                        }
                    }
                ), in: 0...1, onEditingChanged: { editing in
                    if editing {
                        guard !isScrubbing else { return }
                        let start = model.progress
                        scrubStartPosition = start
                        scrubPosition = start
                        scrubChapter = model.chapter
                        isScrubbing = true
                    } else {
                        guard isScrubbing, scenePhase == .active,
                              UIApplication.shared.applicationState == .active,
                              scrubChapter?.id == model.chapter.id else { cancelScrub(); return }
                        let start = scrubStartPosition ?? model.progress
                        let position = scrubPosition ?? model.progress
                        isScrubbing = false
                        scrubPosition = nil
                        scrubStartPosition = nil
                        scrubChapter = nil
                        guard abs(position - start) > 1e-9 else { return }
                        model.recordOrigin()
                        model.seek(progress: position)
                    }
                }).disabled(model.blocks.count <= 1 || model.isLoading)
                    .accessibilityLabel("章节进度")
                    .accessibilityValue("\(Int((position * 100).rounded()))%")
                    .accessibilityIdentifier("novel.progress")
                // The page and the chapter's pages, as in the manga reader; a scrolled chapter has no pages.
                if isPaged, let page = model.pagePosition {
                    Text(verbatim: page)
                        .font(.caption.monospacedDigit()).foregroundStyle(.primary.opacity(0.85)).fixedSize()
                        .accessibilityIdentifier("novel.pagePosition")
                }
            }
            .padding(.horizontal, 14)
            .frame(height: controlDiameter)
            .readerGlass(in: .capsule, interactive: false)
            .glassEffectID("progress", in: chrome)
            .glassEffectTransition(.matchedGeometry)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("novel.progressControl")
            Button("下一章", systemImage: "forward.end.fill") {
                if let next = model.next { Task { await model.move(to: next) } }
            }.buttonStyle(ReaderCircleButtonStyle())
                .frame(width: controlDiameter, height: controlDiameter).disabled(model.next == nil || model.isLoading)
                .accessibilityIdentifier("novel.nextChapter")
        }
        .font(.subheadline)
    }

    private var morePanel: some View {
        VStack(spacing: 0) {
            HStack {
                if showingAmbience {
                    Button("返回", systemImage: "chevron.backward") {
                        withAnimation(chromeAnimation) { showingAmbience = false }
                    }
                    .labelStyle(.iconOnly).buttonStyle(.borderless)
                    .frame(minWidth: 44, minHeight: 44)
                    .accessibilityIdentifier("novel.ambience.back")
                    Text("阅读氛围").font(.headline)
                } else {
                    Text("更多").font(.headline)
                }
                Spacer()
                Button("收起", systemImage: "xmark") { closePanels() }
                    .labelStyle(.iconOnly).buttonStyle(.borderless).accessibilityIdentifier("novel.panel.close")
            }.padding(16)
            Divider()
            if showingAmbience {
                ScrollView { NovelAmbienceControls(ambience: model.ambience) }
            } else {
                moreOptions
            }
        }.glassEffect(.regular, in: .rect(cornerRadius: AppShape.panel))
            .glassEffectID("more", in: chrome)
            .glassEffectTransition(.matchedGeometry)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("novel.morePanel")
            .accessibilityAction(.escape) { closePanels() }
            .onKeyPress(.escape) { closePanels(); return .handled }
    }

    private var moreOptions: some View {
        VStack(spacing: 0) {
            Picker("内容", selection: $moreTab) {
                Text("快捷").tag(0); Text("控件").tag(1)
            }.pickerStyle(.segmented).padding(12)
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if moreTab == 0 {
                        let unavailable = model.blocks.isEmpty || model.isLoading
                        // A selection is highlighted from its menu; this marks the whole paragraph being read.
                        let marked = !model.lineHighlights(model.visibleIndex).isEmpty
                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible())], spacing: 8) {
                            PanelToggleTile(title: model.isBookmarked ? String(localized: "取消书签") : String(localized: "添加书签"),
                                            symbol: model.isBookmarked ? "bookmark.fill" : "bookmark",
                                            isOn: model.isBookmarked) { perform(.bookmark) }
                                .disabled(unavailable)
                                .accessibilityIdentifier("novel.bookmark")
                            PanelToggleTile(title: String(localized: "朗读"),
                                            symbol: model.speech.isActive ? "speaker.wave.2.fill" : "speaker.wave.2",
                                            isOn: model.speech.isActive) { perform(.speak) }
                                .disabled(unavailable)
                                .accessibilityIdentifier("novel.speak")
                            PanelToggleTile(title: model.translationEnabled ? String(localized: "显示原文") : String(localized: "翻译本章"),
                                            symbol: "translate", isOn: model.translationEnabled) { perform(.translate) }
                                .disabled(unavailable)
                                .accessibilityIdentifier("novel.translate")
                            PanelToggleTile(title: marked ? String(localized: "取消本段划线") : String(localized: "划线当前段"),
                                            symbol: "highlighter", isOn: marked) {
                                Task { await model.toggleLineMarking(model.visibleIndex) }
                            }
                            .disabled(unavailable)
                            .accessibilityIdentifier("novel.markParagraph")
                        }
                        NovelAmbienceEntry(ambience: model.ambience) {
                            withAnimation(chromeAnimation) { showingAmbience = true }
                        }
                        if model.translationEnabled, let status = model.translationStatus.text {
                            Text(status).font(.caption).foregroundStyle(.secondary).padding(.horizontal, 4)
                        }
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 4), spacing: 14) {
                            PanelActionButton(title: String(localized: "搜索本章"), symbol: "magnifyingglass") {
                                showingMore = false; activeSheet = .search
                            }
                            .disabled(unavailable)
                            .accessibilityIdentifier("novel.search")
                            PanelActionButton(title: String(localized: "阅读设置"), symbol: "textformat.size") { perform(.typography) }
                                .accessibilityIdentifier("novel.typography")
                            PanelActionButton(title: String(localized: "作品词库"), symbol: "character.book.closed") {
                                showingMore = false; activeSheet = .glossary
                            }
                            .accessibilityIdentifier("novel.glossary")
                            // Imported files are already on the device.
                            if !model.runtime.isLocal(content: model.content) { downloadMenu }
                            PanelActionButton(title: String(localized: "下载队列"), symbol: "list.bullet.rectangle") { perform(.downloads) }
                                .accessibilityIdentifier("novel.downloads")
                        }
                    } else {
                        ForEach(NovelReaderAction.allCases) { action in
                            Toggle(action.title, isOn: Binding(
                                get: { NovelReaderAction.selected(floatingActions).contains(action) },
                                set: { enabled in
                                    var selected = Set(NovelReaderAction.selected(floatingActions))
                                    if enabled { selected.insert(action) } else { selected.remove(action) }
                                    floatingActions = NovelReaderAction.allCases.filter { selected.contains($0) }
                                        .map(\.rawValue).joined(separator: ",")
                                }
                            )).accessibilityIdentifier("novel.floating.option.\(action.rawValue)")
                        }
                        Text("所选悬浮按钮显示在进度条上方，随阅读控件一起收起。可全部关闭，设置自动保存。")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }.padding(.horizontal, 12).padding(.vertical, 14).frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    /// One line of the scrolling reader, with the book's alignment, heading size, emphasis and readings when enabled.
    /// [plain] lines (translations and the original above them) leave out the book's styles, which belong to the
    /// original, and hold no highlights. Text is selectable: a selection can be highlighted or noted, and tapping a
    /// highlight selects it and offers its color, shape, note and removal, as in the paged reader.
    private func scrollLine(_ text: String, index: Int, style: NovelStyle, plain: Bool = false,
                            secondary: Bool = false) -> some View {
        let book: (runs: [NovelRun], layout: NovelLineLayout?) = style.bookStyles && !plain ? model.lineStyle(index) : ([], nil)
        let indented = style.indent && !IosNovelStyle.shared.isTitleLine(line: text) && (book.layout?.indent ?? true)
        let prefix = indented ? "\u{3000}\u{3000}" : ""
        let shift = (prefix as NSString).length
        let attributed = style.line(text, prefix: prefix, runs: book.runs, layout: book.layout,
                                    highlights: plain ? [] : model.decorated(model.lineHighlights(index)),
                                    secondary: secondary)
        return NovelPageText(text: attributed, fitsWidth: true, markings: plain ? nil : model) { range, withNote in
            guard let start = model.chapterOffset(line: index, offset: range.location - shift),
                  let end = model.chapterOffset(line: index, offset: NSMaxRange(range) - shift) else { return }
            Task { await model.addMarking(start: start, end: end, withNote: withNote) }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text)
        .accessibilityAddTraits(.isStaticText)
    }

    private func scrollReader(_ style: NovelStyle, width: CGFloat) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: style.paragraphGap) {
                Text(model.displayTitle)
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(style.colors.text)
                    .padding(.bottom, model.isOffline ? 0 : 8)
                    .id(model.scrollID(-1))
                if model.isOffline {
                    Label("已下载 · 离线阅读", systemImage: "arrow.down.circle.fill")
                        .font(.caption).foregroundStyle(style.colors.secondaryText)
                        .padding(.bottom, 8)
                        .accessibilityIdentifier("novel.offline")
                }
                if model.isLoading { ProgressView().frame(maxWidth: .infinity).padding(.top, 40) }
                if let error = model.error {
                    Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(.red)
                        .accessibilityIdentifier("novel.error")
                    if let challenge = model.challenge {
                        ChallengeVerifyButton(challenge: challenge, runtime: model.runtime,
                                              sourceName: model.content.sourceName) { await model.load() }
                    }
                    Button("重试") { Task { await model.load() } }.buttonStyle(.bordered)
                }
                if !model.isLoading && model.error == nil && model.blocks.isEmpty {
                    ContentUnavailableView("本章没有正文", systemImage: "text.page.slash")
                }
                ForEach(model.blocks.indices.lazy.map { model.scrollID($0) }, id: \.self) { row in
                    let index = row.index
                    let block = model.blocks[index]
                    Group {
                    switch block {
                    case .text(let text):
                        if let translated = model.translation(index) {
                            VStack(alignment: .leading, spacing: style.paragraphGap) {
                                if translationBilingual {
                                    scrollLine(text, index: index, style: style, plain: true, secondary: true)
                                }
                                scrollLine(translated, index: index, style: style, plain: true)
                            }
                            .accessibilityIdentifier(index == 0 ? "novel.firstParagraph" : "novel.paragraph")
                        } else {
                            scrollLine(text, index: index, style: style)
                                .accessibilityIdentifier(index == 0 ? "novel.firstParagraph" : "novel.paragraph")
                        }
                    case .image(let url):
                        HeaderImage(url: model.localImages[url.absoluteString] ?? url,
                                    headers: model.text?.headers(imageUrl: url.absoluteString) ?? [:])
                            .frame(maxWidth: .infinity)
                    }
                    }
                    .id(row)
                    .onScrollVisibilityChange(threshold: 0.5) { visible in
                        model.visible(row, isVisible: visible)
                    }
                }
            }
            .foregroundStyle(style.colors.text)
            // The same column as the paged reader.
            .frame(width: NovelColumn.width(container: width, margin: style.marginHorizontal, fontSize: style.fontSize),
                   alignment: .leading)
            .frame(maxWidth: .infinity)
            .padding(.vertical, style.marginVertical)
            .scrollTargetLayout()
            .background {
                NovelScrollTurner(request: turnRequest, line: style.lineHeight, animated: !reduceMotion,
                                  onEdge: crossChapter)
                    .frame(width: 0, height: 0)
            }
        }
        .scrollPosition(id: $scrollParagraph, anchor: .top)
        .onChange(of: model.target, initial: true) { _, target in
            scrollParagraph = model.scrollID(target.block == 0 && !target.atEnd ? -1 : target.block)
        }
    }

    /// Android's novel download choices: this chapter, the next ones, or every chapter not yet saved.
    private var downloadMenu: some View {
        Menu {
            Section(downloadStatus ?? "") {
                Button("下载本章", systemImage: "arrow.down.circle") { enqueue([model.chapter]) }
                    .disabled(ReaderDownloads.isDownloaded(content: model.content, chapter: model.chapter))
                    .accessibilityIdentifier("novel.download.current")
                Button("下载后续 10 章", systemImage: "arrow.down.to.line") { enqueue(followingChapters(10)) }
                    .disabled(followingChapters(10).isEmpty)
                    .accessibilityIdentifier("novel.download.next")
                Button("下载全部未下载章节", systemImage: "square.and.arrow.down.on.square") {
                    enqueue(model.content.chapters.filter { !ReaderDownloads.isDownloaded(content: model.content, chapter: $0) })
                }
                .accessibilityIdentifier("novel.download.all")
            }
        } label: {
            // The full state heads the menu; under the glyph only a short one fits.
            PanelActionLabel(title: String(localized: "下载"), symbol: "arrow.down.circle",
                             status: ReaderDownloads.isDownloaded(content: model.content, chapter: model.chapter)
                                 ? String(localized: "已下载")
                                 : downloads.entry(content: model.content, chapter: model.chapter)?.status)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("下载")
        .accessibilityIdentifier("novel.download")
    }

    private var downloadStatus: String? {
        if ReaderDownloads.isDownloaded(content: model.content, chapter: model.chapter) { return String(localized: "本章已下载，可离线阅读") }
        return downloads.entry(content: model.content, chapter: model.chapter)?.status
    }

    private func followingChapters(_ count: Int) -> [IosSourceChapter] {
        var result: [IosSourceChapter] = []
        var current = model.chapter
        while result.count < count, let next = model.content.adjacentChapter(chapter: current, forward: true) {
            if !ReaderDownloads.isDownloaded(content: model.content, chapter: next) { result.append(next) }
            current = next
        }
        return result
    }

    private func enqueue(_ chapters: [IosSourceChapter]) {
        guard !chapters.isEmpty else { return }
        Task {
            do { try await downloads.enqueue(content: model.content, chapters: chapters) }
            catch { downloadError = error.localizedDescription }
        }
    }

    private func chapterRow(_ item: IosSourceChapter) -> some View {
        let current = item.id == model.chapter.id
        return Button {
            model.recordOrigin()
            closePanels()
            Task { await model.move(to: item) }
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.title).font(current ? .body.weight(.semibold) : .body).lineLimit(2)
                    if current {
                        Text("正在阅读 · \(Int((model.progress * 100).rounded()))%").font(.caption).foregroundStyle(.tint)
                    }
                }
                Spacer(minLength: 4)
                // A book's chapters share their download, whose state the group shows.
                if model.content.bookOf(chapter: item) == nil, let offline = ChapterOfflineMark.of(model.content, item) {
                    Image(systemName: offline.icon).font(.caption).foregroundStyle(.secondary).accessibilityLabel(offline.label)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .listRowBackground(current ? RoundedRectangle(cornerRadius: AppShape.cover, style: .continuous)
            .fill(Color.accentColor.opacity(0.16)).padding(.horizontal, 8) : nil)
        .listRowSeparator(current ? .hidden : .automatic)
        .id(item.id)
        .accessibilityAddTraits(current ? .isSelected : [])
        .accessibilityIdentifier("novel.chapter.\(item.id)")
        .swipeActions {
            if !model.runtime.isLocal(content: model.content),
               !ReaderDownloads.isDownloaded(content: model.content, chapter: item) {
                Button("下载", systemImage: "arrow.down.circle") { enqueue([item]) }.tint(.accentColor)
            }
        }
    }

    /// Contents and bookmarks in a glass panel grown in place of the top controls, as the manga reader's directory is.
    /// The rows stay a List, for the downloaded books' groups and the swipe to download.
    private var chapterPanel: some View {
        let query = chapterQuery.trimmingCharacters(in: .whitespaces)
        return VStack(spacing: 10) {
            HStack {
                Text("目录与书签").font(.headline)
                Spacer()
                Button("关闭", systemImage: "xmark") { closePanels() }
                    .labelStyle(.iconOnly).buttonStyle(.borderless)
                    .accessibilityIdentifier("novel.chapterPanel.close")
            }
            .padding(.horizontal, 16).padding(.top, 14)
            Picker("内容", selection: $sheetTab) {
                Text("章节").tag(0)
                Text(model.bookmarks.isEmpty ? String(localized: "书签") : String(localized: "书签 \(model.bookmarks.count)")).tag(1)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 12)
            if sheetTab == 0 {
                PanelSearchField(prompt: "搜索章节", text: $chapterQuery).padding(.horizontal, 12)
                ScrollViewReader { proxy in
                    List {
                        if query.isEmpty {
                            // A downloaded book gathers its chapters under the download, as Android groups EPUB volumes.
                            ForEach(ChapterRow.rows(model.content.chapters, in: model.content)) { row in
                                switch row {
                                case .chapter(let item): chapterRow(item)
                                case .book(let book, let chapters):
                                    DisclosureGroup(isExpanded: Binding(
                                        get: { !collapsedBooks.contains(book.id) },
                                        set: { if $0 { collapsedBooks.remove(book.id) } else { collapsedBooks.insert(book.id) } }
                                    )) {
                                        ForEach(chapters, id: \.id) { chapterRow($0) }
                                    } label: {
                                        ChapterBookLabel(book: book, count: chapters.count)
                                    }
                                    .listRowBackground(Color.clear)
                                    .accessibilityIdentifier("novel.book.\(book.id)")
                                }
                            }
                        } else {
                            let found = model.content.chapters.filter { $0.title.localizedCaseInsensitiveContains(query) }
                            if found.isEmpty {
                                ContentUnavailableView.search(text: query).listRowBackground(Color.clear)
                            }
                            ForEach(found, id: \.id) { chapterRow($0) }
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                    .task {
                        if let book = model.content.bookOf(chapter: model.chapter) { collapsedBooks.remove(book.id) }
                        await Task.yield()
                        proxy.scrollTo(model.chapter.id, anchor: .center)
                    }
                }
            } else if model.bookmarks.isEmpty {
                ContentUnavailableView("暂无书签", systemImage: "bookmark").frame(maxHeight: .infinity)
            } else {
                List {
                    ForEach(model.bookmarks, id: \.id) { bookmark in
                        Button {
                            model.recordOrigin()
                            closePanels()
                            Task {
                                if bookmark.chapterId != model.chapter.id,
                                   let target = model.content.chapters.first(where: { $0.id == bookmark.chapterId }) {
                                    await model.move(to: target)
                                }
                                await model.jump(to: model.index(of: bookmark))
                            }
                        } label: {
                            BookmarkPreviewLabel(runtime: model.runtime, content: model.content, bookmark: bookmark,
                                                 chapter: model.content.chapters.first { $0.id == bookmark.chapterId })
                        }
                        .listRowBackground(Color.clear)
                        .swipeActions {
                            Button("删除", role: .destructive) { Task { await model.removeBookmark(bookmark) } }
                        }
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
            }
        }
        .glassEffect(.regular, in: .rect(cornerRadius: AppShape.panel))
        .glassEffectID("chapters", in: chrome)
        .glassEffectTransition(.matchedGeometry)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("novel.chapterPanel")
        .accessibilityAction(.escape) { closePanels() }
        // The search field holds the keyboard focus itself.
        .onKeyPress(.escape) { closePanels(); return .handled }
    }

}

/// An illustration loaded with the headers the source requires (most novel sites check the Referer).
struct HeaderImage: View {
    let url: URL
    let headers: [String: String]
    /// The picture (nil when it failed) of one request; another request's picture is never shown.
    @State private var loaded: (request: Request, image: UIImage?)?

    private struct Request: Equatable {
        let url: URL
        let headers: [String: String]
    }

    var body: some View {
        let request = Request(url: url, headers: headers)
        let result = loaded?.request == request ? loaded : nil
        Group {
            if let image = result?.image {
                Image(uiImage: image).resizable().scaledToFit()
            } else {
                RoundedRectangle(cornerRadius: AppShape.cover).fill(.quaternary).frame(height: 160)
                    .overlay { if result != nil { Image(systemName: "photo.badge.exclamationmark").foregroundStyle(.secondary) } }
            }
        }
        .task(id: url.absoluteString + headers.sorted { $0.key < $1.key }.description) {
            loaded = nil
            do {
                let data = try await NovelImageData.load(url, headers: headers)
                try Task.checkCancellation()
                // Downsample off the main actor; illustrations can be very large.
                let image = await Task.detached(priority: .userInitiated) { () -> UIImage? in
                    guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                          let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                              kCGImageSourceCreateThumbnailFromImageAlways: true,
                              kCGImageSourceThumbnailMaxPixelSize: 2048,
                              kCGImageSourceCreateThumbnailWithTransform: true,
                          ] as CFDictionary) else { return nil }
                    return UIImage(cgImage: cgImage)
                }.value
                guard !Task.isCancelled else { return }
                loaded = (request, image)
            } catch {
                if !Task.isCancelled { loaded = (request, nil) }
            }
        }
    }
}

// MARK: - Reading style

/// Theme colors from the palette shared with Android.
struct NovelColors: Equatable {
    let background: Color
    let text: Color
    let secondaryText: Color
    let uiText: UIColor
    let uiSecondaryText: UIColor
    let uiBackground: UIColor

    init(theme: String, dark: Bool) {
        let colors = IosNovelStyle.shared.colors(theme: theme, dark: dark)
        background = Color(uiColor: UIColor(argb: colors.background))
        text = Color(uiColor: UIColor(argb: colors.text))
        secondaryText = Color(uiColor: UIColor(argb: colors.secondaryText))
        uiText = UIColor(argb: colors.text)
        uiSecondaryText = UIColor(argb: colors.secondaryText)
        uiBackground = UIColor(argb: colors.background)
    }
}

extension UIColor {
    convenience init(argb: Int64) {
        let value = UInt32(truncatingIfNeeded: argb)
        self.init(red: CGFloat((value >> 16) & 0xFF) / 255, green: CGFloat((value >> 8) & 0xFF) / 255,
                  blue: CGFloat(value & 0xFF) / 255, alpha: CGFloat((value >> 24) & 0xFF) / 255)
    }
}

/// Android's novel reader settings: the line height is the font size times [lineSpacing], paragraphs are separated
/// by [paragraphSpacing] blank lines and indented by two full-width spaces except title lines.
struct NovelStyle: Equatable {
    enum Key {
        static let mode = "novel.reader.mode"
        static let theme = "novel.reader.theme"
        static let font = "novel.reader.font"
        static let fontSize = "novel.reader.fontSize"
        static let lineSpacing = "novel.reader.lineSpacing"
        static let paragraphSpacing = "novel.reader.paragraphSpacing"
        static let indent = "novel.reader.indent"
        static let marginHorizontal = "novel.reader.marginHorizontal"
        static let marginVertical = "novel.reader.marginVertical"
        static let bookStyles = "novel.reader.bookStyles"
        static let pageTurn = "novel.reader.pageTurn"
        static let floatingActions = "novel.reader.floatingActions"
        static let followSystemSize = "novel.reader.followSystemSize"
    }

    /// The font size used for layout: the chosen one, scaled once by the system text size when following it. Fonts are
    /// built at this size without further automatic scaling.
    static func effectiveFontSize(_ chosen: Double, followsSystem: Bool, category: UIContentSizeCategory) -> Double {
        guard followsSystem else { return chosen }
        let traits = UITraitCollection(preferredContentSizeCategory: category)
        return Double(UIFontMetrics(forTextStyle: .body).scaledValue(for: CGFloat(chosen), compatibleWith: traits))
    }

    enum Default {
        static let mode = "PAGED"
        static let theme = "PAPER"
        static let font = "SYSTEM_SERIF"
        static let fontSize = Double(IosNovelStyle.shared.defaultFontSize)
        static let lineSpacing = Double(IosNovelStyle.shared.defaultLineSpacing)
        static let margin = Int(IosNovelStyle.shared.defaultMargin)
    }

    var fontSize: Double
    var lineSpacing: Double
    var paragraphSpacing: Int
    var indent: Bool
    var marginHorizontal: Double
    var marginVertical: Double
    var font: String
    var colors: NovelColors
    /// Apply the book's own headings, alignment, emphasis and ruby (EPUB and styled source HTML).
    var bookStyles: Bool
    /// Android's page turn animation: "SLIDE" or "SIMULATION" (a page curl).
    var pageTurn: String
    /// The system's bold text setting.
    var boldText = false

    var lineHeight: CGFloat { CGFloat(fontSize * lineSpacing) }

    var uiFont: UIFont {
        let size = CGFloat(fontSize)
        switch font {
        case "SYSTEM_SANS": return .systemFont(ofSize: size, weight: boldText ? .semibold : .regular)
        case "SYSTEM_MONOSPACE": return .monospacedSystemFont(ofSize: size, weight: boldText ? .semibold : .regular)
        default:
            // Songti is not installed by default; the serif design then falls back to the system's CJK fonts.
            if let songti = UIFont(name: boldText ? "STSongti-SC-Bold" : "STSongti-SC-Regular", size: size) {
                return songti
            }
            let system = UIFont.systemFont(ofSize: size, weight: boldText ? .semibold : .regular)
            let descriptor = system.fontDescriptor.withDesign(.serif)
            return descriptor.map { UIFont(descriptor: $0, size: size) } ?? system
        }
    }

    /// Space between paragraphs in the scrolling reader: the blank lines, as the paged reader leaves them. Each line
    /// is already [lineHeight] tall there, its gap included.
    var paragraphGap: CGFloat { CGFloat(paragraphSpacing) * lineHeight }

    func attributes() -> [NSAttributedString.Key: Any] {
        let font = uiFont
        let paragraph = NSMutableParagraphStyle()
        paragraph.minimumLineHeight = lineHeight
        paragraph.maximumLineHeight = lineHeight
        paragraph.lineBreakStrategy = .standard
        return [.font: font, .foregroundColor: colors.uiText, .paragraphStyle: paragraph,
                .baselineOffset: max(0, (lineHeight - font.lineHeight) / 4)]
    }

    /// [text] with the reader's attributes and the book's line layouts and inline styles laid over them.
    func attributed(_ text: String, runs: [NovelRun], lines: [NovelLineLayout],
                    highlights: [NovelHighlight] = []) -> NSAttributedString {
        let result = NSMutableAttributedString(string: text, attributes: attributes())
        let length = result.length
        func clamp(_ range: NSRange) -> NSRange? {
            let start = min(max(0, range.location), length)
            let end = min(max(start, range.location + range.length), length)
            return end > start ? NSRange(location: start, length: end - start) : nil
        }
        for line in lines {
            guard let range = clamp(line.range) else { continue }
            let height = lineHeight * line.scale
            let paragraph = NSMutableParagraphStyle()
            paragraph.lineBreakStrategy = .standard
            paragraph.minimumLineHeight = height
            // Readings sit above the line; let such lines grow rather than clip them.
            paragraph.maximumLineHeight = line.ruby ? 0 : height
            paragraph.alignment = line.align
            result.addAttribute(.paragraphStyle, value: paragraph, range: range)
            result.addAttribute(.baselineOffset, value: max(0, (height - uiFont.lineHeight * line.scale) / 4), range: range)
        }
        for run in runs {
            guard let range = clamp(run.range) else { continue }
            if let ruby = run.ruby {
                let annotation = CTRubyAnnotationCreateWithAttributes(.auto, .auto, .before, ruby as CFString,
                    [kCTRubyAnnotationSizeFactorAttributeName: 0.5] as CFDictionary)
                result.addAttribute(NSAttributedString.Key(kCTRubyAnnotationAttributeName as String), value: annotation,
                                    range: range)
                continue
            }
            if run.secondary {
                result.addAttribute(.foregroundColor, value: colors.uiSecondaryText, range: range)
                continue
            }
            let font = styledFont(run)
            result.addAttribute(.font, value: font, range: range)
            // A font without a bold or italic face gets a stroked outline or a slant instead. Even with an italic
            // face, Chinese and Japanese characters come from fallback fonts that have none, so they are slanted.
            let ownFace = font.fontName != uiFont.withSize(font.pointSize).fontName
            let traits = font.fontDescriptor.symbolicTraits
            if run.bold && !(ownFace && traits.contains(.traitBold)) {
                result.addAttribute(.strokeWidth, value: -3, range: range)
                result.addAttribute(.strokeColor, value: colors.uiText, range: range)
            }
            if run.italic {
                let slanted = ownFace && traits.contains(.traitItalic)
                    ? Self.cjkRanges(in: result.string as NSString, range: range) : [range]
                slanted.forEach { result.addAttribute(.obliqueness, value: 0.2, range: $0) }
            }
            if run.underline { result.addAttribute(.underlineStyle, value: NSUnderlineStyle.single.rawValue, range: range) }
            if run.strike { result.addAttribute(.strikethroughStyle, value: NSUnderlineStyle.single.rawValue, range: range) }
            if run.vertical != 0 {
                result.addAttribute(.baselineOffset, value: CGFloat(run.vertical) * CGFloat(fontSize) * 0.35, range: range)
            }
        }
        result.addNovelHighlights(highlights)
        return result
    }

    /// Runs of Chinese, Japanese and Korean characters (and full-width forms) within [range].
    static func cjkRanges(in string: NSString, range: NSRange) -> [NSRange] {
        var result: [NSRange] = []
        string.enumerateSubstrings(in: range, options: .byComposedCharacterSequences) { character, subrange, _, _ in
            guard let value = character?.unicodeScalars.first?.value else { return }
            switch value {
            case 0x2E80...0x9FFF, 0xAC00...0xD7AF, 0xF900...0xFAFF, 0xFE30...0xFE4F, 0xFF00...0xFFEF, 0x20000...0x3FFFF:
                if let last = result.last, NSMaxRange(last) == subrange.location {
                    result[result.count - 1] = NSRange(location: last.location, length: last.length + subrange.length)
                } else {
                    result.append(subrange)
                }
            default: break
            }
        }
        return result
    }

    /// The reader font at the run's size, with bold or italic faces when the font has them.
    func styledFont(_ run: NovelRun) -> UIFont {
        let base = uiFont.withSize(CGFloat(fontSize) * run.scale)
        var traits = base.fontDescriptor.symbolicTraits
        if run.bold { traits.insert(.traitBold) }
        if run.italic { traits.insert(.traitItalic) }
        guard traits != base.fontDescriptor.symbolicTraits,
              let descriptor = base.fontDescriptor.withSymbolicTraits(traits) else { return base }
        return UIFont(descriptor: descriptor, size: base.pointSize)
    }

    /// A line of the scrolling reader: [text] after [prefix] (the indent), with the book's line layout and styles and
    /// the highlights in the line's own offsets. [secondary] draws it in the theme's secondary color.
    func line(_ text: String, prefix: String, runs: [NovelRun], layout: NovelLineLayout?,
              highlights: [NovelHighlight], secondary: Bool = false) -> NSAttributedString {
        let shift = (prefix as NSString).length
        let whole = prefix + text
        let lines = layout.map { [NovelLineLayout(range: NSRange(location: 0, length: (whole as NSString).length), from: $0)] } ?? []
        let result = NSMutableAttributedString(attributedString: attributed(
            whole, runs: runs.map { $0.shifted(by: shift) }, lines: lines, highlights: highlights.map { $0.shifted(by: shift) }))
        if secondary {
            result.addAttribute(.foregroundColor, value: colors.uiSecondaryText, range: NSRange(location: 0, length: result.length))
        }
        return result
    }
}

/// An inline style or ruby reading of the book, in UTF-16 offsets of the laid-out text.
struct NovelRun {
    let range: NSRange
    let bold: Bool
    let italic: Bool
    let underline: Bool
    let strike: Bool
    let vertical: Int
    let scale: CGFloat
    let ruby: String?
    /// The original line above a bilingual translation, in the theme's secondary color.
    let secondary: Bool

    init(_ run: IosNovelStyleRun) {
        range = NSRange(location: Int(run.start), length: Int(run.end - run.start))
        bold = run.bold; italic = run.italic; underline = run.underline; strike = run.strike
        vertical = Int(run.vertical); scale = CGFloat(run.scale); ruby = run.ruby; secondary = run.secondary
    }

    private init(_ run: NovelRun, range: NSRange) {
        self.range = range
        bold = run.bold; italic = run.italic; underline = run.underline; strike = run.strike
        vertical = run.vertical; scale = run.scale; ruby = run.ruby; secondary = run.secondary
    }

    func shifted(by offset: Int) -> NovelRun {
        NovelRun(self, range: NSRange(location: range.location + offset, length: range.length))
    }
}

/// The book's layout of one line: alignment, the largest font scale on it, whether it carries readings.
struct NovelLineLayout {
    let range: NSRange
    let align: NSTextAlignment
    let scale: CGFloat
    let ruby: Bool
    let heading: Int
    let indent: Bool

    init(_ line: IosNovelParagraphRun) {
        range = NSRange(location: Int(line.start), length: Int(line.end - line.start))
        align = [NSTextAlignment.natural, .center, .right, .justified][min(3, max(0, Int(line.align)))]
        scale = CGFloat(line.scale); ruby = line.ruby; heading = Int(line.heading); indent = line.indent
    }

    /// [layout] over [range] instead of its own.
    init(range: NSRange, from layout: NovelLineLayout) {
        self.range = range
        align = layout.align; scale = layout.scale; ruby = layout.ruby; heading = layout.heading; indent = layout.indent
    }
}

// MARK: - Paged reader

/// One laid-out page: a range of a text segment, or a picture.
struct NovelLaidOutPage: Equatable {
    let segment: Int
    let start: Int
    let end: Int
    /// Where [text] begins in the segment ([start] includes the blank lines a page does not show).
    var textStart = 0
    let text: NSAttributedString?
    let imageUrl: String?
}

/// One segment of the chapter as handed to the paginator: styled text, or a picture.
struct NovelLayoutSegment {
    let text: String?
    let imageUrl: String?
    let runs: [NovelRun]
    let lines: [NovelLineLayout]
    var highlights: [NovelHighlight] = []
}

/// Pages laid out with TextKit 2 and split into whole lines by the rule Android's paged reader uses.
enum NovelPaginator {
    static func layout(segments: [NovelLayoutSegment], style: NovelStyle, size: CGSize) throws -> [NovelLaidOutPage] {
        guard size.width > 1, size.height > 1 else { return [] }
        var pages: [NovelLaidOutPage] = []
        for (index, segment) in segments.enumerated() {
            try Task.checkCancellation()
            if let text = segment.text {
                let attributed = style.attributed(text, runs: segment.runs, lines: segment.lines, highlights: segment.highlights)
                let starts = try lineStarts(attributed, size: size)
                let string = attributed.string as NSString
                for (page, start) in starts.enumerated() {
                    try Task.checkCancellation()
                    let end = page + 1 < starts.count ? starts[page + 1] : string.length
                    // A page does not begin or end with the blank lines between paragraphs.
                    var first = start
                    while first < end, string.character(at: first) == 0x0A { first += 1 }
                    var last = end
                    while last > first, string.character(at: last - 1) == 0x0A { last -= 1 }
                    guard last > first else { continue }
                    let body = attributed.attributedSubstring(from: NSRange(location: first, length: last - first))
                    pages.append(NovelLaidOutPage(segment: index, start: start, end: end, textStart: first, text: body, imageUrl: nil))
                }
            } else if let url = segment.imageUrl {
                pages.append(NovelLaidOutPage(segment: index, start: 0, end: 0, text: nil, imageUrl: url))
            }
        }
        return pages
    }

    /// UTF-16 offset of the first line of each page.
    private static func lineStarts(_ text: NSAttributedString, size: CGSize) throws -> [Int] {
        try Task.checkCancellation()
        let storage = NSTextContentStorage()
        storage.attributedString = text
        let layout = NSTextLayoutManager()
        storage.addTextLayoutManager(layout)
        let container = NSTextContainer(size: CGSize(width: size.width, height: .greatestFiniteMagnitude))
        container.lineFragmentPadding = 0
        layout.textContainer = container
        layout.ensureLayout(for: layout.documentRange)
        try Task.checkCancellation()
        var tops: [Float] = []
        var bottoms: [Float] = []
        var starts: [Int] = []
        layout.enumerateTextLayoutFragments(from: layout.documentRange.location, options: [.ensuresLayout]) { fragment in
            if Task.isCancelled { return false }
            let origin = fragment.layoutFragmentFrame.origin
            let paragraph = storage.offset(from: storage.documentRange.location, to: fragment.rangeInElement.location)
            for line in fragment.textLineFragments {
                let bounds = line.typographicBounds
                tops.append(Float(origin.y + bounds.minY))
                bottoms.append(Float(origin.y + bounds.maxY))
                starts.append(paragraph + line.characterRange.location)
            }
            return true
        }
        try Task.checkCancellation()
        guard !starts.isEmpty else { return [0] }
        let first = IosNovelStyle.shared.pageStarts(tops: floats(tops), bottoms: floats(bottoms),
                                                     pageHeight: Int32(size.height.rounded(.down)))
        return (0..<Int(first.size)).map { starts[Int(first.get(index: Int32($0)))] }
    }

    private static func floats(_ values: [Float]) -> KotlinFloatArray {
        let array = KotlinFloatArray(size: Int32(values.count))
        for (index, value) in values.enumerated() { array.set(index: Int32(index), value: value) }
        return array
    }
}

/// How page layout requests ended, for diagnosing bursts of font-size and window changes.
struct NovelLayoutStats: Equatable {
    var started = 0
    var exitedEarly = 0
    var completed = 0
}

/// Serialises page layout requests. A newer request cancels the detached TextKit work of the previous one, and
/// only the request that is still current may publish its pages.
@MainActor
final class NovelLayoutGate {
    private var generation = 0
    private var current: Task<[NovelLaidOutPage], Error>?
    private(set) var stats = NovelLayoutStats()
    private static let log = Logger(subsystem: "org.skepsun.kototoro", category: "novel-layout")

    /// Records how the request that called `begin()` ended.
    func finish(completed: Bool) {
        if completed { stats.completed += 1 } else { stats.exitedEarly += 1 }
        Self.log.debug("layout started \(self.stats.started) early \(self.stats.exitedEarly) done \(self.stats.completed)")
    }

    func begin() -> Int {
        stats.started += 1
        generation += 1
        current?.cancel()
        current = nil
        return generation
    }

    func isCurrent(_ token: Int) -> Bool { token == generation }

    func install(_ task: Task<[NovelLaidOutPage], Error>, token: Int) -> Bool {
        guard token == generation else { task.cancel(); return false }
        current = task
        return true
    }

    func clear(_ token: Int) {
        if token == generation { current = nil }
    }

    func cancel() {
        generation += 1
        current?.cancel()
        current = nil
    }
}

// MARK: - Column, safe area and input rules

/// The reading column shared by the paged and scrolling readers: the user's margins at least, and on wide windows
/// about [characters] full-width characters of the effective font size, centred.
enum NovelColumn {
    static let characters: CGFloat = 38

    static func width(container: CGFloat, margin: CGFloat, fontSize: CGFloat) -> CGFloat {
        min(max(0, container - 2 * margin), characters * fontSize)
    }
}

/// Space kept for the sensor housing and status bar.
struct NovelCutout: Equatable {
    var top: CGFloat = 0
    var left: CGFloat = 0
    var right: CGFloat = 0
}

/// Which side of the window the sensor housing is on.
enum NovelCutoutSide { case top, left, right }

/// Remembers the cutout per window size and side: hiding the status bar shrinks the window's safe area, which must
/// not reflow the chapter, while turning between the two landscape orientations moves the space to the other side.
struct NovelCutoutMemory {
    private var seen: [String: NovelCutout] = [:]

    mutating func resolve(side: NovelCutoutSide, size: CGSize, safeArea: NovelCutout) -> NovelCutout {
        let key = "\(side) \(Int(size.width))x\(Int(size.height))"
        let old = seen[key] ?? NovelCutout()
        var next = NovelCutout()
        switch side {
        case .top: next.top = max(old.top, safeArea.top)
        case .left: next.left = max(old.left, safeArea.left)
        case .right: next.right = max(old.right, safeArea.right)
        }
        seen[key] = next
        return next
    }
}

/// The text position kept in view across reflows. It only moves when the reader turns the page, so repeated font
/// size or window changes do not drift backwards page start by page start.
struct NovelPageAnchor: Equatable {
    let segment: Int
    let offset: Int

    func isOn(segment: Int, start: Int, end: Int) -> Bool {
        segment == self.segment && (start == offset || (start < offset && offset < end))
    }
}

/// Hardware keys of the reading canvas.
enum NovelKey: CaseIterable { case left, right, up, down, space, shiftSpace, pageUp, pageDown, escape }

enum NovelKeyAction: Equatable {
    case previous, next, close

    /// With a panel open only Escape is taken, to close it; otherwise Escape stays the system's.
    static func of(_ key: NovelKey, panelOpen: Bool) -> NovelKeyAction? {
        if panelOpen { return key == .escape ? .close : nil }
        switch key {
        case .left, .up, .pageUp, .shiftSpace: return .previous
        case .right, .down, .pageDown, .space: return .next
        case .escape: return nil
        }
    }
}

/// One page turn asked for by the keyboard or an assistive action; each request is distinct.
struct NovelTurnRequest: Equatable {
    let id = UUID()
    let forward: Bool
}

/// The scrolling reader's page step: a viewport less one line, so the last line read stays in view.
enum NovelScrollStep {
    /// The next content offset, or nil at the chapter's edge.
    static func offset(current: CGFloat, viewport: CGFloat, content: CGFloat, topInset: CGFloat,
                       bottomInset: CGFloat, line: CGFloat, forward: Bool) -> CGFloat? {
        let lowest = -topInset
        let highest = max(lowest, content + bottomInset - viewport)
        if forward ? current >= highest - 1 : current <= lowest + 1 { return nil }
        let step = max(line, viewport - topInset - bottomInset - line)
        return min(highest, max(lowest, current + (forward ? step : -step)))
    }
}

/// Reports the cutout of the window actually holding the reader (one of several on iPad).
private struct NovelWindowProbe: UIViewRepresentable {
    let onChange: (NovelCutout) -> Void

    func makeUIView(context: Context) -> ProbeView { ProbeView() }

    func updateUIView(_ view: ProbeView, context: Context) {
        view.onChange = onChange
        view.scheduleReport()
    }

    final class ProbeView: UIView {
        var onChange: ((NovelCutout) -> Void)?
        private var memory = NovelCutoutMemory()
        private var reported: NovelCutout?
        /// Turning between the landscape orientations changes neither size nor insets, only the scene's geometry.
        private var observation: NSKeyValueObservation?

        override init(frame: CGRect) {
            super.init(frame: frame)
            isUserInteractionEnabled = false
        }

        required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            observation = window?.windowScene?.observe(\.effectiveGeometry) { [weak self] _, _ in
                DispatchQueue.main.async { self?.report() }
            }
            scheduleReport()
        }

        override func safeAreaInsetsDidChange() {
            super.safeAreaInsetsDidChange()
            scheduleReport()
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            scheduleReport()
        }

        /// SwiftUI state cannot change during a view update.
        func scheduleReport() {
            DispatchQueue.main.async { [weak self] in self?.report() }
        }

        private func report() {
            guard let window, let scene = window.windowScene else { return }
            let insets = window.safeAreaInsets
            let side: NovelCutoutSide = switch scene.effectiveGeometry.interfaceOrientation {
            case .landscapeRight: .left
            case .landscapeLeft: .right
            default: .top
            }
            let cutout = memory.resolve(side: side, size: window.bounds.size,
                                        safeArea: NovelCutout(top: insets.top, left: insets.left, right: insets.right))
            guard cutout != reported else { return }
            reported = cutout
            onChange?(cutout)
        }
    }
}

/// Takes hardware keys while the reading canvas is the top layer: not under a system presentation, not from a text
/// field or a text selection, and not while a control has the keyboard focus. Keys with system modifiers are not
/// registered.
private struct NovelKeyCatcher: UIViewRepresentable {
    let active: Bool
    let panelOpen: Bool
    /// A change takes the keyboard focus back (a new page or chapter, a closed panel or sheet).
    let token: String
    let onAction: (NovelKeyAction) -> Void

    func makeUIView(context: Context) -> KeyView { KeyView() }

    func updateUIView(_ view: KeyView, context: Context) {
        view.onAction = onAction
        view.panelOpen = panelOpen
        view.active = active
        let state = "\(active)|\(panelOpen)|\(token)"
        guard view.state != state else { return }
        view.state = state
        view.claim()
    }

    final class KeyView: UIView {
        var onAction: ((NovelKeyAction) -> Void)?
        var active = false
        var panelOpen = false
        var state = ""

        override var canBecomeFirstResponder: Bool { active && !covered }

        /// A sheet, share panel, translation popover or alert is above the reader, whoever presented it.
        private var covered: Bool {
            guard var top = window?.rootViewController else { return true }
            while let next = top.presentedViewController { top = next }
            return !isDescendant(of: top.view)
        }

        /// Keyboard focus is on a control (not merely on the page or the scroll view under it).
        private var controlFocused: Bool {
            guard let item = UIFocusSystem.focusSystem(for: self)?.focusedItem else { return false }
            return !(item is UIScrollView || item === self)
        }

        /// A text field being typed in, or a selection being adjusted, keeps the keyboard.
        private static func editing(in view: UIView) -> Bool {
            if view.isFirstResponder {
                if view is UITextField { return true }
                if let text = view as? UITextView { return text.isEditable || text.selectedRange.length > 0 }
            }
            return view.subviews.contains { editing(in: $0) }
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            claim()
        }

        /// A closing sheet or search field is still there for a moment, so a blocked claim is retried for about a
        /// second; one that stays keeps the keyboard.
        func claim(retries: Int = 5) {
            DispatchQueue.main.asyncAfter(deadline: .now() + (retries == 5 ? 0 : 0.2)) { [weak self] in
                guard let self, let window = self.window else { return }
                if !self.active { self.resignFirstResponder() }
                else if !self.covered && !Self.editing(in: window) { self.becomeFirstResponder() }
                else if retries > 0 { self.claim(retries: retries - 1) }
            }
        }

        private static func input(_ key: NovelKey) -> (String, UIKeyModifierFlags) {
            switch key {
            case .left: (UIKeyCommand.inputLeftArrow, [])
            case .right: (UIKeyCommand.inputRightArrow, [])
            case .up: (UIKeyCommand.inputUpArrow, [])
            case .down: (UIKeyCommand.inputDownArrow, [])
            case .space: (" ", [])
            case .shiftSpace: (" ", .shift)
            case .pageUp: (UIKeyCommand.inputPageUp, [])
            case .pageDown: (UIKeyCommand.inputPageDown, [])
            case .escape: (UIKeyCommand.inputEscape, [])
            }
        }

        override var keyCommands: [UIKeyCommand]? {
            guard active, isFirstResponder, !covered, !controlFocused else { return nil }
            return NovelKey.allCases.filter { NovelKeyAction.of($0, panelOpen: panelOpen) != nil }.map { key in
                let (input, flags) = Self.input(key)
                let command = UIKeyCommand(input: input, modifierFlags: flags, action: #selector(pressed(_:)))
                // Arrows and space would otherwise also scroll the view natively.
                command.wantsPriorityOverSystemBehavior = true
                // A held key turns one page.
                command.repeatBehavior = .nonRepeatable
                return command
            }
        }

        @objc private func pressed(_ command: UIKeyCommand) {
            guard let key = NovelKey.allCases.first(where: {
                Self.input($0) == (command.input ?? "", command.modifierFlags.intersection([.shift, .command, .alternate, .control]))
            }), let action = NovelKeyAction.of(key, panelOpen: panelOpen) else { return }
            onAction?(action)
        }
    }
}

/// Turns the scrolling reader's pages by moving the enclosing scroll view.
private struct NovelScrollTurner: UIViewRepresentable {
    let request: NovelTurnRequest?
    let line: CGFloat
    let animated: Bool
    let onEdge: (_ forward: Bool) -> Void

    final class Coordinator { var handled: UUID? }

    func makeCoordinator() -> Coordinator {
        let coordinator = Coordinator()
        coordinator.handled = request?.id
        return coordinator
    }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        guard let request, context.coordinator.handled != request.id else { return }
        context.coordinator.handled = request.id
        var parent = view.superview
        while let current = parent, !(current is UIScrollView) { parent = current.superview }
        guard let scroll = parent as? UIScrollView else { return }
        let insets = scroll.adjustedContentInset
        if let y = NovelScrollStep.offset(current: scroll.contentOffset.y, viewport: scroll.bounds.height,
                                          content: scroll.contentSize.height, topInset: insets.top,
                                          bottomInset: insets.bottom, line: line, forward: request.forward) {
            scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: y), animated: animated)
        } else {
            DispatchQueue.main.async { onEdge(request.forward) }
        }
    }
}

/// Horizontal pages of the current chapter. Tapping the left or right third turns the page (into the neighbouring
/// chapter at either end), the middle toggles the reader chrome.
struct NovelPagedReader: View {
    @ObservedObject var model: NovelReaderModel
    let style: NovelStyle
    /// The latest keyboard page turn.
    let turnRequest: NovelTurnRequest?
    let onToggleChrome: () -> Void
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var anchor: NovelPageAnchor?
    @State private var pages: [NovelLaidOutPage] = []
    @State private var current: Int?
    @State private var appliedTarget: UUID?
    /// The chapter revision [pages] were laid out for; targets wait for the matching layout.
    @State private var laidOutRevision = -1
    /// Space kept for the sensor housing, from the hosting window; nil until it is known.
    @State private var cutout: NovelCutout?
    /// Increases with every new layout, so the pager drops pages it built from the previous one.
    @State private var layoutVersion = 0
    @State private var layoutGate = NovelLayoutGate()
    private struct LayoutKey: Equatable {
        let revision: Int
        let style: NovelStyle
        let size: CGSize
    }

    /// One line of the footer at the current text size.
    private var footerHeight: CGFloat {
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(dynamicTypeSize))
        return max(22, ceil(UIFont.preferredFont(forTextStyle: .caption2, compatibleWith: traits).lineHeight) + 4)
    }

    var body: some View {
        GeometryReader { geometry in
            let insets = cutout ?? NovelCutout()
            let content = CGSize(width: NovelColumn.width(container: geometry.size.width - insets.left - insets.right,
                                                          margin: style.marginHorizontal, fontSize: style.fontSize),
                                 height: geometry.size.height - insets.top - 2 * style.marginVertical - footerHeight)
            // No layout before the window reported its cutout, or the chapter would be laid out twice.
            let layoutSize = cutout == nil ? .zero : content
            NovelPager(count: pages.count, current: $current, curl: style.pageTurn == "SIMULATION",
                       version: layoutVersion, background: style.colors.uiBackground,
                       page: { index in
                           page(pages[index], index: index, content: content)
                               .padding(.top, insets.top)
                               .padding(.leading, insets.left)
                               .padding(.trailing, insets.right)
                               .frame(width: geometry.size.width, height: geometry.size.height)
                               .background(style.colors.background)
                       },
                       onEdge: crossChapter, onCenterTap: onToggleChrome)
            // The turn style is fixed when a page view controller is made.
            .id(style.pageTurn)
            .task(id: LayoutKey(revision: model.revision, style: style, size: layoutSize)) {
                guard layoutSize != .zero else { return }
                await relayout(size: layoutSize)
            }
            .onChange(of: current) { _, index in report(index) }
            .onChange(of: pagePosition, initial: true) { _, position in model.pagePosition = position }
            .onChange(of: model.target) { _, _ in applyTarget() }
            .onChange(of: turnRequest) { _, request in
                if let request { turn(forward: request.forward) }
            }
        }
        .background(NovelWindowProbe { cutout = $0 })
        .onDisappear { layoutGate.cancel() }
        // Pages fill the screen and the chrome floats over them, as on Android. Text only keeps clear of the
        // sensor housing and status bar, which the chrome does not change, so toggling it never reflows the chapter;
        // the home indicator is no cutout and the footer may sit over its area.
        .ignoresSafeArea()
    }

    private var pagePosition: String? {
        guard laidOutRevision == model.revision, let current, pages.indices.contains(current) else { return nil }
        return "\(current + 1) / \(pages.count)"
    }

    /// A page turn from the keyboard or an assistive action; false when there is no page to turn to.
    @discardableResult
    private func turn(forward: Bool) -> Bool {
        guard !model.isLoading, laidOutRevision == model.revision, !pages.isEmpty else { return false }
        let next = (current ?? 0) + (forward ? 1 : -1)
        guard pages.indices.contains(next) else {
            guard (forward ? model.next : model.previous) != nil else { return false }
            crossChapter(forward: forward)
            return true
        }
        current = next
        guard UIAccessibility.isVoiceOverRunning else { return true }
        // Moves VoiceOver to the new page without interrupting it with a separate announcement.
        let position = "\(next + 1) / \(pages.count)"
        DispatchQueue.main.async { UIAccessibility.post(notification: .pageScrolled, argument: position) }
        return true
    }

    /// VoiceOver's three-finger swipe and rotor actions on a picture page; text pages handle them in UIKit.
    private func accessiblePage(_ view: some View) -> some View {
        view
            .accessibilityAddTraits(.causesPageTurn)
            .accessibilityScrollAction { edge in turn(forward: edge == .trailing || edge == .bottom) }
            .accessibilityAction(named: Text("下一页")) { turn(forward: true) }
            .accessibilityAction(named: Text("上一页")) { turn(forward: false) }
    }

    @ViewBuilder
    private func page(_ page: NovelLaidOutPage, index: Int, content: CGSize) -> some View {
        VStack(spacing: 0) {
            Group {
                if let text = page.text {
                    // No SwiftUI accessibility modifiers here: they would hide the UIKit reading content.
                    NovelReadingPage(page: NovelPageText(text: text, markings: model) { range, withNote in
                        mark(page, range: range, withNote: withNote)
                    }, identifier: index == 0 ? "novel.firstParagraph" : "novel.page") { turn(forward: $0) }
                        .frame(width: content.width, height: content.height, alignment: .topLeading)
                } else if let address = page.imageUrl, let url = URL(string: address) {
                    accessiblePage(HeaderImage(url: model.localImages[url.absoluteString] ?? url,
                                               headers: model.text?.headers(imageUrl: url.absoluteString) ?? [:])
                        .frame(width: content.width, height: content.height)
                        .accessibilityElement()
                        .accessibilityLabel(Text(verbatim: "\(index + 1) / \(pages.count)"))
                        .accessibilityAddTraits(.isImage))
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.top, style.marginVertical)
        .padding(.bottom, style.marginVertical + footerHeight)
        .overlay(alignment: .bottom) {
            // The lower margin is the gap above the footer, just as the upper margin starts below the cutout.
            HStack {
                Text(model.displayTitle).lineLimit(1)
                Spacer()
                // The progress stays whole at large text sizes; the title gives way, and the pages left are
                // dropped only when they cannot fit beside the page number.
                let position = Text("\(index + 1) / \(pages.count)").monospacedDigit().lineLimit(1).fixedSize()
                let remaining = pages.count - index - 1
                if remaining > 0 {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) {
                            Text("本章还剩 \(remaining) 页").lineLimit(1).fixedSize()
                            position
                        }
                        position
                    }
                    .layoutPriority(1)
                } else {
                    position
                }
            }
            .font(.caption2)
            .foregroundStyle(style.colors.secondaryText)
            .frame(width: content.width, height: footerHeight, alignment: .top)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("novel.footer")
        }
    }

    /// Highlights a selection on [page], opening the note editor when [withNote]; [range] is in the page's text.
    private func mark(_ page: NovelLaidOutPage, range: NSRange, withNote: Bool) {
        guard let source = model.pages(indent: style.indent, spacing: style.paragraphSpacing, bookStyles: style.bookStyles)
        else { return }
        let segment = Int32(page.segment)
        let start = source.sourceOffset(segment: segment, offset: Int32(page.textStart + range.location))
        let end = source.sourceOffset(segment: segment, offset: Int32(page.textStart + range.location + range.length))
        Task { await model.addMarking(start: Int(start), end: Int(end), withNote: withNote) }
    }

    private func relayout(size: CGSize) async {
        let request = layoutGate.begin()
        var completed = false
        defer { layoutGate.finish(completed: completed) }
        // Coalesce bursts from the font-size slider, window resizing and rotation before building any segments.
        do { try await Task.sleep(for: .milliseconds(35)) } catch { return }
        guard !Task.isCancelled, layoutGate.isCurrent(request) else { return }
        let revision = model.revision
        guard let source = model.pages(indent: style.indent, spacing: style.paragraphSpacing, bookStyles: style.bookStyles)
        else {
            if layoutGate.isCurrent(request) { pages = []; laidOutRevision = -1 }
            return
        }
        // Keep the position being read in view across a new font size or window size.
        let kept = anchor ?? current.flatMap { pages.indices.contains($0) ? pages[$0] : nil }
            .map { NovelPageAnchor(segment: $0.segment, offset: $0.start) }
        var segments: [NovelLayoutSegment] = []
        segments.reserveCapacity(Int(source.count))
        for index in 0..<Int(source.count) {
            guard !Task.isCancelled, layoutGate.isCurrent(request) else { return }
            let segment = Int32(index)
            segments.append(NovelLayoutSegment(text: source.text(segment: segment), imageUrl: source.imageUrl(segment: segment),
                                               runs: source.styles(segment: segment).map(NovelRun.init),
                                               lines: source.paragraphs(segment: segment).map(NovelLineLayout.init),
                                               highlights: model.decorated(source.highlights(segment: segment, ranges: model.markingRanges))))
            if index % 32 == 31 { await Task.yield() }
        }
        guard !Task.isCancelled, layoutGate.isCurrent(request) else { return }
        let style = style
        let work = Task.detached(priority: .userInitiated) {
            try NovelPaginator.layout(segments: segments, style: style, size: size)
        }
        guard layoutGate.install(work, token: request) else { return }
        let laidOut: [NovelLaidOutPage]
        do {
            laidOut = try await withTaskCancellationHandler {
                try await work.value
            } onCancel: {
                work.cancel()
            }
        } catch {
            layoutGate.clear(request)
            return
        }
        layoutGate.clear(request)
        guard !Task.isCancelled, layoutGate.isCurrent(request), revision == model.revision else { return }
        let sameChapter = laidOutRevision == revision
        pages = laidOut
        layoutVersion += 1
        laidOutRevision = revision
        if appliedTarget != model.target.id {
            applyTarget()
        } else if sameChapter, let kept {
            anchor = kept
            current = pageIndex(segment: kept.segment, offset: kept.offset)
        }
        completed = true
    }

    private func applyTarget() {
        guard !pages.isEmpty, laidOutRevision == model.revision,
              let source = model.pages(indent: style.indent, spacing: style.paragraphSpacing, bookStyles: style.bookStyles)
        else { return }
        let target = model.target
        appliedTarget = target.id
        anchor = nil
        if target.atEnd {
            current = pages.count - 1
            return
        }
        let position = source.position(scroll: target.scroll, index: Int32(target.block))
        current = pageIndex(segment: Int(position.segment), offset: Int(position.offset))
    }

    /// The page of [segment] holding [offset].
    private func pageIndex(segment: Int, offset: Int) -> Int {
        var found: Int?
        for (index, page) in pages.enumerated() {
            if page.segment < segment || (page.segment == segment && page.start <= offset) { found = index }
            else { break }
        }
        return found ?? 0
    }

    private func report(_ index: Int?) {
        guard let index, pages.indices.contains(index),
              let source = model.pages(indent: style.indent, spacing: style.paragraphSpacing, bookStyles: style.bookStyles)
        else { return }
        let page = pages[index]
        // A reflow showing the same position again is no page turn: history and bookmarks stay where they are.
        if let anchor, anchor.isOn(segment: page.segment, start: page.start, end: page.end) { return }
        anchor = NovelPageAnchor(segment: page.segment, offset: page.start)
        let segment = Int32(page.segment)
        model.showPage(block: Int(source.block(segment: segment, offset: Int32(page.start))),
                       scroll: source.scroll(segment: segment, offset: Int32(page.start)))
    }

    /// A tap past the first or last page opens the neighbouring chapter.
    private func crossChapter(forward: Bool) {
        if forward, let next = model.next { Task { await model.move(to: next) } }
        else if !forward, let previous = model.previous { Task { await model.move(to: previous, atEnd: true) } }
    }
}

/// Pages in a `UIPageViewController`: sliding pages, or the system page curl for Android's simulation turn.
/// Taps on the outer thirds turn the page (animated, so they curl too), the middle third toggles the chrome; a tap
/// while text is selected only clears the selection. Page text stays selectable by a long press.
struct NovelPager<Page: View>: UIViewControllerRepresentable {
    let count: Int
    @Binding var current: Int?
    let curl: Bool
    let version: Int
    let background: UIColor
    let page: (Int) -> Page
    let onEdge: (_ forward: Bool) -> Void
    let onCenterTap: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIPageViewController {
        let controller = UIPageViewController(
            transitionStyle: curl ? .pageCurl : .scroll, navigationOrientation: .horizontal,
            options: curl ? [.spineLocation: UIPageViewController.SpineLocation.min.rawValue] : [.interPageSpacing: 0])
        controller.dataSource = context.coordinator
        controller.delegate = context.coordinator
        controller.view.backgroundColor = background
        // SwiftUI's scroll-edge environment does not configure the pager's UIKit scroll view.
        for scrollView in controller.view.subviews.compactMap({ $0 as? UIScrollView }) {
            scrollView.topEdgeEffect.style = .soft
        }
        // The curl's own edge taps would race ours; turning by tap is ours alone.
        controller.gestureRecognizers.filter { $0 is UITapGestureRecognizer }.forEach { $0.isEnabled = false }
        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped(_:)))
        tap.delegate = context.coordinator
        controller.view.addGestureRecognizer(tap)
        context.coordinator.controller = controller
        return controller
    }

    func updateUIViewController(_ controller: UIPageViewController, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        controller.view.backgroundColor = background
        guard count > 0 else { return }
        let target = min(max(0, current ?? 0), count - 1)
        if coordinator.version != version || coordinator.shownIndex != target {
            let direction: UIPageViewController.NavigationDirection =
                coordinator.version == version && target < (coordinator.shownIndex ?? 0) ? .reverse : .forward
            coordinator.version = version
            coordinator.show(target, direction: direction, animated: false)
        } else {
            coordinator.refreshShown()
        }
    }

    final class Coordinator: NSObject, UIPageViewControllerDataSource, UIPageViewControllerDelegate,
        UIGestureRecognizerDelegate {
        var parent: NovelPager
        weak var controller: UIPageViewController?
        var version = -1

        init(_ parent: NovelPager) { self.parent = parent }

        final class PageHost: UIHostingController<AnyView> {
            let index: Int
            init(index: Int, view: AnyView, background: UIColor) {
                self.index = index
                super.init(rootView: view)
                safeAreaRegions = []
                self.view.backgroundColor = background
            }
            @MainActor required dynamic init?(coder: NSCoder) { fatalError("init(coder:) is not used") }
        }

        var shownIndex: Int? { (controller?.viewControllers?.first as? PageHost)?.index }

        func host(_ index: Int) -> PageHost? {
            guard (0..<parent.count).contains(index) else { return nil }
            return PageHost(index: index, view: AnyView(parent.page(index)), background: parent.background)
        }

        func show(_ index: Int, direction: UIPageViewController.NavigationDirection, animated: Bool,
                  completion: (() -> Void)? = nil) {
            guard let controller, let page = host(index) else { return }
            controller.setViewControllers([page], direction: direction, animated: animated) { _ in completion?() }
        }

        /// New settings or a new chapter title reach the page on screen without rebuilding it.
        func refreshShown() {
            guard let page = controller?.viewControllers?.first as? PageHost,
                  (0..<parent.count).contains(page.index) else { return }
            page.rootView = AnyView(parent.page(page.index))
            page.view.backgroundColor = parent.background
        }

        func pageViewController(_ pageViewController: UIPageViewController,
                                viewControllerBefore viewController: UIViewController) -> UIViewController? {
            (viewController as? PageHost).flatMap { host($0.index - 1) }
        }

        func pageViewController(_ pageViewController: UIPageViewController,
                                viewControllerAfter viewController: UIViewController) -> UIViewController? {
            (viewController as? PageHost).flatMap { host($0.index + 1) }
        }

        func pageViewController(_ pageViewController: UIPageViewController, didFinishAnimating finished: Bool,
                                previousViewControllers: [UIViewController], transitionCompleted completed: Bool) {
            if completed, let index = shownIndex { parent.current = index }
        }

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let view = gesture.view else { return }
            // The page text opens the menu of a tapped highlight itself.
            if NovelTextView.highlight(at: gesture.location(in: view), in: view) { return }
            if let selected = Self.selectedText(in: view) {
                selected.selectedTextRange = nil
                return
            }
            let x = gesture.location(in: view).x
            let width = view.bounds.width
            let index = shownIndex ?? 0
            if x < width / 3 {
                if index > 0 { turn(to: index - 1, direction: .reverse) } else { parent.onEdge(false) }
            } else if x > width * 2 / 3 {
                if index + 1 < parent.count { turn(to: index + 1, direction: .forward) } else { parent.onEdge(true) }
            } else {
                parent.onCenterTap()
            }
        }

        /// The binding moves first: SwiftUI updates during the animation then see the page already shown.
        private func turn(to index: Int, direction: UIPageViewController.NavigationDirection) {
            parent.current = index
            show(index, direction: direction, animated: true)
        }

        /// A page text view holding a selection, if any.
        private static func selectedText(in view: UIView) -> UITextView? {
            if let text = view as? UITextView, text.selectedRange.length > 0 { return text }
            for child in view.subviews { if let found = selectedText(in: child) { return found } }
            return nil
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                               shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
    }
}

/// Page text drawn by TextKit 2 with the attributes it was measured with, so every line the paginator counted fits.
/// It is selectable; links are not followed. A selection's menu offers highlighting it (or highlighting it with a
/// note); tapping a saved highlight selects it and offers its color, shape, note and removal, as Apple Books does.
/// [fitsWidth] sizes the view to its text at the proposed width (the scrolling reader's lines).
struct NovelPageText: UIViewRepresentable {
    let text: NSAttributedString
    var fitsWidth = false
    /// The reader holding the highlights; nil for text that takes none.
    var markings: NovelReaderModel? = nil
    /// Highlights the selected range, with a note when the flag is set.
    var onMark: ((NSRange, Bool) -> Void)? = nil

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UITextViewDelegate, NSTextLayoutManagerDelegate, UIEditMenuInteractionDelegate,
        UIGestureRecognizerDelegate {
        var parent: NovelPageText
        weak var textView: NovelTextView?
        /// The highlight whose menu the tap opened.
        private var menuMarking: (id: Int64, range: NSRange)?
        init(_ parent: NovelPageText) { self.parent = parent }

        func textView(_ textView: UITextView, editMenuForTextIn range: NSRange,
                      suggestedActions: [UIMenuElement]) -> UIMenu? {
            guard range.length > 0 else { return nil }
            if let id = Self.marking(exactly: range, in: textView.attributedText) {
                return markingMenu(id, suggested: suggestedActions)
            }
            guard let onMark = parent.onMark else { return nil }
            let clear = { [weak textView] in textView?.selectedRange = NSRange(location: range.location, length: 0) }
            let mark = UIAction(title: String(localized: "划线"), image: UIImage(systemName: "highlighter")) { _ in
                onMark(range, false)
                clear()
            }
            let note = UIAction(title: String(localized: "批注"), image: UIImage(systemName: "square.and.pencil")) { _ in
                onMark(range, true)
                clear()
            }
            return UIMenu(children: [mark, note] + suggestedActions)
        }

        /// The highlight covering exactly [range], if any.
        private static func marking(exactly range: NSRange, in text: NSAttributedString) -> Int64? {
            guard range.location < text.length else { return nil }
            var effective = NSRange()
            let value = text.attribute(.novelMarking, at: range.location, longestEffectiveRange: &effective,
                                       in: NSRange(location: 0, length: text.length)) as? NSNumber
            return effective == range ? value?.int64Value : nil
        }

        /// Color and shape submenus, the note and removal, then the system's own actions. The edit menu shows every
        /// entry as text, so the five colors live in a submenu instead of filling its first page.
        private func markingMenu(_ id: Int64, suggested: [UIMenuElement]) -> UIMenu? {
            guard let model = parent.markings, let marking = model.marking(id) else { return nil }
            let color = NovelMarkingColor.of(marking.color)
            let line = NovelMarkingLine.of(marking.style)
            let colors = UIMenu(title: String(localized: "颜色"), image: color.swatch(selected: false),
                                children: NovelMarkingColor.allCases.map { option in
                UIAction(title: option.title, image: option.swatch(selected: false),
                         state: option == color ? .on : .off) { [weak self] _ in
                    self?.dismissSelection()
                    Task { await model.restyleMarking(id, color: option, line: line) }
                }
            })
            let shapes = UIMenu(title: String(localized: "样式"), image: UIImage(systemName: line.systemImage),
                                children: NovelMarkingLine.allCases.map { option in
                UIAction(title: option.title, image: UIImage(systemName: option.systemImage),
                         state: option == line ? .on : .off) { [weak self] _ in
                    self?.dismissSelection()
                    Task { await model.restyleMarking(id, color: color, line: option) }
                }
            })
            let hasNote = !(marking.note ?? "").isEmpty
            let note = UIAction(title: hasNote ? String(localized: "编辑批注") : String(localized: "添加批注"),
                                image: UIImage(systemName: hasNote ? "text.bubble" : "square.and.pencil")) { [weak self] _ in
                self?.dismissSelection()
                model.editingMarking = marking
            }
            let delete = UIAction(title: String(localized: "删除划线"), image: UIImage(systemName: "trash"),
                                  attributes: .destructive) { [weak self] _ in
                self?.dismissSelection()
                Task { await model.deleteMarking(id) }
            }
            return UIMenu(children: [colors, shapes, note, delete] + suggested)
        }

        private func dismissSelection() {
            guard let textView else { return }
            textView.selectedRange = NSRange(location: textView.selectedRange.location, length: 0)
        }

        // MARK: Tapping a highlight

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let textView, gesture.state == .ended else { return }
            let point = gesture.location(in: textView)
            guard parent.markings != nil, let (id, range) = textView.highlight(at: point) else { return }
            NovelTextView.lastHighlightTap = Date()
            menuMarking = (id, range)
            if !textView.isFirstResponder { textView.becomeFirstResponder() }
            textView.selectedRange = range
            textView.menuInteraction.presentEditMenu(with: UIEditMenuConfiguration(identifier: nil, sourcePoint: point))
        }

        /// The highlight tap only begins on a highlight, so other taps stay the pager's and the reader's.
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard parent.markings != nil, let textView else { return false }
            return textView.highlight(at: gestureRecognizer.location(in: textView)) != nil
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                               shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }

        func editMenuInteraction(_ interaction: UIEditMenuInteraction, menuFor configuration: UIEditMenuConfiguration,
                                 suggestedActions: [UIMenuElement]) -> UIMenu? {
            guard let textView, let (id, range) = menuMarking else { return nil }
            let copy = UIAction(title: String(localized: "拷贝"), image: UIImage(systemName: "doc.on.doc")) { [weak self] _ in
                UIPasteboard.general.string = (textView.attributedText.string as NSString).substring(with: range)
                self?.dismissSelection()
            }
            let share = UIAction(title: String(localized: "共享…"), image: UIImage(systemName: "square.and.arrow.up")) { _ in
                textView.share(range: range)
            }
            return markingMenu(id, suggested: [UIMenu(options: .displayInline, children: [copy, share])])
        }

        func editMenuInteraction(_ interaction: UIEditMenuInteraction,
                                 targetRectFor configuration: UIEditMenuConfiguration) -> CGRect {
            guard let textView, let (_, range) = menuMarking else { return .null }
            return textView.rect(of: range)
        }

        func editMenuInteraction(_ interaction: UIEditMenuInteraction, willDismissMenuFor configuration: UIEditMenuConfiguration,
                                 animator: any UIEditMenuInteractionAnimating) {
            menuMarking = nil
        }

        // MARK: Wavy lines

        func textLayoutManager(_ textLayoutManager: NSTextLayoutManager, textLayoutFragmentFor location: any NSTextLocation,
                               in textElement: NSTextElement) -> NSTextLayoutFragment {
            NovelMarkingLayoutFragment(textElement: textElement, range: textElement.elementRange)
        }
    }

    func makeUIView(context: Context) -> NovelTextView { Self.textView(context.coordinator) }

    static func textView(_ coordinator: Coordinator) -> NovelTextView {
        let view = NovelTextView(usingTextLayoutManager: true)
        view.delegate = coordinator
        view.textLayoutManager?.delegate = coordinator
        view.isEditable = false
        // Long press selects text for the system menu (copy, look up, translate, share); taps reach the pager.
        view.isSelectable = true
        view.isScrollEnabled = false
        // The page/outer scroll view owns the navigation edge. A non-scrolling text view must not draw a
        // second edge backdrop at its own rectangular bounds as pages move under the navigation bar.
        view.contentInsetAdjustmentBehavior = .never
        view.topEdgeEffect.isHidden = true
        view.bottomEdgeEffect.isHidden = true
        view.leftEdgeEffect.isHidden = true
        view.rightEdgeEffect.isHidden = true
        view.backgroundColor = .clear
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        let tap = UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.tapped(_:)))
        tap.delegate = coordinator
        view.addGestureRecognizer(tap)
        view.menuInteraction = UIEditMenuInteraction(delegate: coordinator)
        view.addInteraction(view.menuInteraction)
        coordinator.textView = view
        return view
    }

    func updateUIView(_ view: NovelTextView, context: Context) {
        context.coordinator.parent = self
        if view.attributedText != text { view.attributedText = text }
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: NovelTextView, context: Context) -> CGSize? {
        guard fitsWidth else { return CGSize(width: proposal.width ?? 0, height: proposal.height ?? 0) }
        let width = proposal.width ?? uiView.window?.windowScene?.screen.bounds.width ?? 320
        if uiView.attributedText != text { uiView.attributedText = text }
        let height = uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        return CGSize(width: width, height: ceil(height))
    }
}

/// A page of the paged reader: the selectable text view inside the element assistive technologies read.
private struct NovelReadingPage: UIViewRepresentable {
    let page: NovelPageText
    let identifier: String
    let onTurn: (_ forward: Bool) -> Bool

    func makeCoordinator() -> NovelPageText.Coordinator { page.makeCoordinator() }

    func makeUIView(context: Context) -> NovelReadingPageView {
        NovelReadingPageView(textView: NovelPageText.textView(context.coordinator))
    }

    func updateUIView(_ view: NovelReadingPageView, context: Context) {
        context.coordinator.parent = page
        if view.textView.attributedText != page.text { view.textView.attributedText = page.text }
        view.accessibilityIdentifier = identifier
        view.onTurn = onTurn
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: NovelReadingPageView, context: Context) -> CGSize? {
        CGSize(width: proposal.width ?? 0, height: proposal.height ?? 0)
    }
}

/// One accessibility element for the whole page, read line by line. VoiceOver turns the page when it finishes
/// reading. The text view stays an ordinary child, so touch selection and highlights work as elsewhere.
private final class NovelReadingPageView: UIView, UIAccessibilityReadingContent {
    let textView: NovelTextView
    var onTurn: ((_ forward: Bool) -> Bool)?

    init(textView: NovelTextView) {
        self.textView = textView
        super.init(frame: .zero)
        textView.frame = bounds
        textView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(textView)
        isAccessibilityElement = true
        accessibilityTraits = [.staticText, .causesPageTurn]
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    /// VoiceOver takes the text from the reading content below; a label as well would speak the page twice. The
    /// label remains for UI tests and other clients.
    override var accessibilityLabel: String? {
        get { UIAccessibility.isVoiceOverRunning ? nil : textView.text }
        set {}
    }

    override func accessibilityScroll(_ direction: UIAccessibilityScrollDirection) -> Bool {
        switch direction {
        case .next, .left, .up: onTurn?(true) ?? false
        case .previous, .right, .down: onTurn?(false) ?? false
        @unknown default: false
        }
    }

    override var accessibilityCustomActions: [UIAccessibilityCustomAction]? {
        get {
            [(String(localized: "下一页"), true), (String(localized: "上一页"), false)].map { name, forward in
                UIAccessibilityCustomAction(name: name) { [weak self] _ in self?.onTurn?(forward) ?? false }
            }
        }
        set {}
    }

    /// The visible lines and their boxes in the text view; the blank lines between paragraphs are left out.
    private func lines() -> [(text: String, rect: CGRect)] {
        guard let layout = textView.textLayoutManager else { return [] }
        var lines: [(text: String, rect: CGRect)] = []
        layout.enumerateTextLayoutFragments(from: layout.documentRange.location, options: [.ensuresLayout]) { fragment in
            let origin = fragment.layoutFragmentFrame.origin
            for line in fragment.textLineFragments {
                let text = line.attributedString.attributedSubstring(from: line.characterRange).string
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if !text.isEmpty { lines.append((text, line.typographicBounds.offsetBy(dx: origin.x, dy: origin.y))) }
            }
            return true
        }
        return lines
    }

    func accessibilityLineNumber(for point: CGPoint) -> Int {
        guard let screen = window?.screen else { return NSNotFound }
        let local = textView.convert(point, from: screen.coordinateSpace)
        let lines = lines()
        if let hit = lines.firstIndex(where: { local.y >= $0.rect.minY && local.y < $0.rect.maxY }) { return hit }
        // A touch in the line or paragraph spacing reads the nearest line.
        guard textView.bounds.contains(local) else { return NSNotFound }
        func distance(_ index: Int) -> CGFloat {
            max(lines[index].rect.minY - local.y, local.y - lines[index].rect.maxY, 0)
        }
        return lines.indices.min { distance($0) < distance($1) } ?? NSNotFound
    }

    func accessibilityContent(forLineNumber lineNumber: Int) -> String? {
        let lines = lines()
        return lines.indices.contains(lineNumber) ? lines[lineNumber].text : nil
    }

    func accessibilityFrame(forLineNumber lineNumber: Int) -> CGRect {
        let lines = lines()
        guard lines.indices.contains(lineNumber) else { return .zero }
        return UIAccessibility.convertToScreenCoordinates(lines[lineNumber].rect, in: textView)
    }

    func accessibilityPageContent() -> String? { textView.text }
}

/// The reader's text view: finds the saved highlight under a point and presents its menu.
final class NovelTextView: UITextView {
    var menuInteraction: UIEditMenuInteraction!

    /// When a tap last opened a highlight's menu; the scrolling reader then leaves its controls alone.
    static var lastHighlightTap: Date?

    static var tappedHighlightRecently: Bool {
        lastHighlightTap.map { Date().timeIntervalSince($0) < 0.4 } ?? false
    }

    /// The highlight (id and range) drawn under [point], if any.
    func highlight(at point: CGPoint) -> (Int64, NSRange)? {
        let length = attributedText.length
        guard length > 0, let position = closestPosition(to: point) else { return nil }
        // The closest caret position lies between two characters, and snaps to the text even from far past it: the
        // tap must be on the glyphs of one of them.
        let caret = offset(from: beginningOfDocument, to: position)
        guard let index = [caret, caret - 1].first(where: { index in
            index >= 0 && index < length &&
                rect(of: NSRange(location: index, length: 1)).insetBy(dx: -3, dy: -3).contains(point)
        }) else { return nil }
        var effective = NSRange()
        guard let id = attributedText.attribute(.novelMarking, at: index, longestEffectiveRange: &effective,
                                                in: NSRange(location: 0, length: attributedText.length)) as? NSNumber
        else { return nil }
        return (id.int64Value, effective)
    }

    /// Whether a tap at [point] in [container] lands on a highlight of a reader text view inside it.
    static func highlight(at point: CGPoint, in container: UIView) -> Bool {
        var view = container.hitTest(point, with: nil)
        while let current = view, current !== container {
            if let text = current as? NovelTextView {
                return text.highlight(at: container.convert(point, to: text)) != nil
            }
            view = current.superview
        }
        return false
    }

    /// The bounding box of [range]'s glyphs.
    func rect(of range: NSRange) -> CGRect {
        guard let start = position(from: beginningOfDocument, offset: range.location),
              let end = position(from: start, offset: range.length),
              let textRange = textRange(from: start, to: end) else { return .null }
        return selectionRects(for: textRange).map(\.rect).filter { !$0.isEmpty }.reduce(CGRect.null) { $0.union($1) }
    }

    func share(range: NSRange) {
        let text = (attributedText.string as NSString).substring(with: range)
        let controller = UIActivityViewController(activityItems: [text], applicationActivities: nil)
        controller.popoverPresentationController?.sourceView = self
        controller.popoverPresentationController?.sourceRect = rect(of: range)
        var presenter = window?.rootViewController
        while let next = presenter?.presentedViewController { presenter = next }
        presenter?.present(controller, animated: true)
    }
}

// MARK: - Settings

/// The color and shape of new highlights (Android's marking palette); a highlight's own menu changes it later.
struct NovelMarkingSettingsSection: View {
    @AppStorage(NovelMarkingDefaults.colorKey) private var color = NovelMarkingColor.yellow.rawValue
    @AppStorage(NovelMarkingDefaults.lineKey) private var line = NovelMarkingLine.underline.rawValue

    var body: some View {
        Section {
            HStack(spacing: 0) {
                ForEach(NovelMarkingColor.allCases) { option in
                    Button { color = option.rawValue } label: {
                        Circle().fill(Color(uiColor: option.line))
                            .frame(width: 28, height: 28)
                            .overlay {
                                if color == option.rawValue {
                                    Image(systemName: "checkmark").font(.caption.weight(.bold)).foregroundStyle(.white)
                                }
                            }
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(option.title)
                    .accessibilityAddTraits(color == option.rawValue ? .isSelected : [])
                    .accessibilityIdentifier("novel.settings.markingColor.\(option.rawValue)")
                }
            }
            Picker("样式", selection: $line) {
                ForEach(NovelMarkingLine.allCases) { option in
                    Label(option.title, systemImage: option.systemImage).tag(option.rawValue)
                }
            }
            .accessibilityIdentifier("novel.settings.markingLine")
            NovelPageText(text: sample, fitsWidth: true)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("示例文字")
                .accessibilityIdentifier("novel.settings.markingPreview")
        } header: {
            Text("划线")
        } footer: {
            Text("长按选中文字后选择“划线”。轻点已有划线可选中它，并修改颜色、样式、批注或删除。")
        }
    }

    /// A sample of the chosen highlight, drawn as the reader draws it.
    private var sample: NSAttributedString {
        let paragraph = NSMutableParagraphStyle()
        paragraph.lineHeightMultiple = 1.5
        let text = NSMutableAttributedString(string: String(localized: "示例文字"), attributes: [
            .font: UIFont.preferredFont(forTextStyle: .body), .foregroundColor: UIColor.label, .paragraphStyle: paragraph,
        ])
        text.addNovelHighlights([NovelHighlight(id: 0, start: 0, end: text.length,
                                                color: NovelMarkingColor(rawValue: color) ?? .yellow,
                                                line: NovelMarkingLine(rawValue: line) ?? .underline)])
        return text
    }
}

/// The Android reader's typography and theme settings, stored per device.
struct NovelReaderSettingsSheet: View {
    @Environment(LibraryModel.self) private var library
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @AppStorage(NovelStyle.Key.mode) private var mode = NovelStyle.Default.mode
    @AppStorage(NovelStyle.Key.theme) private var theme = NovelStyle.Default.theme
    @AppStorage(NovelStyle.Key.font) private var font = NovelStyle.Default.font
    @AppStorage(NovelStyle.Key.fontSize) private var fontSize = NovelStyle.Default.fontSize
    @AppStorage(NovelStyle.Key.lineSpacing) private var lineSpacing = NovelStyle.Default.lineSpacing
    @AppStorage(NovelStyle.Key.paragraphSpacing) private var paragraphSpacing = 0
    @AppStorage(NovelStyle.Key.indent) private var indent = true
    @AppStorage(NovelStyle.Key.marginHorizontal) private var marginHorizontal = NovelStyle.Default.margin
    @AppStorage(NovelStyle.Key.marginVertical) private var marginVertical = NovelStyle.Default.margin
    @AppStorage(NovelStyle.Key.bookStyles) private var bookStyles = true
    @AppStorage(NovelStyle.Key.pageTurn) private var pageTurn = "SLIDE"
    @AppStorage(NovelStyle.Key.followSystemSize) private var followSystemSize = false

    private let limits = IosNovelStyle.shared
    private static let themeNames = ["PAPER": String(localized: "纸张"), "SEPIA": String(localized: "旧书"), "MOSS": String(localized: "苔绿"), "SLATE": String(localized: "石板")]

    var body: some View {
        NavigationStack {
            Form {
                Section("阅读模式") {
                    Picker("模式", selection: $mode) {
                        Text("分页").tag("PAGED")
                        Text("滚动").tag("SCROLL")
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("novel.settings.mode")
                    if mode == "PAGED" {
                        Picker("翻页效果", selection: $pageTurn) {
                            Text("滑动").tag("SLIDE")
                            Text("仿真").tag("SIMULATION")
                        }
                        .accessibilityIdentifier("novel.settings.pageTurn")
                    }
                }
                Section("主题") {
                    HStack(spacing: 12) {
                        ForEach(limits.themes, id: \.self) { name in
                            let colors = NovelColors(theme: name, dark: colorScheme == .dark)
                            Button { theme = name } label: {
                                VStack(spacing: 4) {
                                    Circle().fill(colors.background)
                                        .overlay { Text("文").foregroundStyle(colors.text) }
                                        .overlay { Circle().stroke(theme == name ? Color.accentColor : .secondary.opacity(0.3),
                                                                   lineWidth: theme == name ? 3 : 1) }
                                        .frame(width: 44, height: 44)
                                    Text(Self.themeNames[name] ?? name).font(.caption)
                                }
                            }
                            .buttonStyle(.plain)
                            .frame(maxWidth: .infinity)
                        }
                    }
                }
                Section {
                    Picker("字体", selection: $font) {
                        Text("衬线").tag("SYSTEM_SERIF")
                        Text("无衬线").tag("SYSTEM_SANS")
                        Text("等宽").tag("SYSTEM_MONOSPACE")
                    }
                    slider(String(localized: "字号"), value: $fontSize, range: Double(limits.minFontSize)...Double(limits.maxFontSize),
                           step: Double(limits.fontSizeStep), format: "%.1f")
                        .accessibilityIdentifier("novel.settings.fontSize")
                    Toggle("字号跟随系统", isOn: $followSystemSize)
                        .accessibilityIdentifier("novel.settings.followSystemSize")
                    slider(String(localized: "行距"), value: $lineSpacing, range: Double(limits.minLineSpacing)...Double(limits.maxLineSpacing),
                           step: Double(limits.lineSpacingStep), format: "%.1f")
                    Stepper("段间空行 \(paragraphSpacing)", value: $paragraphSpacing, in: 0...Int(limits.maxParagraphSpacing))
                    Toggle("段首缩进", isOn: $indent)
                    Toggle("书籍排版", isOn: $bookStyles)
                        .accessibilityIdentifier("novel.settings.bookStyles")
                } header: {
                    Text("文字")
                } footer: {
                    Text("书籍排版：使用书籍自带的标题、对齐、粗斜体与注音（EPUB 与带样式的正文）。")
                }
                NovelMarkingSettingsSection()
                if let rules = library.library?.replaceRules {
                    Section {
                        NavigationLink { ReplaceRulesView(rules: rules) } label: {
                            Label("文本替换规则", systemImage: "text.badge.checkmark")
                        }
                        .accessibilityIdentifier("novel.settings.replaceRules")
                    }
                }
                NovelSpeechSettingsSection()
                NovelTranslationSettingsSection()
                Section("边距") {
                    Stepper("左右 \(marginHorizontal)", value: $marginHorizontal,
                            in: Int(limits.minHorizontalMargin)...Int(limits.maxMargin), step: Int(limits.marginStep))
                    Stepper("上下 \(marginVertical)", value: $marginVertical,
                            in: Int(limits.minVerticalMargin)...Int(limits.maxMargin), step: Int(limits.marginStep))
                }
            }
            .navigationTitle("阅读设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }.keyboardShortcut(.cancelAction)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func slider(_ title: String, value: Binding<Double>, range: ClosedRange<Double>, step: Double,
                        format: String) -> some View {
        VStack(alignment: .leading) {
            Text("\(title) \(String(format: format, value.wrappedValue))")
            Slider(value: value, in: range, step: step)
        }
    }
}
