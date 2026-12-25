import Foundation

/// The `notice` option of a threshold event: ONE local notification, in the
/// caller's words, when the event reaches its threshold ("5 minutes left",
/// on an event five minutes before the one that blocks). The monitor
/// extension posts it; the app and the extension withdraw it.
///
/// - Once per event and occurrence, whatever re-arms the threshold in
///   between: iOS counts past use again for every registration, so a config
///   changed at noon reaches the morning's thresholds a second time.
/// - Never once a `blockOnThreshold` event of the same activity and
///   selection has fired: the block says it better.
/// - Withdrawn when that event fires, when the interval ends, when the
///   activity stops, and when the event is gone from the config or changed.
///
/// The twin of `ThresholdNotice` in the Android module (same rules). Pure
/// Foundation, unit-tested in `scripts/swift-tests`; the copy in the monitor
/// extension's folder is byte-identical.
struct ThresholdNotice: Equatable {
    var title: String
    var body: String

    static let shape = "A threshold event's notice must be { title: string, body: string }"

    /// What the `notice` option holds, as it arrived from JS.
    enum Parsed: Equatable {
        /// No option (absent or null): no notice.
        case absent
        case notice(ThresholdNotice)
        /// Not a `{ title, body }` object: `INVALID_CONFIG`.
        case invalid
    }

    /// Parse the JS option; other keys (`androidChannelId`) are ignored here.
    static func parse(_ value: Any?) -> Parsed {
        guard let value = value, !(value is NSNull) else { return .absent }
        guard let dictionary = value as? [String: Any],
              let title = dictionary["title"] as? String,
              let body = dictionary["body"] as? String else {
            return .invalid
        }
        return .notice(ThresholdNotice(title: title, body: body))
    }

    /// The notification identifier of an event's notice: one per event, so a
    /// later one replaces it. The length keeps two pairs of names apart.
    static func identifier(activityName: String, eventName: String) -> String {
        return "expo_st_threshold_notice_\(activityName.utf16.count)_\(activityName)_\(eventName)"
    }

    static func identifiers(activityName: String, eventNames: [String]) -> [String] {
        return eventNames.map { identifier(activityName: activityName, eventName: $0) }
    }
}

/// When the notices of an activity are posted and withdrawn, from the events
/// of its stored config.
enum ThresholdNotices {
    /// What the callback of one threshold asks for.
    struct Outcome: Equatable {
        /// The events whose notice had its turn in this occurrence.
        var noticed: [String]
        var post: ThresholdNotice?
        /// The events whose notice comes down.
        var withdraw: [String] = []
    }

    /// `eventName` reached its threshold.
    ///
    /// - `noticed`: the events that had their turn in this occurrence.
    /// - `blocked`: the selections `blockOnThreshold` events shield already.
    /// - `elapsedSeconds`: since the occurrence began, or nil when unknown.
    ///   iOS now and then fires a threshold at once on registration, claiming
    ///   more use than there was time for: that says nothing to anyone.
    static func reached(
        _ eventName: String,
        in events: [[String: Any]],
        noticed: [String],
        blocked: [String],
        elapsedSeconds: Double?
    ) -> Outcome {
        var outcome = Outcome(noticed: noticed)
        guard let event = events.first(where: { $0["eventName"] as? String == eventName }) else { return outcome }
        let selectionId = event["selectionId"] as? String

        if case .notice(let notice) = ThresholdNotice.parse(event["notice"]), !noticed.contains(eventName),
           isPlausible(event, elapsedSeconds: elapsedSeconds) {
            outcome.noticed.append(eventName)
            if selectionId.map({ blocked.contains($0) }) != true {
                outcome.post = notice
            }
        }
        if event["blockOnThreshold"] as? Bool == true, let selectionId = selectionId {
            outcome.withdraw = events.compactMap { other in
                guard let name = other["eventName"] as? String, name != eventName, noticed.contains(name),
                      other["selectionId"] as? String == selectionId else {
                    return nil
                }
                return name
            }
        }
        return outcome
    }

    /// The events of `noticed` whose notice is no longer true once
    /// `previous` is replaced by `current`: gone, or changed.
    static func outdated(_ noticed: [String], previous: [[String: Any]], current: [[String: Any]]) -> [String] {
        func event(_ name: String, in events: [[String: Any]]) -> NSDictionary? {
            return events.first { $0["eventName"] as? String == name }.map { $0 as NSDictionary }
        }
        return noticed.filter { name in
            guard let after = event(name, in: current) else { return true }
            return event(name, in: previous) != after
        }
    }

    private static func isPlausible(_ event: [String: Any], elapsedSeconds: Double?) -> Bool {
        guard let elapsed = elapsedSeconds, let threshold = (event["threshold"] as? NSNumber)?.intValue else { return true }
        return UsageMeter.isPlausible(step: threshold, elapsedSeconds: elapsed)
    }
}
