import Combine
import KototoroShared
import NaturalLanguage
import SwiftUI
import Translation
import Vision

/// A run of recognized text on a page: one speech bubble or caption, in normalized top-left coordinates.
struct PageTextBlock: Equatable {
    var rect: CGRect
    var text: String
    /// Recognized as columns (vertical Japanese/Chinese), whose reading order runs right to left.
    var vertical: Bool
    /// The lettering's thickness (a row's height, or a column's width) as a fraction of the page's matching side;
    /// the translation is never drawn larger than this. 0 when unknown.
    var lineSize: CGFloat = 0
}

/// The recognition options of page translation, shared by every work. Each value is read when translation starts or
/// the options change, so the reader re-recognizes its pages with the new ones.
struct PageTranslationOptions: Equatable {
    /// A `Locale.Language` identifier for Vision; empty detects the language on each page.
    static let languageKey = "manga.translation.language"
    static let correctionKey = "manga.translation.correction"
    /// Lines recognized with less confidence (0...1) are left as they are.
    static let confidenceKey = "manga.translation.confidence"
    /// How far apart two lines may sit and still form one bubble, in line thicknesses.
    static let spacingKey = "manga.translation.spacing"
    static let spacingRange = 0.3...1.8
    static let defaultSpacing = 0.9
    static let confidenceRange = 0.0...0.9

    var language: Locale.Language?
    var correction = true
    var confidence: Float = 0
    var spacing: CGFloat = CGFloat(Self.defaultSpacing)
    /// Whether Japanese pages are read by the downloaded models.
    var comicModel = false
    /// Whether Chinese, English and Korean pages are read by the downloaded models.
    var hayaiModel = false

    static var current: PageTranslationOptions {
        let defaults = UserDefaults.standard
        let language = defaults.string(forKey: languageKey) ?? ""
        return PageTranslationOptions(
            language: language.isEmpty ? nil : Locale.Language(identifier: language),
            correction: defaults.object(forKey: correctionKey) as? Bool ?? true,
            confidence: Float(min(max(defaults.double(forKey: confidenceKey), confidenceRange.lowerBound),
                                  confidenceRange.upperBound)),
            spacing: CGFloat(min(max(defaults.object(forKey: spacingKey) as? Double ?? defaultSpacing,
                                     spacingRange.lowerBound), spacingRange.upperBound)),
            comicModel: ComicTextModel.isActive,
            hayaiModel: HayaiTextModel.isActive)
    }

    /// The downloaded models that read pages in [language], as on Android: CharSpot for Japanese, Hayai for Chinese,
    /// English and Korean. Nil when they are not there or turned off, and for every other language.
    func recognizer(for language: Locale.Language) -> ComicTextRecognizer? {
        switch language.languageCode {
        case .japanese?: comicModel ? .charSpot : nil
        case .chinese?, .english?, .korean?: hayaiModel ? .hayai : nil
        default: nil
        }
    }

    /// The languages Vision recognizes at the accuracy translation uses.
    static var supportedLanguages: [Locale.Language] {
        var request = RecognizeTextRequest()
        request.recognitionLevel = .accurate
        return request.supportedRecognitionLanguages
    }
}

/// Android's manga OCR + translation done with the system: Vision finds the text (or [ComicTextReader] on Japanese,
/// Chinese, English and Korean pages, once its models are downloaded), the Translation framework translates each
/// bubble, and the translation is painted over the original at the same place. The rendered page
/// keeps the original's size, so the reader's layout does not change when it is swapped in.
enum PageTextRecognizer {
    /// The bubbles of text on [image].
    static func blocks(in image: UIImage, options: PageTranslationOptions) async throws -> [PageTextBlock] {
        guard let cgImage = image.cgImage else { return [] }
        if let language = options.language, let recognizer = options.recognizer(for: language),
           let blocks = await ComicTextReader.shared.blocks(in: cgImage, using: recognizer) {
            let code = language.languageCode?.identifier ?? ""
            return inReadingOrder(prepared(blocks, language: code), language: code)
        }
        let found = try await systemBlocks(in: cgImage, options: options)
        // Without a chosen language, what the system reads tells the language of the page.
        if options.language == nil, let language = language(of: found), let recognizer = options.recognizer(for: language),
           let blocks = await ComicTextReader.shared.blocks(in: cgImage, using: recognizer), !blocks.isEmpty {
            let code = language.languageCode?.identifier ?? ""
            let preparedBlocks = prepared(blocks, language: code)
            if !preparedBlocks.isEmpty {
                return inReadingOrder(preparedBlocks, language: code)
            }
        }
        return found
    }

    /// Shared OCR source noise filtering and text normalization; geometry and line size stay unchanged.
    private static func prepared(_ blocks: [PageTextBlock], language: String) -> [PageTextBlock] {
        blocks.compactMap { block in
            guard !IosTextFilter.shared.isNoiseSourceText(text: block.text) else { return nil }
            let text = IosTextFilter.shared.normalizeSourceText(text: block.text, language: language)
            guard !text.isEmpty else { return nil }
            var copy = block
            copy.text = text
            return copy
        }
    }

    /// The language of a page the system has read: Japanese when a tenth of the letters is kana, else what the text
    /// looks like.
    static func language(of blocks: [PageTextBlock]) -> Locale.Language? {
        if isJapanese(blocks) { return Locale.Language(identifier: "ja") }
        return NovelTranslationSettings.source(of: blocks.map(\.text))
    }

    /// Whether at least a tenth of the letters is kana; sound effects are left as they are in other languages.
    static func isJapanese(_ blocks: [PageTextBlock]) -> Bool {
        let letters = blocks.flatMap { $0.text.unicodeScalars }.filter(\.properties.isAlphabetic)
        let kana = letters.filter { (0x3041...0x30FF).contains($0.value) || (0xFF66...0xFF9D).contains($0.value) }
        return !kana.isEmpty && kana.count * 10 >= letters.count
    }

