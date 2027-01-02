import Foundation

/// Android's adult-content filter targets (same keys): where adult works (the shared `isNsfw` rule) are hidden.
/// Sources and browsing keep their own "show adult sources" switch (Android's `no_nsfw`).
enum AdultContentFilter {
    static let showsSourcesKey = "sources.showAdult"

    enum Target: String, CaseIterable, Identifiable {
        case favourites = "favourites_exclude_nsfw"
        case history = "history_exclude_nsfw"
        case feed = "feed_exclude_nsfw"
        case suggestions = "suggestions_exclude_nsfw"
        case bookmarks = "bookmarks_exclude_nsfw"
        var id: String { rawValue }
        var title: String {
            switch self {
            case .favourites: String(localized: "作品库")
            case .history: String(localized: "阅读记录")
            case .feed: String(localized: "更新记录")
            case .suggestions: String(localized: "推荐")
            case .bookmarks: String(localized: "笔记与书签")
            }
        }
    }
}

/// One answer for the sources switch and the five targets. It is not stored: the switches stay what the app reads,
/// so any combination set before shows up as `custom` and keeps working.
enum AdultContentVisibility: String, CaseIterable, Identifiable {
    case shown, browseOnly, libraryOnly, hidden, custom
    var id: String { rawValue }

    /// The switches behind this answer; nil when every place is decided on its own.
    var switches: (showsSources: Bool, hidden: Set<AdultContentFilter.Target>)? {
        switch self {
        case .shown: (true, [])
        case .browseOnly: (true, Set(AdultContentFilter.Target.allCases))
        case .libraryOnly: (false, [])
        case .hidden: (false, Set(AdultContentFilter.Target.allCases))
        case .custom: nil
        }
    }

    static func of(showsSources: Bool, hidden: Set<AdultContentFilter.Target>) -> Self {
        // Suggestions come from the sources, so their own switch changes nothing while adult sources are hidden.
        let inert: Set<AdultContentFilter.Target> = showsSources ? [] : [.suggestions]
        return allCases.first {
            guard let switches = $0.switches else { return false }
            return switches.showsSources == showsSources &&
                switches.hidden.subtracting(inert) == hidden.subtracting(inert)
        } ?? .custom
    }

    var title: String {
        switch self {
        case .shown: String(localized: "全部显示")
        case .browseOnly: String(localized: "只在浏览里显示")
        case .libraryOnly: String(localized: "只在作品库和记录里显示")
        case .hidden: String(localized: "全部隐藏")
        case .custom: String(localized: "自定义")
        }
    }

    var summary: String {
        switch self {
        case .shown: String(localized: "成人来源和作品在各处都正常显示。")
        case .browseOnly: String(localized: "来源和搜索里能看到；作品库、记录、推荐、笔记与书签里不出现。")
        case .libraryOnly: String(localized: "来源、搜索和推荐里不出现；已收藏或读过的作品照常显示。")
        case .hidden: String(localized: "来源、搜索和所有列表里都不出现。")
        case .custom: String(localized: "每个位置分别决定。")
        }
    }
}

/// The sources switch and the targets together, so a page can edit them as stored or as a draft.
struct AdultContentState: Equatable {
    var showsSources = false
    var hidden: Set<AdultContentFilter.Target> = []

    var visibility: AdultContentVisibility { .of(showsSources: showsSources, hidden: hidden) }

    /// Whether adult works can be suggested: those come from the sources.
    var suggestsAdult: Bool { showsSources && !hidden.contains(.suggestions) }

    /// A custom answer leaves every switch where it is.
    mutating func apply(_ visibility: AdultContentVisibility) {
        guard let switches = visibility.switches else { return }
        (showsSources, hidden) = switches
    }
}
