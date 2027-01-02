import AVFoundation
import AVKit
import CryptoKit
import MediaPlayer
import Combine
import KototoroShared
import Observation
import SwiftUI
import UniformTypeIdentifiers

/// Playback time lives outside the model's published state so a 0.5 s tick only invalidates the small views that
/// draw time. Equal samples are ignored, so repeated duration reports never reach SwiftUI.
@MainActor
@Observable
final class VideoPlaybackClock {
    private(set) var position: Double = 0
    private(set) var duration: Double = 0

    func setPosition(_ seconds: Double) {
        guard seconds.isFinite, seconds != position else { return }
        position = seconds
    }

    func setDuration(_ seconds: Double) {
        guard seconds.isFinite, seconds > 0, seconds != duration else { return }
        duration = seconds
    }

    func update(position seconds: Double, duration total: Double?) {
        setPosition(seconds)
        if let total { setDuration(total) }
    }

    func reset() {
        setPosition(0)
        guard duration != 0 else { return }
        duration = 0
    }
}

/// Resolves an episode through the shared runtime for AVPlayerLayer and the app's controls, with system AirPlay
/// and Picture in Picture support. Advances to the next episode of the same line at the end.
@MainActor
final class VideoPlayerModel: ObservableObject {
    private lazy var activity = ReadingActivityRecorder(content: content)

    func finishReadingActivity() async {
        activity.setActive(false)
        await activity.flush()
    }
    @Published private(set) var chapter: IosSourceChapter
    @Published private(set) var player: AVPlayer?
    @Published private(set) var error: String?
    /// The last failure was a browser challenge (Cloudflare): offer the in-app verification flow.
    @Published private(set) var challenge: IosChallenge?
    @Published private(set) var isLoading = false
    let clock = VideoPlaybackClock()
    private let seekSession = VideoSeekSession()
    @Published private(set) var pausedLayerRefresh = 0
    @Published private(set) var pausedSeekFailed = false
    fileprivate var sceneAllowsPausedRecovery = false
    fileprivate var pipAllowsPausedRecovery: @MainActor () -> Bool = { false }
    private let markerKey: String
    @Published private(set) var markers: VideoSkipMarkers
    private var skipSession = VideoSkipSession()
    private var advancing = false
    private static let autoNextKey = "player.autoNext.v1"
    @Published var autoNext: Bool {
        didSet { UserDefaults.standard.set(autoNext, forKey: Self.autoNextKey) }
    }
    /// Read-only forwarding accessors for callers that only need the current value. SwiftUI views observe `clock`
    /// instead, so periodic playhead updates do not invalidate the player hierarchy.
    var position: Double { clock.position }
    var duration: Double { clock.duration }
    /// Every playable stream of the episode (Aniyomi qualities/hosters, CMS single stream); the preferred one first.
    @Published private(set) var streams: [IosSourcePage] = []
    @Published private(set) var streamIndex = 0
    @Published private(set) var isPlaying = false
    @Published private(set) var isBuffering = false
    @Published private(set) var rate: Float = 1
    private let temporaryRate = VideoTemporaryRate()
    @Published private(set) var temporarilyFast = false
    var effectiveRate: Float { temporarilyFast ? 2 : rate }

    @Published var doubleTapSeek = UserDefaults.standard.object(forKey: "player.doubleTapSeek") as? Bool ?? true {
        didSet { UserDefaults.standard.set(doubleTapSeek, forKey: "player.doubleTapSeek") }
    }
    @Published var seekForwardSeconds = VideoSeekIntervals.normalized(UserDefaults.standard.integer(forKey: "player.seekForwardSeconds")) {
        didSet {
            UserDefaults.standard.set(seekForwardSeconds, forKey: "player.seekForwardSeconds")
            updateRemoteSeekIntervals()
        }
    }
    @Published var seekBackwardSeconds = VideoSeekIntervals.normalized(UserDefaults.standard.integer(forKey: "player.seekBackwardSeconds")) {
        didSet {
            UserDefaults.standard.set(seekBackwardSeconds, forKey: "player.seekBackwardSeconds")
            updateRemoteSeekIntervals()
        }
    }

    func beginFastHold() {
        temporarilyFast = temporaryRate.begin(player) || temporaryRate.active
        publishNowPlaying()
    }

    func endFastHold() {
        guard temporarilyFast else { return }
        temporaryRate.end(restoring: rate)
        temporarilyFast = false
        publishNowPlaying()
    }
    /// Audio and subtitle tracks of the current stream (HLS renditions, embedded tracks).
    @Published private(set) var audioOptions: [AVMediaSelectionOption] = []
    @Published private(set) var subtitleOptions: [AVMediaSelectionOption] = []
    @Published private(set) var selectedAudio: AVMediaSelectionOption?
    @Published private(set) var selectedSubtitle: AVMediaSelectionOption?
    private var audioGroup: AVMediaSelectionGroup?
    private var subtitleGroup: AVMediaSelectionGroup?
    /// Side-loaded subtitles of the current stream (Aniyomi `subtitleTracks`). AVPlayer cannot add a subtitle file to
    /// an HLS or progressive asset, so their cues are drawn over the video as [subtitleText].
    @Published private(set) var externalSubtitles: [SubtitleTrack] = []
    @Published private(set) var selectedExternal: Int?
    @Published private(set) var failedExternal: Set<Int> = []
    @Published private(set) var subtitleText: String?
    private var cues: IosSubtitles?
    @Published private(set) var subtitleOffsetMillis: Int64 = 0
    @Published private(set) var currentExternalFile: IosOnlineSubtitleFile?
    @Published private(set) var subtitleNeedsEncoding = false
    private var externalOffsets: [String: Int64] = [:]
    private var currentSubtitleTimingKey: String?
    private var currentSubtitleSessionKey: String?
    private var externalOriginals: [Int: URL] = [:]
    private var externalNames: [Int: String] = [:]
    private var pendingSubtitle: (raw: IosRawSubtitle, lang: String?, index: Int?, context: UUID)?
    private var cueObserver: Any?
    private var subtitleTask: Task<Void, Never>?
    /// Results from a prior episode/stream/player are never allowed to attach to a replacement player.
    @Published private(set) var subtitleContextID = UUID()
    private var onlineSubtitleDirectory: URL?
    /// Playing the copy on disk, not a stream; the viewer is told so the source does not look broken.
    @Published private(set) var isOffline = false
    /// The episode is already downloaded (by this player or from the episode list).
    @Published private(set) var isDownloaded = false
    /// The viewer's last choice, kept across streams and episodes of this session.
    private var subtitlesOff = false
    private var preferredSubtitle: String?
    let runtime: IosSources
    let content: IosSourceContent
    /// Bridge the full episode list once; opening the picker must not repeatedly map Kotlin objects.
    let chapters: [IosSourceChapter]
    let lines: [String?]
    private var request: UUID?
    private var downloadCheckGeneration = 0
    private var streamLeases: VideoSourceLeases?
    private var timeObserver: Any?
    private var observers: [AnyCancellable] = []
    /// Lock screen, Control Center and headphone controls; the custom player does not get them from AVKit.
    private var remoteTargets: [(MPRemoteCommand, Any)] = []
    var library: IosLibrary?
    /// An incognito session (`IncognitoGate`) records no history, progress, statistics or tracker updates.
    var incognito = false
    private var lastSavedAt = 0.0
    fileprivate struct ProgressSnapshot {
        let chapter: IosSourceChapter
        let seconds: Double
        let progress: Int
    }

    fileprivate struct ClosingState {
        fileprivate let snapshot: ProgressSnapshot?
        fileprivate let library: IosLibrary?
        fileprivate let request: UUID?
        fileprivate let player: AVPlayer?
        fileprivate let chapterID: String
    }

    private var playbackGeneration = 0
    private var isClosing = false
    private var latestSaveSequence = 0
    private var persistChain: Task<Void, Never>?

    init(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter) {
        self.runtime = runtime
        self.content = content
        let key = VideoSkipMarkers.key(source: content.sourceName, work: content.id)
        markerKey = key
        markers = VideoSkipMarkers.read(key: key)
        autoNext = UserDefaults.standard.object(forKey: Self.autoNextKey) as? Bool ?? true
        self.chapter = chapter
        let episodes = content.chapters
        chapters = episodes
        var seen = Set<String?>()
        lines = episodes.map(\.line).filter { seen.insert($0).inserted }
    }

    func episodes(on line: String?) -> [IosSourceChapter] { chapters.filter { $0.line == line } }

    var previous: IosSourceChapter? { adjacent(forward: false) }
    var next: IosSourceChapter? { adjacent(forward: true) }

    /// Shared navigation keeps the source/branch rules; episodes additionally stay on the current playback line.
    private func adjacent(forward: Bool) -> IosSourceChapter? {
        var candidate = content.adjacentChapter(chapter: chapter, forward: forward)
        while let current = candidate, current.line != chapter.line {
            candidate = content.adjacentChapter(chapter: current, forward: forward)
        }
        return candidate
    }

    func load() async {
        let request = UUID()
        self.request = request
        isClosing = false
        let selected = chapter
        isLoading = true
        error = nil
        challenge = nil
        defer { if self.request == request { isLoading = false } }
        downloadCheckGeneration += 1
        let downloadCheck = downloadCheckGeneration
        // One background read feeds both the download mark and offline playback; corrupt manifests fall through
        // to the network path below.
        let offline = await VideoDownloads.offlineAsync(content: content, chapter: selected)
        guard !Task.isCancelled, self.request == request else { return }
        // A refresh started while this read was running knows more; keep its answer for the download mark.
        if downloadCheck == downloadCheckGeneration { isDownloaded = offline != nil }
        do {
            // A finished download plays from disk: no source request, no stale hoster, no subtitles to fetch.
            if let offline {
                if position == 0, let saved = try await library?.position(content: content), saved.chapterId == selected.id {
                    clock.setPosition(Double(saved.scroll))
                }
                try Task.checkCancellation()
                guard self.request == request else { return }
                play(offline, from: position)
                return
            }
            let pages = if incognito { try await runtime.pages(chapter: selected) }
                else { try await runtime.readerPages(chapter: selected) }
            let leases = try await VideoSourceLeases.activate(pages: pages, runtime: runtime)
            try Task.checkCancellation()
            guard self.request == request else { return }
            guard !pages.isEmpty else {
                throw NSError(domain: "org.skepsun.kototoro.video", code: 1,
                              userInfo: [NSLocalizedDescriptionKey: String(localized: "此剧集没有可播放的地址")])
            }
            let saved = position == 0 ? try await library?.position(content: content) : nil
            try Task.checkCancellation()
            guard self.request == request else { return }
            // Retire an older player before replacing its lease. A late resolver must never attach after stop().
            let resume = position
            stop(keepStreams: true)
            clock.setPosition(saved?.chapterId == selected.id ? Double(saved?.scroll ?? 0) : resume)
            streamLeases = leases
            streams = pages
            select(stream: 0)
        } catch {
            if !Task.isCancelled, self.request == request {
                self.error = SourceErrorText.describe(error)
                self.challenge = SourceErrorText.challenge(error)
            }
        }
    }

    /// Play the downloaded episode: its own subtitles, and no headers because nothing leaves the device.
    private func play(_ offline: VideoDownloads.Offline, from start: Double) {
        error = nil
        stop(keepStreams: true)
        isOffline = true
        streamLeases = nil
        streams = []
        streamIndex = 0
        externalSubtitles = offline.subtitles
        play(url: offline.url, headers: [:], from: start)
    }

    /// Re-read the download state after a download finishes while the player is open.
    func refreshDownloadState() {
        downloadCheckGeneration += 1
        let generation = downloadCheckGeneration
        let selected = chapter
        Task { @MainActor [weak self] in
            guard let self else { return }
            let offline = await VideoDownloads.offlineAsync(content: self.content, chapter: selected)
            guard self.downloadCheckGeneration == generation, self.chapter.id == selected.id else { return }
            self.isDownloaded = offline != nil
        }
    }

    /// Switches stream and resumes from the current position.
    func select(stream index: Int) {
        guard streams.indices.contains(index) else { return }
        let resume = position
        stop(keepStreams: true)
        streamIndex = index
        guard let url = URL(string: streams[index].url) else {
            error = String(localized: "无效的播放地址")
            return
        }
        error = nil
        externalSubtitles = streams[index].subtitles.map(SubtitleTrack.init)
        play(url: url, headers: streams[index].headers, from: resume)
    }