    /// Android's reading order: rows from the top (blocks whose centres are within 0.4 of the smaller height share a
    /// row), each read right to left for Japanese. Comparing the top edges alone put a bubble that starts a little
    /// higher before the one to its right.
    static func inReadingOrder(_ blocks: [PageTextBlock], language: String) -> [PageTextBlock] {
        // Normalized coordinates, in whole millionths for the shared rule.
        func unit(_ value: CGFloat) -> Int32 { Int32((value * 1_000_000).rounded()) }
        let boxes = blocks.map {
            IosTextBox(left: unit($0.rect.minX), top: unit($0.rect.minY), right: unit($0.rect.maxX), bottom: unit($0.rect.maxY))
        }
        return IosReadingOrder.shared.order(boxes: boxes, language: language).map { blocks[$0.intValue] }
    }

    /// Lines found by Vision, merged into bubbles.
    private static func systemBlocks(in cgImage: CGImage, options: PageTranslationOptions) async throws -> [PageTextBlock] {
        var request = RecognizeTextRequest()
        request.recognitionLevel = .accurate
        if let language = options.language {
            request.automaticallyDetectsLanguage = false
            request.recognitionLanguages = [language]
        } else {
            request.automaticallyDetectsLanguage = true
        }
        request.usesLanguageCorrection = options.correction
        let observations = try await request.perform(on: cgImage, orientation: .up)
        let lines = observations.compactMap { observation -> PageTextBlock? in
            guard let candidate = observation.topCandidates(1).first, candidate.confidence >= options.confidence,
                  candidate.string.contains(where: \.isLetter) else { return nil }
            let text = candidate.string
            guard !IosTextFilter.shared.isNoiseSourceText(text: text) else { return nil }
            let box = observation.boundingBox.cgRect
            let rect = CGRect(x: box.minX, y: 1 - box.maxY, width: box.width, height: box.height)
            // Vision reports a vertical column as a tall, narrow line.
            let aspect = rect.height * CGFloat(cgImage.height) / max(1, rect.width * CGFloat(cgImage.width))
            let vertical = aspect > 2.2 && text.count > 1
            return PageTextBlock(rect: rect, text: text, vertical: vertical,
                                 lineSize: vertical ? rect.width : rect.height)
        }
        let language = options.language?.languageCode?.identifier
            ?? language(of: lines)?.languageCode?.identifier ?? ""
        let aspect = CGFloat(cgImage.width) / max(1, CGFloat(cgImage.height))
        let blocks = merge(lines, aspect: aspect, spacing: options.spacing, language: language,
                           pageWidth: cgImage.width, pageHeight: cgImage.height)
        return prepared(blocks, language: language)
    }

    /// Lines close to each other (within [spacing] lines, about one by default) belong to one bubble. [pageWidth] and
    /// [pageHeight] are the real image pixels: the shared rules round normalized boundaries into that pixel space.
    /// [aspect] is only the fallback scale when no image pixel size is supplied.
    static func merge(_ lines: [PageTextBlock], aspect: CGFloat,
                      spacing: CGFloat = CGFloat(PageTranslationOptions.defaultSpacing),
                      language: String? = nil,
                      pageWidth: Int? = nil,
                      pageHeight: Int? = nil) -> [PageTextBlock] {
        guard !lines.isEmpty else { return [] }
        let safeAspect = max(aspect, 0.01)
        let width = max(1, pageWidth ?? Int((safeAspect * 1_000).rounded()))
        let height = max(1, pageHeight ?? 1_000)
        let pageLanguage = language ?? (isJapanese(lines) ? "ja" : "")
        let input = lines.map {
            IosTextMergeBlock(left: Double($0.rect.minX), top: Double($0.rect.minY),
                              right: Double($0.rect.maxX), bottom: Double($0.rect.maxY),
                              text: $0.text, vertical: $0.vertical, lineSize: Double($0.lineSize))
        }
        let merged = IosTextMerge.shared.merge(blocks: input, width: Int32(width), height: Int32(height),
                                               spacing: Double(spacing), language: pageLanguage)
        return merged.map {
            PageTextBlock(rect: CGRect(x: CGFloat($0.left), y: CGFloat($0.top),
                                       width: CGFloat($0.right - $0.left),
                                       height: CGFloat($0.bottom - $0.top)),
                          text: $0.text, vertical: $0.vertical, lineSize: CGFloat($0.lineSize))
        }
    }
}

enum PageTranslationRenderer {
    struct Rendered {
        let image: UIImage
        /// Fully drawn lettering in image points, keyed by the original reading-order index.
        let lettering: [Int: CGRect]
    }

    /// [image] with each block covered in its surrounding color and its translation fitted inside.
    static func render(_ image: UIImage, blocks: [PageTextBlock], translations: [String],
                       trackLettering: Bool = false) -> Rendered {
        let size = image.size
        guard size.width > 0, size.height > 0, size.width.isFinite, size.height.isFinite else {
            return Rendered(image: image, lettering: [:])
        }
        let sampler = ColorSampler(image)
        let format = UIGraphicsImageRendererFormat()
        format.scale = image.scale
        format.opaque = false
        // The pages have eight bits for each color; on a wide-color screen the renderer may otherwise take twice that.
        format.preferredRange = .standard
        var lettering: [Int: CGRect] = [:]
        var prepared: [(index: Int, translation: String,
                        geometry: IosPageLayoutGeometry, fontSize: CGFloat, box: CGRect)] = []
        // Shared geometry keeps the background and fitted text inside the original block and preserves the
        // original reading-order index even when blocks are skipped or suppressed.
        for (index, pair) in zip(blocks, translations).enumerated() where !pair.1.isEmpty {
            let (block, translation) = pair
            let normalized = block.rect
            guard let geometry = IosPageLayout.shared.geometry(
                left: Double(normalized.minX), top: Double(normalized.minY),
                right: Double(normalized.maxX), bottom: Double(normalized.maxY),
                pageWidth: Double(size.width), pageHeight: Double(size.height)) else { continue }
            let textRect = cgRect(geometry.text)
            // The original lettering's size caps the font; without it, fall back to a share of the page's width.
            let maximumFont = IosPageLayout.shared.maximumFont(
                contentHeight: Double(textRect.height), lineSize: Double(block.lineSize),
                vertical: block.vertical, pageWidth: Double(size.width), pageHeight: Double(size.height))
            // A translation that does not fit leaves its block alone, so it must not suppress another one either.
            guard let fitted = layout(translation, in: textRect, maximumFont: CGFloat(maximumFont)) else { continue }
            prepared.append((index, translation, geometry, fitted.fontSize, fitted.box))
        }
        let removed: Set<Int>
        if prepared.count > 1 {
            let boxes = prepared.map { item in
                IosSparseOverlapBox(index: Int32(item.index), background: item.geometry.background,
                                    content: iosRect(item.box))
            }
            removed = Set(IosPageLayout.shared.suppressSparseOverlaps(boxes: boxes).map { $0.intValue })
        } else {
            removed = []
        }
        let rendered = UIGraphicsImageRenderer(size: size, format: format).image { context in
            image.draw(at: .zero)
            let cg = context.cgContext
            for item in prepared where !removed.contains(item.index) {
                let region = cgRect(item.geometry.background)
                let textRect = cgRect(item.geometry.text)
                // Color sampling may look around the block, but both background and text stay inside its region.
                let background = sampler.color(around: cgRect(item.geometry.sample), in: size)
                cg.saveGState()
                defer { cg.restoreGState() }
                cg.clip(to: region)
                background.setFill()
                UIBezierPath(rect: region).fill()
                // Use the measured width so rounding cannot wrap the text again.
                draw(item.translation, in: CGRect(x: textRect.minX, y: item.box.minY, width: textRect.width,
                                                  height: item.box.height), fontSize: item.fontSize,
                     color: background.isLight ? .black : .white)
                guard trackLettering else { continue }
                // A later bubble can paint over a previously drawn line.
                let overlapping = lettering.filter { $0.value.intersects(region) }.map(\.key)
                for previous in overlapping { lettering[previous] = nil }
                if region.contains(item.box) { lettering[item.index] = item.box }
            }
        }
        return Rendered(image: rendered, lettering: lettering)
    }

