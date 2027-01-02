// Compile: swiftc iosApp/Kototoro/AdultContentVisibility.swift iosApp/Scripts/tests/AdultContentVisibility/main.swift -o /tmp/adult-content-visibility
// One choice stands for six stored switches, so every combination a reader may have set has to read back as itself.
import Foundation

typealias Target = AdultContentFilter.Target
let everything = Set(Target.allCases)

// What the app starts with: no adult sources, nothing hidden elsewhere.
precondition(AdultContentVisibility.of(showsSources: false, hidden: []) == .libraryOnly)

for choice in AdultContentVisibility.allCases {
    guard let switches = choice.switches else { continue }
    precondition(AdultContentVisibility.of(showsSources: switches.showsSources, hidden: switches.hidden) == choice)
}

for target in Target.allCases {
    precondition(AdultContentVisibility.of(showsSources: true, hidden: [target]) == .custom, target.id)
    precondition(AdultContentVisibility.of(showsSources: true, hidden: everything.subtracting([target])) == .custom)
    // The suggestions follow the sources while those are hidden, so that switch alone is no difference.
    let isInert = target == .suggestions
    precondition(AdultContentVisibility.of(showsSources: false, hidden: [target]) == (isInert ? .libraryOnly : .custom))
    precondition(AdultContentVisibility.of(showsSources: false, hidden: everything.subtracting([target]))
        == (isInert ? .hidden : .custom))
}
print("Adult content visibility contract passed")
