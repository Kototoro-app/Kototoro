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
        let presentationAllowed: @MainActor () -> Bool
        let refresh: @MainActor () -> Void
        let failed: @MainActor (Double?) -> Void
        let settled: @MainActor (Double) -> Void
        var hasPrerolled = false
        var outcome: VideoPausedSeekOutcome

        init(player: AVPlayer, item: AVPlayerItem, request: Int, target: Double, origin: Double?,
             presentationAllowed: @escaping @MainActor () -> Bool,
             refresh: @escaping @MainActor () -> Void, failed: @escaping @MainActor (Double?) -> Void,
             settled: @escaping @MainActor (Double) -> Void) {
            self.player = player
            self.item = item
            self.request = request
            self.presentationAllowed = presentationAllowed
            self.refresh = refresh
            self.failed = failed
            self.settled = settled
            outcome = VideoPausedSeekOutcome(target: target, origin: origin)
        }
    }

    func reset() {
        generation &+= 1
        stopRecovery(cancelPreroll: true)
        pending = nil
        unconfirmedHistoryPosition = nil
    }

    /// When playback is requested, stop paused preparation but let the original seek complete.
    /// If the native callback already arrived during recovery, wait for actual playback instead.
    func playbackWillResume() {
        // Once the user requests playback, do not keep the paused watchdog's pending marker indefinitely.
        // An outstanding native seek is not cancelled; its callback or observed playback can still confirm it.
        if recovery != nil { pending = nil }
        stopRecovery(cancelPreroll: true)
    }

    func playbackStarted() {
        playbackWillResume()
        if unconfirmedHistoryPosition != nil {
            // Real playback is authoritative; ignore an unresolved older paused callback from here on.
            generation &+= 1
            pending = nil
            unconfirmedHistoryPosition = nil
        }
    }

    /// Do not leave a paused seek pending forever when its inline recovery is deliberately cancelled
    /// (scene departure/PiP). Preserve the last confirmed history rather than the optimistic target.
    func cancelPausedRecoveryForPresentation() {
        guard let attempt = recovery else { return }
        if let player = attempt.player, player.timeControlStatus == .playing || player.rate != 0 {
            playbackStarted()
            return
        }
        finish(attempt, resolution: attempt.outcome.cancel(), presentationCancellation: true)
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

    private static func isOrdinaryLocalFile(_ item: AVPlayerItem) -> Bool {
        guard let asset = item.asset as? AVURLAsset, asset.url.isFileURL else { return false }
        // Offline HLS/DASH manifests may also be file URLs; never add preroll for playlists.
        return !["m3u", "m3u8", "mpd"].contains(asset.url.pathExtension.lowercased())
    }

    func seek(player: AVPlayer, to target: Double,
              presentationAllowsRecovery: @escaping @MainActor () -> Bool = { true },
              refreshPausedLayer: @escaping @MainActor () -> Void = {},
              recoveryFailed: @escaping @MainActor (Double?) -> Void = { _ in },
              settled: @escaping @MainActor (Double) -> Void) {
        guard target.isFinite, target >= 0 else { return }
        let original = unconfirmedHistoryPosition ?? player.currentTime().seconds
        generation &+= 1
        let request = generation
        stopRecovery(cancelPreroll: true)
        pending = target
        let item = player.currentItem

        // The iOS paused file decoder can accept a time but stall without presenting a new frame when the
        // next keyframe is outside the seek window. Ordinary/playing/remote seeks never add preparation.
        if let item, original.isFinite, original >= 0, Self.isOrdinaryLocalFile(item), presentationAllowsRecovery(),
           player.status == .readyToPlay, player.timeControlStatus == .paused, player.rate == 0,
           !player.isExternalPlaybackActive {
            unconfirmedHistoryPosition = original
            let attempt = PausedRecovery(player: player, item: item, request: request, target: target,
                                         origin: unconfirmedHistoryPosition,
                                         presentationAllowed: presentationAllowsRecovery,
                                         refresh: refreshPausedLayer, failed: recoveryFailed, settled: settled)
            recovery = attempt
            recoveryTimer = Task { [weak self, weak attempt] in
                do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
                guard let self, let attempt else { return }
                self.preroll(attempt)
            }
        } else {
            unconfirmedHistoryPosition = nil
        }

        let tolerance = CMTime(seconds: 0.25, preferredTimescale: 600)
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600),
                    toleranceBefore: tolerance, toleranceAfter: tolerance) { [weak self, weak player, weak item] finished in
            Task { @MainActor in
                guard let self, let player, self.generation == request,
                      item != nil, player.currentItem === item else { return }
                let actual = player.currentTime().seconds

                if let attempt = self.recovery, attempt.hasPrerolled {
                    // Do not settle/clear history merely because seek reported success while recovery is active.
                    let decision = attempt.outcome.nativeFinished(success: finished, actual: actual, playerTime: actual)
                    self.finish(attempt, resolution: decision)
                    return
                }

                // Fast/native path remains unchanged: no recovery was started.
                self.pending = nil
                self.stopRecovery(cancelPreroll: true)
                if finished, actual.isFinite {
                    self.unconfirmedHistoryPosition = nil
                    settled(actual)
                } else if self.unconfirmedHistoryPosition != nil, player.timeControlStatus == .paused {
                    recoveryFailed(self.unconfirmedHistoryPosition)
                } else {
                    if player.timeControlStatus == .playing { self.unconfirmedHistoryPosition = nil }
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
              !player.isExternalPlaybackActive, attempt.presentationAllowed() else { return false }
        return true
    }

    private func preroll(_ attempt: PausedRecovery) {
        guard isCurrentPaused(attempt), pending != nil, let player = attempt.player else {
            if recovery === attempt { cancelPausedRecoveryForPresentation() }
            return
        }
        attempt.hasPrerolled = true
        // AVPlayer.preroll prepares decoding at nonzero potential playback speed while the *actual* rate
        // remains zero. No play/pause tricks, audio changes, repeated seeks or replacement AVPlayerItem.
        player.preroll(atRate: 1) { [weak self, weak attempt] success in
            Task { @MainActor in
                guard let self, let attempt, self.recovery === attempt,
                      let player = attempt.player else { return }
                let decision = attempt.outcome.prerollFinished(success: success, playerTime: player.currentTime().seconds)
                self.finish(attempt, resolution: decision)
            }
        }
        recoveryTimer = Task { [weak self, weak attempt] in
            do { try await Task.sleep(for: .seconds(2)) } catch { return }
            guard let self, let attempt, self.recovery === attempt else { return }
            self.finish(attempt, resolution: attempt.outcome.fail())
        }
    }

    private func finish(_ attempt: PausedRecovery, resolution: VideoPausedSeekOutcome.Resolution,
                        presentationCancellation: Bool = false) {
        guard recovery === attempt, generation == attempt.request else { return }
        // A user/system play intent can race either callback; normal playback must not be cancelled.
        if !presentationCancellation, let player = attempt.player,
           player.timeControlStatus != .paused || player.rate != 0 {
            if player.timeControlStatus == .playing { playbackStarted() } else { playbackWillResume() }
            return
        }
        let effective = isCurrentPaused(attempt) ? resolution : .cancelled(attempt.outcome.origin)
        switch effective {
        case .waiting, .ignored:
            return
        case let .recovered(actual):
            // Both callbacks and target checks passed; only now accept the new confirmed position.
            pending = nil
            unconfirmedHistoryPosition = nil
            stopRecovery(cancelPreroll: false)
            attempt.settled(actual)
            if generation == attempt.request { attempt.refresh() }
        case let .failed(origin), let .cancelled(origin):
            // Reject the optimistic seek and stale subsequent callbacks, including after a presentation change.
            generation &+= 1
            pending = nil
            unconfirmedHistoryPosition = origin
            stopRecovery(cancelPreroll: true)
            if attempt.outcome.nativeTime == nil { attempt.item?.cancelPendingSeeks() }
            attempt.failed(origin)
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