    func move(to target: IosSourceChapter) async {
        let expectedPlayer = player
        let expectedChapterID = chapter.id
        await persist()
        guard !isClosing, chapter.id == expectedChapterID, player === expectedPlayer else { return }
        stop()
        // The mark belongs to the old episode until the new one has been read.
        if target.id != chapter.id { isDownloaded = false }
        chapter = target
        skipSession = VideoSkipSession()
        advancing = false
        await load()
    }

    func stop(keepStreams: Bool = false) {
        endFastHold()
        subtitleContextID = UUID()
        activity.setActive(false)
        isOffline = false
        Task { await activity.flush() }
        if !keepStreams { request = nil; isLoading = false }
        if let timeObserver, let player { player.removeTimeObserver(timeObserver) }
        timeObserver = nil
        seekSession.reset()
        pausedSeekFailed = false
        clearExternalSubtitle()
        if let directory = onlineSubtitleDirectory {
            try? FileManager.default.removeItem(at: directory)
            onlineSubtitleDirectory = nil
        }
        observers.removeAll()
        player?.pause()
        player?.replaceCurrentItem(with: nil)
        player = nil
        if !keepStreams {
            streams = []
            streamIndex = 0
            streamLeases = nil
        }
        clearNowPlaying()
        clock.reset()
        isPlaying = false
        lastSavedAt = 0
        audioOptions = []; subtitleOptions = []; selectedAudio = nil; selectedSubtitle = nil
        audioGroup = nil; subtitleGroup = nil
        externalSubtitles = []
        externalOffsets = [:]
        externalOriginals = [:]
        externalNames = [:]
        failedExternal = []
    }

    func togglePlay() {
        guard let player else { return }
        endFastHold()
        if player.timeControlStatus == .paused {
            seekSession.playbackWillResume()
            pausedSeekFailed = false
            player.playImmediately(atRate: rate)
        } else { player.pause() }
    }

    func cancelPausedSeekRecovery() {
        seekSession.cancelPausedRecoveryForPresentation()
    }

    func toggleMarker(_ kind: VideoSkipMarkers.Kind) {
        guard !incognito else { return }
        let position = currentPlaybackSeconds(), total = currentDuration()
        guard markers.canToggle(kind, position: position, duration: total) else { return }
        markers.toggle(kind, position: position, duration: total)
        markers.write(key: markerKey)
        // Marking is an editing action, never immediately jump away from this episode.
        if kind == .intro { skipSession.evaluatedOpening = true }
        else { skipSession.evaluatedEnding = true }
    }

    func seek(to seconds: Double) {
        skipSession.evaluatedOpening = true // A deliberate seek beats automatic opening/resume.
        performSeek(to: seconds)
    }

    private func performSeek(to seconds: Double) {
        guard let player, seconds.isFinite else { return }
        let target = max(0, duration > 0 ? min(seconds, duration - 0.5) : seconds)
        pausedSeekFailed = false
        clock.setPosition(target)
        seekSession.seek(player: player, to: target, presentationAllowsRecovery: { [weak self] in
            guard let self else { return false }
            return self.sceneAllowsPausedRecovery && self.pipAllowsPausedRecovery()
        }, refreshPausedLayer: { [weak self, weak player] in
            guard let self, let player, self.player === player, !self.isClosing,
                  player.timeControlStatus == .paused, player.rate == 0 else { return }
            self.pausedLayerRefresh &+= 1
        }, recoveryFailed: { [weak self, weak player] confirmed in
            guard let self, let player, self.player === player, !self.isClosing,
                  player.timeControlStatus == .paused else { return }
            if let confirmed { self.clock.setPosition(confirmed) }
            self.pausedSeekFailed = true
            self.publishNowPlaying()
        }) { [weak self] actual in
            self?.clock.setPosition(actual)
            self?.publishNowPlaying()
        }
        publishNowPlaying()
    }

    func skip(by seconds: Double) { seek(to: position + seconds) }

    func setRate(_ value: Float) {
        rate = value
        if let player, player.timeControlStatus != .paused { player.rate = effectiveRate }
        publishNowPlaying()
    }

    func selectAudio(_ option: AVMediaSelectionOption?) {
        guard let group = audioGroup, let item = player?.currentItem else { return }
        item.select(option, in: group)
        selectedAudio = option
    }

    func selectSubtitle(_ option: AVMediaSelectionOption?) {
        subtitlesOff = option == nil
        clearExternalSubtitle()
        selectedSubtitle = option
        guard let group = subtitleGroup, let item = player?.currentItem else { return }
        item.select(option, in: group)
    }

    func selectExternalSubtitle(_ index: Int) {
        guard externalSubtitles.indices.contains(index) else { return }
        subtitlesOff = false
        if externalSubtitles[index].displayLabel == nil { preferredSubtitle = externalSubtitles[index].lang }
        if let group = subtitleGroup, let item = player?.currentItem { item.select(nil, in: group) }
        selectedSubtitle = nil
        loadExternalSubtitle(index)
    }

    /// Provider files have already been downloaded and validated by the shared service. They are never fetched
    /// through SubtitleFile's source-header network path. Attaching an external overlay does not reload AVPlayer.
    func loadOnlineSubtitle(_ file: IosOnlineSubtitleFile, candidate: IosOnlineSubtitleCandidate, contextID: UUID) throws {
        let lang = candidate.language ?? ""
        let provider = candidate.provider == "OPENSUBTITLES" ? "OpenSubtitles" :
            (candidate.provider == "SUBDL" ? "SubDL" : candidate.provider)
        let label = [SubtitleLanguage.title(lang), provider, candidate.releaseLabel ?? candidate.title]
            .compactMap { $0 }.joined(separator: " · ")
        try attachExternalFile(file, lang: lang, label: label, contextID: contextID)
    }

    /// User-selected local files are read only. Never write to the input URL.
    func importLocalSubtitle(_ url: URL, contextID: UUID) async throws {
        let data = try await Task.detached(priority: .userInitiated) {
            let accessing = url.startAccessingSecurityScopedResource()
            defer { if accessing { url.stopAccessingSecurityScopedResource() } }
            return try SubtitleFile.readBounded(url)
        }.value
        try Task.checkCancellation()
        guard !isClosing, subtitleContextID == contextID, player != nil else { throw CancellationError() }
        guard let raw = IosSubtitleFiles.companion.raw(fileName: url.lastPathComponent, bytes: data) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let result = IosSubtitleFiles.companion.normalize(raw: raw, encoding: nil, languageHint: nil)
        if let file = result.file {
            try attachExternalFile(file, lang: "", label: file.fileName, contextID: contextID)
        } else if result.failure == "ENCODING_REQUIRED" {
            pendingSubtitle = (raw, nil, nil, contextID)
            subtitleNeedsEncoding = true
        } else { throw CocoaError(.fileReadCorruptFile) }
    }

    func cancelSubtitleEncoding() {
        if let pending = pendingSubtitle, let index = pending.index, selectedExternal == index, cues == nil {
            failedExternal.insert(index)
            selectedExternal = nil
        }
        pendingSubtitle = nil
        subtitleNeedsEncoding = false
    }

    func chooseSubtitleEncoding(_ encoding: String) throws {
        guard let pending = pendingSubtitle, pending.context == subtitleContextID, !isClosing else {
            cancelSubtitleEncoding()
            throw CancellationError()
        }
        let result = IosSubtitleFiles.companion.normalize(raw: pending.raw, encoding: encoding, languageHint: pending.lang)
        guard let file = result.file else { throw CocoaError(.fileReadCorruptFile) }
        if let index = pending.index {
            guard selectedExternal == index else { throw CancellationError() }
            try applyExternalFile(file, index: index)
        } else {
            try attachExternalFile(file, lang: "", label: file.fileName, contextID: pending.context)
        }
        pendingSubtitle = nil
        subtitleNeedsEncoding = false
    }

    private func parsedFile(_ file: IosOnlineSubtitleFile) throws -> IosSubtitles {
        let data = file.bytes as Data
        guard !data.isEmpty, data.count <= 8 * 1024 * 1024,
              let text = String(data: data, encoding: .utf8),
              file.cacheKey.range(of: "^[0-9a-f]{64}$", options: .regularExpression) != nil,
              ["srt", "vtt", "ass", "ssa"].contains((file.fileName as NSString).pathExtension.lowercased())
        else { throw CocoaError(.fileReadCorruptFile) }
        let parsed = IosSubtitles.companion.parse(text: text, name: file.fileName)
        guard !parsed.isEmpty else { throw CocoaError(.fileReadCorruptFile) }
        return parsed
    }