    private static func cgRect(_ rect: IosLayoutRect) -> CGRect {
        CGRect(x: CGFloat(rect.left), y: CGFloat(rect.top),
               width: CGFloat(rect.right - rect.left), height: CGFloat(rect.bottom - rect.top))
    }

    private static func iosRect(_ rect: CGRect) -> IosLayoutRect {
        IosLayoutRect(left: Double(rect.minX), top: Double(rect.minY), right: Double(rect.maxX), bottom: Double(rect.maxY))
    }

    private static func attributes(_ fontSize: CGFloat, color: UIColor? = nil) -> [NSAttributedString.Key: Any] {
        let paragraph = NSMutableParagraphStyle()
        paragraph.alignment = .center
        // Wraps CJK and long words instead of letting them cross the narrow block's sides.
        paragraph.lineBreakMode = .byCharWrapping
        var attributes: [NSAttributedString.Key: Any] = [
            .font: UIFont.systemFont(ofSize: fontSize, weight: .semibold),
            .paragraphStyle: paragraph,
        ]
        if let color { attributes[.foregroundColor] = color }
        return attributes
    }

    /// The largest font (up to the original text height) at which [text] fits both the width and height of [rect],
    /// centred. Nil when even the smallest font does not fit, so the original stays untouched.
    private static func layout(_ text: String, in rect: CGRect, maximumFont: CGFloat)
        -> (fontSize: CGFloat, box: CGRect)? {
        guard rect.width > 0, rect.height > 0, rect.width.isFinite, rect.height.isFinite else { return nil }
        let minimumFont: CGFloat = 4
        guard maximumFont.isFinite,
              let fit = IosPageLayout.shared.fitHorizontalFontSize(
                width: Double(rect.width),
                height: Double(rect.height),
                minimumFontSize: Double(minimumFont),
                maximumFontSize: Double(maximumFont),
                measure: { fontSize in
                    let measured = (text as NSString).boundingRect(
                        with: CGSize(width: rect.width, height: .greatestFiniteMagnitude),
                        options: [.usesLineFragmentOrigin], attributes: attributes(CGFloat(fontSize.doubleValue)),
                        context: nil).size
                    return IosTextMeasurement(width: Double(measured.width), height: Double(measured.height))
                }) else { return nil }
        let used = CGSize(width: CGFloat(fit.width), height: CGFloat(fit.height))
        guard used.width.isFinite, used.height.isFinite, used.width > 0, used.height > 0 else { return nil }
        let box = CGRect(x: rect.midX - used.width / 2, y: rect.midY - used.height / 2,
                         width: used.width, height: used.height)
        return (CGFloat(fit.fontSize), box)
    }

    private static func draw(_ text: String, in box: CGRect, fontSize: CGFloat, color: UIColor) {
        (text as NSString).draw(with: box, options: [.usesLineFragmentOrigin],
                                attributes: attributes(fontSize, color: color), context: nil)
    }

    /// Reads the page's colors from a small copy, so a bubble is covered in the paper around its text.
    private struct ColorSampler {
        private let pixels: [UInt8]
        private let width: Int
        private let height: Int

        init(_ image: UIImage) {
            let side = 256.0
            let scale = min(1, side / max(image.size.width, image.size.height))
            width = max(1, Int(image.size.width * scale))
            height = max(1, Int(image.size.height * scale))
            var buffer = [UInt8](repeating: 255, count: width * height * 4)
            if let cgImage = image.cgImage,
               let context = CGContext(data: &buffer, width: width, height: height, bitsPerComponent: 8,
                                       bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(),
                                       bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) {
                context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            }
            pixels = buffer
        }

