import Foundation
import os

enum ExtensionEcosystem: String, CaseIterable, Identifiable {
    case mihon = "MIHON", aniyomi = "ANIYOMI", tsundoku = "TSUNDOKU", ireader = "IREADER", jar = "JAR", cloudstream = "CLOUDSTREAM"
    var id: String { rawValue }
    var title: String {
        switch self {
        case .mihon: "Mihon"
        case .aniyomi: "Aniyomi"
        case .tsundoku: "Tsundoku"
        case .ireader: "IReader"
        case .jar: String(localized: "解析器插件")
        case .cloudstream: "Cloudstream"
        }
    }
    var symbol: String {
        switch self {
        case .mihon: "book.closed"
        case .aniyomi: "play.rectangle"
        case .tsundoku: "text.book.closed"
        case .ireader: "books.vertical"
        case .jar: "shippingbox"
        case .cloudstream: "film.stack"
        }
    }
    var description: String {
        switch self {
        case .mihon: String(localized: "漫画来源")
        case .aniyomi: String(localized: "动漫与视频来源")
        case .tsundoku, .ireader: String(localized: "小说来源")
        case .jar: String(localized: "漫画、小说与视频解析器")
        case .cloudstream: String(localized: "影视插件（.cs3）")
        }
    }
}

struct InstalledExtension: Decodable, Identifiable {
    let packageName: String
    let versionCode: Int64
    let sha256: String
    let ecosystem: String
    let bundled: Bool
    // Optional metadata keeps older embedded hosts compatible.
    var displayName: String? = nil
    var versionName: String? = nil
    var sourceNames: [String]? = nil
    var languages: [String]? = nil
    var isAdult: Bool? = nil
    /// Wire names of the provided sources (newer hosts), for per-source switches.
    var sourceIds: [String]? = nil
    var id: String { Self.identity(ecosystem: ecosystem, package: packageName) }
    static func identity(ecosystem: String, package: String) -> String { ecosystem + ":" + package }

    /// Matches the sources this package provides by wire name, ecosystem and package together: a package of the same
    /// name in another ecosystem (a parser JAR and a Cloudstream plugin, say) never lists or switches this one's.
    func providedSourceMatcher() -> (_ name: String, _ ecosystem: String, _ group: String) -> Bool {
        let ids = Set(sourceIds ?? [])
        let ecosystem = ecosystem, packageName = packageName
        return { name, sourceEcosystem, group in
            ids.contains(name) && sourceEcosystem == ecosystem && group == packageName
        }
    }
}

/// The catalog describes a candidate. Only the active runtime may authorize opening it.
enum MarketSiteAction: Equatable {
    case open, enableAndOpen, otherProvider, unavailable

    static func resolve(key: String, installed: InstalledExtension,
                        source: (key: String, package: String, ecosystem: String, adult: Bool, enabled: Bool)?,
                        showAdult: Bool) -> Self {
        guard let source, !key.isEmpty, key == source.key, showAdult || !source.adult,
              !source.package.isEmpty else { return .unavailable }
        guard source.package == installed.packageName, source.ecosystem == installed.ecosystem else {
            return .otherProvider
        }
        return source.enabled ? .open : .enableAndOpen
    }
}

struct MarketSiteMetadata {
    let title: String
    let locale: String
    let homeURL: String
    let runtimeKey: String?
    let contentType: String?
    var iconURL: URL? = nil
}
struct CatalogExtension {
    let packageName: String
    let ecosystem: String
    let title: String
    let version: String
    let versionCode: Int64
    let languages: [String]
    let sourceNames: [String]
    let isAdult: Bool
    let repositoryID: String
    let repositoryTitle: String
    let iconURL: URL?
    var sourceKeys: [String] = []
    var sites: [MarketSiteMetadata] = []
    var id: String { InstalledExtension.identity(ecosystem: ecosystem, package: packageName) }
}

struct ExtensionDisplayMetadata: Codable, Equatable {
    let title: String
    let languages: [String]
    let sourceNames: [String]
    let iconURL: URL?
}