    private func attachExternalFile(_ file: IosOnlineSubtitleFile, lang: String, label: String, contextID: UUID) throws {
        guard !isClosing, subtitleContextID == contextID, player != nil else { throw CancellationError() }
        let parsed = try parsedFile(file)
        let ext = (file.fileName as NSString).pathExtension.lowercased()
        let directory: URL
        if let existing = onlineSubtitleDirectory {
            directory = existing
        } else {
            directory = FileManager.default.temporaryDirectory
                .appendingPathComponent("kototoro-online-subtitles-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
            onlineSubtitleDirectory = directory
        }
        // A track's original is immutable. Distinct imports of the same text but different source bytes
        // must not silently overwrite each other's originals.
        let originalData = file.originalBytes as Data
        let existingIndex = externalNames.keys.first { index in
            guard externalSubtitles.indices.contains(index),
                  let path = URL(string: externalSubtitles[index].url),
                  path.lastPathComponent.hasPrefix(file.cacheKey),
                  let original = externalOriginals[index],
                  let previous = try? SubtitleFile.readBounded(original)
            else { return false }
            return previous == originalData
        }
        let count = externalOriginals.count
        guard existingIndex != nil || count < 8 else { throw CocoaError(.fileWriteOutOfSpace) }
        let index: Int
        if let existingIndex {
            index = existingIndex
        } else {
            let name = file.cacheKey + "-" + UUID().uuidString
            let path = directory.appendingPathComponent(name + "." + ext)
            let original = directory.appendingPathComponent(name + ".original")
            do {
                try (file.bytes as Data).write(to: path, options: .withoutOverwriting)
                try originalData.write(to: original, options: .withoutOverwriting)
            } catch {
                try? FileManager.default.removeItem(at: path)
                try? FileManager.default.removeItem(at: original)
                throw error
            }
            index = externalSubtitles.count
            externalSubtitles.append(SubtitleTrack(url: path.absoluteString, lang: lang, headers: [:], displayLabel: label))
            externalOriginals[index] = original
            externalNames[index] = file.fileName
        }
        clearExternalSubtitle()
        subtitlesOff = false
        selectedExternal = index
        selectedSubtitle = nil
        if let group = subtitleGroup, let item = player?.currentItem { item.select(nil, in: group) }
        failedExternal.remove(index)
        installExternalFile(file, parsed: parsed, index: index)
    }

    private func applyExternalFile(_ file: IosOnlineSubtitleFile, index: Int) throws {
        installExternalFile(file, parsed: try parsedFile(file), index: index)
    }

    private func installExternalFile(_ file: IosOnlineSubtitleFile, parsed: IosSubtitles, index: Int) {
        currentExternalFile = file
        cues = parsed
        let sessionKey = "\(index):\(file.cacheKey)"
        currentSubtitleSessionKey = sessionKey
        let timingKey = subtitleTimingKey(file, index: index)
        currentSubtitleTimingKey = timingKey
        let remembered = externalOffsets[sessionKey] ?? timingKey.map(SubtitleOffsetStorage.offset) ?? 0
        subtitleOffsetMillis = parsed.canApplyOffset(offsetMillis: remembered) ? remembered : 0
        refreshSubtitleText()
        observeCues()
    }

    /// Offset applies only to the selected external track in this playback context.
    /// AVPlayer's embedded track timing is not mutable and is deliberately left alone.
    @discardableResult
    func setSubtitleOffset(_ millis: Int64) -> Bool {
        guard selectedExternal != nil, currentExternalFile != nil, let cues, let sessionKey = currentSubtitleSessionKey else { return false }
        let offset = min(600_000, max(-600_000, millis))
        guard cues.canApplyOffset(offsetMillis: offset) else { return false }
        subtitleOffsetMillis = offset
        // Retain zero in this session to avoid reloading a stale disk record on a failed reset write.
        externalOffsets[sessionKey] = offset
        if let timingKey = currentSubtitleTimingKey { SubtitleOffsetStorage.remember(key: timingKey, offset: offset) }
        refreshSubtitleText()
        return true
    }

    private func subtitleTimingKey(_ file: IosOnlineSubtitleFile, index: Int) -> String? {
        guard !incognito, externalSubtitles.indices.contains(index),
              let assetURL = (player?.currentItem?.asset as? AVURLAsset)?.url.absoluteString,
              !assetURL.isEmpty else { return nil }
        let stream = streams.indices.contains(streamIndex) ? streams[streamIndex] : nil
        let rawHash = SHA256.hash(data: file.originalBytes as Data).map { String(format: "%02x", $0) }.joined()
        let track = externalOriginals[index] == nil ? externalSubtitles[index].url : "manual"
        return IosSubtitleOffsets.companion.key(parts: [
            "v1", content.sourceName, content.id, chapter.id,
            stream?.id ?? "offline", stream?.url ?? assetURL, String(streamIndex),
            track, file.cacheKey, rawHash
        ])
    }

    private func refreshSubtitleText() {
        guard let cues, let time = player?.currentTime().seconds, time.isFinite else {
            subtitleText = nil
            return
        }
        subtitleText = cues.textAtOffset(ms: Int64(time * 1000), offsetMillis: subtitleOffsetMillis)
    }

    /// Embedded subtitles the stream already turns on win; otherwise the viewer's last language, then theirs.
    private func selectDefaultExternalSubtitle() {
        guard !subtitlesOff, selectedSubtitle == nil, selectedExternal == nil,
              let index = SubtitleLanguage.preferredIndex(externalSubtitles.map(\.lang), last: preferredSubtitle)
        else { return }
        loadExternalSubtitle(index)
    }

    private func loadExternalSubtitle(_ index: Int) {
        clearExternalSubtitle()
        selectedExternal = index
        failedExternal.remove(index)
        let track = externalSubtitles[index]
        let context = subtitleContextID
        let originalURL = externalOriginals[index]
        let fileName = externalNames[index]
        let streamHeaders = streams.indices.contains(streamIndex) ? streams[streamIndex].headers : [:]
        subtitleTask = Task { [weak self, leases = streamLeases] in
            // Subtitle URLs can use the same proxy; canceling does not release it until this task unwinds.
            defer { withExtendedLifetime(leases) {} }
            do {
                let raw = try await SubtitleFile.downloadRaw(track, streamHeaders: streamHeaders, fileName: fileName)
                try Task.checkCancellation()
                guard let self, self.subtitleContextID == context, self.selectedExternal == index else { return }
                let normalized = IosSubtitleFiles.companion.normalize(raw: raw, encoding: nil, languageHint: track.lang)
                if var file = normalized.file {
                    if let originalURL {
                        let bytes = try SubtitleFile.readBounded(originalURL)
                        guard let restored = IosSubtitleFiles.companion.withOriginal(file: file, originalBytes: bytes) else {
                            throw CocoaError(.fileReadCorruptFile)
                        }
                        file = restored
                    }
                    try self.applyExternalFile(file, index: index)
                } else if normalized.failure == "ENCODING_REQUIRED" {
                    self.pendingSubtitle = (raw, track.lang, index, context)
                    self.subtitleNeedsEncoding = true
                } else {
                    throw URLError(.cannotParseResponse)
                }
            } catch {
                guard !Task.isCancelled, let self, self.subtitleContextID == context, self.selectedExternal == index else { return }
                self.failedExternal.insert(index)
                self.selectedExternal = nil
            }
        }
    }

    private func observeCues() {
        guard let player, cueObserver == nil else { return }
        // Finer than the progress observer, and publishing only when the shown text changes.
        cueObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 10), queue: .main) {
            [weak self] time in
            MainActor.assumeIsolated {
                guard let self, let cues = self.cues, time.seconds.isFinite else { return }
                let text = cues.textAtOffset(ms: Int64(time.seconds * 1000), offsetMillis: self.subtitleOffsetMillis)
                if text != self.subtitleText { self.subtitleText = text }
            }
        }
    }

    private func clearExternalSubtitle() {
        subtitleTask?.cancel()
        subtitleTask = nil
        if let cueObserver, let player { player.removeTimeObserver(cueObserver) }
        cueObserver = nil
        cues = nil
        currentExternalFile = nil
        currentSubtitleTimingKey = nil
        currentSubtitleSessionKey = nil
        subtitleOffsetMillis = 0
        pendingSubtitle = nil
        subtitleNeedsEncoding = false
        selectedExternal = nil
        subtitleText = nil
    }

    private func loadTracks(_ item: AVPlayerItem) async {
        let asset = item.asset
        let audio = try? await asset.loadMediaSelectionGroup(for: .audible)
        let legible = try? await asset.loadMediaSelectionGroup(for: .legible)
        guard player?.currentItem === item else { return }
        audioGroup = audio
        subtitleGroup = legible
        audioOptions = audio?.options ?? []
        subtitleOptions = legible?.options.filter { !$0.hasMediaCharacteristic(.containsOnlyForcedSubtitles) } ?? []
        selectedAudio = audio.flatMap { item.currentMediaSelection.selectedMediaOption(in: $0) }
        selectedSubtitle = legible.flatMap { item.currentMediaSelection.selectedMediaOption(in: $0) }
        // Track discovery can finish after a user has selected an external file. Do not show two tracks.
        if subtitlesOff || selectedExternal != nil {
            if let legible { item.select(nil, in: legible) }
            selectedSubtitle = nil
        } else {
            selectDefaultExternalSubtitle()
        }
    }

    /// Saves the current moment as a note (Android's video time-point notes) with its frame when the media
    /// allows one (streams such as HLS give no frame); returns what to tell the viewer.
    func saveNote(_ text: String) async -> String {
        guard let library else { return String(localized: "无法保存笔记") }
        let duration = player?.currentItem?.duration.seconds ?? 0
        var path: String?
        if let asset = player?.currentItem?.asset {
            let generator = AVAssetImageGenerator(asset: asset)
            generator.appliesPreferredTrackTransform = true
            generator.maximumSize = CGSize(width: 1280, height: 1280)
            if let frame = try? await generator.image(at: CMTime(seconds: position, preferredTimescale: 600)).image {
                path = NoteImages.save(UIImage(cgImage: frame))
            }
        }
        do {
            _ = try await library.notes.saveVideo(content: content, chapter: chapter, positionMs: Int64(position * 1000),
                durationMs: duration.isFinite ? Int64(duration * 1000) : 0, imagePath: path, note: text)
            return String(localized: "已存为笔记")
        } catch {
            NoteImages.remove(path)
            return error.localizedDescription
        }
    }

    func persist() async {
        guard !incognito, !isClosing, let library,
              let snapshot = makeSnapshot(chapter: chapter,
                                          seconds: seekSession.unconfirmedHistoryPosition ?? position,
                                          duration: currentDuration()) else { return }
        await enqueuePersist(snapshot, library: library).value
    }

    /// Pauses and captures the final position synchronously; the view saves and cleans up asynchronously.
    fileprivate func beginClosing() -> ClosingState {
        endFastHold()
        let closingRequest = request
        request = nil
        let closingPlayer = player
        let closingChapterID = chapter.id
        isClosing = true
        subtitleContextID = UUID()
        playbackGeneration += 1
        player?.pause()
        let seconds = currentPlaybackSeconds()
        seekSession.reset()
        if seconds.isFinite, seconds > 0 { clock.setPosition(seconds) }
        let snapshot = incognito ? nil
            : makeSnapshot(chapter: chapter, seconds: seconds, duration: currentDuration())
        return ClosingState(snapshot: snapshot, library: library, request: closingRequest,
                            player: closingPlayer, chapterID: closingChapterID)
    }

    /// Saves the closing snapshot, then stops only if this playback was not replaced meanwhile.
    @discardableResult
    fileprivate func finishClosing(_ closing: ClosingState) async -> Bool {
        guard isCurrent(closing) else { return false }
        if let snapshot = closing.snapshot, let library = closing.library {
            await enqueuePersist(snapshot, library: library).value
        }
        guard isCurrent(closing) else { return false }
        await finishReadingActivity()
        guard isCurrent(closing) else { return false }
        stop()
        return true
    }

    private func isCurrent(_ closing: ClosingState) -> Bool {
        guard isClosing, (request == nil || request == closing.request),
              chapter.id == closing.chapterID else { return false }
        switch (player, closing.player) {
        case (nil, nil): return true
        case let (current?, expected?): return current === expected
        default: return false
        }
    }

    private func currentPlaybackSeconds() -> Double {
        if let previous = seekSession.unconfirmedHistoryPosition { return previous }
        if let pending = seekSession.pending { return pending }
        let current = player?.currentTime().seconds ?? .nan
        return current.isFinite && current > 0 ? current : position
    }

    private func currentDuration() -> Double {
        let current = player?.currentItem?.duration.seconds ?? .nan
        if current.isFinite, current > 0 { return current }
        return duration.isFinite && duration > 0 ? duration : 0
    }

    private func makeSnapshot(chapter: IosSourceChapter, seconds: Double, duration: Double) -> ProgressSnapshot? {
        guard seconds.isFinite, seconds > 0 else { return nil }
        let total = duration.isFinite && duration > 0 ? duration : 0
        let progress = total > 0 ? max(0, min(999, Int(seconds / total * 1000))) : 0
        return ProgressSnapshot(chapter: chapter, seconds: seconds, progress: progress)
    }

    private func schedulePersist() {
        guard !incognito, !isClosing, seekSession.unconfirmedHistoryPosition == nil, let library,
              let snapshot = makeSnapshot(chapter: chapter, seconds: position, duration: currentDuration()) else { return }
        enqueuePersist(snapshot, library: library)
    }

    @discardableResult
    private func enqueuePersist(_ snapshot: ProgressSnapshot, library: IosLibrary) -> Task<Void, Never> {
        latestSaveSequence += 1
        let sequence = latestSaveSequence
        let previous = persistChain
        let task = Task { @MainActor [weak self] in
            if let previous { await previous.value }
            guard let self else { return }
            defer { if self.latestSaveSequence == sequence { self.persistChain = nil } }
            self.activity.update(library: library, chapter: snapshot.chapter, index: snapshot.progress,
                                 count: 1000, scroll: Float(snapshot.seconds))
            await self.activity.flush()
            guard sequence == self.latestSaveSequence else { return }
            do {
                try await library.recordPosition(content: self.content, chapter: snapshot.chapter,
                                                 index: Int32(snapshot.progress), count: 1000,
                                                 scroll: Float(snapshot.seconds))
            } catch {
                if sequence == self.latestSaveSequence, self.chapter.id == snapshot.chapter.id {
                    self.error = error.localizedDescription
                }
            }
        }
        persistChain = task
        return task
    }

    private func play(url: URL, headers: [String: String], from start: Double = 0) {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        // Sites commonly require their Referer / User-Agent on every playlist and segment request.
        let asset = AVURLAsset(url: url, options: headers.isEmpty ? nil : ["AVURLAssetHTTPHeaderFieldsKey": headers])
        let item = AVPlayerItem(asset: asset)
        let player = AVPlayer(playerItem: item)
        isClosing = false
        playbackGeneration += 1
        advancing = false
        let generation = playbackGeneration
        self.player = player
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.5, preferredTimescale: 600),
                                                      queue: .main) { [weak self, weak player] _ in
            MainActor.assumeIsolated {
                guard let self, let player, self.player === player, self.playbackGeneration == generation, !self.isClosing else { return }
                if let total = player.currentItem?.duration.seconds { self.clock.setDuration(total) }
                guard self.seekSession.pending == nil else { return }
                if self.seekSession.unconfirmedHistoryPosition != nil {
                    guard player.timeControlStatus == .playing else { return }
                    self.seekSession.playbackStarted()
                }
                // Read now, not the timestamp captured by an already-queued pre-seek tick.
                let sample = player.currentTime().seconds
                guard sample.isFinite else { return }
                if item.status == .readyToPlay, self.clock.duration > 0 {
                    // The decoder can report zero while its initial resume seek is settling.
                    if let end = self.skipSession.opening(markers: self.markers, start: max(start, sample),
                                                         duration: self.clock.duration) {
                        self.performSeek(to: end)
                        return
                    }
                    if player.rate > 0, self.skipSession.reachedEnding(markers: self.markers, position: sample,
                                                                      duration: self.clock.duration) {
                        if self.autoNext, let next = self.next {
                            self.advance(to: next, from: player, generation: generation)
                        } else if sample < self.clock.duration - 0.5 {
                            self.performSeek(to: self.clock.duration - 0.5)
                        }
                        return
                    }
                }
                self.clock.setPosition(sample)
                let current = self.clock.position
                if abs(current - self.lastSavedAt) >= 5 {
                    self.lastSavedAt = current
                    self.schedulePersist()
                }
            }
        }
        NotificationCenter.default.publisher(for: AVPlayerItem.didPlayToEndTimeNotification, object: item)
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in
                guard let self, self.player === player, self.playbackGeneration == generation,
                      !self.isClosing, self.autoNext, let next = self.next else { return }
                self.advance(to: next, from: player, generation: generation)
            }
            .store(in: &observers)
        player.publisher(for: \.timeControlStatus)
            .receive(on: RunLoop.main)
            .sink { [weak self] status in
                guard let self, self.player === player, self.playbackGeneration == generation,
                      !self.isClosing else { return }
                if status == .paused {
                    self.endFastHold()
                } else {
                    self.pausedSeekFailed = false
                    if status == .playing { self.seekSession.playbackStarted() }
                    else { self.seekSession.playbackWillResume() }
                }
                self.isPlaying = status != .paused
                self.isBuffering = status == .waitingToPlayAtSpecifiedRate
                self.publishNowPlaying()
                self.activity.setActive(status == .playing)
                self.schedulePersist()
            }
            .store(in: &observers)
        item.publisher(for: \.status)
            .receive(on: RunLoop.main)
            .sink { [weak self] status in
                guard let self, self.player === player, self.playbackGeneration == generation,
                      !self.isClosing else { return }
                if status == .readyToPlay { Task { await self.loadTracks(item) } }
                guard status == .failed else { return }
                // Hosters go stale independently; try the episode's next stream before reporting a failure.
                if self.streamIndex + 1 < self.streams.count {
                    self.select(stream: self.streamIndex + 1)
                } else {
                    self.endFastHold()
                    self.error = item.error?.localizedDescription ?? String(localized: "无法播放此剧集")
                }
            }
            .store(in: &observers)
        registerRemoteCommands()
        if start > 1 { player.seek(to: CMTime(seconds: start, preferredTimescale: 600)) }
        player.playImmediately(atRate: rate)
    }

    /// End notification and an outro boundary can arrive in the same run-loop cycle.
    private func advance(to next: IosSourceChapter, from player: AVPlayer, generation: Int) {
        guard !advancing else { return }
        advancing = true
        Task { @MainActor [weak self] in
            guard let self, self.player === player, self.playbackGeneration == generation, !self.isClosing else { return }
            await self.move(to: next)
        }
    }

    // MARK: Now Playing

    private func registerRemoteCommands() {
        guard remoteTargets.isEmpty else { return }
        let center = MPRemoteCommandCenter.shared()
        func on(_ command: MPRemoteCommand, _ handler: @escaping (MPRemoteCommandEvent) -> MPRemoteCommandHandlerStatus) {
            command.isEnabled = true
            remoteTargets.append((command, command.addTarget(handler: handler)))
        }
        on(center.playCommand) { [weak self] _ in
            guard let player = self?.player else { return .commandFailed }
            self?.endFastHold()
            self?.seekSession.playbackWillResume()
            self?.pausedSeekFailed = false
            player.playImmediately(atRate: self?.rate ?? 1); return .success
        }
        on(center.pauseCommand) { [weak self] _ in
            guard let player = self?.player else { return .commandFailed }
            player.pause(); self?.endFastHold(); return .success
        }
        on(center.togglePlayPauseCommand) { [weak self] _ in
            guard let self, self.player != nil else { return .commandFailed }
            self.togglePlay(); return .success
        }
        updateRemoteSeekIntervals()
        on(center.skipForwardCommand) { [weak self] _ in
            guard let self else { return .commandFailed }
            self.skip(by: Double(self.seekForwardSeconds)); return .success
        }
        on(center.skipBackwardCommand) { [weak self] _ in
            guard let self else { return .commandFailed }
            self.skip(by: -Double(self.seekBackwardSeconds)); return .success
        }
        on(center.changePlaybackPositionCommand) { [weak self] event in
            guard let self, let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            self.seek(to: event.positionTime); return .success
        }
        on(center.nextTrackCommand) { [weak self] _ in
            guard let self, let next = self.next else { return .noSuchContent }
            Task { await self.move(to: next) }; return .success
        }
        on(center.previousTrackCommand) { [weak self] _ in
            guard let self, let previous = self.previous else { return .noSuchContent }
            Task { await self.move(to: previous) }; return .success
        }
    }

    private func updateRemoteSeekIntervals() {
        guard !remoteTargets.isEmpty else { return }
        let center = MPRemoteCommandCenter.shared()
        center.skipForwardCommand.preferredIntervals = [NSNumber(value: seekForwardSeconds)]
        center.skipBackwardCommand.preferredIntervals = [NSNumber(value: seekBackwardSeconds)]
    }

    /// Published on play/pause/buffer changes and seeks; the system advances the elapsed time from the rate between.
    private func publishNowPlaying() {
        guard player != nil else { return }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: SourceDetailsView.episodeTitle(chapter),
            MPMediaItemPropertyAlbumTitle: content.title,
            MPMediaItemPropertyMediaType: MPMediaType.anyVideo.rawValue,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: position,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying && !isBuffering ? Double(effectiveRate) : 0,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: Double(rate),
        ]
        if duration > 0 { info[MPMediaItemPropertyPlaybackDuration] = duration }
        if let cover = CoverCache.shared.image(for: content) {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: cover.size) { _ in cover }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func clearNowPlaying() {
        for (command, target) in remoteTargets { command.removeTarget(target) }
        remoteTargets.removeAll()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }
}

