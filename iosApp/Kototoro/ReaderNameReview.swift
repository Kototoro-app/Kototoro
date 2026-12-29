import Combine
import KototoroShared
import SwiftUI

struct ReviewPage {
    let revision: UUID
    let source: String
    let target: String
    let lines: [IosReviewLine]
}

/// One check: a single question to the AI interface that the user set up.
final class NameReviewRequest: IosLanguageModel, @unchecked Sendable {
    private let client: AITranslationClient
    private let isCurrent: @MainActor () -> Bool
    private let lock = NSLock()
    private var task: Task<Void, Never>?
    private var stopped = false
    private var message: String?

    init(configuration: AITranslationClient.Configuration, isCurrent: @escaping @MainActor () -> Bool) {
        client = AITranslationClient(configuration: configuration)
        self.isCurrent = isCurrent
    }

    var isStopped: Bool { lock.withLock { stopped } }
    /// Why the interface did not answer.
    var problem: String? { lock.withLock { message } }

    func stop() { lock.withLock { stopped = true; task?.cancel() } }

    func answer(prompt: String, completion: @escaping (String?, String?) -> Void) {
        let started = Task { [self] in
            guard !isStopped, await isCurrent() else {
                stop()
                completion(nil, "Cancelled")
                return
            }
            do {
                completion(try await client.answer(prompt), nil)
            } catch {
                let reason = error.localizedDescription
                lock.withLock { message = reason }
                completion(nil, "Review failed")
            }
        }
        lock.withLock {
            task = started
            if stopped { started.cancel() }
        }
    }
}

/// One read-only sheet. Its identity also distinguishes a return to the same chapter, page and rendering.
@MainActor
final class ReaderNameReview: ObservableObject, Identifiable {
    enum Phase {
        case loading, unavailable, empty, ready, checking, cancelled, stale, failed
        case result(IosReviewResult)
    }

    let id = UUID()
    let key: String?
    let pageTitle: String
    @Published private(set) var phase = Phase.loading
    @Published private(set) var selection = 0
    /// What the interface answered instead of a result.
    @Published private(set) var problem: String?
    private weak var model: SourceReaderModel?
    private weak var library: IosLibrary?
    private let space = activeSpace
    private var page: ReviewPage?
    private var review: IosNameReview?
    private var job: NameReviewRequest?
    private var task: Task<Void, Never>?

    private static var activeSpace: String? {
        let defaults = UserDefaults.standard
        guard defaults.object(forKey: ContentSpace.enabledKey) as? Bool ?? true else { return nil }
        return defaults.string(forKey: ContentSpace.key) ?? ""
    }

    init(model: SourceReaderModel) {
        self.model = model
        library = model.library
        pageTitle = model.pageDescription(at: model.windowIndex)
        key = model.focusedReviewKey
        page = key.flatMap { model.focusedReviewPage(key: $0) }
        model.translator.nameReview = self
    }

    var count: Int { review?.candidates.count ?? 0 }
    var candidate: IosReviewCandidate? {
        guard let review, review.candidates.indices.contains(selection) else { return nil }
        return review.candidates[selection]
    }

    private var isCurrent: Bool {
        guard let model, let library, model.library === library, model.translator.nameReview === self,
              Self.activeSpace == space, let key, let page, let now = model.focusedReviewPage(key: key) else {
            return false
        }
        return now.revision == page.revision && now.lines.map(\.index) == page.lines.map(\.index)
    }

    func prepare() async {
        guard case .loading = phase else { return }
        guard let model, let library, let page, isCurrent else { phase = .unavailable; return }
        do {
            // The reader gates privacy, focus and actual display before projecting any text.
            let prepared = try await library.glossary.prepareNameReview(
                content: model.content, revision: id.uuidString, source: page.source, target: page.target,
                lines: page.lines, incognito: model.incognito, pure: SourceReaderModel.pureBuild)
            guard !Task.isCancelled, isCurrent else { prepared.close(); invalidate(); return }
            review = prepared
            prepared.observeGlossary { [weak self] in self?.invalidate() }
            switch prepared.status {
            case "READY": phase = .ready
            case "NO_CANDIDATES": phase = .empty
            default: phase = .unavailable
            }
        } catch {
            if isCurrent { phase = .failed } else { invalidate() }
        }
    }

    func select(_ index: Int) {
        guard (0..<count).contains(index), selection != index else { return }
        guard isCurrent else { invalidate(); return }
        cancel()
        selection = index
        phase = .ready
    }

    /// Sends the chosen bubble to the interface. Only ever called by the button that says so.
    func check() {
        guard job == nil, let review, candidate != nil, let configuration = AITranslationSettings.configuration else { return }
        guard isCurrent else { invalidate(); return }
        let index = selection
        let request = NameReviewRequest(configuration: configuration) { [weak self] in
            self?.selection == index && self?.isCurrent == true
        }
        job = request
        problem = nil
        phase = .checking
        // Kotlin/Native's suspend export can finish after Swift cancellation. Let that call release its
        // shared single-flight guard before asking about a different bubble.
        let previous = task
        task = Task { [weak self] in
            await previous?.value
            guard !Task.isCancelled, self?.job === request else { return }
            let result = try? await review.check(index: Int32(index), model: request)
            guard let self, !Task.isCancelled, self.job === request, self.selection == index else { return }
            self.job = nil
            self.task = nil
            guard self.isCurrent, result?.status != "STALE" else { self.invalidate(); return }
            self.problem = request.problem
            if request.isStopped { self.phase = .cancelled }
            else if let result { self.phase = .result(result) }
            else { self.phase = .failed }
        }
    }