enum MarketIconLink {
    /// A site icon must come from the imported repository or, for an owned index, the declared site.
    /// Never infer a favicon endpoint or accept an unrelated destination from a third-party index.
    static func resolve(_ value: String?, homepage: String, repositoryBase: String,
                        allowSiteOrigin: Bool) -> URL? {
        guard let value, !value.isEmpty, value.utf8.count <= 1024,
              !value.hasPrefix("//"), !value.contains("\\"),
              let base = https(repositoryBase),
              let candidate = URL(string: value, relativeTo: base)?.absoluteURL,
              let icon = https(candidate.absoluteString),
              ["png", "ico", "webp", "jpg", "jpeg"].contains(icon.pathExtension.lowercased())
        else { return nil }
        let directory = base.hasDirectoryPath ? base : base.deletingLastPathComponent()
        let folder = directory.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let prefix = folder.isEmpty ? "/" : "/" + folder + "/"
        if icon.host?.lowercased() == base.host?.lowercased(), icon.standardized.path.hasPrefix(prefix) {
            return icon
        }
        guard allowSiteOrigin, let site = https(homepage), site.host?.lowercased() == icon.host?.lowercased() else { return nil }
        return icon
    }

    private static func https(_ raw: String) -> URL? {
        guard let parts = URLComponents(string: raw), parts.scheme?.lowercased() == "https",
              let host = parts.host?.lowercased(), host.contains("."), host.utf8.contains(where: { (97...122).contains($0) }),
              parts.port == nil || parts.port == 443, parts.user == nil, parts.password == nil,
              parts.fragment == nil, parts.query == nil, !parts.path.contains("\\"),
              !parts.path.split(separator: "/").contains(where: { $0 == "." || $0 == ".." })
        else { return nil }
        return parts.url
    }
}

enum MarketSiteSafety {
    /// An owned mixed JAR keeps its package warning, but its typed public sites can be discovered.
    /// Untyped entries and third-party warning-marked packages retain the conservative package rule.
    static func isAdult(_ site: MarketSiteMetadata, in package: CatalogExtension, packageWarning: Bool) -> Bool {
        if site.contentType?.hasPrefix("HENTAI_") == true { return true }
        guard packageWarning || package.isAdult else { return false }
        return !(MarketRecommendationEvidence.isOwnedParserIndex(package)
            && site.runtimeKey != nil
            && ["MANGA", "NOVEL", "VIDEO"].contains(site.contentType ?? ""))
    }
}

struct ExtensionSummary: Identifiable {
    enum State { case available, installed, update, installing }
    let id: String
    let packageName: String
    let ecosystem: String
    let title: String
    let version: String
    let languages: [String]
    let sourceNames: [String]
    let iconURL: URL?
    let isAdult: Bool
    let installed: InstalledExtension?
    let available: CatalogExtension?
    let state: State
    var installedVersion: String? {
        guard let installed else { return nil }
        // A string, not the number: an interpolated integer is formatted with grouping (“构建 1,008”).
        return installed.versionName?.nilIfBlank ?? String(localized: "构建 \(String(installed.versionCode))")
    }
    var permitsInstallation: Bool {
        available != nil
    }
    /// Extensions shipped inside the app can only have their sources switched off.
    var isUninstallable: Bool { installed.map { !$0.bundled } ?? false }
    var symbol: String { ExtensionEcosystem(rawValue: ecosystem)?.symbol ?? "shippingbox" }
    var ecosystemTitle: String { ExtensionEcosystem(rawValue: ecosystem)?.title ?? ecosystem }
    var languageDescription: String { languages.map(ExtensionLanguage.title).joined(separator: "、") }
    /// The row's language line: up to three named, a count beyond that. An unspecified language says nothing, and
    /// the full list stays in `languageDescription` for search.
    var languageSummary: String {
        let named = languages.filter { !$0.isEmpty }
        if named.count > 3 { return String(localized: "\(named.count) 种语言") }
        return named.map(ExtensionLanguage.title).joined(separator: "、")
    }
    var isMultilingual: Bool { languages.count > 1 || languages.contains("all") || languages.contains("multi") }
    var stateTitle: String {
        switch state {
        case .available: String(localized: "安装")
        case .installed: String(localized: "已安装")
        case .update: String(localized: "更新")
        case .installing: String(localized: "安装中")
        }
    }
}

enum ExtensionScope: String, CaseIterable, Identifiable {
    case all, installed, available, updates
    var id: String { rawValue }
    var title: String {
        switch self {
        case .all: String(localized: "全部")
        case .installed: String(localized: "已安装")
        case .available: String(localized: "可安装")
        case .updates: String(localized: "更新")
        }
    }
}

struct ExtensionFilter {
    var query = ""
    var ecosystems: Set<String> = []
    var languages: Set<String> = []
    var scope: ExtensionScope = .all
    var showAdult = false