private extension View {
    /// Clear glass with a dark plate under the white symbols. Glass alone takes the brightness of the picture: over a
    /// white scene the symbols kept 1.5:1. The plate brings them to about 4.5:1 there, and hardly shows over a dark one.
    func playerGlass(in shape: some Shape, interactive: Bool = true) -> some View {
        background(.black.opacity(ReaderPlate.opacity), in: shape)
            .glassEffect(interactive ? .clear.interactive() : .clear, in: shape)
    }
}

/// Shared geometry for the overlay controls. The player bar is two 44 pt rows with 12 pt between them, sitting
/// 8 pt above the safe-area bottom; subtitles sit 12 pt above that bar, never on top of it.
enum VideoPlayerLayout {
    static let controlDiameter: CGFloat = 44
    static let rowSpacing: CGFloat = 12
    static let bottomMargin: CGFloat = 8
    static let bottomBarHeight: CGFloat = controlDiameter * 2 + rowSpacing
    static let subtitleSpacing: CGFloat = 12
    static let subtitleBaseInset: CGFloat = 20
    static let centerPlayDiameter: CGFloat = 64
    static let sideActionSpacing: CGFloat = 12
    static let centerGap: CGFloat = 12
    static let compactTopBarWidth: CGFloat = 480
    // Enough space for the existing five tools, two 44 pt marker targets and download text.
    static let inlineMarkerWidth: CGFloat = 600

    static func subtitleBottomInset(bottomBarHeight: CGFloat, controlsVisible: Bool) -> CGFloat {
        guard controlsVisible else { return subtitleBaseInset }
        return max(0, bottomBarHeight) + bottomMargin + subtitleSpacing
    }

    static func usesCompactTopBar(width: CGFloat) -> Bool {
        width > 0 && width < compactTopBarWidth
    }
}

enum PlayerControlFocus: Hashable {
    /// The video itself, outside the control layer.
    case surface
    /// Assistive focus on a control holds the controls. VoiceOver also visits labels and menu items that are not
    /// tracked here, so with it running only focus back on the video restarts the timer.
    static func allowsAutoHide(_ focus: PlayerControlFocus?, voiceOver: Bool) -> Bool {
        focus == .surface || (focus == nil && !voiceOver)
    }

    case close, note, episodes, airPlay, pip, streams, more, lock, unlock
    case previous, back10, playPause, forward10, next
    case scrubber, rate, tracks, fill, rotate, download, markIntro, markOutro
}

/// One set of controls over the video (no system control bar to collide with): shown on tap, hidden after a few
/// seconds of playback, always shown while paused. PiP and AirPlay use the system controllers.
struct VideoPlayerView: View {
    private let controlDiameter: CGFloat = VideoPlayerLayout.controlDiameter
    @Environment(LibraryModel.self) private var library
    @EnvironmentObject private var downloads: ReaderDownloadQueue
    @StateObject private var model: VideoPlayerModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @AccessibilityFocusState private var focusedControl: PlayerControlFocus?
    @Namespace private var chrome
    @State private var controlsVisible = true
    @State private var screenLocked = false
    @State private var gestureFeedback: VideoGestureAction?
    @State private var feedbackTask: Task<Void, Never>?
    @State private var hideTask: Task<Void, Never>?
    @State private var isScrubbing = false
    @State private var bottomBarHeight: CGFloat = VideoPlayerLayout.bottomBarHeight
    @State private var topBarWidth: CGFloat = 0
    @State private var fill = false
    @State private var pip = PictureInPicture()
    @State private var screenRotation = PlayerScreenRotation()
    @State private var showingEpisodes = false
    @State private var subtitleSearch: VideoSubtitleSearchRequest?
    @State private var subtitleTiming: VideoSubtitleSearchRequest?
    @State private var showingTracks = false
    @State private var streamPicker: VideoStreamPickerRequest?
    @State private var highlightedStream = 0
    @State private var downloadError: String?
    @State private var noting = false
    @State private var noteText = ""
    @State private var noteMessage: String?

    init(runtime: IosSources, content: IosSourceContent, chapter: IosSourceChapter, incognito: Bool = false) {
        _model = StateObject(wrappedValue: {
            let model = VideoPlayerModel(runtime: runtime, content: content, chapter: chapter)
            model.incognito = incognito
            return model
        }())
    }

