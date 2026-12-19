import Foundation

/// What `setWebFilter` writes into its store: one policy, since a store holds
/// one (`WebContentSettings.FilterPolicy`) and Apple documents no rule for how
/// two stores' filters combine. Foundation-only, tested by
/// `scripts/swift-tests`; `ScreenTimeManager` turns it into Apple's type.
enum WebFilterRule: Equatable {
    /// No filter (`nil`).
    case off
    /// Apple's adult-website filter, blocking these domains too (`.auto`).
    case adult(blocking: [String])
    /// These domains only (`.specific`).
    case domains([String])

    init(adult: Bool, blockedDomains: [String]) {
        let domains = WebFilterRule.normalized(blockedDomains)
        if adult {
            self = .adult(blocking: domains)
        } else {
            self = domains.isEmpty ? .off : .domains(domains)
        }
    }

    /// Trimmed, lower case, without blanks or repeats, in the caller's order.
    static func normalized(_ domains: [String]) -> [String] {
        var seen = Set<String>()
        return domains
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
            .filter { !$0.isEmpty && seen.insert($0).inserted }
    }
}