        /// The brightest common color on the rectangle's edge: bubble paper rather than text or outline.
        func color(around rect: CGRect, in size: CGSize) -> UIColor {
            var samples: [(CGFloat, CGFloat, CGFloat)] = []
            for step in 0...8 {
                let t = CGFloat(step) / 8
                for point in [CGPoint(x: rect.minX + rect.width * t, y: rect.minY),
                              CGPoint(x: rect.minX + rect.width * t, y: rect.maxY),
                              CGPoint(x: rect.minX, y: rect.minY + rect.height * t),
                              CGPoint(x: rect.maxX, y: rect.minY + rect.height * t)] {
                    let x = min(width - 1, max(0, Int(point.x / max(1, size.width) * CGFloat(width))))
                    // A bitmap context's memory rows run top-down, like the page coordinates.
                    let y = min(height - 1, max(0, Int(point.y / max(1, size.height) * CGFloat(height))))
                    let offset = (y * width + x) * 4
                    samples.append((CGFloat(pixels[offset]) / 255, CGFloat(pixels[offset + 1]) / 255,
                                    CGFloat(pixels[offset + 2]) / 255))
                }
            }
            // The lighter half's average: robust to the outline and text strokes the edge crosses.
            let sorted = samples.sorted { ($0.0 + $0.1 + $0.2) > ($1.0 + $1.1 + $1.2) }
            let kept = sorted.prefix(max(1, sorted.count / 2))
            let count = CGFloat(kept.count)
            return UIColor(red: kept.map(\.0).reduce(0, +) / count, green: kept.map(\.1).reduce(0, +) / count,
                           blue: kept.map(\.2).reduce(0, +) / count, alpha: 1)
        }
    }
}

private extension UIColor {
    var isLight: Bool {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return 0.299 * red + 0.587 * green + 0.114 * blue > 0.55
    }
}

/// The reader's page translation: pages are recognized as they load, translated in order by the view's
/// translation session, and their rendered copies handed to the reader by page identity.
@MainActor
final class ReaderPageTranslator: ObservableObject {
    @Published private(set) var enabled = false
    @Published var configuration: TranslationSession.Configuration?
    @Published private(set) var status = NovelTranslationStatus.idle
    /// The translated copies of the pages the reader has decoded.
    var rendered: [String: UIImage] { images.rendered }
    private var images = TranslatedPageImages()
    /// Each translated page's text, read by VoiceOver in place of the original lettering. A page that comes back is
    /// drawn from it again.
    private(set) var texts: [String: [String]] = [:]
    /// Called when a page's translated copy is ready.
    var onRendered: (() -> Void)?
    /// The open work and its glossary, which a language model follows.
    var glossary: (store: IosGlossary, content: IosSourceContent, addsNames: Bool)?
    private var addedNames = false

    private var order: [String] = []
    private var recognized: [String: [PageTextBlock]] = [:]
    private struct ReviewRender {
        let revision = UUID()
        let source: String
        let lettering: [Int: CGRect]
    }
    private var reviewRenders: [String: ReviewRender] = [:]
    /// The languages of the pages whose names can be reviewed, for when they are drawn again.
    private var reviewSources: [String: Locale.Language] = [:]
    weak var nameReview: ReaderNameReview?
    private var finished: Set<String> = []
    private var recognizing = false
    private var wake: AsyncStream<Void>.Continuation?
    private var target = NovelTranslationSettings.target(
        UserDefaults.standard.string(forKey: NovelTranslationSettings.targetKey) ?? "")
    private var options = PageTranslationOptions.current
    /// The language model's settings when the pages were last translated; a change redoes them.
    private var aiSignature = ModelTranslation.signature
    private var aiTask: Task<Void, Never>?
    private var aiToken = 0
    /// Bumped when the options change, so recognition and translation started before are dropped.
    private var generation = 0
    private var memoryWarning: AnyCancellable?
    private static let fixture = ProcessInfo.processInfo.environment["KOTOTORO_TRANSLATION_FIXTURE"] == "1"

    init() {
        memoryWarning = NotificationCenter.default.publisher(for: UIApplication.didReceiveMemoryWarningNotification)
            .sink { [weak self] _ in
                // Turned off, the copies only wait to be shown again, and can be drawn again just as well.
                MainActor.assumeIsolated { if let self, !self.enabled { self.keepImages(for: []) } }
            }
    }

    func toggle() {
        nameReview?.invalidate()
        enabled.toggle()
        if !enabled {
            configuration = nil
            aiTask?.cancel(); aiTask = nil
            status = .idle
        } else {
            reloadOptions()
            recognizeNext()
            // Pages that were recognized before translation failed or was turned off.
            if ModelTranslation.isActive { startAI() }
        }
    }

    /// Re-reads the target language and recognition options; when they changed, the loaded pages are recognized and
    /// translated again with them (the originals show meanwhile).
    func reloadOptions() {
        let target = NovelTranslationSettings.target(
            UserDefaults.standard.string(forKey: NovelTranslationSettings.targetKey) ?? "")
        let options = PageTranslationOptions.current
        let ai = ModelTranslation.signature
        guard target != self.target || options != self.options || ai != aiSignature else { return }
        guard enabled else { return }
        self.target = target
        self.options = options
        aiSignature = ai
        aiTask?.cancel(); aiTask = nil
        nameReview?.invalidate()
        reviewRenders.removeAll()
        generation += 1
        // The current translations stay on the pages until each is replaced by its redone copy.
        recognized = [:]
        finished = []
        recognizing = false
        status = .idle
        updateStatus()
        // A fresh session: the old one may have ended (an error, or its source language changed) and nothing else
        // would start another. Setting it again on the next turn lets the view see nil first and restart its task.
        configuration = nil
        Task { @MainActor [generation] in
            guard generation == self.generation else { return }
            self.recognizeNext()
        }
    }

    /// The pages the reader still has decoded: the images of all others go. Their texts stay, so a translated page that
    /// comes back needs no model, and one that was still waiting waits again when it does.
    func keepImages(for keys: Set<String>) {
        guard images.keep(only: keys) else { return }
        if let review = nameReview, let key = review.key, !keys.contains(key) { review.invalidate() }
        reviewRenders = reviewRenders.filter { keys.contains($0.key) }
        // Called while the reader plans its window; publish after that update.
        Task { @MainActor in self.updateStatus() }
    }

    /// Drops everything about the pages, which will look different (cropped, or no longer).
    func forgetPages() {
        nameReview?.invalidate()
        aiTask?.cancel(); aiTask = nil
        generation += 1
        recognizing = false
        images = TranslatedPageImages(); texts = [:]; recognized = [:]
        reviewRenders = [:]; reviewSources = [:]
        order = []; finished = []
    }

    /// Whether the pages are translated by a language model, so that a changed glossary is worth translating again.
    var followsGlossary: Bool { enabled && ModelTranslation.isActive }

