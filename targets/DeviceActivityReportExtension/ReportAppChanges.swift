import Foundation

/// The rules of a comparison (`<DeviceActivityReport compareDays>`): the last
/// N full days against the N before them, app by app. The twin of
/// `UsageComparison` in the Android module, rule for rule. Pure Foundation,
/// unit-tested in `scripts/swift-tests`.
enum ReportAppChanges {
    /// The least change that lists an app when the template says nothing.
    static let defaultMinChange: TimeInterval = 600

    struct Change: Equatable {
        let key: String
        /// How much the app's use changed, always positive.
        let delta: TimeInterval
        /// Its use in the recent half.
        let recent: TimeInterval
    }

    /// Which full day before `today` (a day's start) `date` is in: 1 is
    /// yesterday; 0 and less is today or later.
    static func daysAgo(_ date: Date, today: Date, calendar: Calendar) -> Int {
        return calendar.dateComponents([.day], from: calendar.startOfDay(for: date), to: today).day ?? 0
    }

    /// Whether the device has every day of the comparison. Screen Time does
    /// not say when its data begins, and reports a day it has nothing of like
    /// a day without use, so the comparison asks for proof from before it:
    /// use on the day before its first one.
    static func isComplete(daysWithUse: Set<Int>, compareDays: Int) -> Bool {
        return daysWithUse.contains { $0 > 2 * compareDays }
    }

    /// The apps used less (`down`) or more, by at least `minChange` seconds
    /// over the whole period: the biggest change first, ties by key. An app
    /// of one half only counts as zero in the other.
    static func changes(
        recent: [String: TimeInterval],
        earlier: [String: TimeInterval],
        down: Bool,
        minChange: TimeInterval
    ) -> [Change] {
        return Set(recent.keys).union(earlier.keys)
            .compactMap { key -> Change? in
                let now = recent[key] ?? 0
                let delta = now - (earlier[key] ?? 0)
                guard delta != 0, (delta < 0) == down, abs(delta) >= minChange else { return nil }
                return Change(key: key, delta: abs(delta), recent: now)
            }
            .sorted { $0.delta != $1.delta ? $0.delta > $1.delta : $0.key < $1.key }
    }
}
