import AssetaModel
import AssetaNetwork
import Foundation

// Owner "Revenue" (read only, same rules and wording as Android): what was sold, earned and collected in a period and
// what is still owed (unused hours as work, unpaid credit as money), per currency; never added across currencies.

private typealias F = OwnerFigures

// MARK: - Request

extension OwnerAPI {
    /// `GET /tenant/finance/revenue?from=&to=` (`tenant.finance.report`), tenant-local days.
    public static func revenue(from: String, to: String) -> APIRequest<RevenueDTO> {
        .get("\(tenant)/finance/revenue", query: compact([("from", from), ("to", to)]))
    }
}

extension SnapshotKey {
    public static func revenue(from: String, to: String) -> SnapshotKey { SnapshotKey("revenue:\(from):\(to)") }
}

extension OwnerFeatures {
    /// Revenue: customer hours on and `tenant.finance.report`.
    public var revenue: Bool { customerHours && permissions.contains("tenant.finance.report") }
}

// MARK: - Period

/// The Revenue screen's period: this month (default), last month, or a range the owner picks.
public enum RevenuePeriod: Hashable, Sendable {
    case thisMonth, lastMonth
    case custom(from: Date, to: Date)

    public var label: String {
        switch self {
        case .thisMonth: RevenueTexts.thisMonth
        case .lastMonth: RevenueTexts.lastMonth
        case .custom: RevenueTexts.custom
        }
    }

    /// Local days (`YYYY-MM-DD`) for the request: this month up to today, the whole of last month, or the picked range
    /// (in order).
    public func range(today: Date = Date(), calendar: Calendar = .current) -> (from: String, to: String) {
        let start = calendar.dateInterval(of: .month, for: today)?.start ?? today
        switch self {
        case .thisMonth:
            return (Self.day(start, calendar), Self.day(today, calendar))
        case .lastMonth:
            let end = calendar.date(byAdding: .day, value: -1, to: start) ?? start
            let first = calendar.dateInterval(of: .month, for: end)?.start ?? end
            return (Self.day(first, calendar), Self.day(end, calendar))
        case let .custom(from, to):
            let (a, b) = from <= to ? (from, to) : (to, from)
            return (Self.day(a, calendar), Self.day(b, calendar))
        }
    }

    static func day(_ date: Date, _ calendar: Calendar) -> String {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.timeZone = calendar.timeZone
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: date)
    }
}

// MARK: - Wording

public enum RevenueTexts {
    public static let title = "Revenue"
    public static let reportRow = "Revenue: sold, earned, collected and owed"
    public static let thisMonth = "This month"
    public static let lastMonth = "Last month"
    public static let custom = "Pick dates"
    public static let from = "From"
    public static let to = "To"
    public static let empty = "Nothing sold, earned or owed in this period."
    public static let perCurrency = "Each currency is shown on its own."

    public static let earnedHeader = "SOLD AND EARNED"
    public static let sold = "Sold"
    public static let earnedUsed = "Earned: hours used"
    public static let earnedExpired = "Earned: hours expired"
    public static let expiredNotEarned = "Hours expired (not counted as earned)"
    public static let refunded = "Refunded"
    public static let totalEarned = "Total earned"

    public static let collectedHeader = "COLLECTED"
    public static let collectedVerified = "Collected: verified by the office"
    public static let collectedAwaiting = "Awaiting verification"
    public static let fieldCashHeld = "Cash still with field staff"
    public static let fieldCashHandedOver = "Handed over — not yet checked"

    public static let unusedHeader = "UNUSED HOURS (OWED AS WORK)"
    public static let activated = "Activated"
    public static let corrections = "Corrections"
    public static let cancelled = "Cancelled"
    public static let used = "Used"
    public static let expired = "Expired"

    public static let unpaidHeader = "UNPAID CREDIT (OWED TO US)"
    public static let invoiced = "Invoiced"
    public static let paid = "Paid"

    public static let byCustomer = "By customer"
    public static let byMachine = "By machine"
    public static let earned = "Earned"
    public static let unusedEnd = "Unused at the end"
    public static let unpaidEnd = "Unpaid credit at the end"
    public static let noRows = "No figures for this period."

    /// "TZS 9,000,000 · 480 h".
    public static func soldValue(_ amount: String, hours: Decimal) -> String { "\(amount) · \(F.hours(hours))" }
    /// "Start TZS 1,000,000 → end TZS 800,000".
    public static func movement(start: String, end: String) -> String { "Start \(start) → end \(end)" }
    /// "Period 2026-11-01 to 2026-11-20".
    public static func period(_ from: String, _ to: String) -> String { "Period \(from) to \(to)" }
}

