import AVFoundation
import SwiftUI
import UIKit

/// The clock is optimistic during a seek; the decoder is authoritative once it settles.
/// A superseded completion cannot undo a newer user action or affect a replacement player.
@MainActor
final class VideoSeekSession {
    private(set) var pending: Double?
    /// A paused local seek can report its requested time before the decoder has actually settled.
    /// Retain the previous confirmed position for history until completion or resumed playback.
    private(set) var unconfirmedHistoryPosition: Double?
    private var generation = 0
    private var recoveryTimer: Task<Void, Never>?
    private var recovery: PausedRecovery?

    @MainActor
    private final class PausedRecovery {
        weak var player: AVPlayer?
        weak var item: AVPlayerItem?
        let request: Int
        let target: Double
        let refresh: @MainActor () -> Void
        let failed: @MainActor (Double?) -> Void
        var hasPrerolled = false
        var prerollSucceeded = false
        var nativeTime: Double?

        init(player: AVPlayer, item: AVPlayerItem, request: Int, target: Double,
             refresh: @escaping @MainActor () -> Void, failed: @escaping @MainActor (Double?) -> Void) {
            self.player = player
            self.item = item
            self.request = request
            self.target = target
            self.refresh = refresh
            self.failed = failed
        }
    }

    func reset() {
        generation &+= 1
        cancelPausedRecovery()
        pending = nil
        unconfirmedHistoryPosition = nil
    }

    /// User/system playback or a presentation change takes priority over delayed paused work.
    /// Do not cancel the actual seek here: playback may finish it normally.
    func cancelPausedRecovery() {
        stopRecovery(cancelPreroll: true)
    }

    func playbackStarted() {
        cancelPausedRecovery()
        if pending == nil { unconfirmedHistoryPosition = nil }
    }

    private func stopRecovery(cancelPreroll: Bool) {
        recoveryTimer?.cancel()
        recoveryTimer = nil
        let previous = recovery
        recovery = nil
        if cancelPreroll, let previous, previous.hasPrerolled {
            previous.player?.cancelPendingPrerolls()
        }
    }