    /// Online search and timing stay available even when the source has no subtitle tracks.
    private var hasTrackOptions: Bool { model.player != nil }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let player = model.player {
                PlayerLayerView(player: player, fill: fill, pip: pip,
                                pausedLayerRefresh: model.pausedLayerRefresh)
                    .ignoresSafeArea()
                    .accessibilityHidden(true)
            }
            VideoSurface(clock: model.clock, hasPlayer: model.player != nil, controlsVisible: controlsVisible,
                         gesturesEnabled: canUseSurfaceGestures, locked: screenLocked,
                         focus: $focusedControl, toggleControls: { setControls(!controlsVisible) },
                         doubleTap: handleDoubleTap,
                         hold: { if $0 { model.beginFastHold(); hideTask?.cancel() }
                                 else { model.endFastHold(); scheduleHide() } },
                         setFill: { wanted in if wanted != fill { withAnimation(.snappy) { fill = wanted } } })
            if model.isLoading || model.isBuffering { ProgressView().tint(.white).controlSize(.large).allowsHitTesting(false) }
            if let error = model.error {
                VStack(spacing: 12) {
                    Label(error, systemImage: "exclamationmark.triangle")
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .accessibilityIdentifier("player.error")
                    if let challenge = model.challenge {
                        ChallengeVerifyButton(challenge: challenge, runtime: model.runtime,
                                              sourceName: model.content.sourceName) {
                            await model.move(to: model.chapter)
                        }
                    }
                    Button("重试") { Task { await model.move(to: model.chapter) } }.buttonStyle(.glass)
                }
                .padding()
            }
            if screenLocked {
                lockedControls
            } else if controlsVisible {
                controls.transition(.opacity)
            }
            gestureIndicator
            if model.pausedSeekFailed {
                Text("暂停时未能完成跳转，请重试或继续播放")
                    .font(.footnote.weight(.medium))
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.black.opacity(0.75), in: Capsule())
                    .frame(maxHeight: .infinity, alignment: .top)
                    .padding(.top, 66)
                    .allowsHitTesting(false)
            }
            // Above the controls' gradient, which would otherwise dim it; it never takes touches.
            if let text = model.subtitleText {
                SubtitleOverlay(text: text, bottomInset: VideoPlayerLayout.subtitleBottomInset(
                    bottomBarHeight: bottomBarHeight, controlsVisible: controlsVisible))
                    // Both subtitles and the scrub preview are above the timeline. Keep the selected frame legible
                    // during a drag, then restore subtitles immediately without changing the selected track.
                    .opacity(isScrubbing ? 0 : 1)
            }
            // Progress probe for UI tests; VoiceOver reads the same value from the video surface instead.
            VideoPlaybackProgressText(clock: model.clock)
                .accessibilityHidden(voiceOver)
        }
        .background(PlayerRotationWindowProbe(rotation: screenRotation).allowsHitTesting(false))
        .statusBarHidden(!controlsVisible)
        .persistentSystemOverlays(controlsVisible ? .automatic : .hidden)
        .task {
            model.sceneAllowsPausedRecovery = scenePhase == .active
            model.pipAllowsPausedRecovery = { [weak pip = pip] in pip?.isPresenting == false }
            model.library = library.library
            await model.load()
        }
        .onChange(of: model.isPlaying) { _, playing in if playing { scheduleHide() } else { setControls(true) } }
        .onChange(of: focusedControl) { _, _ in refreshAutoHide() }
        .onChange(of: voiceOver) { _, enabled in
            if enabled { model.endFastHold() }
            refreshAutoHide()
        }
        .onChange(of: scenePhase) { _, phase in
            model.sceneAllowsPausedRecovery = phase == .active
            if phase != .active {
                model.endFastHold()
                model.cancelPausedSeekRecovery()
            }
        }
        .onChange(of: canUseSurfaceGestures) { _, allowed in
            if !allowed { model.endFastHold() }
        }
        .onChange(of: model.error != nil) { _, failed in
            if failed && screenLocked { setLocked(false) }
        }
        .onChange(of: showingTracks) { _, _ in refreshAutoHide() }
        .onChange(of: hasTrackOptions) { _, available in
            if !available { showingTracks = false }
        }
        .onChange(of: downloads.completedContentKeys) { _, _ in model.refreshDownloadState() }
        .sheet(isPresented: $showingEpisodes, onDismiss: { setControls(true) }) {
            VideoEpisodesView(model: model)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(item: $streamPicker, onDismiss: { setControls(true) }) { request in
            VideoStreamPickerView(options: request.options, selection: $highlightedStream) { option in
                guard model.chapter.id == request.chapterID,
                      model.streams.indices.contains(option.index),
                      model.streams[option.index].url == option.url else { return }
                if model.streamIndex != option.index { model.select(stream: option.index) }
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
            .presentationCompactAdaptation(.sheet)
            .presentationContentInteraction(.scrolls)
        }
        // One stable presenter, independent of the auto-hiding toolbar. Selecting a track tool
        // changes its content, rather than presenting a sibling sheet during popover dismissal.
        .sheet(isPresented: $showingTracks, onDismiss: {
            subtitleSearch = nil
            subtitleTiming = nil
            setControls(true)
        }) {
            presentedTrackPanel
        }
        .onChange(of: model.subtitleContextID) { _, _ in
            showingTracks = false
            subtitleSearch = nil
            subtitleTiming = nil
        }
        .onChange(of: model.subtitleNeedsEncoding) { _, required in
            if required && subtitleTiming == nil && subtitleSearch == nil {
                hideTask?.cancel()
                subtitleTiming = VideoSubtitleSearchRequest(id: model.subtitleContextID)
                showingTracks = true
            }
        }
        .onChange(of: model.streamIndex) { _, index in highlightedStream = index }
        .onChange(of: model.chapter.id) { _, _ in streamPicker = nil; isScrubbing = false }
        .alert("无法下载", isPresented: Binding(get: { downloadError != nil },
                                            set: { if !$0 { downloadError = nil } })) {
            Button("好") { downloadError = nil }
        } message: { Text(downloadError ?? "") }
        .alert("记下这一刻", isPresented: $noting) {
            TextField("写下想法（可选）", text: $noteText)
            Button("保存") { Task { noteMessage = await model.saveNote(noteText) } }
            Button("取消", role: .cancel) {}
        }
        .alert(noteMessage ?? "", isPresented: Binding(get: { noteMessage != nil }, set: { if !$0 { noteMessage = nil } })) {
            Button("好") { noteMessage = nil }
        }
        .onDisappear {
            hideTask?.cancel()
            feedbackTask?.cancel()
            model.endFastHold()
            let closing = model.beginClosing()
            screenRotation.restore()
            Task {
                let closed = await model.finishClosing(closing)
                guard closed else { return }
                await library.refresh()
                if !model.incognito {
                    await library.trackingAccounts.syncAfterReading(model.content, tracking: library.library?.tracking)
                }
            }
        }
        .readerPresence()
    }

    // MARK: Controls

    private var controls: some View {
        GlassEffectContainer(spacing: 8) {
            ZStack {
                // The controls carry their own dark plate (`playerGlass`); the picture is dimmed only enough for the
                // title, which has none, and to set the controls off from a bright scene.
                LinearGradient(colors: [.black.opacity(0.5), .black.opacity(0.25), .black.opacity(0.25),
                                        .black.opacity(0.55)],
                               startPoint: .top, endPoint: .bottom)
                    .ignoresSafeArea()
                    .allowsHitTesting(false)
                VStack(spacing: 0) {
                    topBar
                    Spacer(minLength: 0)
                    bottomBar
                }
                .padding(.horizontal, 12)
                .padding(.top, VideoPlayerLayout.bottomMargin)
                .padding(.bottom, VideoPlayerLayout.bottomMargin)
                centerBar
                    .padding(.horizontal, 12)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
                    .ignoresSafeArea()
            }
            .foregroundStyle(.white)
        }
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            Button("关闭", systemImage: "chevron.backward") { dismiss() }
                .labelStyle(.iconOnly)
                .font(.title3.weight(.semibold))
                .frame(width: controlDiameter, height: controlDiameter)
                .contentShape(Circle())
                .playerGlass(in: .circle)
                .glassEffectID("player.close", in: chrome)
                .accessibilityIdentifier("player.close")
                .accessibilityFocused($focusedControl, equals: .close)
            VStack(alignment: .leading, spacing: 1) {
                Text(model.content.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                HStack(spacing: 6) {
                    Text(SourceDetailsView.episodeTitle(model.chapter)).lineLimit(1)
                        .accessibilityIdentifier("player.title")
                    if model.isOffline {
                        Label("离线", systemImage: "arrow.down.circle.fill")
                            .labelStyle(.titleAndIcon)
                            .accessibilityIdentifier("player.offline")
                    }
                }
                .font(.caption).foregroundStyle(.white.opacity(0.9))
            }
            .shadow(color: .black.opacity(0.7), radius: 3)
            Spacer(minLength: 0)
            HStack(spacing: 0) {
                // A narrow bar keeps episodes, AirPlay and lines direct; notes and PiP share one menu.
                let collapsed = VideoPlayerLayout.usesCompactTopBar(width: topBarWidth)
                if !collapsed {
                    noteButton.labelStyle(.iconOnly).font(.title3)
                        .frame(width: controlDiameter, height: controlDiameter)
                        .contentShape(Rectangle())
                        .accessibilityFocused($focusedControl, equals: .note)
                }
                if model.chapters.count > 1 {
                    Button("选集", systemImage: "list.bullet") {
                        hideTask?.cancel()
                        showingEpisodes = true
                    }
                    .labelStyle(.iconOnly).font(.title3)
                    .frame(width: controlDiameter, height: controlDiameter)
                    .contentShape(Rectangle())
                    .accessibilityIdentifier("player.episodes")
                    .accessibilityFocused($focusedControl, equals: .episodes)
                }
                // The route picker draws its own glyph inside the grouped glass capsule.
                AirPlayButton()
                    .frame(width: controlDiameter, height: controlDiameter)
                    .accessibilityFocused($focusedControl, equals: .airPlay)
                if pip.isPossible, !collapsed {
                    pipButton.labelStyle(.iconOnly).font(.title3)
                        .frame(width: controlDiameter, height: controlDiameter)
                        .contentShape(Rectangle())
                        .accessibilityFocused($focusedControl, equals: .pip)
                }
                if model.streams.count > 1 {
                    Button {
                        showStreamPicker()
                    } label: {
                        Label("线路", systemImage: "antenna.radiowaves.left.and.right").labelStyle(.iconOnly)
                            .font(.title3).frame(width: controlDiameter, height: controlDiameter)
                            .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("player.streams")
                    .accessibilityFocused($focusedControl, equals: .streams)
                }
                if topBarWidth >= VideoPlayerLayout.inlineMarkerWidth, model.player != nil {
                    Button("锁定播放控件", systemImage: "lock.fill") { setLocked(true) }
                        .labelStyle(.iconOnly).font(.title3)
                        .frame(width: controlDiameter, height: controlDiameter)
                        .contentShape(Rectangle())
                        .accessibilityIdentifier("player.lock.inline")
                        .accessibilityFocused($focusedControl, equals: .lock)
                }
                if collapsed || model.player != nil {
                    Menu {
                        if collapsed {
                            noteButton
                            if pip.isPossible { pipButton }
                        }
                        if model.player != nil && topBarWidth < VideoPlayerLayout.inlineMarkerWidth {
                            Button("锁定播放控件", systemImage: "lock.fill") { setLocked(true) }
                                .accessibilityIdentifier("player.lock")
                        }
                        Menu("播放手势", systemImage: "hand.tap") {
                            Toggle("双击快进快退", isOn: $model.doubleTapSeek)
                            Picker("快进时长", selection: $model.seekForwardSeconds) {
                                ForEach(VideoSeekIntervals.options, id: \.self) { Text("\($0) 秒").tag($0) }
                            }
                            Picker("快退时长", selection: $model.seekBackwardSeconds) {
                                ForEach(VideoSeekIntervals.options, id: \.self) { Text("\($0) 秒").tag($0) }
                            }
                        }
                        Toggle("自动播放下一集", isOn: $model.autoNext)
                            .accessibilityIdentifier("player.autoNext")
                        VideoMarkerMenu(markers: model.markers, clock: model.clock, readOnly: model.incognito,
                                        toggle: model.toggleMarker)
                    } label: {
                        Image(systemName: "ellipsis").font(.title3)
                            .frame(width: controlDiameter, height: controlDiameter)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("更多")
                    .accessibilityIdentifier("player.more")
                    .accessibilityFocused($focusedControl, equals: .more)
                }
            }
            .padding(.horizontal, 4)
            .frame(height: controlDiameter)
            .playerGlass(in: .capsule)
            .glassEffectID("player.topActions", in: chrome)
            .glassEffectTransition(.matchedGeometry)
        }
        .buttonStyle(.plain)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width in
            guard width > 0, abs(width - topBarWidth) > 0.5 else { return }
            topBarWidth = width
        }
    }

    private var noteButton: some View {
        Button("记笔记", systemImage: "note.text.badge.plus") {
            hideTask?.cancel()
            model.player?.pause()
            noteText = ""
            noting = true
        }
        .accessibilityIdentifier("player.note")
    }

    private var pipButton: some View {
        Button("画中画", systemImage: "pip.enter") {
            model.endFastHold()
            model.cancelPausedSeekRecovery()
            pip.start()
        }
        .accessibilityIdentifier("player.pip")
    }

    private var centerBar: some View {
        HStack(spacing: 0) {
            // Equal flexible side columns keep the play button centered even when an adjacent episode is absent.
            HStack(spacing: VideoPlayerLayout.sideActionSpacing) {
                if let previous = model.previous {
                    circleButton(String(localized: "上一集"), "backward.end.fill", size: 22) {
                        Task { await model.move(to: previous) }
                    }
                    .accessibilityIdentifier("player.previous")
                    .accessibilityFocused($focusedControl, equals: .previous)
                }
                circleButton(String(localized: "后退 \(model.seekBackwardSeconds) 秒"), "gobackward.\(model.seekBackwardSeconds)", size: 26) {
                    model.skip(by: -Double(model.seekBackwardSeconds))
                }
                    .accessibilityFocused($focusedControl, equals: .back10)
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
            .padding(.trailing, VideoPlayerLayout.centerGap)
            circleButton(model.isPlaying ? String(localized: "暂停") : String(localized: "播放"),
                         model.isPlaying ? "pause.fill" : "play.fill", size: 40) {
                model.togglePlay()
            }
            .accessibilityIdentifier("player.playPause")
            .accessibilityFocused($focusedControl, equals: .playPause)
            HStack(spacing: VideoPlayerLayout.sideActionSpacing) {
                circleButton(String(localized: "前进 \(model.seekForwardSeconds) 秒"), "goforward.\(model.seekForwardSeconds)", size: 26) {
                    model.skip(by: Double(model.seekForwardSeconds))
                }
                    .accessibilityFocused($focusedControl, equals: .forward10)
                if let next = model.next {
                    circleButton(String(localized: "下一集"), "forward.end.fill", size: 22) {
                        Task { await model.move(to: next) }
                    }
                    .accessibilityIdentifier("player.next")
                    .accessibilityFocused($focusedControl, equals: .next)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, VideoPlayerLayout.centerGap)
        }
    }

    /// Circle glass buttons: the diameter follows the glyph but never drops below the 44 pt touch target.
    private func circleButton(_ title: String, _ icon: String, size: CGFloat,
                              action: @escaping () -> Void) -> some View {
        Button { action(); scheduleHide() } label: {
            Image(systemName: icon).font(.system(size: size, weight: .semibold))
                .frame(width: max(44, size * 1.6), height: max(44, size * 1.6))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .playerGlass(in: .circle)
        .accessibilityLabel(title)
    }

    private var bottomBar: some View {
        VStack(spacing: 12) {
            VideoProgressRow(clock: model.clock, asset: model.player?.currentItem?.asset,
                             interactive: canUseTimeline, focus: $focusedControl) { editing in
                isScrubbing = editing
                if editing { hideTask?.cancel() } else { scheduleHide() }
            } onCommit: { model.seek(to: $0) }
            .id(model.subtitleContextID)
            .onDisappear { isScrubbing = false }
            .padding(.horizontal, 14)
            .frame(height: controlDiameter)
            .playerGlass(in: .capsule, interactive: false)
            .glassEffectID("player.progress", in: chrome)
            HStack(spacing: 10) {
                if let status = downloadStatus {
                    Text(status)
                        .font(.caption)
                        .lineLimit(1)
                        .padding(.horizontal, 12)
                        .frame(height: controlDiameter)
                        .playerGlass(in: .capsule, interactive: false)
                }
                Spacer(minLength: 0)
                if topBarWidth >= VideoPlayerLayout.inlineMarkerWidth, model.player != nil {
                    HStack(spacing: 0) {
                        VideoMarkerButton(kind: .intro, markers: model.markers, clock: model.clock,
                                          readOnly: model.incognito, inline: true, toggle: model.toggleMarker)
                            .accessibilityFocused($focusedControl, equals: .markIntro)
                        VideoMarkerButton(kind: .outro, markers: model.markers, clock: model.clock,
                                          readOnly: model.incognito, inline: true, toggle: model.toggleMarker)
                            .accessibilityFocused($focusedControl, equals: .markOutro)
                    }
                    .padding(.horizontal, 4)
                    .frame(height: controlDiameter)
                    .playerGlass(in: .capsule)
                    .glassEffectID("player.markerGroup", in: chrome)
                }
                // Playback preferences (rate + audio/subtitle tracks) grouped into one compact glass capsule.
                HStack(spacing: 0) {
                    Menu {
                        Picker("播放速度", selection: Binding(get: { model.rate }, set: { model.setRate($0) })) {
                            ForEach([0.5, 0.75, 1, 1.25, 1.5, 2] as [Float], id: \.self) { Text(Self.rateTitle($0)).tag($0) }
                        }
                    } label: {
                        Text(Self.rateTitle(model.rate)).font(.footnote.weight(.semibold))
                            .frame(minWidth: controlDiameter, minHeight: controlDiameter)
                            .padding(.horizontal, 12)
                            .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("player.rate")
                    .accessibilityFocused($focusedControl, equals: .rate)
                    if hasTrackOptions {
                        Button {
                            hideTask?.cancel()
                            showingTracks = true
                        } label: {
                            Image(systemName: "captions.bubble").font(.title3)
                                .frame(width: controlDiameter, height: controlDiameter)
                                .contentShape(Rectangle())
                        }
                        .accessibilityLabel("字幕与音轨")
                        .accessibilityIdentifier("player.tracks")
                        .accessibilityFocused($focusedControl, equals: .tracks)
                    }
                }
                .padding(.horizontal, 4)
                .frame(height: controlDiameter)
                .playerGlass(in: .capsule)
                .glassEffectID("player.playbackGroup", in: chrome)
                .glassEffectTransition(.matchedGeometry)
                // Display & offline actions (aspect fill + rotate + download) grouped into one compact glass capsule.
                HStack(spacing: 0) {
                    Button(fill ? "适应屏幕" : "填充屏幕",
                           systemImage: fill ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right") {
                        withAnimation(reduceMotion ? nil : .snappy) { fill.toggle() }
                    }
                    .labelStyle(.iconOnly).font(.title3)
                    .frame(width: controlDiameter, height: controlDiameter)
                    .contentShape(Rectangle())
                    .accessibilityFocused($focusedControl, equals: .fill)
                    Button("旋转屏幕", systemImage: "rotate.right") { screenRotation.toggle() }
                        .labelStyle(.iconOnly).font(.title3)
                        .frame(width: controlDiameter, height: controlDiameter)
                        .contentShape(Rectangle())
                        .accessibilityIdentifier("player.rotate")
                        .accessibilityFocused($focusedControl, equals: .rotate)
                    downloadButton
                }
                .padding(.horizontal, 4)
                .frame(height: controlDiameter)
                .playerGlass(in: .capsule)
                .glassEffectID("player.displayGroup", in: chrome)
                .glassEffectTransition(.matchedGeometry)
            }
            .font(.caption)
            .frame(height: controlDiameter)
        }
        .buttonStyle(.plain)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
            guard height > 0, abs(height - bottomBarHeight) > 0.5 else { return }
            bottomBarHeight = height
        }
    }

    @ViewBuilder
    private var presentedTrackPanel: some View {
        if let request = subtitleSearch {
            OnlineSubtitleSearchView(player: model, contextID: request.id)
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
        } else if let request = subtitleTiming {
            VideoSubtitleTimingView(model: model, contextID: request.id)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        } else {
            NavigationStack {
                trackOptions
                    .navigationTitle("字幕与音轨")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) {
                        Button("完成") { showingTracks = false }
                    } }
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
            .presentationContentInteraction(.scrolls)
        }
    }

    private var trackOptions: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if model.audioOptions.count > 1 {
                    VStack(alignment: .leading, spacing: 0) {
                        Text("音轨").font(.headline)
                        ForEach(model.audioOptions, id: \.self) { option in
                            trackOption(option.displayName, selected: model.selectedAudio == option) {
                                model.selectAudio(option)
                            }
                        }
                    }
                }
                if !model.subtitleOptions.isEmpty || !model.externalSubtitles.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        Text("字幕").font(.headline)
                        trackOption(String(localized: "关闭"), selected: subtitleChoice.wrappedValue == .off) {
                            subtitleChoice.wrappedValue = .off
                        }
                        ForEach(model.subtitleOptions, id: \.self) { option in
                            let choice = SubtitleChoice.embedded(option)
                            trackOption(option.displayName, selected: subtitleChoice.wrappedValue == choice) {
                                subtitleChoice.wrappedValue = choice
                            }
                        }
                        ForEach(Array(model.externalSubtitles.enumerated()), id: \.offset) { index, track in
                            let choice = SubtitleChoice.external(index)
                            trackOption(Self.subtitleName(track, index, failed: model.failedExternal.contains(index)),
                                        selected: subtitleChoice.wrappedValue == choice) {
                                subtitleChoice.wrappedValue = choice
                            }
                        }
                    }
                }
                VStack(alignment: .leading, spacing: 0) {
                    trackAction("搜索在线字幕", systemImage: "magnifyingglass", sheet: .search)
                        .accessibilityIdentifier("player.tracks.online")
                    trackAction("字幕时间偏移与文件", systemImage: "timer", sheet: .timing)
                        .accessibilityIdentifier("player.tracks.timing")
                }
            }
            .padding()
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier("player.trackOptions")
    }

    private func trackAction(_ title: LocalizedStringKey, systemImage: String, sheet: SubtitleTrackDestination) -> some View {
        Button {
            let request = VideoSubtitleSearchRequest(id: model.subtitleContextID)
            switch sheet {
            case .search: subtitleSearch = request
            case .timing: subtitleTiming = request
            }
        } label: {
            Label(title, systemImage: systemImage)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func trackOption(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button {
            action()
            showingTracks = false
        } label: {
            HStack {
                Text(title)
                Spacer()
                if selected { Image(systemName: "checkmark").accessibilityHidden(true) }
            }
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    /// The progress the download queue shows for this episode, once it has a task.
    private var downloadStatus: String? {
        guard let entry = downloads.entry(content: model.content, chapter: model.chapter),
              entry.state != .completed else { return nil }
        return entry.status
    }

    private var downloadButton: some View {
        let entry = downloads.entry(content: model.content, chapter: model.chapter)
        let done = model.isDownloaded || entry?.state == .completed
        let busy = entry?.state == .queued || entry?.state == .running
        return Button {
            Task {
                do {
                    let stream = model.streams.indices.contains(model.streamIndex) ? model.streams[model.streamIndex] : nil
                    try await downloads.enqueue(content: model.content, chapters: [model.chapter],
                                                streamURL: stream?.playbackLeaseId == nil ? stream?.url : nil,
                                                leasedStream: stream.flatMap(VideoDownloadSelection.init(leased:)))
                    setControls(true)
                } catch { downloadError = error.localizedDescription }
            }
        } label: {
            Image(systemName: done ? "checkmark.circle.fill" : (busy ? "arrow.down.circle.dotted" : "arrow.down.circle"))
                .font(.title3)
                .frame(width: controlDiameter, height: controlDiameter)
                .contentShape(Rectangle())
        }
        .disabled(done || busy)
        .accessibilityLabel(done ? String(localized: "本集已下载") : String(localized: "下载本集"))
        .accessibilityIdentifier("player.download")
        .accessibilityFocused($focusedControl, equals: .download)
    }

    private var subtitleChoice: Binding<SubtitleChoice> {
        Binding(
            get: {
                if let index = model.selectedExternal { return .external(index) }
                return model.selectedSubtitle.map(SubtitleChoice.embedded) ?? .off
            },
            set: { choice in
                switch choice {
                case .off: model.selectSubtitle(nil)
                case .embedded(let option): model.selectSubtitle(option)
                case .external(let index): model.selectExternalSubtitle(index)
                }
            }
        )
    }

    // MARK: Visibility

    private func showStreamPicker() {
        hideTask?.cancel()
        highlightedStream = model.streamIndex
        // Freeze episode rows for this presentation. Playback and automatic fallback may update the checkmark,
        // but periodic playhead updates must not replace the list or its scroll state.
        streamPicker = VideoStreamPickerRequest(chapterID: model.chapter.id, options:
            model.streams.enumerated().map { index, stream in
                VideoStreamPickerRequest.Option(index: index, title: Self.streamName(stream, index), url: stream.url)
            })
    }

    private var playerInteractionAvailable: Bool {
        !screenLocked && model.player != nil && model.error == nil &&
        scenePhase == .active && !showingTracks && !showingEpisodes && streamPicker == nil &&
        subtitleSearch == nil && subtitleTiming == nil && !noting && downloadError == nil && noteMessage == nil
    }

    private var canUseSurfaceGestures: Bool {
        playerInteractionAvailable && !voiceOver && !isScrubbing
    }

    private var canUseTimeline: Bool {
        playerInteractionAvailable && !model.temporarilyFast
    }

    private func handleDoubleTap(_ fraction: CGFloat) {
        guard canUseSurfaceGestures else { return }
        let action = VideoGestureAction.doubleTap(at: fraction, seekEnabled: model.doubleTapSeek)
        switch action {
        case .backward: model.skip(by: -Double(model.seekBackwardSeconds))
        case .forward: model.skip(by: Double(model.seekForwardSeconds))
        case .togglePlayback: model.togglePlay()
        }
        gestureFeedback = action
        feedbackTask?.cancel()
        feedbackTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(0.8))
            guard !Task.isCancelled else { return }
            gestureFeedback = nil
        }
        scheduleHide()
    }

    private func setLocked(_ locked: Bool) {
        guard !locked || (model.player != nil && model.error == nil) else { return }
        screenLocked = locked
        model.endFastHold()
        feedbackTask?.cancel()
        gestureFeedback = nil
        hideTask?.cancel()
        controlsVisible = !locked
        focusedControl = locked && voiceOver ? .unlock : nil
        if !locked { scheduleHide() }
    }

    private var lockedControls: some View {
        VStack {
            HStack {
                Spacer()
                Button("解锁", systemImage: "lock.fill") { setLocked(false) }
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 12)
                    .frame(height: controlDiameter)
                    .contentShape(Capsule())
                    .playerGlass(in: .capsule)
                    .accessibilityLabel("解锁播放控件")
                    .accessibilityIdentifier("player.unlock")
                    .accessibilityFocused($focusedControl, equals: .unlock)
            }
            Spacer()
        }
        .padding(12)
        .foregroundStyle(.white)
        .buttonStyle(.plain)
    }

    private var gestureIndicator: some View {
        HStack {
            if gestureFeedback != .backward || model.temporarilyFast { Spacer(minLength: 0) }
            if model.temporarilyFast {
                Label("2×", systemImage: "forward.fill")
            } else if let action = gestureFeedback {
                switch action {
                case .backward: Label("−\(model.seekBackwardSeconds)s", systemImage: "gobackward")
                case .forward: Label("+\(model.seekForwardSeconds)s", systemImage: "goforward")
                case .togglePlayback: Image(systemName: model.isPlaying ? "play.fill" : "pause.fill")
                }
            }
            if gestureFeedback != .forward || model.temporarilyFast { Spacer(minLength: 0) }
        }
        .font(.subheadline.weight(.semibold))
        .foregroundStyle(.white)
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .padding(.top, 66)
        .opacity(model.temporarilyFast || gestureFeedback != nil ? 1 : 0)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .shadow(color: .black, radius: 4)
    }

    private func setControls(_ visible: Bool) {
        guard !screenLocked else { return }
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) { controlsVisible = visible }
        if visible { scheduleHide() } else { hideTask?.cancel() }
    }

    private func refreshAutoHide() {
        if showingTracks || !PlayerControlFocus.allowsAutoHide(focusedControl, voiceOver: voiceOver) {
            hideTask?.cancel()
        } else if controlsVisible, model.isPlaying {
            scheduleHide()
        }
    }

    /// Controls fade out after a few seconds of playback; paused playback keeps them on screen.
    private func scheduleHide() {
        hideTask?.cancel()
        guard !screenLocked, !model.temporarilyFast, PlayerControlFocus.allowsAutoHide(focusedControl, voiceOver: voiceOver),
              streamPicker == nil, !showingEpisodes, subtitleSearch == nil, subtitleTiming == nil,
              !showingTracks else { return }
        hideTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(3.5))
            guard !Task.isCancelled, !screenLocked, !model.temporarilyFast, PlayerControlFocus.allowsAutoHide(focusedControl, voiceOver: voiceOver),
                  model.isPlaying, !isScrubbing,
                  streamPicker == nil, !showingEpisodes, subtitleSearch == nil, subtitleTiming == nil,
                  !showingTracks else { return }
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.3)) { controlsVisible = false }
        }
    }

    static func time(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds > 0 else { return "0:00" }
        let total = Int(seconds)
        return total >= 3600 ? String(format: "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
            : String(format: "%d:%02d", total / 60, total % 60)
    }

    static func rateTitle(_ rate: Float) -> String {
        rate == 1 ? "1×" : String(format: "%g×", rate)
    }
}

