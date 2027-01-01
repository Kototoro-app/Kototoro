import CoreGraphics
import Foundation
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// A snapshot of the decoded page and resident tile references, never a second full-page bitmap.
struct ReaderBubbleTile: @unchecked Sendable {
    let image: CGImage
    let frame: CGRect
    let clip: CGRect
}

struct ReaderBubbleSource: @unchecked Sendable {
    let image: CGImage
    let frame: CGRect
    var tiles: [ReaderBubbleTile] = []

    /// Map UIKit's top-left page coordinates to an upright Quartz bitmap. Split/cropped pages and
    /// decoded tiles already carry the source orientation applied by the normal reader pipeline.
    func paint(_ context: CGContext, area: CGRect, size: CGSize) {
        guard area.width > 0, area.height > 0 else { return }
        let sx = size.width / area.width, sy = size.height / area.height
        func mapped(_ r: CGRect) -> CGRect {
            CGRect(x: (r.minX - area.minX) * sx, y: (area.maxY - r.maxY) * sy,
                   width: r.width * sx, height: r.height * sy)
        }
        // Crop before drawing: a 100,000 px tall decoded page should not create a correspondingly
        // tall intermediate when only one viewport contributes to the model or the lens.
        func draw(_ image: CGImage, _ rect: CGRect, _ clip: CGRect) {
            let visible = area.intersection(clip).intersection(rect)
            guard !visible.isNull, !visible.isEmpty, rect.width > 0, rect.height > 0 else { return }
            let x = CGFloat(image.width) / rect.width, y = CGFloat(image.height) / rect.height
            let pixels = CGRect(x: (visible.minX - rect.minX) * x, y: (visible.minY - rect.minY) * y,
                                width: visible.width * x, height: visible.height * y).integral
            guard let cropped = image.cropping(to: pixels) else { return }
            let sample = CGRect(x: rect.minX + pixels.minX / x, y: rect.minY + pixels.minY / y,
                                width: CGFloat(cropped.width) / x, height: CGFloat(cropped.height) / y)
            context.saveGState()
            context.clip(to: mapped(visible))
            context.draw(cropped, in: mapped(sample))
            context.restoreGState()
        }
        draw(image, frame, frame)
        for tile in tiles { draw(tile.image, tile.frame, tile.clip) }
    }

    /// Pure averages a 2× sample before inference. Bound both dimensions even on pathological webtoons.
    func gray(_ area: CGRect, width: Int, height: Int, oversample: Bool) -> [UInt8]? {
        let n = oversample ? 2 : 1, w = width * n, h = height * n
        guard width > 0, height > 0, w <= 4096, h <= 4096, w * h <= 2_097_152 else { return nil }
        var raw = [UInt8](repeating: 255, count: w * h)
        let rendered = raw.withUnsafeMutableBytes { bytes -> Bool in
            guard let c = CGContext(data: bytes.baseAddress, width: w, height: h, bitsPerComponent: 8,
                                    bytesPerRow: w, space: CGColorSpaceCreateDeviceGray(),
                                    bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return false }
            c.interpolationQuality = .high
            paint(c, area: area, size: CGSize(width: w, height: h))
            return true
        }
        guard rendered else { return nil }
        guard oversample else { return raw }
        var result = [UInt8](repeating: 0, count: width * height)
        for y in 0..<height {
            for x in 0..<width {
                let i = 2 * (y * w + x)
                result[y * width + x] = UInt8((Int(raw[i]) + Int(raw[i + 1]) + Int(raw[i + w]) + Int(raw[i + w + 1]) + 2) / 4)
            }
        }
        return result
    }
}

private struct BubbleTarget: Sendable, Equatable {
    let box: CGRect
    let hit: CGRect
    let text: CGRect
    let allText: CGRect
    let balloon: Bool
    let score: Float
}

private struct BubbleMask: @unchecked Sendable {
    let area: CGRect
    let image: CGImage
}

