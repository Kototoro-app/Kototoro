import KototoroShared
import SwiftUI

/// Android's glossary of a book on iOS: names and terms that are always translated the same way. The terms and rules
/// are shared (`IosGlossary`); only the AI interface can follow them, the system translator takes no terms.
enum BookGlossarySettings {
    /// Adds the character names of linked works when a translation starts; on unless turned off, as on Android.
    static let automaticKey = "translation.glossary.automatic"
    /// Uses the built-in common terms of Japanese and Korean comics; on unless turned off.
    static let presetsKey = "translation.glossary.presets"

    static var automatic: Bool { UserDefaults.standard.object(forKey: automaticKey) as? Bool ?? true }
    static var presets: Bool { UserDefaults.standard.object(forKey: presetsKey) as? Bool ?? true }

    /// The language tag the shared rules read; it keeps the script, which tells Traditional from Simplified Chinese.
    static func tag(_ language: Locale.Language) -> String { language.maximalIdentifier }
}

extension IosGlossary {
    /// The terms for the requests that translate [content] now; translation goes on without them if they can't be read.
    @MainActor func translationTerms(_ content: IosSourceContent, source: Locale.Language?,
                          target: Locale.Language) async -> AITranslationTerms? {
        guard let glossary = try? await forTranslation(content: content, source: source.map(BookGlossarySettings.tag),
                                                       target: BookGlossarySettings.tag(target),
                                                       presets: BookGlossarySettings.presets) else { return nil }
        return { texts in glossary.select(texts: texts).map { ($0.original, $0.translation) } }
    }

    /// Reads the character names of a linked work, once per site; a failure is tried again with the next translation.
    @MainActor func addTrackerNames(_ content: IosSourceContent, target: Locale.Language) async {
        guard BookGlossarySettings.automatic else { return }
        _ = try? await fill(content: content, target: BookGlossarySettings.tag(target))
    }
}

@MainActor
private final class BookGlossaryModel: ObservableObject {
    enum Notice { case nothingNew, failed(String) }

    @Published private(set) var terms: [IosGlossaryTerm] = []
    @Published private(set) var trackers: [String] = []
    @Published private(set) var suggestions: [IosGlossarySuggestion] = []
    @Published var selected: Set<String> = []
    @Published private(set) var loading = false
    @Published private(set) var notice: Notice?
    /// The terms changed since the pages were translated.
    @Published var changed = false

    let store: IosGlossary
    let target: String
    private let content: IosSourceContent

    init(store: IosGlossary, content: IosSourceContent) {
        self.store = store
        self.content = content
        target = BookGlossarySettings.tag(NovelTranslationSettings.target(
            UserDefaults.standard.string(forKey: NovelTranslationSettings.targetKey) ?? ""))
    }

    func load() async {
        do {
            terms = try await store.terms(content: content)
            trackers = try await store.trackers(content: content)
        } catch { fail(error) }
    }

    func save(previous: IosGlossaryTerm?, original: String, translation: String) {
        edit { try await $0.save(content: $1, previous: previous?.original, original: original, translation: translation) }
    }

    func remove(_ removed: [IosGlossaryTerm]) {
        edit { store, content in
            for term in removed { _ = try await store.remove(content: content, original: term.original) }
            return try await store.terms(content: content)
        }
    }

    func addSelected() {
        let added = suggestions.filter { selected.contains($0.original) }
        dismissSuggestions()
        edit { try await $0.add(content: $1, suggestions: added) }
    }

    func dismissSuggestions() { suggestions = []; selected = [] }

    func loadTrackerNames() {
        guard !loading else { return }
        loading = true
        notice = nil
        Task {
            defer { loading = false }
            do {
                let found = try await store.trackerNames(content: content, target: target)
                suggestions = found
                selected = Set(found.filter(\.isRecommended).map(\.original))
                if found.isEmpty { notice = .nothingNew }
            } catch { fail(error) }
        }
    }

