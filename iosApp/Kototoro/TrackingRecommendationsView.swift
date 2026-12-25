import KototoroShared
import SwiftUI

// Shared parts of the website browse pages: schedule days, date choices and the per-kind site preference. The former
// website charts page is replaced by `TrackingDiscoveryView`.

/// Calendar-day windows use local midnight at each end, including DST and week/year boundaries.
struct TrackingScheduleWindow {
    let date: Date
    let endDate: Date
    let weekday: Int
    var start: Int64 { Int64(date.timeIntervalSince1970) }
    var end: Int64 { Int64(endDate.timeIntervalSince1970) }
    var cacheKey: String { "\(start)|\(end)" }

    init(weekday: Int, now: Date = Date(), calendar: Calendar = .current) {
        let today = Self(day: now, calendar: calendar)
        let offset = (1...7).contains(weekday) ? weekday - today.weekday : 0
        self.init(day: calendar.date(byAdding: .day, value: offset, to: today.date) ?? today.date,
                  calendar: calendar)
    }

    init(day: Date, calendar: Calendar = .current) {
        let interval = calendar.dateInterval(of: .day, for: day)
        date = interval?.start ?? calendar.startOfDay(for: day)
        endDate = interval?.end ?? date.addingTimeInterval(86400)
        weekday = (calendar.component(.weekday, from: date) + 5) % 7 + 1
    }

    static func upcoming(from today: Date, calendar: Calendar = .current) -> [Date] {
        let start = calendar.startOfDay(for: today)
        return (0..<7).compactMap { calendar.date(byAdding: .day, value: $0, to: start) }
    }

    /// “周一” … “周日” for an ISO weekday (1 = Monday).
    static func weekdayTitle(_ day: Int) -> String {
        let names = [String(localized: "周一"), String(localized: "周二"), String(localized: "周三"),
                     String(localized: "周四"), String(localized: "周五"), String(localized: "周六"), String(localized: "周日")]
        return names[min(max(day, 1), 7) - 1]
    }
}

struct TrackingDateChoices: View {
    let today: Date
    let selected: Date

    var body: some View {
        let upcoming = TrackingScheduleWindow.upcoming(from: today)
        let days = upcoming.contains(selected) ? upcoming : ([selected] + upcoming).sorted()
        ForEach(days, id: \.self) { day in
            Text(day.formatted(.dateTime.month().day().weekday(.abbreviated))).tag(day)
        }
    }
}

/// Missing typed keys inherit a compatible legacy site before using the kind's default.
struct BrowseTrackingPreferences: DynamicProperty {
    @AppStorage("browse.tracking.site") private var legacy = 0
    @AppStorage("browse.tracking.site.VIDEO") private var video = 0
    @AppStorage("browse.tracking.site.MANGA") private var manga = 0
    @AppStorage("browse.tracking.site.NOVEL") private var novel = 0
    @AppStorage("browse.tracking.kind") var allKind = "VIDEO"

    func selected(for kind: String, among sites: [IosTrackingSite]) -> Int {
        let candidates = sites.filter { $0.supportsDiscovery(mediaKind: kind) }
        let saved = binding(for: kind).wrappedValue
        let fallback: Int32 = kind == "VIDEO" ? 5 : 2
        return Int(IosBrowseHome.shared.trackingSite(saved: Int32(exactly: saved) ?? 0, legacy: Int32(exactly: legacy) ?? 0,
                                                     fallback: fallback, candidates: candidates))
    }

    func selectAllKind(_ kind: String) {
        allKind = kind
    }

    func select(_ value: Int, for kind: String) {
        binding(for: kind).wrappedValue = value
    }

    func migrate(_ sites: [IosTrackingSite]) {
        guard !sites.isEmpty else { return }
        for kind in ["VIDEO", "MANGA", "NOVEL"] where binding(for: kind).wrappedValue == 0 {
            select(selected(for: kind, among: sites), for: kind)
        }
    }

    private func binding(for kind: String) -> Binding<Int> {
        switch kind {
        case "MANGA": $manga
        case "NOVEL": $novel
        default: $video
        }
    }
}
