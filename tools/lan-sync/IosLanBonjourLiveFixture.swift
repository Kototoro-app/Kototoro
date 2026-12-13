import Darwin
import Foundation
import Network

private let queue = DispatchQueue(label: "ios.bonjour.fixture")

private func localV4(interface: NWInterface) -> NWEndpoint.Host? {
    var ptr: UnsafeMutablePointer<ifaddrs>?
    guard getifaddrs(&ptr) == 0 else { return nil }
    defer { freeifaddrs(ptr) }
    var entry = ptr
    while let current = entry {
        let v = current.pointee
        if let address = v.ifa_addr, address.pointee.sa_family == UInt8(AF_INET),
           String(cString: v.ifa_name) == interface.name {
            var bytes = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(address, socklen_t(address.pointee.sa_len), &bytes, socklen_t(bytes.count),
                           nil, 0, NI_NUMERICHOST) == 0 {
                let text = String(cString: bytes)
                if let ip = IPv4Address(text), !ip.isLoopback { return .ipv4(ip) }
            }
        }
        entry = v.ifa_next
    }
    return nil
}

@main
struct BonjourFixture {
    static func main() async throws {
        try testEndpointPolicy()
        let monitor = NWPathMonitor()
        let began = DispatchSemaphore(value: 0)
        let parameters = FixtureState<(NWInterface, NWEndpoint.Host)>()
        monitor.pathUpdateHandler = { path in
            if let selected = path.availableInterfaces.first(where: { $0.type == .wifi || $0.type == .wiredEthernet }),
               let host = localV4(interface: selected) {
                parameters.value = (selected, host)
            }
            began.signal()
        }
        monitor.start(queue: queue)
        let beganInTime = wait(began, seconds: 4)
        let selected = queue.sync {
            monitor.pathUpdateHandler = nil
            monitor.cancel()
            return parameters.value
        }
        guard beganInTime, let (interface, host) = selected else {
            print("SKIP no Wi-Fi or Ethernet IPv4 on this simulator")
            exit(3)
        }

        let id = UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "")
        let found = DispatchSemaphore(value: 0)
        let result = FixtureState<IosLanNearbyInvite>()
        let listener = try IosLanBonjourDiscovery.advertisedListener(invitationId: id, host: host, interface: interface) { $0.cancel() }
        let browser = try IosLanBonjourDiscovery.browser(interface: interface, found: { list in
            if let invite = list.first(where: { $0.id == id }) {
                result.value = invite
                found.signal()
            }
        }, state: { state in print("browser \(state)") })
        defer { listener.cancel(); browser.cancel() }
        listener.stateUpdateHandler = { state in print("listener \(state)") }
        listener.serviceRegistrationUpdateHandler = { event in print("registration \(event)") }
        listener.start(queue: queue)
        browser.start(queue: queue)
        guard wait(found, seconds: 8) else {
            print("FAIL no scoped advertisement was found")
            exit(2)
        }
        print("PASS live scoped Bonjour discovery")
        guard let invite = queue.sync(execute: { result.value }) else { throw FixtureError.missingInvite }
        do {
            _ = try await IosLanBonjourDiscovery.resolve(invite)
            throw FixtureError.acceptedSelf
        } catch IosNativePakeError.nonLocalEndpoint {
            print("PASS DNS-SD selected service resolved on the scoped interface and rejected the local device")
        }
        let stale = IosLanNearbyInvite(id: String(id.prefix(12)) + String(repeating: id.last == "0" ? "1" : "0", count: 20),
                                       endpoint: invite.endpoint, interface: interface)
        do {
            _ = try await IosLanBonjourDiscovery.resolve(stale)
            throw FixtureError.acceptedStale
        } catch IosNativePakeError.rejected {
            print("PASS resolved TXT must match the selected invitation")
        }
        let cancelled = Task { try await IosLanBonjourDiscovery.resolve(invite) }
        cancelled.cancel()
        do {
            _ = try await cancelled.value
            throw FixtureError.uncancelled
        } catch is CancellationError {
            print("PASS selected service cancellation")
        }
        if case .ipv4(let local) = host {
            for rejected in [local.rawValue.map(String.init).joined(separator: "."), "localhost", "8.8.8.8"] {
                guard IosLanBonjourDiscovery.manual(id: id, address: rejected, port: 1234, interface: interface) == nil
                else { throw FixtureError.addressPolicy }
            }
            guard let raw = localV4(interface: interface), case .ipv4(let ip) = raw else { return }
            let accepted = (1...8).contains { bit in
                var other = Array(ip.rawValue)
                other[3] ^= UInt8(bit)
                guard let numerical = IPv4Address(Data(other)) else { return false }
                return IosLanBonjourDiscovery.manual(id: id, address: numerical.rawValue.map(String.init).joined(separator: "."),
                                                    port: 1234, interface: interface) != nil
            }
            guard accepted else { throw FixtureError.addressPolicy }
            print("PASS on-link manual endpoint construction and DNS/public/self rejection (no dial)")
        }
    }
}

/** State is only read/written on the fixture queue. */
private final class FixtureState<Value>: @unchecked Sendable {
    var value: Value?
}

private enum FixtureError: Error { case missingInvite, acceptedSelf, acceptedStale, uncancelled, addressPolicy }

private func testEndpointPolicy() throws {
    let origin = Data([192, 168, 1, 72])
    let mask = Data([255, 255, 255, 192])
    for (target, expected): ([UInt8], Bool) in [
        ([192, 168, 1, 65], true), ([192, 168, 1, 72], false), ([192, 168, 1, 64], false),
        ([192, 168, 1, 127], false), ([192, 168, 1, 128], false), ([8, 8, 8, 8], false),
        ([127, 0, 0, 1], false), ([224, 0, 0, 1], false),
    ] {
        guard IosLanOnLink.permits(target: Data(target), origin: origin, mask: mask) == expected
        else { throw FixtureError.addressPolicy }
    }
    let mask6 = Data(repeating: 255, count: 8) + Data(repeating: 0, count: 8)
    let v6 = IPv6Address("fd00::1")!.rawValue
    guard IosLanOnLink.permits(target: IPv6Address("fd00::2")!.rawValue, origin: v6, mask: mask6),
          !IosLanOnLink.permits(target: IPv6Address("fd00:1::2")!.rawValue, origin: v6, mask: mask6),
          !IosLanOnLink.permits(target: IPv6Address("2001:db8::1")!.rawValue,
                               origin: IPv6Address("2001:db8::2")!.rawValue, mask: mask6)
    else { throw FixtureError.addressPolicy }
    print("PASS 11 numeric address policy cases")
}

private func wait(_ semaphore: DispatchSemaphore, seconds: Int) -> Bool {
    semaphore.wait(timeout: .now() + .seconds(seconds)) == .success
}
