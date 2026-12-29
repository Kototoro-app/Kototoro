import UIKit

/// The originals and translated copies that page translation holds, two bitmaps for each page. Only the pages the
/// reader has decoded are in it: a chapter's worth would take gigabytes.
struct TranslatedPageImages {
    private(set) var sources: [String: UIImage] = [:]
    private(set) var rendered: [String: UIImage] = [:]

    mutating func add(_ source: UIImage, for key: String) { sources[key] = source }

    /// Shows a page's translated copy; returns false, and holds nothing, when the reader has moved on from the page.
    mutating func show(_ copy: UIImage, for key: String) -> Bool {
        guard sources[key] != nil else { return false }
        rendered[key] = copy
        return true
    }

    /// Goes back to the original; returns whether a translated copy was shown.
    mutating func hide(_ key: String) -> Bool { rendered.removeValue(forKey: key) != nil }

    /// Lets go of all pages but [keys]; returns whether there were any.
    mutating func keep(only keys: Set<String>) -> Bool {
        let count = sources.count + rendered.count
        sources = sources.filter { keys.contains($0.key) }
        rendered = rendered.filter { keys.contains($0.key) }
        return sources.count + rendered.count < count
    }
}
