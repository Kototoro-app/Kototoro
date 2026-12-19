import SwiftUI

@main
struct KototoroApp: App {
    @UIApplicationDelegateAdaptor private var delegate: AppDelegate
    /// Read here it aggregates every window: active while any is, background only once all are.
    @Environment(\.scenePhase) private var scenePhase

    init() {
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
        // A refresh asked for before checks moved to a processing task: ask for that one instead.
        .backgroundTask(.appRefresh(BackgroundUpdates.legacyIdentifier)) { await BackgroundUpdates.shared.schedule() }
        .onChange(of: scenePhase) { _, phase in AppSession.shared.phaseChanged(phase) }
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
