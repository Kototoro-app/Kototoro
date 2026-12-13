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
    static func main() throws {
        let monitor = NWPathMonitor()
        let began = DispatchSemaphore(value: 0)
        var parameters: (NWInterface, NWEndpoint.Host)?
        monitor.pathUpdateHandler = { path in
            if let selected = path.availableInterfaces.first(where: { $0.type == .wifi || $0.type == .wiredEthernet }),
               let host = localV4(interface: selected) {
                parameters = (selected, host)
            }
            began.signal()
        }
        monitor.start(queue: queue)
        let beganInTime = began.wait(timeout: .now() + 4) == .success
        let selected = queue.sync {
            monitor.pathUpdateHandler = nil
            monitor.cancel()
            return parameters
        }
        guard beganInTime, let (interface, host) = selected else {
            print("SKIP no Wi-Fi or Ethernet IPv4 on this simulator")
            exit(3)
        }

        let id = UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "")
        let found = DispatchSemaphore(value: 0)
        let listener = try IosLanBonjourDiscovery.advertisedListener(invitationId: id, host: host, interface: interface) { $0.cancel() }
        let browser = try IosLanBonjourDiscovery.browser(interface: interface, found: { list in
            if list.contains(where: { $0.id == id }) { found.signal() }
        }, state: { state in print("browser \(state)") })
        defer { listener.cancel(); browser.cancel() }
        listener.stateUpdateHandler = { state in print("listener \(state)") }
        listener.serviceRegistrationUpdateHandler = { event in print("registration \(event)") }
        listener.start(queue: queue)
        browser.start(queue: queue)
        guard found.wait(timeout: .now() + 8) == .success else {
            print("FAIL no scoped advertisement was found")
            exit(2)
        }
        print("PASS live scoped Bonjour discovery")
    }
}
