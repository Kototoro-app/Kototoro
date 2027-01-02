import AVFoundation
import CoreGraphics
import CoreVideo
import Foundation

/// A locally generated, silent video. Its first half is red and its second half blue, so we can check
/// actual rendered pixels as well as the decoder's returned timestamp. No external media or network.
@main
struct ScrubPreviewTests {
    @MainActor
    static func main() async throws {
        let fixture = URL(fileURLWithPath: CommandLine.arguments[1])
        try await makeFixture(at: fixture)
        let asset = AVURLAsset(url: fixture)
        let player = AVPlayer(playerItem: AVPlayerItem(asset: asset))
        let duration = try await asset.load(.duration).seconds
        precondition(duration >= 23.5)

        // A thumbnail cannot move a paused main player, even if it uses the same exact AVAsset instance.
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            player.seek(to: CMTime(seconds: 3, preferredTimescale: 600),
                        toleranceBefore: .zero, toleranceAfter: .zero) { _ in continuation.resume() }
        }
        let originalTime = player.currentTime().seconds
        let session = VideoScrubPreviewSession()

        session.preview(asset: player.currentItem?.asset, position: 4.2, duration: duration)
        let red = await ready(session)
        precondition((3.9...5.1).contains(red.actualTime))
        let redPixel = sample(red.image)
        precondition(redPixel[0] > 160 && redPixel[2] < 70)
        precondition(red.image.width <= 320 && red.image.height <= 180)

        // Two fast moves: only the newest bucket can display, not an in-flight red image.
        session.preview(asset: asset, position: 7, duration: duration)
        session.preview(asset: asset, position: 17.8, duration: duration)
        let blue = await ready(session)
        precondition((16.9...18.1).contains(blue.actualTime))
        let bluePixel = sample(blue.image)
        precondition(bluePixel[2] > 160 && bluePixel[0] < 70)
        precondition(abs(player.currentTime().seconds - originalTime) < 0.1 && player.rate == 0)

        // Releasing and cancelling clear the visual immediately, with no later stale result.
        session.end()
        precondition(session.frame == nil && !session.loading)
        session.preview(asset: asset, position: 10, duration: duration)
        session.end()
        try await Task.sleep(for: .milliseconds(400))
        precondition(session.frame == nil && !session.loading)

        // Same asset: cache hit is synchronous and bounded. A replacement asset starts a clean cache.
        session.preview(asset: asset, position: 4.7, duration: duration)
        precondition(session.frame != nil && !session.loading)
        for bucket in 0..<15 {
            session.preview(asset: asset, position: Double(bucket), duration: duration)
            _ = await ready(session)
        }
        precondition(session.cachedFrameCount == VideoScrubPreviewSession.cacheLimit)
        let replacement = AVURLAsset(url: fixture)
        session.preview(asset: replacement, position: 20, duration: duration)
        precondition(session.cachedFrameCount == 0 && session.frame == nil)
        _ = await ready(session)
        precondition(session.cachedFrameCount == 1)
        session.reset()
        session.preview(asset: nil, position: 1, duration: duration)
        precondition(session.cachedFrameCount == 0 && session.frame == nil && !session.loading)
        print("Scrub preview: real red/blue frames, bounded cache, cancellation, replacement, unchanged player passed")
    }

    @MainActor
    private static func ready(_ session: VideoScrubPreviewSession) async -> VideoScrubPreviewSession.Frame {
        for _ in 0..<90 {
            if let frame = session.frame { return frame }
            try? await Task.sleep(for: .milliseconds(25))
        }
        preconditionFailure("No decoded preview for locally generated H.264 fixture")
    }

    private static func sample(_ image: CGImage) -> [UInt8] {
        var pixel = [UInt8](repeating: 0, count: 4)
        pixel.withUnsafeMutableBytes { bytes in
            let context = CGContext(data: bytes.baseAddress, width: 1, height: 1, bitsPerComponent: 8,
                                    bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(),
                                    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
            context.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        }
        return pixel
    }

    private static func makeFixture(at url: URL) async throws {
        let width = 480, height = 270
        let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA),
            kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height
        ])
        precondition(writer.canAdd(input))
        writer.add(input)
        precondition(writer.startWriting())
        writer.startSession(atSourceTime: .zero)
        // Four frames per second gives a real frame inside each thumbnail's ±0.5s tolerance.
        for index in 0..<96 {
            var attempts = 0
            while !input.isReadyForMoreMediaData && attempts < 300 {
                try await Task.sleep(for: .milliseconds(10))
                attempts += 1
            }
            precondition(input.isReadyForMoreMediaData)
            var buffer: CVPixelBuffer?
            precondition(CVPixelBufferPoolCreatePixelBuffer(nil, adaptor.pixelBufferPool!, &buffer) == kCVReturnSuccess)
            let pixelBuffer = buffer!
            CVPixelBufferLockBaseAddress(pixelBuffer, [])
            let base = CVPixelBufferGetBaseAddress(pixelBuffer)!.assumingMemoryBound(to: UInt8.self)
            let stride = CVPixelBufferGetBytesPerRow(pixelBuffer)
            for y in 0..<height {
                for x in 0..<width {
                    let pixel = base.advanced(by: y * stride + x * 4)
                    pixel[0] = index < 48 ? 12 : 245
                    pixel[1] = 12
                    pixel[2] = index < 48 ? 245 : 12
                    pixel[3] = 255
                }
            }
            CVPixelBufferUnlockBaseAddress(pixelBuffer, [])
            precondition(adaptor.append(pixelBuffer, withPresentationTime: CMTime(value: Int64(index), timescale: 4)))
        }
        writer.endSession(atSourceTime: CMTime(seconds: 24, preferredTimescale: 600))
        input.markAsFinished()
        await writer.finishWriting()
        precondition(writer.status == .completed, writer.error?.localizedDescription ?? "Fixture writing failed")
    }
}