/// Serialize model work across all cells. A cancelled task checks before allocating or running the network.
private actor ReaderBubbleDetector {
    static let shared = ReaderBubbleDetector()
    private lazy var weights: Data? = Bundle.main.url(forResource: "smart_zoom", withExtension: "weights")
        .flatMap { try? Data(contentsOf: $0, options: .mappedIfSafe) }

    func targets(_ source: ReaderBubbleSource, area: CGRect, close: Bool = false) -> [BubbleTarget] {
        guard !Task.isCancelled, !area.isEmpty, let weights else { return [] }
        let scale = sqrt(416.0 * 900 / (area.width * area.height))
        func side(_ x: CGFloat) -> Int { min(2048, max(32, Int((x * scale / 32).rounded()) * 32)) }
        let w = close ? 448 : side(area.width), h = close ? 448 : side(area.height)
        guard w * h <= 524288, let gray = source.gray(area, width: w, height: h, oversample: true),
              !Task.isCancelled else { return [] }
        var boxes = [KotoZoomBox](repeating: KotoZoomBox(), count: 600)
        let count = weights.withUnsafeBytes { bytes in
            kototoro_smart_zoom_detect(bytes.bindMemory(to: UInt8.self).baseAddress, bytes.count, gray,
                                       Int32(w), Int32(h), &boxes, 600)
        }
        guard count > 0, !Task.isCancelled else { return [] }
        func rect(_ x: Float, _ y: Float, _ w: Float, _ h: Float) -> CGRect {
            CGRect(x: area.minX + CGFloat(x) * area.width, y: area.minY + CGFloat(y) * area.height,
                   width: CGFloat(w) * area.width, height: CGFloat(h) * area.height).intersection(source.frame)
        }
        return boxes.prefix(Int(count)).compactMap { b in
            let box = rect(b.x, b.y, b.width, b.height)
            guard !box.isEmpty, !box.isNull else { return nil }
            return BubbleTarget(box: box, hit: rect(b.hitX, b.hitY, b.hitWidth, b.hitHeight),
                                text: rect(b.textX, b.textY, b.textWidth, b.textHeight),
                                allText: rect(b.outlineTextX, b.outlineTextY, b.outlineTextWidth, b.outlineTextHeight),
                                balloon: b.isBalloon != 0, score: b.score)
        }
    }

    func outline(_ target: BubbleTarget, source: ReaderBubbleSource) -> BubbleMask? {
        guard !Task.isCancelled, target.balloon, !target.allText.isEmpty else { return nil }
        let b = target.box
        let area = b.insetBy(dx: -max(3, b.width * 0.14), dy: -max(3, b.height * 0.14)).intersection(source.frame)
        let scale = 192 / max(area.width, area.height)
        let w = max(1, Int((area.width * scale).rounded())), h = max(1, Int((area.height * scale).rounded()))
        guard w >= 8, h >= 8, let gray = source.gray(area, width: w, height: h, oversample: false) else { return nil }
        var alpha = [UInt8](repeating: 0, count: w * h)
        func norm(_ r: CGRect) -> (Float, Float, Float, Float) {
            (Float((r.minX - area.minX) / area.width), Float((r.minY - area.minY) / area.height),
             Float(r.width / area.width), Float(r.height / area.height))
        }
        let rb = norm(b), rt = norm(target.allText)
        guard kototoro_smart_zoom_outline(gray, Int32(w), Int32(h), rb.0, rb.1, rb.2, rb.3,
                                          rt.0, rt.1, rt.2, rt.3, &alpha) == 1,
              !Task.isCancelled else { return nil }
        // A gray image's luminance isn't its alpha. Put the coverage into a real alpha channel for CALayer.mask.
        var rgba = [UInt8](repeating: 0, count: w * h * 4)
        for i in alpha.indices { rgba[i * 4 + 3] = alpha[i] }
        guard let p = CGDataProvider(data: Data(rgba) as CFData),
              let bitmap = CGImage(width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 32,
                                   bytesPerRow: w * 4, space: CGColorSpaceCreateDeviceRGB(),
                                   bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue),
                                   provider: p, decode: nil, shouldInterpolate: true, intent: .defaultIntent) else { return nil }
        // The extra border was only for flood fill. Measuring zoom with that transparent padding
        // would reject a balloon that comfortably fits (or make it appear smaller than it is).
        var left = w, top = h, right = -1, bottom = -1
        for y in 0..<h {
            for x in 0..<w where alpha[y * w + x] != 0 {
                left = min(left, x); right = max(right, x)
                top = min(top, y); bottom = max(bottom, y)
            }
        }
        guard right >= left, bottom >= top else { return nil }
        let pixels = CGRect(x: left, y: top, width: right - left + 1, height: bottom - top + 1)
        guard let silhouette = bitmap.cropping(to: pixels) else { return nil }
        let dx = area.width / CGFloat(w), dy = area.height / CGFloat(h)
        let actual = CGRect(x: area.minX + pixels.minX * dx, y: area.minY + pixels.minY * dy,
                            width: pixels.width * dx, height: pixels.height * dy)
        return BubbleMask(area: actual, image: silhouette)
    }
}

