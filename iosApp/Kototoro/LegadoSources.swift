import KototoroShared
import SwiftUI
import UniformTypeIdentifiers

/// Imports Legado (阅读) book sources the way Android accepts them: a link to a source list, the JSON itself pasted,
/// or a `.json` file. Text sources run in the embedded JVM; the import sheet reports what was skipped.
struct LegadoImportView: View {
    private enum Origin: String, CaseIterable, Identifiable {
        case link, text, file
        var id: Self { self }
        var title: LocalizedStringKey {
            switch self {
            case .link: "链接"
            case .text: "粘贴"
            case .file: "文件"
            }
        }
    }

    @Environment(SourcesModel.self) private var sources
    @Environment(\.dismiss) private var dismiss
    @State private var origin = Origin.link
    @State private var address = ""
    @State private var text = ""
    @State private var file: (name: String, text: String)?
    @State private var choosingFile = false
    @State private var busy = false
    @State private var error: String?
    @State private var result: String?
    @FocusState private var fieldFocused: Bool

    /// Catalogs of a few thousand sources stay well below this; anything larger is not a source list.
    private static let maximumFileBytes = 32 * 1024 * 1024

    private var canImport: Bool {
        switch origin {
        case .link: !address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .text: !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .file: file != nil
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("导入方式", selection: $origin) {
                        ForEach(Origin.allCases) { Text($0.title).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("legado.origin")
                    switch origin {
                    case .link:
                        TextField("书源链接", text: $address, prompt: Text(verbatim: "https://…/sources.json"))
                            .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                            .focused($fieldFocused)
                            .accessibilityIdentifier("legado.address")
                    case .text:
                        TextEditor(text: $text)
                            .font(.callout.monospaced())
                            .frame(minHeight: 160)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .focused($fieldFocused)
                            .accessibilityLabel("书源 JSON")
                            .accessibilityIdentifier("legado.text")
                    case .file:
                        Button {
                            choosingFile = true
                        } label: {
                            LabeledContent {
                                Text(file?.name ?? String(localized: "未选择"))
                            } label: {
                                Label("选择 JSON 文件…", systemImage: "doc.badge.plus")
                            }
                        }
                        .accessibilityIdentifier("legado.file")
                    }
                } header: {
                    Text("阅读（Legado）书源")
                } footer: {
                    Text("支持阅读 3.x 的书源 JSON：书源列表或单个书源。导入文字与图片书源，音频、文件与无网址书源会被跳过。")
                }
                .disabled(busy)
                if let error {
                    Section {
                        Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
                            .accessibilityIdentifier("legado.error")
                    }
                }
                if let result {
                    Section {
                        Label(result, systemImage: "checkmark.circle").foregroundStyle(.green)
                            .accessibilityIdentifier("legado.result")
                    } footer: {
                        Text("导入的书源显示在“来源”中的“阅读（Legado）书源”分组。")
                    }
                }
            }
            .navigationTitle("导入书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(result == nil ? "取消" : "完成") { dismiss() }.disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if busy {
                        ProgressView()
                    } else {
                        Button("导入") { Task { await submit() } }
                            .disabled(!canImport)
                            .accessibilityIdentifier("legado.import")
                    }
                }
            }
            .fileImporter(isPresented: $choosingFile, allowedContentTypes: [.json, .plainText, .data]) { picked in
                switch picked {
                case .success(let url): read(url)
                case .failure(let failure):
                    if (failure as? CocoaError)?.code != .userCancelled { error = failure.localizedDescription }
                }
            }
            .onChange(of: origin) { error = nil }
            .interactiveDismissDisabled(busy)
        }
        .presentationDetents([.medium, .large])
    }

    private func read(_ url: URL) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do {
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size <= Self.maximumFileBytes else {
                error = String(localized: "文件过大，不是书源列表")
                return
            }
            let data = try Data(contentsOf: url)
            file = (url.lastPathComponent, String(decoding: data, as: UTF8.self))
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func submit() async {
        fieldFocused = false
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        busy = true
        error = nil
        result = nil
        defer { busy = false }
        do {
            switch origin {
            case .link: result = try await sources.importLegado(url: address.trimmingCharacters(in: .whitespacesAndNewlines))
            case .text: result = try await sources.importLegado(text: text)
            case .file: result = try await sources.importLegado(text: file?.text ?? "")
            }
        } catch is CancellationError {
        } catch {
            self.error = error.localizedDescription
        }
    }
}

/// The imported book sources on the repositories page, each removable like a CMS site.
struct LegadoSourcesSection: View {
    let books: [IosSource]
    let onImport: () -> Void
    @Environment(SourcesModel.self) private var sources
    @State private var removing: IosSource?

    var body: some View {
        Section {
            ForEach(books, id: \.name) { book in
                HStack(spacing: 12) {
                    Image(systemName: "books.vertical")
                        .font(.title3).foregroundStyle(.tint)
                        .frame(width: 44, height: 44)
                        .background(.tint.opacity(0.12), in: .rect(cornerRadius: AppShape.cover))
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(book.title).font(.headline)
                        Text("阅读书源 · 扩展运行时").font(.caption).foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 4)
                .accessibilityIdentifier("legado.source.\(book.name)")
                .swipeActions {
                    Button("删除", systemImage: "trash", role: .destructive) { removing = book }
                }
                .contextMenu {
                    Button("删除书源", systemImage: "trash", role: .destructive) { removing = book }
                }
            }
            Button("导入书源…", systemImage: "plus", action: onImport)
                .accessibilityIdentifier("legado.add")
        } header: {
            Text("阅读（Legado）书源 · \(books.count)")
        } footer: {
            Text("文字与图片书源在扩展运行时中运行；收藏与阅读记录在删除书源后保留，重新导入即可继续使用。")
        }
        .confirmationDialog("删除书源？", isPresented: Binding(get: { removing != nil },
                                                          set: { if !$0 { removing = nil } }),
                            titleVisibility: .visible, presenting: removing) { book in
            Button("删除“\(book.title)”", role: .destructive) { Task { await sources.delete(book) } }
        }
    }
}
