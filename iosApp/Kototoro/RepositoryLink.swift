import Foundation

struct RepositoryLink {
    let url: URL
    let kind: String
    /// Transient request only. Never a persisted ecosystem or an accepted explicit deep-link value.
    static let automatic = "AUTO"
    static let kinds = ["MIHON", "ANIYOMI", "TSUNDOKU", "IREADER", "JAR", "CLOUDSTREAM", "TVBOX"]
    static func parse(_ text: String, defaultKind: String) throws -> RepositoryLink {
        if let address = cloudstreamAddress(text) { return try parse(address, defaultKind: "CLOUDSTREAM") }
        guard let input = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines)) else { throw URLError(.badURL) }
        var address = input.string ?? ""
        var kind = defaultKind
        // Same deep links as Android: `kind` is authoritative; legacy Tachiyomi/Aniyomi schemes imply the kind.
        let schemeKinds = ["kototoro": defaultKind, "tachiyomi": "MIHON", "aniyomi": "ANIYOMI", "anikku": "ANIYOMI"]
        if let scheme = input.scheme?.lowercased(), let implied = schemeKinds[scheme] {
            guard input.host == "add-repo" else { throw URLError(.unsupportedURL) }
            let params = input.queryItems ?? []
            let kinds = params.filter { $0.name == "kind" }
            guard params.filter({ $0.name == "url" }).count == 1, kinds.count <= 1,
                  let value = params.first(where: { $0.name == "url" })?.value else { throw URLError(.badURL) }
            address = value
            if let explicit = kinds.first {
                guard let value = explicit.value?.uppercased(), Self.kinds.contains(value) else { throw URLError(.badURL) }
                kind = value
            } else { kind = implied }
        }
        guard kind == automatic || kinds.contains(kind), let url = URL(string: address), ["https", "http"].contains(url.scheme?.lowercased() ?? ""),
              url.host != nil, url.user == nil, url.password == nil else { throw URLError(.badURL) }
        return RepositoryLink(url: url, kind: kind)
    }

    /// The address in Cloudstream's own repository links (`cloudstreamrepo://host/repo.json`,
    /// `https://cs.repo/?https://host/repo.json`), as the official app reads them; nil for any other text.
    static func cloudstreamAddress(_ text: String) -> String? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let prefixes = ["cloudstreamrepo://", "https://cs.repo/?", "https://cs.repo/"]
        guard let prefix = prefixes.first(where: { trimmed.lowercased().hasPrefix($0) }) else { return nil }
        let rest = String(trimmed.dropFirst(prefix.count))
        guard !rest.isEmpty else { return nil }
        return rest.range(of: "^https?://", options: [.regularExpression, .caseInsensitive]) == nil ? "https://" + rest : rest
    }

    /// A Cloudstream repository shortcode (letters, digits, `!`), which the official app resolves through its link
    /// shortener before reading the repository. Hyphenated words stay malformed addresses instead of waiting on the
    /// two shorteners.
    static func isCloudstreamShortcode(_ text: String) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.count <= 64 && trimmed.range(of: "^[A-Za-z0-9!]{2,}$", options: .regularExpression) != nil
    }

    /// Whether [text] should be looked up through Cloudstream's link shorteners: only when the user chose the
    /// Cloudstream type. Elsewhere (including automatic detection) a bare word is a typo, and sending it to a
    /// third-party shortener would leak what was typed and keep the user waiting on two timeouts.
    static func resolvesCloudstreamShortcode(_ text: String, kind: String) -> Bool {
        kind == "CLOUDSTREAM" && isCloudstreamShortcode(text)
    }

    /// A direct index may have a custom name. Folder imports retain the existing bounded discovery order.
    var indexCandidates: [URL] {
        let ext = url.pathExtension.lowercased()
        // An API query belongs to this endpoint, not to guessed child paths. This also applies on refresh.
        if url.query != nil || ["json", "pb"].contains(ext) || (kind == Self.automatic && !ext.isEmpty && !url.hasDirectoryPath) {
            return [url]
        }
        // Cloudstream repositories publish `repo.json`, or only a `plugins.json` list.
        let names = ["index.pb", "repo.json", "index.json", "index.min.json"] + (kind == "CLOUDSTREAM" ? ["plugins.json"] : [])
        let indexes = names.map { url.appendingPathComponent($0) }
        // A bare path can itself serve the index, even without a file extension.
        return !url.hasDirectoryPath && !url.path.isEmpty && ext.isEmpty ? indexes + [url] : indexes
    }
}