    private func edit(_ change: @escaping (IosGlossary, IosSourceContent) async throws -> [IosGlossaryTerm]) {
        notice = nil
        Task {
            do {
                let before = terms
                terms = try await change(store, content)
                let known = Set(terms.map(\.original))
                suggestions.removeAll { known.contains($0.original) }
                selected.subtract(known)
                if before != terms { changed = true }
            } catch { fail(error) }
        }
    }

    private func fail(_ error: Error) { notice = .failed(error.localizedDescription) }
}

/// The glossary of one book. [onRetranslate] is given while the reader shows AI translations that can be redone.
struct BookGlossarySheet: View {
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model: BookGlossaryModel
    @AppStorage(BookGlossarySettings.automaticKey) private var automatic = true
    @AppStorage(BookGlossarySettings.presetsKey) private var presets = true
    @State private var editing: EditedTerm?
    private let onRetranslate: (() -> Void)?

    fileprivate struct EditedTerm: Identifiable {
        let id = UUID()
        var previous: IosGlossaryTerm?
        var original = ""
        var translation = ""
    }

    init(store: IosGlossary, content: IosSourceContent, onRetranslate: (() -> Void)?) {
        _model = StateObject(wrappedValue: BookGlossaryModel(store: store, content: content))
        self.onRetranslate = onRetranslate
    }