@MainActor
private final class BubbleLens: UIView {
    var source: ReaderBubbleSource?
    var area: CGRect = .zero
    private let silhouette = CALayer()

    func show(mask: CGImage?) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        if let mask {
            silhouette.contents = mask
            silhouette.frame = bounds
            layer.mask = silhouette
            layer.borderWidth = 0
        } else {
            layer.mask = nil
            layer.cornerCurve = .continuous
            layer.cornerRadius = min(18, bounds.height / 4)
            layer.borderWidth = 1 / max(1, traitCollection.displayScale)
            layer.borderColor = UIColor.separator.cgColor
        }
        CATransaction.commit()
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        guard let c = UIGraphicsGetCurrentContext(), let source else { return }
        // UIView's context is flipped; paint() uses the same upright Quartz convention as inference.
        c.saveGState()
        c.translateBy(x: 0, y: bounds.height)
        c.scaleBy(x: 1, y: -1)
        c.interpolationQuality = .high
        source.paint(c, area: area, size: bounds.size)
        c.restoreGState()
    }
}

@MainActor
private final class SingleFingerHold: UILongPressGestureRecognizer {
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        if (event.allTouches?.filter { $0.phase != .ended && $0.phase != .cancelled }.count ?? 0) > 1 {
            state = state == .possible ? .failed : .cancelled
        } else {
            super.touchesBegan(touches, with: event)
        }
    }
}


/// Installed on the shared UIKit image cell (spread, split page and strip). It recognizes only a stationary
/// one-finger hold. A normal drag/pinch is still the scroll view's; taps don't wait on a new timer.
@MainActor
final class ReaderBubbleZoom: NSObject, UIGestureRecognizerDelegate {
    private weak var view: UIView?
    private let source: () -> ReaderBubbleSource?
    private let hold = SingleFingerHold()
    private let lens = BubbleLens()
    private var inference: Task<Void, Never>?
    private var cutout: Task<Void, Never>?
    private var token = 0
    private var currentSource: ReaderBubbleSource?
    private var viewport: CGRect = .zero
    private var point = CGPoint.zero
    private var targets = [BubbleTarget]()
    private var active: BubbleTarget?
    private var mask: BubbleMask?
    private var windowBounds: CGRect = .zero
    private var cellInWindow: CGRect = .zero
    private var clock: CADisplayLink?
    var isEnabled: Bool {
        get { hold.isEnabled }
        set {
            if !newValue { cancel() }
            hold.isEnabled = newValue
        }
    }

