import KototoroShared
import os
import SwiftUI

/// The models that read Japanese comic pages, the same files as on Android: RT-DETR finds the text and CharSpot v2
/// small reads it.
enum ComicTextModel {
    private static let detector = DownloadedModel.File(
        name: "detector-v4-s_int8.onnx", size: 11_120_765,
        sha256: "5fe9e4f576e49d4e7e8b0e029d6d3cdc252abd4694113e1cae120e62c931ea79",
        huggingFace: "ogkalu/comic-text-and-bubble-detector/resolve/16e8a622f91fabc6b5b65c96d32d1183f8843546/detector-v4-s_int8.onnx",
        modelScope: "skepsun/kototoro-models/resolve/master/comic_text_rtdetr_v4s_int8/detector-v4-s_int8.onnx")
    private static let recognizer = DownloadedModel.File(
        name: "charspot-v2-small-fast.onnx", size: 41_860_935,
        sha256: "8b1c47c01ae7bdf3504f358a3e170b69bb1a7e2d93e7374391d7d71b8ac112c0",
        huggingFace: "muscgab/manga-ocr-charspot-v2-small/resolve/d45f381579fffa6cebe4b96c695bfe1aebe070ed/model_fast.onnx",
        modelScope: "skepsun/kototoro-models/resolve/master/charspot_v2_small_fast/model_fast.onnx")
    /// The same as the first series'.
    private static let vocabulary = DownloadedModel.File(
        name: "charspot-vocab.json", size: 62_244,
        sha256: "9f72fc7852b1432bcb61b3b94b2e4cd8abef52b01e9051550a6a3070e2b314d5",
        huggingFace: "muscgab/manga-ocr-charspot-v2-small/resolve/d45f381579fffa6cebe4b96c695bfe1aebe070ed/vocab.json",
        modelScope: "skepsun/kototoro-models/resolve/master/charspot_v2_small_fast/vocab.json")

    static let model = DownloadedModel(
        id: "rtdetr-v4s-charspot-v2-small", name: "RT-DETR + CharSpot v2", folder: "comic-text-models",
        files: [detector, recognizer, vocabulary],
        pages: [("RT-DETR", URL(string: "https://huggingface.co/ogkalu/comic-text-and-bubble-detector")!),
                ("CharSpot v2", URL(string: "https://huggingface.co/muscgab/manga-ocr-charspot-v2-small")!)])

    /// What the first series (CharSpot base) left in the folder. Its detector stays: the same file is used again.
    fileprivate static func removeFormerFiles() {
        for name in ["charspot-base-q8.onnx", "charspot-base-vocab.json", "rtdetr-v4s-charspot-base.verified"] {
            try? FileManager.default.removeItem(at: model.directory.appending(path: name))
        }
    }

    static var detectorFile: URL { model.location(of: detector) }
    static var recognizerFile: URL { model.location(of: recognizer) }
    static var vocabularyFile: URL { model.location(of: vocabulary) }

    /// On once the models are there, until it is turned off.
    static let enabledKey = "manga.translation.comicModel"
    static var isActive: Bool {
        (UserDefaults.standard.object(forKey: enabledKey) as? Bool ?? true) && model.isInstalled
    }
}

extension DownloadedModelStore {
    static let comicText: DownloadedModelStore = {
        ComicTextModel.removeFormerFiles()
        return DownloadedModelStore(
            model: ComicTextModel.model, didInstall: {}, willDelete: { await ComicTextReader.shared.release() })
    }()
}

/// Reads pages with [ComicTextModel] on the CPU. The models are loaded for the first page and released when they are
/// not used for a while.
final class ComicTextReader: @unchecked Sendable {
    static let shared = ComicTextReader()

    private struct Models {
        let detector: KTROnnxModel
        let recognizer: KTROnnxModel
        let charSpot: IosCharSpot
    }

    private static let threads: Int32 = 2
    private static let idleSeconds = 60.0
    /// Anything smaller is not lettering, as on Android.
    private static let minimumCrop = 16
    private static let logger = Logger(subsystem: "org.skepsun.kototoro", category: "ComicTextReader")