// MARK: - Presentation

/// One labelled figure.
public struct RevenueLine: Equatable, Sendable {
    public let label: String
    public let value: String
    public let bold: Bool

    public init(_ label: String, _ value: String, bold: Bool = false) {
        self.label = label
        self.value = value
        self.bold = bold
    }
}

/// A titled group of figures; `headline` is the start → end line of a movement.
public struct RevenueBlock: Equatable, Sendable {
    public let title: String
    public let headline: String?
    public let lines: [RevenueLine]
}

/// One currency's card.
public struct RevenueCard: Equatable, Sendable {
    public let currency: String
    public let blocks: [RevenueBlock]
}

/// One customer or machine row of a segment.
public struct RevenueSegmentRow: Equatable, Sendable {
    public let title: String
    public let lines: [RevenueLine]

    public init(title: String, lines: [RevenueLine]) {
        self.title = title
        self.lines = lines
    }
}

public enum RevenueSegment: String, CaseIterable, Hashable, Sendable {
    case customers, machines

    public var label: String { self == .customers ? RevenueTexts.byCustomer : RevenueTexts.byMachine }
}

public enum RevenuePresentation {
    typealias T = RevenueTexts

    /// One card per currency, in the server's order.
    public static func cards(_ r: RevenueDTO) -> [RevenueCard] {
        r.summaries.map { s in
            let c = s.currency
            func m(_ v: DecimalString) -> String { F.money(v.value, currency: c) }
            let expired = r.expiredHoursEarned ? RevenueLine(T.earnedExpired, m(s.earnedExpired))
                                               : RevenueLine(T.expiredNotEarned, m(s.expired))
            let earned = RevenueBlock(title: T.earnedHeader, headline: nil, lines: [
                RevenueLine(T.sold, T.soldValue(m(s.sold), hours: s.soldHours.value)),
                RevenueLine(T.earnedUsed, m(s.earnedUsed)),
                expired,
                RevenueLine(T.refunded, m(s.refunded)),
                RevenueLine(T.totalEarned, m(s.earned), bold: true),
            ])
            let collected = RevenueBlock(title: T.collectedHeader, headline: nil, lines: [
                RevenueLine(T.collectedVerified, m(s.collectedVerified)),
                RevenueLine(T.collectedAwaiting, m(s.collectedAwaiting)),
                RevenueLine(T.fieldCashHeld, m(s.fieldCashHeld)),
                RevenueLine(T.fieldCashHandedOver, m(s.fieldCashHandedOver)),
            ])
            let u = s.unused
            let unused = RevenueBlock(title: T.unusedHeader, headline: T.movement(start: m(u.opening), end: m(u.closing)), lines: [
                RevenueLine(T.activated, m(u.activated)),
                RevenueLine(T.corrections, m(u.corrections)),
                RevenueLine(T.cancelled, m(u.cancelled)),
                RevenueLine(T.used, m(u.used)),
                RevenueLine(T.expired, m(u.expired)),
                RevenueLine(T.refunded, m(u.refunded)),
            ])
            let p = s.unpaidCredit
            let unpaid = RevenueBlock(title: T.unpaidHeader, headline: T.movement(start: m(p.opening), end: m(p.closing)), lines: [
                RevenueLine(T.invoiced, m(p.invoiced)),
                RevenueLine(T.paid, m(p.paid)),
            ])
            return RevenueCard(currency: c, blocks: [earned, collected, unused, unpaid])
        }
    }

    /// The segment's rows: label, sold, earned, unused at the end and (customers only) unpaid credit at the end.
    public static func rows(_ r: RevenueDTO, _ segment: RevenueSegment) -> [RevenueSegmentRow] {
        let source = segment == .customers ? r.byCustomer : r.byMachine
        return source.map { row in
            func m(_ v: DecimalString) -> String { F.money(v.value, currency: row.currency) }
            var lines = [RevenueLine(T.sold, m(row.sold)), RevenueLine(T.earned, m(row.earned)),
                         RevenueLine(T.unusedEnd, m(row.unusedClosing))]
            if segment == .customers, let unpaid = row.unpaidCreditClosing { lines.append(RevenueLine(T.unpaidEnd, m(unpaid))) }
            return RevenueSegmentRow(title: row.label, lines: lines)
        }
    }
}