    func matches(_ row: ExtensionSummary) -> Bool {
        let multilingual = row.isMultilingual
        // Language-agnostic packages ("all"/"multi": JAR parser plugins, multi-source extensions) serve every
        // language, so a language filter must not hide them; otherwise a plugin repository looks empty.
        let universal = row.languages.contains("all") || row.languages.contains("multi")
        let languageMatches = languages.isEmpty || universal || languages.contains { language in
            row.languages.contains(language) || ((language == "all" || language == "multi") && multilingual)
        }
        // Adult sources remain manageable after installation, even with discovery filtering enabled.
        guard showAdult || !row.isAdult || row.installed != nil,
              ecosystems.isEmpty || ecosystems.contains(row.ecosystem),
              languageMatches else { return false }
        switch scope {
        case .all: break
        case .installed: if row.installed == nil { return false }
        case .available: if row.installed != nil { return false }
        case .updates: if row.state != .update { return false }
        }
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty || ([row.title, row.packageName, row.ecosystemTitle, row.languageDescription,
                                 row.available?.repositoryTitle ?? "", multilingual ? String(localized: "多语言") : ""] + row.sourceNames)
            .contains { $0.localizedCaseInsensitiveContains(text) }
    }
}

enum ExtensionLanguage {
    /// Sorting and filtering ask for the same few codes many times; the `Locale` and ICU lookup run once per code.
    private static let titles = OSAllocatedUnfairLock(initialState: [String: String]())
    private static let names = Locale(identifier: "zh_Hans")

    static func title(_ code: String) -> String {
        if code == "all" || code == "multi" { return String(localized: "多语言") }
        if code == "other" { return String(localized: "其他语言") }
        if code.isEmpty { return String(localized: "未指定语言") }
        if let cached = titles.withLock({ $0[code] }) { return cached }
        let title = names.localizedString(forIdentifier: code) ?? code.uppercased()
        titles.withLock { $0[code] = title }
        return title
    }
}

enum ExtensionIndex {
    /// Merge by ecosystem and package. Never confuse equal package names from different runtimes.
    static func summaries(installed: [InstalledExtension], available: [CatalogExtension],
                          activeID: String?, metadata: [String: ExtensionDisplayMetadata] = [:]) -> [ExtensionSummary] {
        var candidates: [String: CatalogExtension] = [:]
        for candidate in available.sorted(by: { $0.repositoryID < $1.repositoryID }) {
            if let previous = candidates[candidate.id], previous.versionCode >= candidate.versionCode { continue }
            candidates[candidate.id] = candidate
        }
        let installedByID = Dictionary(installed.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return Set(candidates.keys).union(installedByID.keys).compactMap { id -> ExtensionSummary? in
            let local = installedByID[id]
            let candidate = candidates[id]
            let cached = metadata[id]
            guard let package = local?.packageName ?? candidate?.packageName,
                  let ecosystem = local?.ecosystem ?? candidate?.ecosystem else { return nil }
            let state: ExtensionSummary.State
            if activeID == id { state = .installing }
            else if let local, let candidate, candidate.versionCode > local.versionCode { state = .update }
            else { state = local == nil ? .available : .installed }
            let sourceNames = local?.sourceNames?.nonEmpty ?? candidate?.sourceNames.nonEmpty ?? cached?.sourceNames ?? []
            let titles = [local?.displayName, candidate?.title, cached?.title].compactMap { $0 }
                .compactMap { readableTitle($0, package: package) }
            let packageStem = package.components(separatedBy: ".").last ?? package
            let title = titles.first { $0.caseInsensitiveCompare(packageStem) != .orderedSame } ??
                sourceNames.compactMap { readableTitle($0, package: package) }.first ??
                titles.first ?? packageStem
                    .replacingOccurrences(of: "_", with: " ").replacingOccurrences(of: "-", with: " ")
                    .localizedCapitalized
            return ExtensionSummary(
                id: id, packageName: package, ecosystem: ecosystem,
                title: title, version: local?.versionName?.nilIfBlank ?? candidate?.version.nilIfBlank ??
                    String(localized: "构建 \(String(local?.versionCode ?? 0))"),
                languages: Array(Set(local?.languages?.nonEmpty ?? candidate?.languages.nonEmpty ??
                                     cached?.languages ?? [])).sorted(),
                sourceNames: sourceNames, iconURL: candidate?.iconURL ?? cached?.iconURL,
                isAdult: local?.isAdult ?? candidate?.isAdult ?? false,
                installed: local, available: candidate, state: state
            )
        }.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }

    private static func readableTitle(_ text: String, package: String) -> String? {
        guard var title = text.nilIfBlank, title != package else { return nil }
        for prefix in ["Tachiyomi: ", "Mihon: ", "Aniyomi: ", "Tsundoku: ", "IReader: "] {
            if title.hasPrefix(prefix) { title.removeFirst(prefix.count) }
        }
        if title.hasSuffix(".jar") { title.removeLast(4) }
        return title.nilIfBlank
    }
}

private extension String {
    var nilIfBlank: String? { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self }
}

private extension Array {
    var nonEmpty: Self? { isEmpty ? nil : self }
}

/// An app-owned editorial snapshot. These tiers are not live traffic or copied third-party rankings.
struct MarketRecommendationEvidence: Equatable {
    let siteID: String
    let tier: Int
    let media: String

