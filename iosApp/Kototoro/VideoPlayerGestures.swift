import AVFoundation
import SwiftUI
import UIKit

/// Android uses the left and right thirds for seeking; the middle third toggles playback.
enum VideoGestureAction: Equatable {
    case backward, forward, togglePlayback

    static func doubleTap(at fraction: CGFloat, seekEnabled: Bool) -> Self {
        guard seekEnabled else { return .togglePlayback }
        if fraction < 0.33 { return .backward }
        if fraction > 0.67 { return .forward }
        return .togglePlayback
    }
}

enum VideoSeekIntervals {
    static let options = [5, 10, 15, 30]
    static func normalized(_ value: Int) -> Int { options.contains(value) ? value : 10 }
}

/// Hold-to-2× is transient, bound to the exact player. It never overwrites the selected speed,
/// resumes a paused item or applies the old rate to a newly loaded item.
@MainActor
final class VideoTemporaryRate {
    private weak var player: AVPlayer?

    var active: Bool { player != nil }

    @discardableResult
    func begin(_ player: AVPlayer?) -> Bool {
        guard !active, let player, player.timeControlStatus == .playing else { return false }
        self.player = player
        player.rate = 2
        return true
    }

    func end(restoring rate: Float) {
        guard let player else { return }
        self.player = nil
        if player.timeControlStatus != .paused { player.rate = rate }
    }
}

/// Native recognition only on the video itself (never a parent of a slider, button, popover or route picker).
/// Single tap waits for the double-tap window. Pinching cancels a held speed before adjusting aspect.
struct VideoGestureSurface: UIViewRepresentable {
    var enabled: Bool
    var singleTap: () -> Void
    var doubleTap: (CGFloat) -> Void
    var hold: (Bool) -> Void
    var pinch: (CGFloat) -> Void

    final class Surface: UIView, UIGestureRecognizerDelegate {
        var singleTap: (() -> Void)?
        var doubleTap: ((CGFloat) -> Void)?
        var hold: ((Bool) -> Void)?
        var pinch: ((CGFloat) -> Void)?
        private lazy var single = UITapGestureRecognizer(target: self, action: #selector(tapped))
        private lazy var double = UITapGestureRecognizer(target: self, action: #selector(doubleTapped(_:)))
        private lazy var long = UILongPressGestureRecognizer(target: self, action: #selector(held(_:)))
        private lazy var magnify = UIPinchGestureRecognizer(target: self, action: #selector(pinched(_:)))
        private var holding = false

        override init(frame: CGRect) {
            super.init(frame: frame)
            isAccessibilityElement = false
            double.numberOfTapsRequired = 2
            single.require(toFail: double)
            long.numberOfTouchesRequired = 1
            long.minimumPressDuration = 0.5
            long.allowableMovement = 18
            long.delegate = self
            magnify.delegate = self
            [single, double, long, magnify].forEach { addGestureRecognizer($0) }
        }

        required init?(coder: NSCoder) { nil }

        @objc private func tapped() { singleTap?() }
        @objc private func doubleTapped(_ gesture: UITapGestureRecognizer) {
            guard bounds.width > 0 else { return }
            doubleTap?(max(0, min(1, gesture.location(in: self).x / bounds.width)))
        }
        @objc private func held(_ gesture: UILongPressGestureRecognizer) {
            switch gesture.state {
            case .began:
                guard magnify.state != .began && magnify.state != .changed else { return }
                holding = true
                hold?(true)
            case .changed:
                if gesture.numberOfTouches != 1 { endHold() }
            case .ended, .cancelled, .failed:
                endHold()
            default: break
            }
        }
        @objc private func pinched(_ gesture: UIPinchGestureRecognizer) {
            if gesture.state == .began { endHold() }
            if gesture.state == .ended { pinch?(gesture.scale) }
        }
        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                               shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            // A second finger must be able to interrupt a held speed and start a pinch.
            (gestureRecognizer === long && other === magnify) || (gestureRecognizer === magnify && other === long)
        }
        func endHold(deferred: Bool = false) {
            guard holding else { return }
            holding = false
            if deferred {
                // Representable teardown/update can run while SwiftUI is updating its view graph.
                // Notify on the next main-actor turn instead of publishing state during that update.
                let callback = hold
                Task { @MainActor in callback?(false) }
            } else {
                hold?(false)
            }
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window == nil { endHold(deferred: true) }
        }
        func setGesturesEnabled(_ enabled: Bool) {
            guard isUserInteractionEnabled != enabled else { return }
            if !enabled { endHold(deferred: true) }
            isUserInteractionEnabled = enabled
            [single, double, long, magnify].forEach { $0.isEnabled = enabled }
        }
    }

    func makeUIView(context: Context) -> Surface { Surface(frame: .zero) }

    func updateUIView(_ view: Surface, context: Context) {
        view.singleTap = singleTap
        view.doubleTap = doubleTap
        view.hold = hold
        view.pinch = pinch
        view.setGesturesEnabled(enabled)
    }

    static func dismantleUIView(_ view: Surface, coordinator: ()) {
        view.endHold(deferred: true)
    }
}