    /// Translates the loaded pages again from the text already recognized, after the glossary changed. The current
    /// translations stay on the pages until each is replaced.
    func retranslate() {
        guard followsGlossary else { return }
        nameReview?.invalidate()
        reviewRenders.removeAll()
        aiTask?.cancel(); aiTask = nil
        generation += 1
        finished = Set(recognized.filter { $0.value.isEmpty }.keys)
        recognizing = false
        status = .idle
        updateStatus()
        startAI()
        recognizeNext()
    }

    /// Asks for page [key] (its loaded [image]) to be translated; repeated requests are ignored.
    func enqueue(key: String, image: UIImage) {
        guard enabled, images.rendered[key] == nil, images.sources[key] !== image else { return }
        let isWaiting = images.sources[key] != nil
        images.add(image, for: key)
        guard !isWaiting else { return }
        if finished.contains(key) {
            restore(key, image: image)
            return
        }
        if !order.contains(key) { order.append(key) }
        // Called while the reader builds its page state; publish after that update.
        Task { @MainActor in
            self.updateStatus()
            self.recognizeNext()
            // It left before its translation, but after it was read.
            guard let blocks = self.recognized[key], !blocks.isEmpty, !Self.fixture else { return }
            if ModelTranslation.isActive {
                self.startAI()
            } else {
                self.startSession(sample: blocks.map(\.text))
                self.wake?.yield()
            }
        }
    }

    /// Draws a page that was translated before from its texts.
    private func restore(_ key: String, image: UIImage) {
        guard let blocks = recognized[key], let texts = texts[key], blocks.count == texts.count else { return }
        let generation = generation
        let reviewSource = reviewSources[key]
        Task {
            let page = await Task.detached(priority: .userInitiated) {
                PageTranslationRenderer.render(image, blocks: blocks, translations: texts,
                                               trackLettering: reviewSource != nil)
            }.value
            guard generation == self.generation, finished.contains(key) else { return }
            finish(key, image: page, texts: texts, reviewSource: reviewSource)
        }
    }

    private func updateStatus() {
        // Pages that left before their turn are not waited for.
        let waiting = order.filter { images.sources[$0] != nil && !finished.contains($0) }.count
        let done = finished.count
        if case .failed = status { return }
        status = waiting > 0 ? .translating(done: done, total: done + waiting) : .idle
    }

    /// The first page that has been read and waits for its translation.
    private var nextToTranslate: String? {
        order.first { images.sources[$0] != nil && recognized[$0]?.isEmpty == false && !finished.contains($0) }
    }

    /// Recognizes queued pages one at a time; recognition needs no session.
    private func recognizeNext() {
        guard enabled, !recognizing,
              let key = order.first(where: {
                  images.sources[$0] != nil && recognized[$0] == nil && !finished.contains($0)
              }),
              let image = images.sources[key] else { return }
        recognizing = true
        let generation = generation
        let options = options
        Task {
            let blocks = (try? await PageTextRecognizer.blocks(in: image, options: options)) ?? []
            guard generation == self.generation else { return }
            recognized[key] = blocks
            recognizing = false
            if blocks.isEmpty {
                finish(key, image: nil)
            } else if Self.fixture {
                let rawTexts = blocks.map { "[\(target.minimalIdentifier)] \($0.text)" }
                let texts = self.qualityFiltered(rawTexts, for: blocks, source: options.language)
                finish(key, image: PageTranslationRenderer.render(image, blocks: blocks, translations: texts), texts: texts)
            } else if ModelTranslation.isActive {
                startAI()
            } else {
                startSession(sample: blocks.map(\.text))
                wake?.yield()
            }
            recognizeNext()
        }
    }

    /// Translates recognized pages with a language model, in order, until none is ready; each recognized page starts
    /// the loop again.
    private func startAI() {
        if case .failed = status { return }
        guard enabled, aiTask == nil, nextToTranslate != nil, let translator = ModelTranslation.current else { return }
        aiToken += 1
        let token = aiToken
        let generation = generation
        if !addedNames, let glossary, glossary.addsNames {
            addedNames = true
            // Pages don't wait for the sites; those translated from then on use the names.
            Task { [target] in await glossary.store.addTrackerNames(glossary.content, target: target) }
        }
        aiTask = Task { await runAI(translator, generation: generation, token: token) }
    }

    private func runAI(_ translator: ModelTranslator, generation: Int, token: Int) async {
        defer { if token == aiToken { aiTask = nil } }
        while enabled, generation == self.generation, !Task.isCancelled, let key = nextToTranslate,
              let image = images.sources[key], let blocks = recognized[key] {
            do {
                let source = options.language ?? NovelTranslationSettings.source(of: blocks.map(\.text))
                if let source, NovelTranslationSettings.matches(source, target) {
                    finish(key, image: nil)
                    continue
                }
                // Read for every page: names may have been added since the last one.
                var terms: AITranslationTerms?
                if let glossary {
                    terms = await glossary.store.translationTerms(glossary.content, source: source, target: target)
                }
                let rawTexts = try await translator.translate(blocks.map(\.text), source: source, target: target,
                                                              kind: .manga, terms: terms)
                let texts = qualityFiltered(rawTexts, for: blocks, source: source)
                let page = await Task.detached(priority: .userInitiated) {
                    PageTranslationRenderer.render(image, blocks: blocks, translations: texts,
                                                   trackLettering: source != nil)
                }.value
                guard generation == self.generation, !Task.isCancelled else { return }
                finish(key, image: page, texts: texts, reviewSource: source)
            } catch is CancellationError {
                return
            } catch {
                guard generation == self.generation, !Task.isCancelled, (error as? URLError)?.code != .cancelled else { return }
                status = .failed(String(localized: "翻译失败：\(error.localizedDescription)"))
                return
            }
        }
    }

    /// Shared quality filter keeps one slot per source block so indices, rects and line sizes stay aligned.
    /// Rejected translations become empty strings and stay undrawn on the original page.
    private func qualityFiltered(_ translations: [String], for blocks: [PageTextBlock], source: Locale.Language?) -> [String] {
        let sourceCode = source?.languageCode?.identifier ?? options.language?.languageCode?.identifier ?? ""
        return IosTextFilter.shared.filterTranslations(
            sources: blocks.map(\.text),
            translations: translations,
            sourceLanguage: sourceCode,
            targetLanguage: target.minimalIdentifier,
            qualityFilterEnabled: true)
    }