    private struct Entry {
        let evidence: MarketRecommendationEvidence
        let domains: [String]
        let parserKeys: [String]
        let languageVariants: [String]

        init(_ id: String, _ media: String, _ tier: Int, _ domains: [String],
             _ parserKeys: [String], languageVariants: [String] = []) {
            evidence = MarketRecommendationEvidence(siteID: id, tier: tier, media: media)
            self.domains = domains
            self.parserKeys = parserKeys
            self.languageVariants = languageVariants
        }
    }

    // Review rationale and sources in docs/design/ios-plugin-market.md.
    private static let snapshot: [Entry] = [
        Entry("comix", "MANGA", 3, ["comix.to"], ["COMIX"]),
        Entry("mangadot", "MANGA", 3, ["mangadot.net"], ["MANGADOTNET"]),
        Entry("mangafire", "MANGA", 3, ["mangafire.to"], ["MANGAFIRE"], languageVariants: ["MANGAFIRE"]),
        Entry("mangaball", "MANGA", 3, ["mangaball.com"], [], languageVariants: ["MANGABALL"]),
        Entry("mangaplus", "MANGA", 2, ["mangaplus.shueisha.co.jp"], [], languageVariants: ["MANGAPLUSPARSER"]),
        Entry("mangadex", "MANGA", 2, ["mangadex.org", "api.mangadex.org"], ["MANGADEX"]),
        Entry("komiic", "MANGA", 3, ["komiic.com", "komiic.cc"], ["KOMIIC"]),
        Entry("baozi", "MANGA", 3, ["cn.baozimhcn.com"], ["BAOZIMH"]),
        Entry("goda", "MANGA", 2, ["godamh.com"], ["GODA"]),
        Entry("rawkuma", "MANGA", 2, ["rawkuma.net"], ["RAWKUMA"]),
        Entry("novelarchive", "NOVEL", 3, [], ["NOVELARCHIVE"]),
        Entry("novelping", "NOVEL", 3, [], ["NOVELPING"]),
        Entry("chikari-novels", "NOVEL", 3, [], ["CHIKARI_NOVELS"]),
        Entry("baka-tsuki", "NOVEL", 2, ["baka-tsuki.org"], ["BAKATSUKI"]),
        Entry("royalroad", "NOVEL", 2, ["royalroad.com"], ["ROYALROAD"]),
        Entry("acfun", "VIDEO", 2, ["acfun.cn"], ["ACFUN"]),
        Entry("age", "VIDEO", 2, ["agedm.io", "age.tv"], ["AGEDM"]),
        Entry("crunchyroll", "VIDEO", 3, ["crunchyroll.com"], []),
        Entry("bilibili", "VIDEO", 3, ["bilibili.com", "bilibili.tv"], []),
    ]

    static func match(homeURL: String, package: CatalogExtension, key: String?, media: String) -> Self? {
        // When a catalog gives an address, require an exact normalized host (never a title or suffix match).
        if !homeURL.isEmpty {
            guard let url = URLComponents(string: homeURL), ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
                  url.user == nil, url.password == nil, var host = url.host?.lowercased() else { return nil }
            if host.hasPrefix("www.") { host = String(host.dropFirst(4)) }
            return snapshot.first { $0.evidence.media == media && $0.domains.contains(host) }?.evidence
        }
        guard let key, isOwnedParserIndex(package) else { return nil }
        return snapshot.first {
            $0.evidence.media == media && ($0.parserKeys.contains(key) ||
                $0.languageVariants.contains { prefix in
                    guard key.hasPrefix(prefix + "_") else { return false }
                    let language = key.dropFirst(prefix.count + 1)
                    return (2...4).contains(language.count) && language.utf8.allSatisfy { (65...90).contains($0) }
                })
        }?.evidence
    }

    static func isOwnedParserIndex(_ package: CatalogExtension) -> Bool {
        isOwnedParserIndex(ecosystem: package.ecosystem, packageName: package.packageName, repositoryID: package.repositoryID)
    }