    init(view: UIView, source: @escaping () -> ReaderBubbleSource?) {
        self.view = view
        self.source = source
        super.init()
        hold.minimumPressDuration = 0.40
        hold.allowableMovement = 9
        hold.numberOfTouchesRequired = 1
        hold.delaysTouchesBegan = false
        hold.cancelsTouchesInView = true
        hold.isEnabled = false
        hold.delegate = self
        hold.addTarget(self, action: #selector(pressed(_:)))
        view.addGestureRecognizer(hold)
        lens.isUserInteractionEnabled = false
        lens.isOpaque = false
        lens.backgroundColor = .clear
        lens.clipsToBounds = true
        lens.isAccessibilityElement = true
        lens.accessibilityIdentifier = "reader.bubbleZoom.lens"
        lens.accessibilityLabel = String(localized: "长按放大漫画气泡")
        lens.accessibilityTraits = .image
        NotificationCenter.default.addObserver(self, selector: #selector(cancel),
                                               name: UIApplication.willResignActiveNotification, object: nil)
    }

    @objc func cancel() {
        token &+= 1
        clock?.invalidate()
        clock = nil
        inference?.cancel()
        inference = nil
        cutout?.cancel()
        cutout = nil
        targets.removeAll()
        currentSource = nil
        active = nil
        mask = nil
        lens.source = nil
        lens.layer.removeAllAnimations()
        lens.removeFromSuperview()
        lens.transform = .identity
    }

    func validatePage() {
        guard let currentSource else { return }
        if let now = source(), now.image === currentSource.image, now.frame == currentSource.frame { return }
        cancel()
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let view, let image = source(), view.window != nil else { return false }
        return visible(in: view).intersection(image.frame).contains(gestureRecognizer.location(in: view))
    }

    private func visible(in view: UIView) -> CGRect {
        var rect = view.bounds
        var parent = view.superview
        while let p = parent {
            if p.clipsToBounds || p is UIWindow { rect = rect.intersection(view.convert(p.bounds, from: p)) }
            parent = p.superview
        }
        return rect
    }

    @objc private func pressed(_ recognizer: UILongPressGestureRecognizer) {
        guard let view, let window = view.window else { cancel(); return }
        switch recognizer.state {
        case .began:
            cancel()
            guard let image = source() else { return }
            point = recognizer.location(in: view)
            let area = visible(in: view).intersection(image.frame)
            guard !area.isEmpty, area.contains(point) else { return }
            currentSource = image
            viewport = area
            cellInWindow = view.convert(view.bounds, to: window)
            windowBounds = window.bounds
            lens.source = image
            window.addSubview(lens)
            let link = CADisplayLink(target: self, selector: #selector(checkCamera))
            link.preferredFramesPerSecond = 30
            link.add(to: .main, forMode: .common)
            clock = link
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            updateLens()
            if !UIAccessibility.isReduceMotionEnabled {
                lens.transform = CGAffineTransform(scaleX: 0.88, y: 0.88)
                UIView.animate(withDuration: 0.16, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction]) {
                    self.lens.transform = .identity
                }
            }
            let session = token, start = point
            inference = Task { [weak self] in
                let boxes = await ReaderBubbleDetector.shared.targets(image, area: area)
                guard let self, !Task.isCancelled, session == self.token else { return }
                self.targets = boxes
                self.updateLens()
                // Re-check a small candidate or missed print around the original touch once. Dragging over
                // empty artwork never schedules continuous inference.
                let first = self.chosen(at: start)
                if (first?.score ?? 0) < 0.7 {
                    let side = 0.60 * min(area.width, area.height)
                    let local = CGRect(x: start.x - side / 2, y: start.y - side / 2,
                                       width: side, height: side).intersection(area)
                    guard local.width > 8, local.height > 8 else { return }
                    let extra = await ReaderBubbleDetector.shared.targets(image, area: local, close: true)
                    guard !Task.isCancelled, session == self.token else { return }
                    let better = extra.filter { $0.hit.contains(start) && $0.score >= 0.60 }
                    if !better.isEmpty {
                        self.targets.insert(contentsOf: better, at: 0)
                        self.updateLens()
                    }
                }
            }
        case .changed:
            point = recognizer.location(in: view)
            updateLens()
        default:
            cancel()
        }
    }

    /// Cancels if a programmatic turn/auto-scroll, interactive dismissal or rotation moved this cell
    /// while native inference was pending. No display link runs during ordinary reading.
    @objc private func checkCamera() {
        guard let view, let window = view.window, window.bounds == windowBounds,
              view.convert(view.bounds, to: window) == cellInWindow,
              view.superview != nil else { cancel(); return }
    }

    private func chosen(at point: CGPoint) -> BubbleTarget? {
        var firstBalloon: BubbleTarget?
        var nearest: BubbleTarget?, distance = CGFloat.infinity
        for t in targets where t.hit.contains(point) {
            if t.text.isEmpty || t.text.isNull {
                if firstBalloon == nil { firstBalloon = t }
            } else {
                let x = max(t.text.minX - point.x, point.x - t.text.maxX, 0)
                let y = max(t.text.minY - point.y, point.y - t.text.maxY, 0)
                let d = x * x + y * y
                if d < distance { nearest = t; distance = d }
            }
        }
        return nearest ?? firstBalloon
    }

    private func updateLens() {
        guard let view, let window = view.window, let image = currentSource else { return }
        guard viewport.contains(point) else { lens.isHidden = true; return }
        lens.isHidden = false
        let next = chosen(at: point)
        if active != next {
            cutout?.cancel()
            active = next
            mask = nil
            if let next, next.balloon {
                let session = token
                cutout = Task { [weak self] in
                    let m = await ReaderBubbleDetector.shared.outline(next, source: image)
                    guard let self, !Task.isCancelled, self.token == session, self.active == next else { return }
                    self.mask = m
                    self.updateLens()
                }
            }
        }
        let safe = window.bounds.inset(by: window.safeAreaInsets).insetBy(dx: 8, dy: 6)
        guard safe.width > 20, safe.height > 20 else { return }
        let maxW = min(safe.width * 0.94, max(312, safe.width * 0.48))
        let maxH = min(safe.height * 0.40, max(240, safe.height * 0.28))
        let finger = view.convert(point, to: window)
        let unit = max(0.01, view.convert(CGRect(x: 0, y: 0, width: 1, height: 1), to: window).width)
        var imageArea: CGRect, out: CGSize, silhouette: CGImage?
        // Padding for the outline tracer is not part of the balloon. If a large balloon cannot
        // grow, magnify its lettering rather than regressing to the finger loupe just because
        // the surrounding paper crosses the size threshold.
        func fits(_ r: CGRect?) -> Bool {
            guard let r, !r.isEmpty, !r.isNull else { return false }
            return min(maxW / (r.width * unit), maxH / (r.height * unit)) >= 1.20
        }
        let fittedMask = fits(mask?.area) ? mask : nil
        let wanted = [fittedMask?.area, next?.box, next?.text, next?.allText].compactMap { $0 }.first { fits($0) }
        if let wanted {
            imageArea = fittedMask == nil ? wanted.insetBy(dx: -4 / unit, dy: -4 / unit).intersection(image.frame) : wanted
            let z = min(2.6, maxW / (imageArea.width * unit), maxH / (imageArea.height * unit))
            out = CGSize(width: imageArea.width * unit * z, height: imageArea.height * unit * z)
            silhouette = fittedMask?.image
        } else {
            // As in Pure, art without a detected bubble, or an oversized panel, gets an ordinary tracking loupe.
            let w = min(maxW, 224), h = min(maxH, 148)
            let srcW = min(image.frame.width, w / (2.35 * unit))
            let srcH = min(image.frame.height, h / (2.35 * unit))
            imageArea = CGRect(x: min(max(point.x - srcW / 2, image.frame.minX), image.frame.maxX - srcW),
                               y: min(max(point.y - srcH / 2, image.frame.minY), image.frame.maxY - srcH),
                               width: srcW, height: srcH)
            out = CGSize(width: srcW * unit * 2.35, height: srcH * unit * 2.35)
        }
        let anchor = view.convert(CGPoint(x: imageArea.midX, y: imageArea.midY), to: window)
        let above = finger.y - 32 - out.height
        let y = above >= safe.minY ? above : finger.y + 32
        let center = CGPoint(x: min(max(anchor.x, safe.minX + out.width / 2), safe.maxX - out.width / 2),
                             y: min(max(y, safe.minY), safe.maxY - out.height) + out.height / 2)
        lens.bounds = CGRect(origin: .zero, size: out)
        lens.center = center
        lens.area = imageArea
        lens.show(mask: silhouette)
    }
}