    /// The first page with text tells the source language the session is prepared for.
    private func startSession(sample: [String]) {
        guard configuration == nil else { return }
        let source = options.language ?? NovelTranslationSettings.source(of: sample)
        if let source, NovelTranslationSettings.matches(source, target) {
            status = .sameLanguage
            return
        }
        configuration = TranslationSession.Configuration(source: source, target: target)
    }

    private func finish(_ key: String, image: PageTranslationRenderer.Rendered?, texts: [String] = [],
                        reviewSource: Locale.Language? = nil) {
        if nameReview?.key == key { nameReview?.invalidate() }
        reviewRenders[key] = nil
        finished.insert(key)
        if let image {
            self.texts[key] = texts
            reviewSources[key] = reviewSource
            // The reader has moved on: the page is drawn again if it comes back.
            guard images.show(image.image, for: key) else { updateStatus(); return }
            if let reviewSource, recognized[key]?.count == texts.count {
                reviewRenders[key] = ReviewRender(source: reviewSource.minimalIdentifier, lettering: image.lettering)
            }
            onRendered?()
        } else {
            // Redone with new options and nothing is recognized now: show the original.
            self.texts[key] = nil
            reviewSources[key] = nil
            if images.hide(key) { onRendered?() }
        }
        updateStatus()
    }

    /// What a check of the names sees of a page: its bubbles that are drawn and fully visible, whatever translated them.
    func reviewPage(key: String, image: UIImage, visible: CGRect) -> ReviewPage? {
        let currentTarget = NovelTranslationSettings.target(
            UserDefaults.standard.string(forKey: NovelTranslationSettings.targetKey) ?? "")
        guard enabled, aiSignature == ModelTranslation.signature, options == .current, target == currentTarget,
              images.sources[key] != nil, finished.contains(key), images.rendered[key] === image,
              let render = reviewRenders[key], let blocks = recognized[key], let texts = texts[key],
              blocks.count == texts.count else { return nil }
        // There is no per-bubble manual editing on iOS. Only the machine renderer issues a ReviewRender.
        let lines = blocks.indices.compactMap { index -> IosReviewLine? in
            guard let box = render.lettering[index], visible.contains(box) else { return nil }
            return IosReviewLine(index: Int32(index), source: blocks[index].text, shown: texts[index], edited: false)
        }
        guard !lines.isEmpty else { return nil }
        return ReviewPage(revision: render.revision, source: render.source, target: target.minimalIdentifier, lines: lines)
    }

    /// Translates recognized pages until the session ends (translation turned off or the reader closed).
    func run(_ session: TranslationSession) async {
        let (stream, continuation) = AsyncStream<Void>.makeStream(bufferingPolicy: .bufferingNewest(1))
        wake = continuation
        defer { continuation.finish() }
        continuation.yield()
        do {
            try await session.prepareTranslation()
            for await _ in stream {
                while enabled, let key = nextToTranslate,
                      let image = images.sources[key], let blocks = recognized[key] {
                    let generation = generation
                    let requests = blocks.enumerated().map {
                        TranslationSession.Request(sourceText: $0.element.text, clientIdentifier: String($0.offset))
                    }
                    let responses = try await session.translations(from: requests)
                    var rawTexts = Array(repeating: "", count: blocks.count)
                    for response in responses {
                        if let index = response.clientIdentifier.flatMap(Int.init), rawTexts.indices.contains(index) {
                            rawTexts[index] = response.targetText
                        }
                    }
                    let source = options.language ?? NovelTranslationSettings.source(of: blocks.map(\.text))
                    let texts = qualityFiltered(rawTexts, for: blocks, source: source)
                    let page = await Task.detached(priority: .userInitiated) {
                        PageTranslationRenderer.render(image, blocks: blocks, translations: texts,
                                                       trackLettering: source != nil)
                    }.value
                    // Options changed meanwhile: this copy is stale, pick the next page again.
                    guard generation == self.generation else { continue }
                    finish(key, image: page, texts: texts, reviewSource: source)
                }
            }
        } catch is CancellationError {
        } catch {
            status = .failed(String(localized: "翻译失败：\(error.localizedDescription)"))
        }
    }
}

/// Vision's recognition language for manga pages, or "" to detect it on each page. Tagged by the full identifier:
/// zh-Hans and zh-Hant stay distinct, and a stored "en-US" matches the English entry.
struct PageRecognitionLanguagePicker: View {
    @AppStorage(PageTranslationOptions.languageKey) private var language = ""
    @State private var languages: [Locale.Language] = []

    var body: some View {
        Picker("原文语言", selection: Binding(
            get: { language.isEmpty ? "" : Locale.Language(identifier: language).maximalIdentifier },
            set: { language = $0 })) {
            Text("自动识别").tag("")
            ForEach(languages, id: \.maximalIdentifier) { language in
                Text(NovelTranslationSettings.title(language)).tag(language.maximalIdentifier)
            }
        }
        .task {
            languages = PageTranslationOptions.supportedLanguages
                .sorted { NovelTranslationSettings.title($0) < NovelTranslationSettings.title($1) }
        }
    }
}

/// A slider that shows its value while dragged and stores it only when released, so translated pages are redone
/// once per change.
struct CommittingSlider: View {
    let title: LocalizedStringKey
    @Binding var value: Double
    let range: ClosedRange<Double>
    let step: Double
    let text: (Double) -> String
    @State private var draft: Double?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            LabeledContent(title) { Text(text(draft ?? value)).monospacedDigit() }
            Slider(value: Binding(get: { draft ?? value }, set: { draft = $0 }), in: range, step: step) { editing in
                if !editing, let committed = draft {
                    draft = nil
                    value = committed
                }
            }
            .accessibilityValue(text(draft ?? value))
        }
    }
}