    func cancel() {
        job?.stop()
        job = nil
        task?.cancel()
        phase = .cancelled
    }

    func validate() {
        if page != nil && !isCurrent { invalidate() }
    }

    func invalidate() {
        if case .stale = phase { return }
        cancel()
        task = nil
        review?.close()
        review = nil
        page = nil
        phase = .stale
        if model?.translator.nameReview === self { model?.translator.nameReview = nil }
    }
}

struct ReaderNameReviewSheet: View {
    @ObservedObject var review: ReaderNameReview
    @Environment(\.dismiss) private var dismiss
    @State private var configuration = AITranslationSettings.configuration
    @State private var settingUp = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(review.pageTitle).font(.headline)
                    Text("只给出建议，不会更改译文或词库。").font(.footnote).foregroundStyle(.secondary)
                }
                if let candidate = review.candidate {
                    Section {
                        if review.count > 1 {
                            Picker("候选", selection: Binding(get: { review.selection }, set: review.select)) {
                                ForEach(0..<review.count, id: \.self) { index in
                                    Text("第 \(index + 1) 处").tag(index)
                                }
                            }
                            .accessibilityIdentifier("reader.review.candidate")
                        }
                        line("原句", candidate.focus.source)
                        line("原译", candidate.focus.shown)
                        line("本书词条", "\(candidate.term.original) → \(candidate.term.translation)")
                    } header: {
                        Text("气泡 \(Int(candidate.focus.index) + 1)")
                    }
                }
                outcome
            }
            .navigationTitle("检查本页译名")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭", action: close) }
            }
        }
        .sheet(isPresented: $settingUp, onDismiss: { configuration = AITranslationSettings.configuration }) {
            TranslationModelSheetView(page: .api)
        }
        .task { await review.prepare() }
        .onDisappear { review.invalidate() }
        .onReceive(NotificationCenter.default.publisher(for: UserDefaults.didChangeNotification)
            .receive(on: RunLoop.main)) { _ in review.validate() }
    }

    @ViewBuilder private var outcome: some View {
        switch review.phase {
        case .loading: ProgressView("正在读取本书词条…")
        case .unavailable:
            Text("请将日文漫画译为简体中文，并确保本书有有效词条且本页有完整可见的译文。")
        case .empty: Text("本页可见的译文中没有需要检查的译名。")
        case .ready: checkButton
        case .checking:
            ProgressView("正在检查…")
            Button("取消检查", role: .cancel) { review.cancel() }
        case .cancelled:
            Text("已取消检查。")
            checkButton
        case .stale: Text("页面或设置已变化，请关闭后重新检查。")
        case .failed: failure
        case .result(let result):
            if !result.evidence.isEmpty {
                Section("原文证据") {
                    ForEach(result.evidence, id: \.index) { item in
                        line("气泡 \(Int(item.index) + 1)", item.source)
                    }
                }
            }
            if result.status == "PREVIEW", let old = result.old, let proposed = result.proposed,
               let term = review.candidate?.term {
                Section("建议") {
                    Text("将「\(old)」改为「\(term.translation)」").font(.headline)
                    Text(proposed)
                }
                Button("保留原译", action: close)
            } else if result.status == "KEEP" {
                Text("建议保留原译。")
            } else if result.status == "INSUFFICIENT_EVIDENCE" {
                Text("证据不足，无法确定译名。")
            } else {
                failure
            }
        }
    }

    @ViewBuilder private var failure: some View {
        Text("检查失败，原译未变。")
        if let problem = review.problem { Text(problem).font(.footnote).foregroundStyle(.secondary) }
        if review.candidate != nil { checkButton }
    }

    @ViewBuilder private var checkButton: some View {
        if let configuration {
            Section {
                Button("检查这处译名", action: review.check).accessibilityIdentifier("reader.review.check")
            } footer: {
                Text("点按后，这句台词的原文和译文、前面最多两句原文，以及对应的词条，会发送到你配置的 AI 接口（\(Self.name(of: configuration))），由其服务商按其条款处理。")
            }
        } else {
            Section {
                Button("设置 AI 接口") { settingUp = true }.accessibilityIdentifier("reader.review.setup")
            } footer: {
                Text("检查译名要用你自己的 AI 接口，目前还没有配置。填好接口后回到这里即可检查，不必改用它来翻译。")
            }
        }
    }

    /// Where the text goes: the host and the model.
    private static func name(of configuration: AITranslationClient.Configuration) -> String {
        "\(configuration.url.host() ?? configuration.url.absoluteString) · \(configuration.model)"
    }

    private func line(_ label: LocalizedStringKey, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.caption).foregroundStyle(.secondary)
            Text(value)
        }
        .accessibilityElement(children: .combine)
    }

    private func close() {
        review.invalidate()
        dismiss()
    }
}