private struct VideoStreamPickerRequest: Identifiable {
    struct Option: Identifiable {
        var id: Int { index }
        let index: Int
        let title: String
        let url: String
    }

    let id = UUID()
    let chapterID: String
    let options: [Option]
}

private struct VideoStreamPickerView: View {
    let options: [VideoStreamPickerRequest.Option]
    @Binding var selection: Int
    let choose: (VideoStreamPickerRequest.Option) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(options) { option in
                Button {
                    choose(option)
                    dismiss()
                } label: {
                    HStack(spacing: 12) {
                        Text(option.title).foregroundStyle(.primary)
                        Spacer(minLength: 0)
                        if option.index == selection {
                            Image(systemName: "checkmark")
                                .foregroundStyle(Color.accentColor)
                                .accessibilityHidden(true)
                        }
                    }
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("player.stream.\(option.index)")
                .accessibilityAddTraits(option.index == selection ? .isSelected : [])
            }
            .accessibilityIdentifier("player.streamPicker")
            .navigationTitle("线路")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
    }
}

/// Episode groups use chapter metadata; the stream picker handles the selected episode's hosters/qualities.
private struct VideoEpisodesView: View {
    @ObservedObject var model: VideoPlayerModel
    @Environment(\.dismiss) private var dismiss
    @State private var selectedLine: String?

