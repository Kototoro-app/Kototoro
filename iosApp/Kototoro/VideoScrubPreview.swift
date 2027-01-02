import AVFoundation
import CoreGraphics
import Observation

/// Ephemeral previews of the asset already used by the player. Never changes AVPlayer's position,
/// rate or item, never reconstructs a media URL, and never stores frames on disk.
@MainActor
@Observable
final class VideoScrubPreviewSession {
    struct Frame {
        let image: CGImage
        let actualTime: Double
    }

    private struct Target: Equatable {
        let bucket: Int
        let seconds: Double
    }

    private(set) var frame: Frame?
    private(set) var loading = false
    static let cacheLimit = 12
    static let maximumSize = CGSize(width: 320, height: 180)

    @ObservationIgnored private var asset: AVAsset?
    @ObservationIgnored private var generator: AVAssetImageGenerator?
    @ObservationIgnored private var checkedProtection = false
    @ObservationIgnored private var protectedContent = false
    @ObservationIgnored private var cache: [Int: Frame] = [:]
    @ObservationIgnored private var cacheOrder: [Int] = []
    @ObservationIgnored private var target: Target?
    @ObservationIgnored private var worker: Task<Void, Never>?
    @ObservationIgnored private var deadline: Task<Void, Never>?
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var failures = 0
    @ObservationIgnored private var unavailable = false

    var cachedFrameCount: Int { cache.count }

    func preview(asset: AVAsset?, position: Double, duration: Double) {
        if asset !== self.asset {
            reset()
            self.asset = asset
        }
        guard let asset, !protectedContent,
              position.isFinite, duration.isFinite, duration > 0,
              duration < Double(Int.max / 2) else { return }
        // One frame per second, centred within that bucket; avoid requesting exactly the end of an asset.
        let safePosition = max(0, min(position, max(0, duration - 0.05)))
        let bucket = Int(safePosition.rounded(.down))
        let next = Target(bucket: bucket, seconds: min(Double(bucket) + 0.5, max(0, duration - 0.05)))
        guard target != next else { return }
        target = next
        if let cached = cache[bucket] {
            touchCache(bucket)
            frame = cached
            loading = false
            return
        }
        // Never show an unrelated stale image at a new target, even while decoding a slow remote asset.
        frame = nil
        guard !unavailable else { loading = false; return }
        loading = true
        guard worker == nil else { return }
        let run = generation
        worker = Task { [weak self] in
            await self?.generate(asset: asset, generation: run)
        }
    }

    /// Cancels touch-preview work immediately on release or cancellation. A new drag on the same item can reuse
    /// a bounded in-memory cache; stale callbacks cannot populate a later drag or a different stream.
    func end() {
        stopRequests()
        target = nil
        frame = nil
        loading = false
        unavailable = false
        failures = 0
    }

    func reset() {
        end()
        asset = nil
        checkedProtection = false
        protectedContent = false
        cache.removeAll()
        cacheOrder.removeAll()
    }

    private func stopRequests() {
        generation &+= 1
        deadline?.cancel()
        deadline = nil
        worker?.cancel()
        worker = nil
        generator?.cancelAllCGImageGeneration()
        generator = nil
    }

    private func touchCache(_ bucket: Int) {
        cacheOrder.removeAll { $0 == bucket }
        cacheOrder.append(bucket)
    }

    private func store(_ frame: Frame, bucket: Int) {
        cache[bucket] = frame
        touchCache(bucket)
        if cacheOrder.count > Self.cacheLimit {
            cache.removeValue(forKey: cacheOrder.removeFirst())
        }
    }

    private func generate(asset: AVAsset, generation run: Int) async {
        defer {
            if generation == run {
                worker = nil
                deadline?.cancel()
                deadline = nil
            }
        }
        while !Task.isCancelled && generation == run {
            // Coalesce moves; one active decode at a time, request the newest bucket rather than queueing touches.
            do { try await Task.sleep(for: .milliseconds(140)) } catch { return }
            guard generation == run, let current = target else { return }
            if let cached = cache[current.bucket] {
                frame = cached
                loading = false
                return
            }

            // A slow or unsupported stream must not leave a perpetual spinner or a queue of network reads.
            deadline = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(1.8)) } catch { return }
                guard let self, self.generation == run else { return }
                self.unavailable = true
                self.loading = false
                self.stopRequests()
            }

            do {
                if !checkedProtection {
                    let protected = try await asset.load(.hasProtectedContent)
                    guard generation == run, !Task.isCancelled else { return }
                    checkedProtection = true
                    protectedContent = protected
                    if protected {
                        loading = false
                        return
                    }
                }
                let decoder: AVAssetImageGenerator
                if let generator {
                    decoder = generator
                } else {
                    decoder = AVAssetImageGenerator(asset: asset)
                    decoder.appliesPreferredTrackTransform = true
                    decoder.maximumSize = Self.maximumSize
                    // Keyframe previews are sufficient, but do not label a frame far from the selected time.
                    decoder.requestedTimeToleranceBefore = CMTime(seconds: 0.5, preferredTimescale: 600)
                    decoder.requestedTimeToleranceAfter = CMTime(seconds: 0.5, preferredTimescale: 600)
                    generator = decoder
                }
                let result = try await decoder.image(at: CMTime(seconds: current.seconds, preferredTimescale: 600))
                guard generation == run, !Task.isCancelled else { return }
                let actual = result.actualTime.seconds
                if actual.isFinite, abs(actual - current.seconds) <= 0.6 {
                    let decoded = Frame(image: result.image, actualTime: actual)
                    store(decoded, bucket: current.bucket)
                    if target == current { frame = decoded }
                    failures = 0
                } else {
                    failures += 1
                }
            } catch {
                guard generation == run, !Task.isCancelled else { return }
                failures += 1
            }
            deadline?.cancel()
            deadline = nil
            if failures >= 2 {
                unavailable = true
                loading = false
                return
            }
            if target == current {
                loading = false
                return
            }
            // A later target may have arrived while the decode was active. Keep only its newest request.
        }
    }
}