    static func isOwnedParserIndex(ecosystem: String, packageName: String, repositoryID: String) -> Bool {
        guard ecosystem == "JAR", repositoryID.hasPrefix("JAR:"),
              let url = URLComponents(string: String(repositoryID.dropFirst(4))),
              url.scheme == "https", url.host?.lowercased() == "raw.githubusercontent.com",
              url.user == nil, url.password == nil, url.port == nil || url.port == 443,
              url.query == nil, url.fragment == nil else { return false }
        let projects = ["org.skepsun.kototoro.parsers": "kototoro-parsers",
                        "org.skepsun.kototoro.parsers.redo": "k-parsers-r"]
        guard let project = projects[packageName] else { return false }
        let path = url.path.split(separator: "/").map(String.init)
        let branch = ["skepsun", project, "repo"]
        let refs = ["skepsun", project, "refs", "heads", "repo"]
        return path == branch || path == branch + ["index.min.json"] ||
               path == refs || path == refs + ["index.min.json"]
    }

    static func ranked<Value>(_ candidates: [Value], language: String, limit: Int = 24,
                              id: (Value) -> String, locale: (Value) -> String,
                              evidence: (Value) -> Self?) -> [Value] {
        guard limit > 0 else { return [] }
        func base(_ value: String) -> String {
            value.lowercased().split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map(String.init) ?? ""
        }
        let preferred = base(language)
        let ranked = candidates.compactMap { value -> (Value, Self, Int, String)? in
            guard let signal = evidence(value) else { return nil }
            let lang = base(locale(value))
            let relevance = (!preferred.isEmpty && lang == preferred) ? 2 : (lang.isEmpty || lang == "all" ? 1 : 0)
            return (value, signal, relevance, id(value))
        }.sorted {
            if $0.1.tier != $1.1.tier { return $0.1.tier > $1.1.tier }
            if $0.2 != $1.2 { return $0.2 > $1.2 }
            if $0.1.siteID != $1.1.siteID { return $0.1.siteID < $1.1.siteID }
            return $0.3 < $1.3
        }
        var seen = Set<String>()
        let unique = ranked.filter { seen.insert($0.1.siteID).inserted }
        // Reserve space for different content types rather than allowing a large manga index to fill the rail.
        var perKind: [String: [Value]] = [:]
        for (value, signal, _, _) in unique { perKind[signal.media, default: []].append(value) }
        var result: [Value] = []
        for offset in 0..<limit {
            for kind in ["MANGA", "NOVEL", "VIDEO"] where result.count < limit {
                if let bucket = perKind[kind], offset < bucket.count { result.append(bucket[offset]) }
            }
        }
        return result
    }
}

/// A comparison aid only. A catalog record is never a source and cannot change a user's selection.
struct InstalledSiteIndex {
    struct Provider: Hashable {
        let packageID: String
        let key: String
    }

    struct Site: Hashable {
        let address: String
        let media: String
    }

    private let addresses: [Provider: String]

    init(installed: [InstalledExtension] = [], entries: [CatalogExtension] = []) {
        let versions = Dictionary(installed.map { ($0.id, $0.versionCode) }, uniquingKeysWith: { first, _ in first })
        var candidates = [Provider: Set<String>]()
        for package in entries where versions[package.id] == package.versionCode {
            for site in package.sites {
                guard let key = site.runtimeKey, !key.isEmpty else { continue }
                let provider = Provider(packageID: package.id, key: key)
                candidates[provider, default: []].insert(Self.address(site.homeURL) ?? "")
            }
        }
        addresses = candidates.compactMapValues { values in
            guard values.count == 1, let value = values.first, !value.isEmpty else { return nil }
            return value
        }
    }

    /// Only compare declared homepages. Keep subdomains, port and non-root paths distinct.
    private static func address(_ home: String) -> String? {
        guard let url = URLComponents(string: home),
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = url.host?.lowercased(), host.contains("."),
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil else { return nil }
        let port = url.port.map { ":\($0)" } ?? ""
        return host + port + (url.percentEncodedPath == "/" ? "" : url.percentEncodedPath)
    }

    func groups<Value>(_ values: [Value], identify: (Value) -> (Provider, String)) -> [(Site, [Value])] {
        var sites = [Site: [Provider: Value]]()
        for value in values {
            let (provider, media) = identify(value)
            guard let address = addresses[provider] else { continue }
            sites[Site(address: address, media: media), default: [:]][provider] = value
        }
        // A multilingual extension alone is not a conflict.
        return sites.compactMap { site, members -> (Site, [Value])? in
            guard Set(members.keys.map(\.packageID)).count > 1 else { return nil }
            let sorted = members.sorted { ($0.key.packageID, $0.key.key) < ($1.key.packageID, $1.key.key) }
            return (site, sorted.map(\.value))
        }.sorted { ($0.0.address, $0.0.media) < ($1.0.address, $1.0.media) }
    }
}