/// The stored recognition options of manga page translation, with the controls both settings surfaces show.
struct PageTranslationOptionControls: DynamicProperty {
    @AppStorage(PageTranslationOptions.languageKey) var language = ""
    @AppStorage(PageTranslationOptions.correctionKey) var correction = true
    @AppStorage(PageTranslationOptions.confidenceKey) var confidence = 0.0
    @AppStorage(PageTranslationOptions.spacingKey) var spacing = PageTranslationOptions.defaultSpacing
    @AppStorage(ComicTextModel.enabledKey) var comicModel = true
    @AppStorage(HayaiTextModel.enabledKey) var hayaiModel = true

    static let languageNote: LocalizedStringKey = "指定原文语言后识别更准，也作为翻译的源语言；日文漫画选择日语可避免被识别成中文。"
    static let correctionNote: LocalizedStringKey = "按词典修正识别结果；拟声词或艺术字被改错时可以关闭。"
    static let confidenceNote: LocalizedStringKey = "低于该置信度的文字不翻译，用于去掉背景纹理、水印等误识别。"
    static let spacingNote: LocalizedStringKey = "相距在该行距以内的文字合并为一个气泡翻译。相邻气泡被合在一起时调小，同一气泡被拆开时调大。"

    /// A value that changes when any option does.
    var signature: String { "\(language)|\(correction)|\(confidence)|\(spacing)|\(comicModel)|\(hayaiModel)" }

    var correctionToggle: some View {
        Toggle("语言纠错", isOn: $correction).accessibilityIdentifier("reader.translation.correction")
    }

    var confidenceSlider: some View {
        CommittingSlider(title: "最低置信度", value: $confidence, range: PageTranslationOptions.confidenceRange, step: 0.05) {
            $0 == 0 ? String(localized: "不过滤") : $0.formatted(.percent.precision(.fractionLength(0)))
        }
        .accessibilityIdentifier("reader.translation.confidence")
    }

    var spacingSlider: some View {
        CommittingSlider(title: "气泡合并距离", value: $spacing, range: PageTranslationOptions.spacingRange, step: 0.1) {
            String(localized: "\($0.formatted(.number.precision(.fractionLength(1)))) 行")
        }
        .accessibilityIdentifier("reader.translation.spacing")
    }

    var resetButton: some View {
        Button("恢复默认") {
            language = ""
            correction = true
            confidence = 0
            spacing = PageTranslationOptions.defaultSpacing
        }
        .accessibilityIdentifier("reader.translation.reset")
    }

    /// Resets only the sliders (the language and correction sit on the page above).
    var tuningResetButton: some View {
        Button("恢复默认") {
            confidence = 0
            spacing = PageTranslationOptions.defaultSpacing
        }
        .accessibilityIdentifier("reader.translation.reset")
    }
}

/// The translation page of the reader's options panel: the target language (shared with novels) and how Vision reads
/// the page. [onChange] runs after a value is committed.
struct PageTranslationSettingsView: View {
    var onChange: () -> Void
    var onGlossary: () -> Void = {}
    var onReview: (() -> Void)?
    @AppStorage(NovelTranslationSettings.targetKey) private var target = ""
    @AppStorage(AITranslationSettings.enabledKey) private var aiEnabled = false
    @AppStorage(OfflineTranslationSettings.enabledKey) private var offlineEnabled = false
    @AppStorage(AITranslationSettings.styleKey) private var aiStyle = AITranslationStyle.standardID
    @AppStorage(AITranslationSettings.customStylesKey) private var aiCustomStyles = Data()
    @AppStorage(OfflineTranslationModel.selectedKey) private var offlineModel = OfflineTranslationModel.standard.rawValue
    // Pages are redone when a download ends and its model is used from then on.
    @ObservedObject private var plamoSmall = DownloadedModelStore.plamoSmall
    @ObservedObject private var plamoLarge = DownloadedModelStore.plamoLarge
    @ObservedObject private var comicText = DownloadedModelStore.comicText
    @ObservedObject private var hayaiText = DownloadedModelStore.hayaiText
    private let options = PageTranslationOptionControls()

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            PanelGroup("翻译") {
                TranslationEngineControls()
                LabeledContent("目标语言") {
                    TranslationTargetPicker().labelsHidden().accessibilityIdentifier("reader.translation.target")
                }
            }
            PanelGroup("名字与术语", footer: "固定人名和专有名词的译法，用于 AI 接口和离线模型。") {
                Button(action: onGlossary) { PanelLinkLabel(title: "作品词库") }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("reader.translation.glossary")
                if let onReview {
                    Button(action: onReview) { PanelLinkLabel(title: "检查本页译名") }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("reader.translation.review")
                }
            }
            PanelGroup("文字识别", footer: PageTranslationOptionControls.languageNote) {
                LabeledContent("原文语言") {
                    PageRecognitionLanguagePicker().labelsHidden().accessibilityIdentifier("reader.translation.language")
                }
                RecognitionModelPicker(title: "日文页面", identifier: "reader.translation.comicText", page: .comicText,
                                       enabled: options.$comicModel, store: comicText)
                RecognitionModelPicker(title: "中英韩页面", identifier: "reader.translation.hayaiText", page: .hayaiText,
                                       enabled: options.$hayaiModel, store: hayaiText)
            }
            PanelGroup("系统识别选项", footer: "只用于系统识别，对下载的识别模型不起作用。") {
                options.correctionToggle
                VStack(alignment: .leading, spacing: 4) {
                    options.confidenceSlider
                    note(PageTranslationOptionControls.confidenceNote)
                }
                VStack(alignment: .leading, spacing: 4) {
                    options.spacingSlider
                    note(PageTranslationOptionControls.spacingNote)
                }
            }
            options.resetButton.buttonStyle(.bordered)
        }
        .onChange(of: signature) { onChange() }
    }

    private var signature: String {
        [target, options.signature, "\(aiEnabled)|\(offlineEnabled)|\(offlineModel)", aiStyle, "\(aiCustomStyles.count)",
         ModelTranslation.signature, "\(comicText.state == .installed)|\(hayaiText.state == .installed)"]
            .joined(separator: "|")
    }

    private func note(_ text: LocalizedStringKey) -> some View {
        Text(text).font(.caption).foregroundStyle(.secondary)
    }
}