    init(model: VideoPlayerModel) {
        self.model = model
        _selectedLine = State(initialValue: model.chapter.line)
    }

    var body: some View {
        NavigationStack {
            List {
                if model.lines.count > 1 {
                    Section {
                        Picker("线路", selection: $selectedLine) {
                            ForEach(model.lines, id: \.self) { line in
                                Text(line ?? String(localized: "默认")).tag(line)
                            }
                        }
                        .pickerStyle(.menu)
                        .accessibilityIdentifier("player.episodeLine")
                    }
                }
                Section("剧集") {
                    ForEach(model.episodes(on: selectedLine), id: \.id) { chapter in
                        Button {
                            dismiss()
                            if chapter.id != model.chapter.id { Task { await model.move(to: chapter) } }
                        } label: {
                            HStack {
                                Text(SourceDetailsView.episodeTitle(chapter))
                                Spacer()
                                if chapter.id == model.chapter.id { Image(systemName: "checkmark") }
                            }
                        }
                        .disabled(model.isLoading)
                        .accessibilityIdentifier("player.episode.\(chapter.id)")
                        .accessibilityValue(chapter.id == model.chapter.id ? "正在播放" : "")
                    }
                }
            }
            .navigationTitle("选集")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
    }
}

extension VideoPlayerView {
    static func streamName(_ stream: IosSourcePage, _ index: Int) -> String {
        stream.label?.trimmingCharacters(in: .whitespaces).nilIfEmpty ?? String(localized: "线路 \(index + 1)")
    }

    static func subtitleName(_ track: SubtitleTrack, _ index: Int, failed: Bool) -> String {
        let name = track.displayLabel ?? SubtitleLanguage.title(track.lang) ?? String(localized: "外挂字幕 \(index + 1)")
        return failed ? String(localized: "\(name)（加载失败）") : name
    }
}

private enum SubtitleTrackDestination { case search, timing }

private struct VideoSubtitleSearchRequest: Identifiable {
    let id: UUID
}

private enum SubtitleChoice: Hashable {
    case off
    case embedded(AVMediaSelectionOption)
    case external(Int)
}

/// The tap and pinch target over the video, and its one accessibility element: position, duration and a named action
/// that shows or hides the controls. It reads the clock here so a tick never updates the player layer.
private struct VideoSurface: View {
    let clock: VideoPlaybackClock
    let hasPlayer: Bool
    let controlsVisible: Bool
    let gesturesEnabled: Bool
    let locked: Bool
    let focus: AccessibilityFocusState<PlayerControlFocus?>.Binding
    let toggleControls: () -> Void
    let doubleTap: (CGFloat) -> Void
    let hold: (Bool) -> Void
    let setFill: (Bool) -> Void

    var body: some View {
        VideoGestureSurface(enabled: gesturesEnabled, singleTap: toggleControls, doubleTap: doubleTap,
                            hold: hold, pinch: { setFill($0 > 1) })
            .ignoresSafeArea()
            .accessibilityElement()
            .accessibilityLabel("视频播放区域")
            .accessibilityValue(Text(verbatim: value))
            .accessibilityAction(.default, toggleControls)
            .accessibilityAction(named: Text(controlsVisible ? String(localized: "隐藏控件")
                                                              : String(localized: "显示控件")), toggleControls)
            .accessibilityIdentifier("player.view")
            .accessibilityFocused(focus, equals: .surface)
            .accessibilityHidden(!hasPlayer || locked)
    }

    private var value: String {
        let elapsed = String(localized: "已播放 \(Int(clock.position)) 秒")
        guard clock.duration > 0 else { return elapsed }
        return "\(elapsed) / \(VideoPlayerView.time(clock.duration))"
    }
}

/// Invisible progress text for UI tests; it subscribes to the clock on its own.
private struct VideoPlaybackProgressText: View {
    let clock: VideoPlaybackClock

    var body: some View {
        Text("已播放 \(Int(clock.position)) 秒")
            .font(.caption2).opacity(0.01).allowsHitTesting(false)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            .accessibilityIdentifier("player.position")
    }
}

/// Scrubber row: elapsed time, slider, and duration. The parent never reads the clock, so a periodic tick does not
/// rebuild the top bar, center controls, or bottom tool rows.
private struct VideoProgressRow: View {
    let clock: VideoPlaybackClock
    let asset: AVAsset?
    let interactive: Bool
    @State private var preview: VideoTimelinePoint?
    @State private var thumbnails = VideoScrubPreviewSession()
    let focus: AccessibilityFocusState<PlayerControlFocus?>.Binding
    let onEditingChanged: (Bool) -> Void
    let onCommit: (Double) -> Void
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver

    private var enabled: Bool { interactive && clock.duration > 0 }

    var body: some View {
        let current = preview?.seconds ?? clock.position
        HStack(spacing: 10) {
            Text(VideoPlayerView.time(current)).font(.caption.monospacedDigit()).fixedSize()
            VideoTimelineSlider(position: current, duration: clock.duration, enabled: enabled, onPreview: { value in
                // The native slider is never replaced mid-touch. Only this small progress row observes previews.
                if let value {
                    guard enabled else { return }
                    let starting = preview == nil
                    preview = value
                    thumbnails.preview(asset: asset, position: value.seconds, duration: clock.duration)
                    if starting { onEditingChanged(true) }
                } else {
                    finishPreview()
                }
            }, onCommit: { value in
                guard enabled else { return }
                onCommit(value)
            })
                .frame(maxWidth: .infinity, minHeight: 44)
                .overlay(alignment: .topLeading) {
                    // The overlay never enlarges the hit area or consumes the active touch. Centre it on the
                    // native thumb, clamping at the track's edges in both portrait and landscape.
                    GeometryReader { geometry in
                        if let preview, enabled, geometry.size.width > 0 {
                            let width = min(thumbnails.frame == nil ? 100.0 : 160.0, geometry.size.width)
                            let center = min(geometry.size.width - width / 2,
                                             max(width / 2, geometry.size.width * preview.anchor))
                            VideoScrubPreviewCard(frame: thumbnails.frame, time: preview.seconds,
                                                  loading: thumbnails.loading, width: width)
                                .frame(width: width, height: 122, alignment: .bottom)
                                .offset(x: center - width / 2, y: -128)
                        }
                    }
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                }
                // Seconds for VoiceOver only: UI tests adjust the slider through its default percentage value.
                .accessibilityValue(Text("已播放 \(Int(current)) 秒"), isEnabled: voiceOver)
                .accessibilityIdentifier("player.scrubber")
                .accessibilityFocused(focus, equals: .scrubber)
            Text(VideoPlayerView.time(clock.duration)).font(.caption.monospacedDigit()).fixedSize()
        }
        .onChange(of: enabled) { _, available in if !available { finishPreview() } }
        .onDisappear { thumbnails.reset() }
    }

    private func finishPreview() {
        let wasEditing = preview != nil
        preview = nil
        thumbnails.end()
        if wasEditing { onEditingChanged(false) }
    }
}

/// One compact card, expanding only when an actual, current frame is available. No fake video image, no
/// dependency on stream support; the time-only capsule is also the fallback for slow or inaccessible media.
private struct VideoScrubPreviewCard: View {
    let frame: VideoScrubPreviewSession.Frame?
    let time: Double
    let loading: Bool
    let width: CGFloat

    var body: some View {
        VStack(spacing: 0) {
            if let frame {
                Image(decorative: frame.image, scale: 1)
                    .resizable()
                    .scaledToFit()
                    .frame(width: width, height: width * 9 / 16)
                    .background(.black)
            }
            HStack(spacing: 6) {
                if loading && frame == nil {
                    ProgressView().tint(.white).controlSize(.mini)
                }
                Text(VideoPlayerView.time(time))
                    .font(.caption.monospacedDigit().weight(.semibold))
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
        }
        .foregroundStyle(.white)
        .frame(width: width)
        .background(.black.opacity(0.78))
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(.white.opacity(0.25), lineWidth: 1) }
        .shadow(color: .black.opacity(0.4), radius: 6, y: 3)
    }
}

/// External subtitle text over the video, above the controls' bottom bar while they are shown.
private struct SubtitleOverlay: View {
    let text: String
    let bottomInset: CGFloat

    var body: some View {
        Text(text)
            .font(.system(.title3, weight: .semibold))
            .foregroundStyle(.white)
            .multilineTextAlignment(.center)
            .shadow(color: .black.opacity(0.9), radius: 2)
            .padding(.horizontal, 10).padding(.vertical, 4)
            .background(.black.opacity(0.4), in: RoundedRectangle(cornerRadius: 6))
            .padding(.horizontal, 24)
            .padding(.bottom, bottomInset)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .allowsHitTesting(false)
            .animation(.easeInOut(duration: 0.2), value: bottomInset)
            .accessibilityIdentifier("player.subtitle")
    }
}

/// Source subtitle labels are codes ("en", "pt-BR") or names ("English", "Español (España)").
enum SubtitleLanguage {
    static func title(_ lang: String) -> String? {
        let value = lang.trimmingCharacters(in: .whitespaces)
        guard !value.isEmpty else { return nil }
        if value.count <= 8, let code = SourceLanguage.code(of: value),
           let name = Locale.current.localizedString(forLanguageCode: code), name.lowercased() != code {
            return value.contains("-") || value.contains("_") ? SourceLanguage.title(value) : name
        }
        return value
    }

