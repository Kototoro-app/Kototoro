/// Which automatic verification attempts may share one run (and its cookies): attempts for the same site and
/// User-Agent, and for a source verified in its own isolated web data (an LNReader plugin) only that source's, in the
/// same cookie partition [generation] (a reinstall starts a new one).
enum BrowserVerificationScope {
    static func solverKey(host: String, userAgent: String?, isolatedSource: String?, generation: Int64? = nil) -> String {
        let site = host.lowercased() + "|" + (userAgent ?? "")
        guard let isolatedSource else { return "shared|" + site }
        return "isolated|" + isolatedSource + "#" + String(generation ?? 0) + "|" + site
    }
}

/// A cookie alone is insufficient: the current main document must have finished without a challenge.
struct BrowserVerificationState {
    let status: Int?
    let challengePresent: Bool?

    var challengeActive: Bool {
        status == 403 || status == 503 || challengePresent == true
    }

    func verified(hasClearance: Bool) -> Bool {
        guard let status, (200..<400).contains(status), challengePresent == false else { return false }
        return hasClearance && !challengeActive
    }
}