    var body: some View {
        NavigationStack {
            List {
                if !AITranslationSettings.isActive {
                    Section {
                        Label("系统翻译不能指定译名。在「设置 → 翻译 → AI 接口」配置并开启后，词库才会生效。",
                              systemImage: "info.circle")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                } else if model.changed, let onRetranslate {
                    Section {
                        Button("重新翻译", systemImage: "arrow.clockwise") { model.changed = false; onRetranslate(); dismiss() }
                            .accessibilityIdentifier("glossary.retranslate")
                    } footer: {
                        Text("已翻译的内容需要重新翻译才会使用新词库。")
                    }
                }
                if !model.suggestions.isEmpty { suggestionSection }
                termSection
                sourceSection
            }
            .navigationTitle("作品词库")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }.keyboardShortcut(.cancelAction)
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("添加词条", systemImage: "plus") { editing = EditedTerm() }
                        .accessibilityIdentifier("glossary.add")
                }
            }
        }
        .presentationDetents([.medium, .large])
        .sheet(item: $editing) { edited in
            GlossaryTermEditor(edited: edited, defaultTranslation: { [model] in
                model.store.defaultTranslation(original: $0, target: model.target)
            }) { original, translation in
                model.save(previous: edited.previous, original: original, translation: translation)
            }
        }
        .onChange(of: presets) { _, _ in model.changed = true }
        .task { await model.load() }
    }

    private var suggestionSection: some View {
        Section {
            ForEach(model.suggestions, id: \.original) { suggestion in
                let isSelected = model.selected.contains(suggestion.original)
                Button {
                    if suggestion.translation.isEmpty {
                        editing = EditedTerm(original: suggestion.original)
                    } else {
                        model.selected.formSymmetricDifference([suggestion.original])
                    }
                } label: {
                    HStack {
                        TermRow(original: suggestion.original,
                                translation: suggestion.translation.isEmpty ? String(localized: "填写译名") : suggestion.translation)
                        Spacer()
                        if suggestion.translation.isEmpty {
                            Image(systemName: "square.and.pencil").foregroundStyle(.secondary).accessibilityHidden(true)
                        } else {
                            Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(isSelected ? Color.accentColor : .secondary).accessibilityHidden(true)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
            HStack {
                Button("添加所选（\(model.selected.count)）") { model.addSelected() }
                    .disabled(model.selected.isEmpty)
                    .accessibilityIdentifier("glossary.addSelected")
                Spacer()
                Button("取消") { model.dismissSuggestions() }.foregroundStyle(.secondary)
            }
            .buttonStyle(.borderless)
        } header: {
            Text("找到的名字（\(model.suggestions.count)）")
        }
    }

    private var termSection: some View {
        Section {
            if model.terms.isEmpty {
                Text("还没有词条").foregroundStyle(.secondary)
            }
            ForEach(model.terms, id: \.original) { term in
                Button {
                    editing = EditedTerm(previous: term, original: term.original, translation: term.translation)
                } label: {
                    TermRow(original: term.original, translation: term.translation)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("glossary.term")
            }
            .onDelete { offsets in model.remove(offsets.map { model.terms[$0] }) }
        } header: {
            Text("词条（\(model.terms.count)）")
        } footer: {
            Text("人名和专有名词使用固定的译法。每次只把当前文字里出现的词条发送给 AI 接口。")
        }
    }

    private var sourceSection: some View {
        Section {
            Button { model.loadTrackerNames() } label: {
                HStack {
                    Text("获取角色名")
                    Spacer()
                    if model.loading { ProgressView() }
                }
            }
            .disabled(model.trackers.isEmpty || model.loading)
            .accessibilityIdentifier("glossary.trackers")
            Toggle("自动获取角色名", isOn: $automatic).accessibilityIdentifier("glossary.automatic")
            if model.store.hasPresets(target: model.target) {
                Toggle("内置通用译名", isOn: $presets).accessibilityIdentifier("glossary.presets")
            }
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                switch model.notice {
                case .nothingNew: Text("没有找到新的名字。")
                case .failed(let message): Text(message).foregroundStyle(.red)
                case nil: EmptyView()
                }
                if model.trackers.isEmpty {
                    Text("先将作品关联到 Bangumi、AniList、MyAnimeList 等追踪网站，才能获取角色名。")
                } else {
                    Text("角色名来自 \(model.trackers.formatted(.list(type: .and)))。")
                }
                if model.store.hasPresets(target: model.target) {
                    Text("内置通用译名是日漫、韩漫的常用词，以作品词库为准。")
                }
            }
        }
    }
}

private struct TermRow: View {
    let original: String
    let translation: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(original)
            Text(translation).font(.subheadline).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct GlossaryTermEditor: View {
    @Environment(\.dismiss) private var dismiss
    let edited: BookGlossarySheet.EditedTerm
    let defaultTranslation: (String) -> String
    let onSave: (String, String) -> Void
    @State private var original: String
    @State private var translation: String
    @FocusState private var focus: Field?

    private enum Field { case original, translation }

    init(edited: BookGlossarySheet.EditedTerm, defaultTranslation: @escaping (String) -> String,
         onSave: @escaping (String, String) -> Void) {
        self.edited = edited
        self.defaultTranslation = defaultTranslation
        self.onSave = onSave
        _original = State(initialValue: edited.original)
        _translation = State(initialValue: edited.translation)
    }

    private func trimmed(_ text: String) -> String { text.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var canSave: Bool { !trimmed(original).isEmpty && !trimmed(translation).isEmpty }

    private func save() {
        guard canSave else { return }
        onSave(trimmed(original), trimmed(translation))
        dismiss()
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("词条原文", text: $original)
                    .focused($focus, equals: .original)
                    .submitLabel(.next)
                    .onSubmit {
                        if trimmed(translation).isEmpty { translation = defaultTranslation(trimmed(original)) }
                        focus = .translation
                    }
                    .accessibilityIdentifier("glossary.original")
                TextField("译名", text: $translation)
                    .focused($focus, equals: .translation)
                    .submitLabel(.done)
                    .onSubmit(save)
                    .accessibilityIdentifier("glossary.translation")
            }
            .autocorrectionDisabled()
            .textInputAutocapitalization(.never)
            .navigationTitle(edited.previous == nil ? "添加词条" : "编辑词条")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存", action: save).disabled(!canSave).accessibilityIdentifier("glossary.save")
                }
            }
            .onAppear { focus = edited.original.isEmpty ? .original : .translation }
        }
        .presentationDetents([.medium])
    }
}