    /// Everything below runs here, one page at a time.
    private let queue = DispatchQueue(label: "org.skepsun.kototoro.comic-text", qos: .userInitiated)
    private var models: Models?
    private var uses = 0

    private init() {
        NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: nil) { [weak self] _ in
                guard let self else { return }
                self.queue.async { self.models = nil }
            }
    }

    /// Returns when the files are no longer used.
    func release() async {
        await withCheckedContinuation { continuation in
            queue.async { self.models = nil; continuation.resume() }
        }
    }

    /// The text of a page, one block for each bubble or caption; nil when the models cannot be used.
    func blocks(in image: CGImage) async -> [PageTextBlock]? {
        await withCheckedContinuation { continuation in
            queue.async {
                do {
                    continuation.resume(returning: try self.read(image))
                } catch {
                    Self.logger.error("Reading a page failed: \(error.localizedDescription, privacy: .public)")
                    continuation.resume(returning: nil)
                }
            }
        }
    }

    // MARK: On the queue

    private func read(_ page: CGImage) throws -> [PageTextBlock] {
        defer { releaseWhenIdle() }
        let models = try load()
        let detection = IosTextDetection(width: Int32(page.width), height: Int32(page.height))
        for slice in detection.slices {
            try autoreleasepool { try detect(slice, of: page, with: models.detector, into: detection) }
        }
        return try detection.textBoxes().compactMap { box in
            try autoreleasepool { try recognize(box, of: page, with: models) }
        }
    }

    private func load() throws -> Models {
        if let models { return models }
        let loaded = Models(
            detector: try KTROnnxModel(path: ComicTextModel.detectorFile.path, threads: Self.threads),
            recognizer: try KTROnnxModel(path: ComicTextModel.recognizerFile.path, threads: Self.threads),
            charSpot: try IosCharSpot(vocabulary: String(contentsOf: ComicTextModel.vocabularyFile, encoding: .utf8)))
        models = loaded
        return loaded
    }

    private func detect(_ slice: IosPageSlice, of page: CGImage, with model: KTROnnxModel,
                        into detection: IosTextDetection) throws {
        let rows = CGRect(x: 0, y: Int(slice.top), width: page.width, height: Int(slice.bottom - slice.top))
        let side = Int(detection.inputSize)
        let pixels = try Self.pixels(of: page, in: rows, width: side, height: side)
        let count = side * side
        var channels = [Float](repeating: 0, count: count * 3)
        pixels.withUnsafeBytes { bytes in
            channels.withUnsafeMutableBufferPointer { channels in
                for index in 0..<count {
                    for channel in 0..<3 {
                        channels[channel * count + index] = Float(bytes[index * 4 + channel]) / 255
                    }
                }
            }
        }
        let image = KTRTensor(type: .float, shape: [1, 3, NSNumber(value: side), NSNumber(value: side)],
                              data: channels.withUnsafeBufferPointer { Data(buffer: $0) })
        let size = [Int64(rows.width), Int64(rows.height)]
        let target = KTRTensor(type: .int64, shape: [1, 2], data: size.withUnsafeBufferPointer { Data(buffer: $0) })
        let result = try model.run(["images": image, "orig_target_sizes": target], outputs: ["labels", "boxes", "scores"])
        guard let labels = result["labels"], let boxes = result["boxes"], let scores = result["scores"] else {
            throw ComicTextError.unexpectedOutput
        }
        detection.add(slice: slice, labels: labels.data, boxes: boxes.data, scores: scores.data)
    }

    private func recognize(_ box: IosTextBox, of page: CGImage, with models: Models) throws -> PageTextBlock? {
        let rect = CGRect(x: Int(box.left), y: Int(box.top), width: Int(box.right - box.left), height: Int(box.bottom - box.top))
            .intersection(CGRect(x: 0, y: 0, width: page.width, height: page.height))
        let width = Int(rect.width), height = Int(rect.height)
        guard !rect.isNull, width >= Self.minimumCrop, height >= Self.minimumCrop else { return nil }
        let input = models.charSpot.input(rgba: try Self.pixels(of: page, in: rect, width: width, height: height),
                                          width: Int32(width), height: Int32(height))
        let image = KTRTensor(type: .float, shape: [1, 3, NSNumber(value: input.height), NSNumber(value: input.width)],
                              data: input.pixels)
        let result = try models.recognizer.run(["img": image], outputs: ["ids", "order"])
        guard let ids = result["ids"], let order = result["order"], ids.type == .int64, order.type == .int64 else {
            throw ComicTextError.unexpectedOutput
        }
        let text = models.charSpot.text(ids: ids.data, order: order.data)
        guard text.contains(where: \.isLetter) else { return nil }
        // The model does not say how large the lettering is. Each character takes about its own square, and half as
        // much again for the space between the columns.
        let letter = (rect.width * rect.height / (CGFloat(text.count) * 1.5)).squareRoot()
        let vertical = height >= width
        let pageWidth = CGFloat(page.width), pageHeight = CGFloat(page.height)
        return PageTextBlock(
            rect: CGRect(x: rect.minX / pageWidth, y: rect.minY / pageHeight,
                         width: rect.width / pageWidth, height: rect.height / pageHeight),
            text: text, vertical: vertical,
            lineSize: vertical ? min(letter, rect.width) / pageWidth : min(letter, rect.height) / pageHeight)
    }

    /// Rows of RGBA bytes of a part of the page, on white and scaled to the given size.
    private static func pixels(of page: CGImage, in rect: CGRect, width: Int, height: Int) throws -> Data {
        guard let part = page.cropping(to: rect), let space = CGColorSpace(name: CGColorSpace.sRGB) else {
            throw ComicTextError.unreadableImage
        }
        var data = Data(count: width * height * 4)
        let drawn = data.withUnsafeMutableBytes { bytes -> Bool in
            guard let context = CGContext(data: bytes.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return false }
            let target = CGRect(x: 0, y: 0, width: width, height: height)
            context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
            context.fill(target)
            context.interpolationQuality = .high
            context.draw(part, in: target)
            return true
        }
        guard drawn else { throw ComicTextError.unreadableImage }
        return data
    }

    private func releaseWhenIdle() {
        uses += 1
        let use = uses
        queue.asyncAfter(deadline: .now() + Self.idleSeconds) {
            if self.uses == use { self.models = nil }
        }
    }
}