    /// The track to turn on: the viewer's last choice, then one of their languages, then the first one.
    static func preferredIndex(_ labels: [String], last: String?) -> Int? {
        guard !labels.isEmpty else { return nil }
        if let last, let index = labels.firstIndex(of: last) { return index }
        return labels.firstIndex { label in
            let lowered = label.lowercased()
            return SourceLanguage.preferred.contains { code in
                if SourceLanguage.code(of: lowered) == code && lowered.count <= 8 { return true }
                // Names in English, the language itself, or the device language.
                return [Locale(identifier: "en"), Locale(identifier: code), Locale.current].contains { locale in
                    locale.localizedString(forLanguageCode: code).map { lowered.hasPrefix($0.lowercased()) } ?? false
                }
            }
        } ?? 0
    }
}

/// A side-loaded subtitle of the current stream, copied out of the shared page model.
struct SubtitleTrack: Hashable, Sendable {
    let url: String
    let lang: String
    let headers: [String: String]
    let displayLabel: String?

    init(url: String, lang: String, headers: [String: String], displayLabel: String? = nil) {
        self.url = url
        self.lang = lang
        self.headers = headers
        self.displayLabel = displayLabel
    }
}

extension SubtitleTrack {
    init(_ track: IosExternalTrack) { self.init(url: track.url, lang: track.lang, headers: track.headers) }
}

/// Downloads a subtitle file with the stream's headers (sites check Referer on every request) plus the track's own.
enum SubtitleFile {
    static let maximumBytes = 8 * 1024 * 1024

    static func readBounded(_ url: URL) throws -> Data {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var data = Data()
        while let chunk = try handle.read(upToCount: min(64 * 1024, maximumBytes + 1 - data.count)), !chunk.isEmpty {
            data.append(chunk)
            guard data.count <= maximumBytes else { throw CocoaError(.fileReadCorruptFile) }
        }
        guard !data.isEmpty else { throw CocoaError(.fileReadCorruptFile) }
        return data
    }

    static func downloadRaw(_ track: SubtitleTrack, streamHeaders: [String: String], fileName: String? = nil) async throws -> IosRawSubtitle {
        guard let url = URL(string: track.url) else { throw URLError(.badURL) }
        let data: Data
        if url.isFileURL {
            data = try await Task.detached(priority: .userInitiated) { try readBounded(url) }.value
        } else {
            var request = URLRequest(url: url, timeoutInterval: 30)
            for (name, value) in streamHeaders.merging(track.headers, uniquingKeysWith: { _, own in own }) {
                request.setValue(value, forHTTPHeaderField: name)
            }
            let (body, response) = try await URLSession.shared.bytes(for: request)
            if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
                throw URLError(.badServerResponse)
            }
            guard response.expectedContentLength <= Int64(maximumBytes) else { throw CocoaError(.fileReadCorruptFile) }
            var bounded = Data()
            for try await byte in body {
                guard bounded.count < maximumBytes else { throw CocoaError(.fileReadCorruptFile) }
                bounded.append(byte)
            }
            data = bounded
        }
        guard let raw = IosSubtitleFiles.companion.raw(fileName: fileName ?? url.lastPathComponent, bytes: data) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        return raw
    }
}

/// Local preference only: exact hashed stream/episode/track identity, no plaintext metadata or cloud backup.
@MainActor
private enum SubtitleOffsetStorage {
    static func offset(_ key: String) -> Int64 { read().offset(key: key) }

    static func remember(key: String, offset: Int64) {
        var directory = location().deletingLastPathComponent()
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            var resources = URLResourceValues()
            resources.isExcludedFromBackup = true
            try directory.setResourceValues(resources)
            let records = read()
            records.remember(key: key, offsetMillis: offset)
            try Data(records.encode().utf8).write(to: location(), options: .atomic)
        } catch {
            // The active session still uses the offset. Storage errors must not interrupt playback.
        }
    }

    private static func location() -> URL {
        URL.applicationSupportDirectory
            .appendingPathComponent("SubtitleTiming", isDirectory: true)
            .appendingPathComponent("offsets.txt")
    }

    private static func read() -> IosSubtitleOffsets {
        let url = location()
        guard let count = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, count <= 16_384,
              let text = try? String(contentsOf: url, encoding: .utf8) else {
            return IosSubtitleOffsets.companion.decode(text: "")
        }
        return IosSubtitleOffsets.companion.decode(text: text)
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

/// System Picture in Picture for the player layer; observable so the button appears only when PiP is possible.
@Observable
final class PictureInPicture: NSObject, AVPictureInPictureControllerDelegate {
    private(set) var isPossible = false
    private var controller: AVPictureInPictureController?
    private var observation: NSKeyValueObservation?
    private var transitionInProgress = false

    func attach(_ layer: AVPlayerLayer) {
        guard controller?.playerLayer !== layer, AVPictureInPictureController.isPictureInPictureSupported() else { return }
        transitionInProgress = false
        let controller = AVPictureInPictureController(playerLayer: layer)
        controller?.delegate = self
        controller?.canStartPictureInPictureAutomaticallyFromInline = true
        observation = controller?.observe(\.isPictureInPicturePossible, options: [.initial, .new]) { [weak self] pip, _ in
            let possible = pip.isPictureInPicturePossible
            DispatchQueue.main.async { self?.isPossible = possible }
        }
        self.controller = controller
    }

    var isPresenting: Bool {
        transitionInProgress || controller?.isPictureInPictureActive == true ||
        controller?.isPictureInPictureSuspended == true
    }

    func start() {
        guard let controller, controller.isPictureInPicturePossible else { return }
        transitionInProgress = true
        controller.startPictureInPicture()
    }

    func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        guard controller === pictureInPictureController else { return }
        transitionInProgress = true
    }

    func pictureInPictureControllerDidStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        guard controller === pictureInPictureController else { return }
        transitionInProgress = false
    }

    func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController,
                                    failedToStartPictureInPictureWithError error: Error) {
        guard controller === pictureInPictureController else { return }
        transitionInProgress = false
    }

    func pictureInPictureControllerWillStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        guard controller === pictureInPictureController else { return }
        transitionInProgress = true
    }

    func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        guard controller === pictureInPictureController else { return }
        transitionInProgress = false
    }
}

/// A manual player rotation changes the entire window scene, not just the player.
@MainActor
private final class PlayerScreenRotation {
    private weak var scene: UIWindowScene?
    private var entryDirection: UIInterfaceOrientationMask?
    private var requestedRotation = false

    func attach(to windowScene: UIWindowScene) {
        guard scene == nil || scene === windowScene else { return }
        scene = windowScene
        if entryDirection == nil {
            entryDirection = Self.direction(for: windowScene.effectiveGeometry.interfaceOrientation)
        }
    }

    func toggle() {
        guard let scene else { return }
        let current = scene.effectiveGeometry.interfaceOrientation
        // The window can attach before its geometry is known. Do not rotate without a restorable direction.
        if entryDirection == nil { entryDirection = Self.direction(for: current) }
        guard entryDirection != nil else { return }
        requestedRotation = true
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: current.isLandscape ? .portrait : .landscape))
    }

    func restore() {
        guard let scene, let entryDirection, requestedRotation else { return }
        requestedRotation = false
        // Request it even if geometry still shows the original orientation: a rotate request may be in flight.
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: entryDirection))
    }

    private static func direction(for orientation: UIInterfaceOrientation) -> UIInterfaceOrientationMask? {
        switch orientation {
        case .portrait: .portrait
        case .portraitUpsideDown: .portraitUpsideDown
        case .landscapeLeft: .landscapeLeft
        case .landscapeRight: .landscapeRight
        default: nil
        }
    }
}

private struct PlayerRotationWindowProbe: UIViewRepresentable {
    let rotation: PlayerScreenRotation

    func makeUIView(context: Context) -> Probe {
        let view = Probe()
        view.rotation = rotation
        return view
    }

    func updateUIView(_ uiView: Probe, context: Context) {
        uiView.rotation = rotation
        if let scene = uiView.window?.windowScene { rotation.attach(to: scene) }
    }

    final class Probe: UIView {
        weak var rotation: PlayerScreenRotation?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if let scene = window?.windowScene { rotation?.attach(to: scene) }
        }
    }
}

/// AVPlayerLayer host: aspect fit, or fill when toggled.
private struct PlayerLayerView: UIViewRepresentable {
    let player: AVPlayer
    let fill: Bool
    let pip: PictureInPicture
    let pausedLayerRefresh: Int

    final class LayerView: UIView {
        var lastPausedLayerRefresh = 0
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }

    func makeUIView(context: Context) -> LayerView {
        let view = LayerView()
        view.backgroundColor = .black
        view.playerLayer.player = player
        view.lastPausedLayerRefresh = pausedLayerRefresh
        pip.attach(view.playerLayer)
        return view
    }

    func updateUIView(_ view: LayerView, context: Context) {
        if view.playerLayer.player !== player {
            view.playerLayer.player = player
            view.lastPausedLayerRefresh = pausedLayerRefresh
        } else if view.lastPausedLayerRefresh != pausedLayerRefresh {
            view.lastPausedLayerRefresh = pausedLayerRefresh
            // Preroll has completed the actual seek. iOS may still retain its old paused surface.
            // Refresh the attachment, not the AVPlayer, item, layer, UI hierarchy or PiP controller.
            if player.timeControlStatus == .paused, player.rate == 0, !player.isExternalPlaybackActive,
               !pip.isPresenting, view.window?.windowScene?.activationState == .foregroundActive {
                view.playerLayer.player = nil
                view.playerLayer.player = player
            }
        }
        view.playerLayer.videoGravity = fill ? .resizeAspectFill : .resizeAspect
        pip.attach(view.playerLayer)
    }
}

/// The system AirPlay route button.
private struct AirPlayButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.tintColor = .white
        view.activeTintColor = .systemBlue
        view.prioritizesVideoDevices = true
        return view
    }

    func updateUIView(_ view: AVRoutePickerView, context: Context) {}
}

/// Menu reads the clock locally; elapsed seconds must not rebuild the player's control hierarchy.
private struct VideoMarkerMenu: View {
    let markers: VideoSkipMarkers
    let clock: VideoPlaybackClock
    let readOnly: Bool
    let toggle: (VideoSkipMarkers.Kind) -> Void
    var body: some View {
        Section("跳过片头片尾 · 此作品") {
            VideoMarkerButton(kind: .intro, markers: markers, clock: clock, readOnly: readOnly, inline: false, toggle: toggle)
            VideoMarkerButton(kind: .outro, markers: markers, clock: clock, readOnly: readOnly, inline: false, toggle: toggle)
        }
    }
}

private struct VideoMarkerButton: View {
    let kind: VideoSkipMarkers.Kind
    let markers: VideoSkipMarkers
    let clock: VideoPlaybackClock
    let readOnly: Bool
    let inline: Bool
    let toggle: (VideoSkipMarkers.Kind) -> Void
    var body: some View {
        let saved = markers.value(for: kind)
        let title: String = switch (kind, saved) {
        case (.intro, .none): String(localized: "标记片头结束")
        case (.outro, .none): String(localized: "标记片尾开始")
        case let (.intro, .some(time)): String(localized: "清除片头标记（\(VideoPlayerView.time(time))）")
        case let (.outro, .some(time)): String(localized: "清除片尾标记（\(VideoPlayerView.time(time))）")
        }
        let icon = kind == .intro ? "MarkIntro" : "MarkOutro"
        let identifier = kind == .intro ? "player.markIntro" : "player.markOutro"
        Button { toggle(kind) } label: {
            if inline {
                HStack(spacing: 4) {
                    Image(icon).renderingMode(.template)
                    if let saved {
                        Text(verbatim: VideoPlayerView.time(saved))
                            .font(.caption.monospacedDigit().weight(.semibold))
                            .fixedSize()
                    }
                }
                .padding(.horizontal, saved == nil ? 0 : 8)
                .frame(minWidth: 36, minHeight: 36)
                .background {
                    if saved != nil { Capsule().fill(.white.opacity(0.22)) }
                }
                .foregroundStyle(.white)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
            } else {
                Label { Text(verbatim: title) } icon: { Image(icon) }
            }
        }
        .disabled(readOnly || !markers.canToggle(kind, position: clock.position, duration: clock.duration))
        .accessibilityLabel(Text(verbatim: title))
        .accessibilityAddTraits(saved == nil ? [] : .isSelected)
        .accessibilityIdentifier(inline ? identifier + ".inline" : identifier)
    }
}
