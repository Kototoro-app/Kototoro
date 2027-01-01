import AVFoundation
import SwiftUI
import UIKit

/// The clock is optimistic during a seek; the decoder is authoritative once it settles.
/// A superseded completion cannot undo a newer user action or affect a replacement player.
@MainActor
final class VideoSeekSession {
    private(set) var pending: Double?
    private var generation = 0

    func reset() {
        generation &+= 1
        pending = nil
    }

    func seek(player: AVPlayer, to target: Double, settled: @escaping @MainActor (Double) -> Void) {
        guard target.isFinite, target >= 0 else { return }
        generation &+= 1
        let request = generation
        pending = target
        // Small keyframe tolerance avoids forcing frame-accurate decoding of remote video on release.
        let tolerance = CMTime(seconds: 0.25, preferredTimescale: 600)
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600),
                    toleranceBefore: tolerance, toleranceAfter: tolerance) { [weak self, weak player] _ in
            Task { @MainActor in
                guard let self, let player, self.generation == request else { return }
                self.pending = nil
                let actual = player.currentTime().seconds
                if actual.isFinite { settled(actual) }
            }
        }
    }
}

/// Use a native slider's final thumb value, rather than ordering two independent SwiftUI callbacks.
/// Periodic playback samples never write into the native tracking region.
struct VideoTimelinePoint {
    let seconds: Double
    /// Actual native thumb centre as a fraction of the slider's visible width.
    let anchor: CGFloat
}

struct VideoTimelineSlider: UIViewRepresentable {
    let position: Double
    let duration: Double
    var enabled = true
    let onPreview: (VideoTimelinePoint?) -> Void
    let onCommit: (Double) -> Void

    final class Control: UISlider {
        var preview: ((VideoTimelinePoint?) -> Void)?
        var commit: ((Double) -> Void)?
        private(set) var touching = false
        var updatingFromClock = false

        // UISlider's thumb-only recognizers can discard a drag that starts elsewhere on the track.
        // Keep the native appearance and adjustable accessibility element; route direct touches to
        // exactly one view with a defined begin/move/end sequence over the entire 44 pt row.
        private func takePosition(_ touch: UITouch) {
            let track = trackRect(forBounds: bounds)
            let first = thumbRect(forBounds: bounds, trackRect: track, value: minimumValue).midX
            let last = thumbRect(forBounds: bounds, trackRect: track, value: maximumValue).midX
            guard last != first else { return }
            let fraction = min(1, max(0, (touch.location(in: self).x - first) / (last - first)))
            value = minimumValue + Float(fraction) * (maximumValue - minimumValue)
        }
        private func publishPreview() {
            guard bounds.width > 0 else { return }
            let thumb = thumbRect(forBounds: bounds, trackRect: trackRect(forBounds: bounds), value: value)
            preview?(VideoTimelinePoint(seconds: Double(value), anchor: min(1, max(0, thumb.midX / bounds.width))))
        }
        final class TimelineTouches: UIView {
            weak var slider: Control?
            private weak var tracked: UITouch?
            override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard tracked == nil, let touch = touches.first, let slider, slider.isEnabled else { return }
                tracked = touch
                slider.touching = true
                slider.isHighlighted = true
                slider.takePosition(touch)
                slider.publishPreview()
            }
            override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard let touch = tracked, touches.contains(touch), let slider else { return }
                slider.takePosition(touch)
                slider.publishPreview()
            }
            override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard let touch = tracked, touches.contains(touch), let slider else { return }
                slider.takePosition(touch)
                let target = Double(slider.value)
                tracked = nil
                slider.touching = false
                slider.isHighlighted = false
                slider.commit?(target)
                slider.preview?(nil)
            }
            func cancelTouch() {
                tracked = nil
                slider?.touching = false
                slider?.isHighlighted = false
            }
            override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard let touch = tracked, touches.contains(touch), let slider else { return }
                cancelTouch()
                slider.preview?(nil)
            }
        }
        @objc func changed() {
            // Touch tracking above does not ask UISlider to dispatch valueChanged.
            // Keep native accessibility/keyboard adjustments on the same seek path.
            if isEnabled && !touching && !updatingFromClock { commit?(Double(value)) }
        }
    }

    final class Host: UIView {
        let slider = Control()
        let input = Control.TimelineTouches()
        override init(frame: CGRect) {
            super.init(frame: frame)
            addSubview(slider)
            // Siblings: UISlider's own recognizers cannot cancel a touch on the input surface.
            input.slider = slider
            input.isAccessibilityElement = false
            input.accessibilityElementsHidden = true
            addSubview(input)
            isAccessibilityElement = false
            accessibilityElements = [slider]
        }
        required init?(coder: NSCoder) { nil }
        override var intrinsicContentSize: CGSize { CGSize(width: UIView.noIntrinsicMetric, height: 44) }
        override func layoutSubviews() {
            super.layoutSubviews()
            slider.frame = bounds
            input.frame = bounds
        }
    }

    func makeUIView(context: Context) -> Host {
        let host = Host(frame: .zero)
        let slider = host.slider
        slider.isAccessibilityElement = true
        slider.tintColor = .white
        slider.isContinuous = false
        slider.addTarget(slider, action: #selector(Control.changed), for: .valueChanged)
        slider.accessibilityIdentifier = "player.scrubber"
        slider.accessibilityLabel = String(localized: "播放进度")
        slider.setContentHuggingPriority(.defaultLow, for: .horizontal)
        slider.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return host
    }

    func updateUIView(_ host: Host, context: Context) {
        let slider = host.slider
        slider.preview = onPreview
        slider.commit = onCommit
        if !enabled || !duration.isFinite || duration <= 0 { host.input.cancelTouch() }
        guard !slider.touching else { return }
        slider.updatingFromClock = true
        defer { slider.updatingFromClock = false }
        slider.isEnabled = enabled && duration.isFinite && duration > 0
        host.input.isUserInteractionEnabled = slider.isEnabled
        slider.maximumValue = Float(slider.isEnabled ? duration : 1)
        slider.value = Float(position.isFinite ? position : 0)
    }
}
