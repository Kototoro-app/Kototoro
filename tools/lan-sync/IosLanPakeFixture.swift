import Darwin
import Foundation
import Network

private enum FixtureError: Error { case invocation, framing }
private let portQueue = DispatchQueue(label: "org.kototoro.pake.fixture")
private let stdin = FileHandle.standardInput
private let stdout = FileHandle.standardOutput

private func read(_ count: Int) throws -> Data {
    var data = Data()
    while data.count < count {
        guard let part = try stdin.read(upToCount: count - data.count), !part.isEmpty else { throw FixtureError.framing }
        data.append(part)
    }
    return data
}

private func pump(_ pair: IosNativeLanPairing) async throws {
    while let operation = try stdin.read(upToCount: 1)?.first {
        let type = Int32(try read(1)[0])
        if operation == 83 {
            let size = try read(2).reduce(0) { ($0 << 8) | Int($1) }
            guard (1...1024).contains(size) else { throw FixtureError.framing }
            try await pair.send(type: type, bytes: read(size))
            stdout.write(Data([89]))
        } else if operation == 82 {
            let payload = try await pair.receive(type: type, maxLength: type == 2 ? 1 : 1024)
            stdout.write(Data([UInt8(payload.count >> 8), UInt8(truncatingIfNeeded: payload.count)]) + payload)
        } else { throw FixtureError.framing }
    }
}

private final class OneShot: @unchecked Sendable {
    private let lock = NSLock()
    private var used = false
    func claim() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if used { return false }
        used = true
        return true
    }
}

private func listen() async throws -> IosNativeLanPairing {
    var listener: NWListener?
    defer { listener?.cancel() }
    return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<IosNativeLanPairing, Error>) in
        do {
            let once = OneShot()
            let bound = try IosNativeLanPairing.loopbackListener { channel in
                guard once.claim() else { channel.cancel(); return }
                continuation.resume(returning: channel)
            }
            listener = bound
            bound.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if let port = bound.port { stdout.write(Data("PORT \(port.rawValue)\n".utf8)) }
                case .failed(let error):
                    if once.claim() { continuation.resume(throwing: error) }
                default: break
                }
            }
            bound.start(queue: portQueue)
        } catch { continuation.resume(throwing: error) }
    }
}

@main
struct IosLanPakeFixture {
    static func main() async {
        let watchdog = Task.detached {
            try? await Task.sleep(nanoseconds: 25_000_000_000)
            if !Task.isCancelled { exit(2) }
        }
        defer { watchdog.cancel() }
        do {
            let args = CommandLine.arguments
            let initiator = args.count == 3 && args[1] == "initiator"
            let pair: IosNativeLanPairing
            if initiator, let port = NWEndpoint.Port(args[2]) {
                pair = IosNativeLanPairing.loopbackDial(port: port)
            } else if args.count == 2 && args[1] == "responder" {
                pair = try await listen()
            } else { throw FixtureError.invocation }
            defer { pair.cancel() }
            let size = Int(try read(1)[0])
            guard (1...127).contains(size),
                  let input = String(data: try read(size), encoding: .ascii) else { throw FixtureError.framing }
            let parts = input.split(separator: ":", omittingEmptySubsequences: false)
            guard parts.count == 4, parts[0] == "kototoro-lan/pair/v1",
                  parts[2] == "CODE" || parts[2] == "QR" else { throw FixtureError.framing }
            try await pair.authenticate(initiator: initiator, discoveryID: String(parts[1]),
                method: parts[2] == "CODE" ? 1 : 2, secret: Data(parts[3].utf8))
            stdout.write(Data("AUTH\n".utf8))
            try await pump(pair)
        } catch { exit(1) }
    }
}
