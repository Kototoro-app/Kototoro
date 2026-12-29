import SwiftUI

@main
struct KototoroApp: App {
    @UIApplicationDelegateAdaptor private var delegate: AppDelegate
    /// Read here it aggregates every window: active while any is, background only once all are.
    @Environment(\.scenePhase) private var scenePhase

    init() {
        OfflineLanguageModel.reserveAddresses()
        let process = ProcessInfo.processInfo
        if process.arguments.contains("-ui-testing")
            || UserDefaults.standard.bool(forKey: "tracking.cache.reset")
            || process.environment["KOTOTORO_RESET_TRACKING_CACHE"] == "1" {
            TrackingDiscoveryCache.clearAll()
        }
        ReaderHitchMetrics.shared.start()
        BackgroundSync.shared.register()
        BackgroundUpdates.shared.register()
        VideoTransfers.shared.reconnect()
    }

    var body: some Scene {
        WindowGroup {
            ContentView(session: AppSession.shared)
                .scrollEdgeEffectStyle(.soft, for: .top)
                .modifier(AppLockGate())
        }
        .commands { ReaderCommands() }
        // A refresh asked for before checks moved to a processing task: ask for that one instead.
        .backgroundTask(.appRefresh(BackgroundUpdates.legacyIdentifier)) { await BackgroundUpdates.shared.schedule() }
        .onChange(of: scenePhase) { _, phase in AppSession.shared.phaseChanged(phase) }
    }
}

enum ReaderMenuCommand {
    case nextPage, previousPage, nextChapter, previousChapter, contents, settings, toggleControls
}

/// What the focused window's reader offers the "阅读" menu. Each window publishes its own, so a command never reaches
/// another window's reader.
struct ReaderMenuActions: Equatable {
    let hasPreviousChapter: Bool
    let hasNextChapter: Bool
    let controlsVisible: Bool
    /// Everything else [perform] captured by value: a change publishes the new closure.
    let context: String
    let perform: @MainActor (ReaderMenuCommand) -> Void

    static func == (left: Self, right: Self) -> Bool {
        left.hasPreviousChapter == right.hasPreviousChapter && left.hasNextChapter == right.hasNextChapter
            && left.controlsVisible == right.controlsVisible && left.context == right.context
    }
}

extension FocusedValues {
    @Entry var readerMenuActions: ReaderMenuActions?
}

/// The readers' menu bar commands. Arrows and space stay with the readers' own key handling, so only combinations with
/// Command and Option, which that handling ignores, are bound.
struct ReaderCommands: Commands {
    @FocusedValue(\.readerMenuActions) private var actions

    var body: some Commands {
        CommandMenu("阅读") {
            Button("下一页") { actions?.perform(.nextPage) }.disabled(actions == nil)
            Button("上一页") { actions?.perform(.previousPage) }.disabled(actions == nil)
            Divider()
            Button("下一章") { actions?.perform(.nextChapter) }
                .keyboardShortcut(.downArrow, modifiers: [.command, .option])
                .disabled(actions?.hasNextChapter != true)
            Button("上一章") { actions?.perform(.previousChapter) }
                .keyboardShortcut(.upArrow, modifiers: [.command, .option])
                .disabled(actions?.hasPreviousChapter != true)
            Divider()
            Button("章节列表") { actions?.perform(.contents) }
                .keyboardShortcut("t", modifiers: [.command, .option])
                .disabled(actions == nil)
            Button("阅读设置") { actions?.perform(.settings) }
                .keyboardShortcut("r", modifiers: [.command, .option])
                .disabled(actions == nil)
            Button(actions?.controlsVisible == false ? "显示控件" : "隐藏控件") { actions?.perform(.toggleControls) }
                .keyboardShortcut("b", modifiers: [.command, .option])
                .disabled(actions == nil)
        }
    }
}

/// What all windows share. Deliberately not observable: a window passes the download queue on without being
/// rebuilt on each of its progress reports.
@MainActor
final class AppSession {
    static let shared = AppSession()

    let library = LibraryModel.shared
    let sources = SourcesModel.shared
    let repositories = RepositoriesModel.shared
    let storage = ReaderStorageModel()
    let downloads = ReaderDownloadQueue(file: NativeSourceTransport.downloadQueueFile)
    private var startup: Task<Void, Never>?
    private var attached = false

    /// Every window asks, the work runs once. It is not the asking window's task, so closing that window leaves it
    /// running. Only a database that failed to open is tried again by the next request.
    func start() async {
        if let startup { return await startup.value }
        let task = Task { await run() }
        startup = task
        await task.value
    }

    private func run() async {
        try? library.open()
        // Records load alongside the rest; this also reports why the database did not open.
        async let records: Void = library.load()
        guard let database = library.library else {
            await records
            startup = nil
            return
        }
        // Once for all windows, and beside the rest of startup rather than ahead of it.
        Task { await library.googleDrive.sync(library, trigger: .launch) }
        await downloads.prepare()
        // Once only: recovering removals while the worker runs would block the queue as busy.
        await storage.prepare(queue: downloads)
        // Works keep their "downloaded" mark from the files once their finished tasks are cleared from the queue.
        if let store = storage.store { Task { await downloads.loadStoredChapters(from: store) } }
        sources.attach(database)
        repositories.attach(library: database, sources: sources)
        attached = true
        if let runtime = sources.runtime { downloads.attach(runtime: runtime) }
        await sources.load()
        await library.refresh()
        await storage.trimAutomatically()
        await CustomSpaceStore.shared.load(database)
        if ProcessInfo.processInfo.environment["KOTOTORO_RUN_UPDATE_REFRESH"] == "1" { await BackgroundUpdates.shared.run() }
        await repositories.checkForUpdates(force: false)
        await records
    }

    func phaseChanged(_ phase: ScenePhase) {
        if phase == .background {
            let save = ReaderBackgroundSave()
            save.begin(name: "pause-downloads")
            Task {
                defer { save.end() }
                await downloads.setForeground(false)
            }
            BackgroundUpdates.shared.schedule()
            BackgroundSync.shared.schedule()
        } else if phase == .active {
            Task { await downloads.setForeground(true) }
            // The app can turn active before the first window has attached anything; startup checks then, and an
            // earlier check would find no repositories yet and still count as one.
            guard attached else { return }
            Task { await repositories.checkForUpdates(force: false) }
            Task { await library.googleDrive.sync(library, trigger: .launch) }
            Task { await WebDavConfig.backUpIfDue(library.library) }
        }
    }
}

/// Episode transfers finish in the system's background sessions; the system relaunches the app to hand them over.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        VideoTransfers.shared.handleEvents(identifier, done: completionHandler)
    }
}