    func seek(player: AVPlayer, to target: Double,
              refreshPausedLayer: @escaping @MainActor () -> Void = {},
              recoveryFailed: @escaping @MainActor (Double?) -> Void = { _ in },
              settled: @escaping @MainActor (Double) -> Void) {
        guard target.isFinite, target >= 0 else { return }
        let original = unconfirmedHistoryPosition ?? player.currentTime().seconds
        generation &+= 1
        let request = generation
        cancelPausedRecovery()
        pending = target
        let item = player.currentItem

        // The iOS paused file decoder can accept a time but stall without presenting a new frame when the
        // next keyframe is outside the seek window. Do not introduce extra preparation for network/HLS,
        // external playback, or normal seeks that settle before the watchdog.
        if let item, let asset = item.asset as? AVURLAsset, asset.url.isFileURL,
           player.status == .readyToPlay, player.timeControlStatus == .paused, player.rate == 0, !player.isExternalPlaybackActive {
            unconfirmedHistoryPosition = original.isFinite && original >= 0 ? original : nil
            let attempt = PausedRecovery(player: player, item: item, request: request, target: target,
                                         refresh: refreshPausedLayer, failed: recoveryFailed)
            recovery = attempt
            recoveryTimer = Task { [weak self, weak attempt] in
                do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
                guard let self, let attempt else { return }
                self.preroll(attempt)
            }
        } else {
            unconfirmedHistoryPosition = nil
        }

        // Preserve the established tolerance for ordinary local and remote seeks.
        let tolerance = CMTime(seconds: 0.25, preferredTimescale: 600)
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600),
                    toleranceBefore: tolerance, toleranceAfter: tolerance) { [weak self, weak player, weak item] finished in
            Task { @MainActor in
                guard let self, let player, self.generation == request,
                      item != nil, player.currentItem === item else { return }
                let actual = player.currentTime().seconds
                self.pending = nil

                if finished, actual.isFinite {
                    self.unconfirmedHistoryPosition = nil
                    settled(actual)
                    if let attempt = self.recovery, attempt.hasPrerolled {
                        attempt.nativeTime = actual
                        self.refreshIfRecovered(attempt)
                    } else {
                        self.stopRecovery(cancelPreroll: false)
                    }
                } else if self.unconfirmedHistoryPosition != nil, player.timeControlStatus == .paused {
                    // A cancelled seek's optimistic currentTime is not proof that a frame was delivered.
                    self.cancelPausedRecovery()
                    recoveryFailed(self.unconfirmedHistoryPosition)
                } else {
                    self.cancelPausedRecovery()
                    if player.timeControlStatus == .playing { self.unconfirmedHistoryPosition = nil }
                    // Preserve existing behavior for non-local or active playback interruption.
                    if actual.isFinite { settled(actual) }
                }
            }
        }
    }

    private func isCurrentPaused(_ attempt: PausedRecovery) -> Bool {
        guard recovery === attempt, generation == attempt.request,
              let player = attempt.player, let item = attempt.item,
              player.currentItem === item, player.status == .readyToPlay,
              player.timeControlStatus == .paused, player.rate == 0,
              !player.isExternalPlaybackActive else { return false }
        return true
    }

    private func preroll(_ attempt: PausedRecovery) {
        guard isCurrentPaused(attempt), pending != nil, let player = attempt.player else {
            if recovery === attempt { cancelPausedRecovery() }
            return
        }
        attempt.hasPrerolled = true
        // AVPlayer.preroll prepares decoding at nonzero potential playback speed while the *actual* rate
        // remains zero. No play/pause tricks, audio changes, repeated seeks or replacement AVPlayerItem.
        player.preroll(atRate: 1) { [weak self, weak attempt] success in
            Task { @MainActor in
                guard let self, let attempt else { return }
                guard self.isCurrentPaused(attempt) else {
                    if self.recovery === attempt { self.cancelPausedRecovery() }
                    return
                }
                if success {
                    attempt.prerollSucceeded = true
                    self.refreshIfRecovered(attempt)
                } else {
                    self.failRecovery(attempt)
                }
            }
        }
        recoveryTimer = Task { [weak self, weak attempt] in
            do { try await Task.sleep(for: .seconds(2)) } catch { return }
            guard let self, let attempt else { return }
            guard self.isCurrentPaused(attempt) else {
                if self.recovery === attempt { self.cancelPausedRecovery() }
                return
            }
            self.failRecovery(attempt)
        }
    }

    private func refreshIfRecovered(_ attempt: PausedRecovery) {
        guard isCurrentPaused(attempt), attempt.prerollSucceeded,
              let nativeTime = attempt.nativeTime, let player = attempt.player else { return }
        let actual = player.currentTime().seconds
        // Require both true native callbacks and a position within the original small seek window.
        guard actual.isFinite, abs(actual - nativeTime) <= 0.1,
              abs(nativeTime - attempt.target) <= 0.35 else {
            failRecovery(attempt)
            return
        }
        stopRecovery(cancelPreroll: false)
        attempt.refresh()
    }

    private func failRecovery(_ attempt: PausedRecovery) {
        guard isCurrentPaused(attempt) else { return }
        let unresolved = pending != nil
        let origin = unconfirmedHistoryPosition
        generation &+= 1
        pending = nil
        cancelPausedRecovery()
        if unresolved { attempt.item?.cancelPendingSeeks() }
        attempt.failed(origin)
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
        final class TimelineTouches: UIView {
            weak var slider: Control?
            private weak var tracked: UITouch?
            override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard tracked == nil, let touch = touches.first, let slider else { return }
                tracked = touch
                slider.touching = true
                slider.isHighlighted = true
                slider.takePosition(touch)
                slider.preview?(Double(slider.value))
            }
            override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard let touch = tracked, touches.contains(touch), let slider else { return }
                slider.takePosition(touch)
                slider.preview?(Double(slider.value))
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
            override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
                guard let touch = tracked, touches.contains(touch), let slider else { return }
                tracked = nil
                slider.touching = false
                slider.isHighlighted = false
                slider.preview?(nil)
            }
        }
        @objc func changed() {
            // Touch tracking above does not ask UISlider to dispatch valueChanged.
            // Keep native accessibility/keyboard adjustments on the same seek path.
            if !touching && !updatingFromClock { commit?(Double(value)) }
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
        guard !slider.touching else { return }
        slider.updatingFromClock = true
        defer { slider.updatingFromClock = false }
        slider.isEnabled = duration.isFinite && duration > 0
        host.input.isUserInteractionEnabled = slider.isEnabled
        slider.maximumValue = Float(slider.isEnabled ? duration : 1)
        slider.value = Float(position.isFinite ? position : 0)
    }
}