/// Settings → Translation: the shared target language, each kind's original language, then the cache. The page
/// recognition sliders sit one level down, where only someone fixing a page goes.
struct TranslationSettingsView: View {
    @AppStorage(NovelTranslationSettings.bilingualKey) private var bilingual = false
    @AppStorage(NovelTranslationSettings.sourceKey) private var novelSource = ""
    @AppStorage(AITranslationSettings.enabledKey) private var aiEnabled = false
    @AppStorage(OfflineTranslationSettings.enabledKey) private var offlineEnabled = false
    @ObservedObject private var comicText = DownloadedModelStore.comicText
    @ObservedObject private var hayaiText = DownloadedModelStore.hayaiText
    private let options = PageTranslationOptionControls()
    @State private var cleared = false

    var body: some View {
        Form {
            Section {
                TranslationTargetPicker().accessibilityIdentifier("settings.translation.target")
            } footer: {
                Text("小说与漫画共用目标语言。")
            }
            Section("小说") {
                TranslationLanguagePicker(title: "原文语言", selection: $novelSource,
                                          automatic: String(localized: "自动识别"))
                    .accessibilityIdentifier("novel.settings.translationSource")
                Picker("显示方式", selection: $bilingual) {
                    Text("仅译文").tag(false)
                    Text("双语对照").tag(true)
                }
                .accessibilityIdentifier("novel.settings.translationMode")
            }
            Section {
                NavigationLink { AITranslationSettingsView() } label: {
                    LabeledContent("AI 接口") { Text(ModelTranslation.engine == .api ? LocalizedStringKey("已开启") : LocalizedStringKey("未开启")) }
                }
                .accessibilityIdentifier("settings.translation.ai")
            } footer: {
                Text("用自己的 API Key 通过 OpenAI 兼容接口翻译漫画与小说，并可自定义提示词风格；默认使用系统翻译。")
            }
            Section {
                NavigationLink { OfflineTranslationSettingsView() } label: {
                    LabeledContent("离线模型") { Text(ModelTranslation.engine == .offline ? LocalizedStringKey("已开启") : LocalizedStringKey("未开启")) }
                }
                .accessibilityIdentifier("settings.translation.offline")
            } footer: {
                Text("下载语言模型后在本机翻译，并使用作品词库。可选两种大小的 PLaMo 3 Translate。")
            }
            Section {
                NavigationLink { ComicTextSettingsView() } label: {
                    LabeledContent("日文漫画识别") { Text(comicText.state == .installed && options.comicModel ? LocalizedStringKey("已开启") : LocalizedStringKey("未开启")) }
                }
                .accessibilityIdentifier("settings.translation.comicText")
            } footer: {
                Text("下载约 53 MB 的模型后，在本机识别日文漫画的文字，竖排和手写字体更准。")
            }
            Section {
                NavigationLink { HayaiTextSettingsView() } label: {
                    LabeledContent("中英韩漫画识别") { Text(hayaiText.state == .installed && options.hayaiModel ? LocalizedStringKey("已开启") : LocalizedStringKey("未开启")) }
                }
                .accessibilityIdentifier("settings.translation.hayaiText")
            } footer: {
                Text("下载约 138 MB 的模型后，在本机识别中文、英文和韩文漫画的文字。")
            }
            Section {
                PageRecognitionLanguagePicker().accessibilityIdentifier("reader.translation.language")
                options.correctionToggle
                NavigationLink { PageRecognitionTuningPage() } label: { Text("识别调整") }
                    .accessibilityIdentifier("settings.translation.tuning")
            } header: {
                Text("漫画")
            } footer: {
                Text("原文语言识别不准时手动指定；拟声词被改错时可关闭纠错。")
            }
            Section {
                Button(cleared ? "已清除翻译缓存" : "清除翻译缓存", role: .destructive) {
                    NovelTranslationCache.clear()
                    cleared = true
                }
                .disabled(cleared)
            } footer: {
                Text("使用 iOS 系统翻译，语言包下载后可离线使用。小说译文按章节缓存在本机。")
            }
        }
        .navigationTitle("翻译")
    }
}

/// How Vision's lines become bubbles and which of them are kept.
struct PageRecognitionTuningPage: View {
    private let options = PageTranslationOptionControls()

    var body: some View {
        Form {
            Section {
                options.confidenceSlider
            } footer: {
                Text(PageTranslationOptionControls.confidenceNote)
            }
            Section {
                options.spacingSlider
            } footer: {
                Text(PageTranslationOptionControls.spacingNote)
            }
            Section {
                options.tuningResetButton
            }
        }
        .navigationTitle("识别调整")
    }
}

/// Holds the reader's translation session. While the controls are hidden it shows the progress where the controls'
/// own row has it, at the bottom of the leading side. A message that nothing will replace, such as an error, leaves
/// after a few seconds there: a page that fills the screen would stay covered. The controls' row keeps it.
struct ReaderTranslationHost: View {
    @ObservedObject var translator: ReaderPageTranslator
    let showsStatus: Bool
    /// The lasting message that has been up long enough.
    @State private var readMessage: String?

    /// The current message when it lasts; nil while pages are being translated.
    private var lastingMessage: String? {
        guard translator.enabled else { return nil }
        if case .translating = translator.status { return nil }
        return translator.status.text
    }

    var body: some View {
        Group {
            if showsStatus, translator.enabled, let text = translator.status.text, text != readMessage {
                ReaderStatusPill(text: text).lineLimit(3)
                    .padding(12)
                    .accessibilityIdentifier("reader.translationStatus")
            } else {
                Color.clear.frame(width: 1, height: 1)
            }
        }
        .allowsHitTesting(false)
        .animation(.default, value: readMessage)
        .task(id: lastingMessage) {
            readMessage = nil
            guard let message = lastingMessage, (try? await Task.sleep(for: .seconds(6))) != nil else { return }
            readMessage = message
        }
        .translationTask(translator.configuration) { session in await translator.run(session) }
    }
}

/// The row above the progress bar in the manga reader, which follows the translator's progress on its own so the
/// reader does not redraw with it.
struct ReaderTranslationRow<Actions: View>: View {
    @ObservedObject var translator: ReaderPageTranslator
    let hasActions: Bool
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        let status = translator.enabled ? translator.status.text : nil
        if status != nil || hasActions {
            ReaderControlRow(status: status, statusIdentifier: "reader.translationStatus", actions: actions)
        }
    }
}
