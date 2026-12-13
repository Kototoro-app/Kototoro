import Foundation
import KototoroShared

/** Wraps only a channel built by the pinned TLS transport. No listener is started here. */
private final class IosLanProgressSocket: IosLanProgressPipe {
    private let channel: LanProgressTlsChannel

    init(_ channel: LanProgressTlsChannel) { self.channel = channel }

    func send(payload: Data?, reply: IosLanFrameReply) {
        channel.send(payload) { result in
            switch result {
            case .success: reply.completed(payload: nil)
            case .failure: reply.failed()
            }
        }
    }

    func receive(maxPayloadBytes: Int32, reply: IosLanFrameReply) {
        channel.receive(maxPayload: Int(maxPayloadBytes)) { result in
            switch result {
            case .success(let payload): reply.completed(payload: payload)
            case .failure: reply.failed()
            }
        }
    }

    func cancel() { channel.cancel() }
}

@MainActor
enum IosLanPeerSync {
    /** The caller supplies an authenticated peer channel and the current enabled online catalog. */
    static func exchange(
        channel: LanProgressTlsChannel, library: IosLibrary,
        initiator: Bool, enabledOnlineSources: [String]
    ) async throws -> IosLanProgressReport {
        try await withTaskCancellationHandler {
            defer { channel.cancel() }
            try Task.checkCancellation()
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                channel.start { continuation.resume(with: $0) }
            }
            try Task.checkCancellation()
            return try await withCheckedThrowingContinuation { continuation in
                library.lanProgressSync.exchange(
                    pipe: IosLanProgressSocket(channel), initiator: initiator,
                    enabledOnlineSources: enabledOnlineSources
                ) { report, error in
                    if let error { continuation.resume(throwing: error) }
                    else if let report { continuation.resume(returning: report) }
                    else { continuation.resume(throwing: LanTlsError.closed) }
                }
            }
        } onCancel: {
            channel.cancel()
        }
    }
}
