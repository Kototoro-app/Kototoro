import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession, options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }
}
final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }
        let window = UIWindow(windowScene: windowScene)
        window.rootViewController = TestReader()
        self.window = window
        window.makeKeyAndVisible()
    }
}
@MainActor
final class TestReader: UIViewController {
    private let canvas = UIImageView()
    private let status = UILabel()
    private var zoom: ReaderBubbleZoom?
    private var timer: Timer?
    private var didShow = false
    private var didDismiss = false
    private var lastLensRect = CGRect.null
    private var lensMoves = 0
    private var geometryPassed = false
    private let isWide = ProcessInfo.processInfo.arguments.contains("--wide")
    private var maskSizes = [CGSize]()
    private func makePage() -> UIImage { UIImage(contentsOfFile: Bundle.main.path(forResource: "synthetic-bubbles", ofType: "png")!)! }
    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        canvas.image = makePage()
        canvas.contentMode = .scaleAspectFit
        canvas.isUserInteractionEnabled = true
        canvas.accessibilityIdentifier = "reader.image"
        canvas.isAccessibilityElement = true
        canvas.accessibilityLabel = "Synthetic comic"
        view.addSubview(canvas)
        status.textColor = .white
        status.backgroundColor = .black
        status.font = .monospacedSystemFont(ofSize: 10, weight: .regular)
        status.accessibilityIdentifier = "qa.status"
        status.isAccessibilityElement = true
        status.text = "ready"
        view.addSubview(status)
        zoom = ReaderBubbleZoom(view: canvas) { [weak self] in
            guard let self, let image = canvas.image?.cgImage else { return nil }
            let fit = min(canvas.bounds.width / CGFloat(image.width), canvas.bounds.height / CGFloat(image.height))
            let size = CGSize(width: CGFloat(image.width) * fit, height: CGFloat(image.height) * fit)
            return ReaderBubbleSource(image: image, frame: CGRect(x: canvas.bounds.midX - size.width / 2, y: canvas.bounds.midY - size.height / 2, width: size.width, height: size.height))
        }
        geometryPassed = geometryCheck()
        zoom?.isEnabled = true
        timer = Timer.scheduledTimer(withTimeInterval: 0.08, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.sampleLens() }
        }
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let available = view.safeAreaLayoutGuide.layoutFrame.inset(by: UIEdgeInsets(top: 0, left: 0, bottom: 28, right: 0))
        let ratio = CGFloat(416) / 704
        let width = min(available.width, available.height * ratio) * (isWide ? 0.76 : 0.57)
        let height = width / ratio
        canvas.frame = CGRect(x: available.midX - width / 2, y: available.midY - height / 2, width: width, height: height)
        status.frame = CGRect(x: 8, y: canvas.frame.maxY + 2, width: view.bounds.width - 16, height: 24)
    }
    /// CGImage rows are top-down in this decoded source; painting and top-left page coordinates must agree.
    private func geometryCheck() -> Bool {
        func image(_ data: [UInt8], width: Int, height: Int) -> CGImage? {
            guard let provider = CGDataProvider(data: Data(data) as CFData) else { return nil }
            return CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 8,
                           bytesPerRow: width, space: CGColorSpaceCreateDeviceGray(),
                           bitmapInfo: [], provider: provider, decode: nil,
                           shouldInterpolate: false, intent: .defaultIntent)
        }
        let basePixels: [UInt8] = [10,10,60,60, 10,10,60,60, 150,150,220,220, 150,150,220,220]
        guard let base = image(basePixels, width: 4, height: 4),
              let tile = image([33,33,33,33], width: 2, height: 2) else { return false }
        var source = ReaderBubbleSource(image: base, frame: CGRect(x: 50, y: 70, width: 40, height: 40))
        let area = CGRect(x: 60, y: 70, width: 20, height: 40)
        guard let rows = source.gray(area, width: 2, height: 4, oversample: false), rows.count == 8 else { return false }
        // Each sampled row comes from a different quadrant; the subrect begins 10 points into the image.
        guard rows[0] < rows[1], rows[0] < rows[6], rows[6] < rows[7], rows[1] < rows[5] else { return false }
        source.tiles = [ReaderBubbleTile(image: tile, frame: CGRect(x: 60, y: 90, width: 20, height: 20),
                                         clip: CGRect(x: 70, y: 90, width: 10, height: 20))]
        guard let withTile = source.gray(area, width: 2, height: 4, oversample: false), withTile.count == 8 else { return false }
        return Array(withTile.prefix(4)) == Array(rows.prefix(4))
            && abs(Int(withTile[4]) - Int(rows[4])) <= 2
            && abs(Int(withTile[6]) - Int(rows[6])) <= 2
            && withTile[5] < 50 && withTile[7] < 50
    }
    private func sampleLens() {
        func lens(in parent: UIView) -> UIView? {
            if parent.accessibilityIdentifier == "reader.bubbleZoom.lens" && !parent.isHidden && parent.alpha > 0.1 && parent.window != nil { return parent }
            return parent.subviews.compactMap { lens(in: $0) }.first
        }
        if let lens = lens(in: view.window ?? view) {
            if !didShow {
                didShow = true
            }
            if lens.layer.mask != nil {
                let size = lens.bounds.size
                if !maskSizes.contains(where: { abs($0.width - size.width) < 3 && abs($0.height - size.height) < 3 }) {
                    maskSizes.append(size)
                    let root = view.window ?? view!
                    let image = UIGraphicsImageRenderer(bounds: root.bounds).image { _ in root.drawHierarchy(in: root.bounds, afterScreenUpdates: false) }
                    if let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
                        try? image.pngData()?.write(to: folder.appendingPathComponent("bubble-\(isWide ? "wide" : "narrow")-\(maskSizes.count).png"))
                    }
                }
            }
            if lens.frame != lastLensRect {
                if !lastLensRect.isNull { lensMoves += 1 }
                lastLensRect = lens.frame
            }
        } else if didShow {
            didDismiss = true
        }
        let rendered = "seen=\(didShow) hidden=\(didDismiss) moved=\(lensMoves) masks=\(maskSizes.count) geom=\(geometryPassed)"
        if status.text != rendered { status.text = rendered }
    }
}
