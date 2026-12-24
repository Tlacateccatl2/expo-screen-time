import Foundation

/// The strongest hour of a report (`bind: "peakHour"`), Foundation-only so
/// `scripts/swift-tests/run.sh` covers it. Rule for rule what
/// `ReportData.peakHour` does on Android.
enum ReportPeakHour {
    /// The least activity in the window to name an hour, in seconds: one stray minute names none.
    static let minimumTotal: TimeInterval = 5 * 60

    /// 0–23: the hour of day with the most activity, ties to the earlier one; nil under `minimumTotal` in all.
    static func hour(of hourly: [TimeInterval]) -> Int? {
        guard hourly.reduce(0, +) >= minimumTotal else { return nil }
        var best = 0
        for (hour, seconds) in hourly.enumerated() where seconds > hourly[best] {
            best = hour
        }
        return best
    }

    /// "9:00 PM–10:00 PM" in the device's locale and 12/24-hour setting, or "—" without a strongest hour.
    static func text(of hourly: [TimeInterval], locale: Locale = .current) -> String {
        guard let strongest = Self.hour(of: hourly) else { return "—" }
        // Read in UTC: an hour of the day is no instant, so no daylight-saving day can move it.
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.timeStyle = .short
        formatter.dateStyle = .none
        let edge = { (hour: Int) in formatter.string(from: Date(timeIntervalSince1970: TimeInterval(hour % 24) * 3600)) }
        return "\(edge(strongest))–\(edge(strongest + 1))"
    }
}
