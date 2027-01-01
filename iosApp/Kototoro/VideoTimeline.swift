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
struct VideoTimelineSlider: UIViewRepresentable {
    let position: Double
    let duration: Double
    let onPreview: (Double?) -> Void
    let onCommit: (Double) -> Void

    final class Control: UISlider {
        var preview: ((Double?) -> Void)?
        var commit: ((Double) -> Void)?
        private(set) var touching = false
        var updatingFromClock = false

        override func beginTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
            touching = true
            let accepted = super.beginTracking(touch, with: event)
            if accepted { preview?(Double(value)) } else { touching = false }
            return accepted
        }
        override func continueTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
            let result = super.continueTracking(touch, with: event)
            if result { preview?(Double(value)) }
            return result
        }
        override func endTracking(_ touch: UITouch?, with event: UIEvent?) {
            super.endTracking(touch, with: event)
            touching = false
            preview?(nil)
        }
        override func cancelTracking(with event: UIEvent?) {
            super.cancelTracking(with: event)
            touching = false
            preview?(nil)
        }
        @objc func changed() {
            // Non-continuous UISlider emits one valueChanged on release, and one per
            // accessibility/keyboard step. Do not also commit from endTracking.
            if !updatingFromClock { commit?(Double(value)) }
        }
    }

    func makeUIView(context: Context) -> Control {
        let slider = Control()
        slider.tintColor = .white
        slider.isContinuous = false
        slider.addTarget(slider, action: #selector(Control.changed), for: .valueChanged)
        slider.accessibilityIdentifier = "player.scrubber"
        slider.accessibilityLabel = String(localized: "播放进度")
        slider.setContentHuggingPriority(.defaultLow, for: .horizontal)
        slider.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return slider
    }

    func updateUIView(_ slider: Control, context: Context) {
        slider.preview = onPreview
        slider.commit = onCommit
        guard !slider.touching else { return }
        slider.updatingFromClock = true
        defer { slider.updatingFromClock = false }
        slider.isEnabled = duration.isFinite && duration > 0
        slider.maximumValue = Float(slider.isEnabled ? duration : 1)
        slider.value = Float(position.isFinite ? position : 0)
    }
}