private enum ComicTextError: Error {
    case unexpectedOutput, unreadableImage
}

/// Settings → Translation → Japanese manga recognition: the models that read the text on this device.
struct ComicTextSettingsView: View {
    @AppStorage(ComicTextModel.enabledKey) private var enabled = true
    @ObservedObject private var store = DownloadedModelStore.comicText
    @State private var deleting = false

    var body: some View {
        Form {
            Section {
                Toggle("使用漫画识别模型", isOn: Binding(get: { enabled && store.state == .installed }, set: { enabled = $0 }))
                    .disabled(store.state != .installed)
                    .accessibilityIdentifier("settings.translation.comicText.enabled")
            } footer: {
                Text("用专门的模型在本机识别日文漫画里的文字，比系统识别更适合竖排和手写字体。其他语言仍用系统识别；「语言纠错」和「识别调整」对它不起作用。")
            }
            DownloadedModelSection(store: store, identifier: "settings.translation.comicText", deleting: $deleting) {
                Text("只在 Wi-Fi 下下载，离开应用后会继续。")
            }
        }
        .navigationTitle("日文漫画识别")
        .navigationBarTitleDisplayMode(.inline)
        .alert("删除漫画识别模型？", isPresented: $deleting) {
            Button("取消", role: .cancel) {}
            Button("删除", role: .destructive) { store.delete() }
        } message: {
            Text("之后日文漫画改用系统识别，可以随时重新下载。")
        }
    }
}
