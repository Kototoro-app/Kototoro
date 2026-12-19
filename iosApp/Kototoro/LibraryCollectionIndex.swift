/// Derived from one favourites snapshot. Space switches and category counts never inspect the entries again.
struct LibraryCollectionIndex<Entry> {
    struct Slice {
        fileprivate(set) var entries: [Entry] = []
        fileprivate(set) var categoryCounts: [Int32: Int] = [:]
        fileprivate(set) var byCategory: [Int32: [Entry]] = [:]

        /// `nil` is the whole space; an explicit category with no works is empty, never the whole space.
        func entries(in category: Int32?) -> [Entry] {
            guard let category else { return entries }
            return byCategory[category] ?? []
        }
    }

    let availableKinds: Set<String>
    private let all: Slice
    private let byKind: [String: Slice]

    init(entries: [Entry] = [], mediaKind: (Entry) -> String, categoryIDs: (Entry) -> [Int32]) {
        var allCounts: [Int32: Int] = [:]
        var allByCategory: [Int32: [Entry]] = [:]
        var grouped: [String: Slice] = [:]
        for entry in entries {
            let kind = mediaKind(entry)
            grouped[kind, default: Slice()].entries.append(entry)
            // One work counts once per category, even if a restored record repeats a membership.
            for category in Set(categoryIDs(entry)) {
                allCounts[category, default: 0] += 1
                allByCategory[category, default: []].append(entry)
                grouped[kind, default: Slice()].categoryCounts[category, default: 0] += 1
                grouped[kind, default: Slice()].byCategory[category, default: []].append(entry)
            }
        }
        all = Slice(entries: entries, categoryCounts: allCounts, byCategory: allByCategory)
        byKind = grouped
        availableKinds = Set(grouped.keys)
    }

    func slice(mediaKind: String?) -> Slice {
        guard let mediaKind else { return all }
        return byKind[mediaKind] ?? Slice()
    }
}

/// Selection scope for the works currently visible on one library page. Choices made under other filters or
/// categories stay in `selected` and are kept across pages for bulk actions and counts.
enum LibrarySelectionScope {
    static func keys<Item>(_ visible: [Item], key: (Item) -> String) -> Set<String> {
        Set(visible.map(key))
    }

    static func summary<Item>(visible: [Item], selected: Set<String>,
                              key: (Item) -> String) -> (selected: Int, other: Int) {
        let visibleKeys = keys(visible, key: key)
        return (visibleKeys.intersection(selected).count, selected.subtracting(visibleKeys).count)
    }
}
