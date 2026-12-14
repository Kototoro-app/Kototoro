import Foundation
import KototoroShared
import Network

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

private enum IosLanIncomingError: Error { case handshakeRejected }

@MainActor
enum IosLanPeerSync {
    /** The caller supplies an authenticated peer channel and the current enabled online catalog. */
    static func exchange(
        channel: LanProgressTlsChannel, library: IosLibrary,
        initiator: Bool, enabledOnlineSources: [String], sourcesForWorkImport: IosSources? = nil
    ) async throws -> IosLanProgressReport {
        try await withTaskCancellationHandler {
            defer { channel.cancel() }
            try Task.checkCancellation()
            do {
                try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                    channel.start { continuation.resume(with: $0) }
                }
            } catch {
                try Task.checkCancellation()
                if initiator { throw error }
                throw IosLanIncomingError.handshakeRejected
            }
            try Task.checkCancellation()
            return try await withCheckedThrowingContinuation { continuation in
                library.lanProgressSync.exchange(
                    pipe: IosLanProgressSocket(channel), initiator: initiator,
                    enabledOnlineSources: enabledOnlineSources, sourcesForWorkImport: sourcesForWorkImport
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

/** An already-paired peer, numeric on-link IPv4 only. Service discovery supplies only a routing hint, never trust. */
@MainActor
enum IosLanReconnect {
    static func connect(
        trust: IosLanPeerTrust, peer: String, address: String, port: UInt16,
        interface: NWInterface, library: IosLibrary, enabledOnlineSources: [String], sourcesForWorkImport: IosSources? = nil
    ) async throws -> IosLanProgressReport {
        guard let ip = IPv4Address(address), ip.rawValue.map(String.init).joined(separator: ".") == address,
              let endpointPort = NWEndpoint.Port(rawValue: port), endpointPort != .any,
              IosLanOnLink.permits(.ipv4(ip), on: interface) else { throw LanTlsError.nonLocalEndpoint }
        return try await trust.withDialedChannel(peer: peer, host: .ipv4(ip), port: endpointPort,
                                                 interface: interface) { channel in
            try await IosLanPeerSync.exchange(channel: channel, library: library, initiator: true,
                                             enabledOnlineSources: enabledOnlineSources, sourcesForWorkImport: sourcesForWorkImport)
        }
    }

    static func listen(
        trust: IosLanPeerTrust, peer: String, interface: NWInterface, library: IosLibrary,
        enabledOnlineSources: [String], sourcesForWorkImport: IosSources? = nil, advertiseSync: Bool = false, publish: @escaping @MainActor (String, UInt16) -> Void
    ) async throws -> IosLanProgressReport {
        guard case .ipv4(let ip)? = IosLanOnLink.localHost(on: interface) else { throw LanTlsError.nonLocalEndpoint }
        let address = ip.rawValue.map(String.init).joined(separator: ".")
        let (stream, reply) = AsyncThrowingStream<IosLanProgressReport, Error>.makeStream(bufferingPolicy: .bufferingOldest(1))
        let deadline = Task {
            do {
                try await Task.sleep(for: .seconds(90))
                reply.finish(throwing: LanTlsError.timedOut)
            } catch { /* scoped to this listener */ }
        }
        defer { deadline.cancel(); reply.finish() }
        return try await trust.withPairedListener(peer: peer, on: .ipv4(ip), interface: interface, advertiseSync: advertiseSync, onState: { state, port in
            switch state {
            case .ready:
                if let port, port != .any { publish(address, port.rawValue) }
                else { reply.finish(throwing: LanTlsError.closed) }
            case .failed(let error): reply.finish(throwing: error)
            case .cancelled: reply.finish(throwing: LanTlsError.closed)
            default: break // The OS may be waiting for Local Network permission.
            }
        }, process: { channel in
            do {
                let report = try await IosLanPeerSync.exchange(channel: channel, library: library, initiator: false,
                                                               enabledOnlineSources: enabledOnlineSources, sourcesForWorkImport: sourcesForWorkImport)
                reply.yield(report)
                reply.finish()
            } catch IosLanIncomingError.handshakeRejected {
                return false // Continue the existing wait, not a new deadline.
            } catch { reply.finish(throwing: error) }
            return true
        }, use: { _ in
            var iterator = stream.makeAsyncIterator()
            guard let result = try await iterator.next() else { throw LanTlsError.closed }
            return result
        })
    }
}
