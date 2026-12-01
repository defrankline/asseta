import Foundation

/// `RevenueDto` (`GET /tenant/finance/revenue?from=&to=`, `tenant.finance.report`): sold, earned, collected and still
/// owed (hours as work, credit as money) for a tenant-local period. Money is per currency and never added across them.
public struct RevenueDTO: Codable, Hashable, Sendable {
    public let periodFrom: String
    public let periodTo: String
    public let timezone: String
    /// The company counts expired hours as earned.
    public let expiredHoursEarned: Bool
    public let summaries: [RevenueSummaryDTO]
    public let byCustomer: [RevenueRowDTO]
    public let byMachine: [RevenueRowDTO]

    public init(periodFrom: String, periodTo: String, timezone: String, expiredHoursEarned: Bool,
                summaries: [RevenueSummaryDTO], byCustomer: [RevenueRowDTO], byMachine: [RevenueRowDTO]) {
        self.periodFrom = periodFrom
        self.periodTo = periodTo
        self.timezone = timezone
        self.expiredHoursEarned = expiredHoursEarned
        self.summaries = summaries
        self.byCustomer = byCustomer
        self.byMachine = byMachine
    }

    enum CodingKeys: String, CodingKey {
        case timezone, summaries
        case periodFrom = "period_from", periodTo = "period_to", expiredHoursEarned = "expired_hours_earned"
        case byCustomer = "by_customer", byMachine = "by_machine"
    }
}

/// `RevenueSummaryDto`: one currency's figures.
public struct RevenueSummaryDTO: Codable, Hashable, Sendable {
    public let currency: String
    /// Hours orders placed in the period, not cancelled.
    public let sold: DecimalString
    public let soldHours: DecimalString
    /// Hours used in approved machine reports × their order's price.
    public let earnedUsed: DecimalString
    /// Hours that expired unused (0 when expired hours are not earned).
    public let earnedExpired: DecimalString
    /// Value of hours that expired, whether or not counted as earned.
    public let expired: DecimalString
    /// `earned_used + earned_expired`.
    public let earned: DecimalString
    public let refunded: DecimalString
    public let collectedVerified: DecimalString
    public let collectedAwaiting: DecimalString
    /// Cash with field staff at the end of the period.
    public let fieldCashHeld: DecimalString
    /// Handed over to the office, awaiting its check, at the end of the period.
    public let fieldCashHandedOver: DecimalString
    public let unused: UnusedHoursMovementDTO
    public let unpaidCredit: UnpaidCreditMovementDTO

    enum CodingKeys: String, CodingKey {
        case currency, sold, expired, earned, refunded, unused
        case soldHours = "sold_hours", earnedUsed = "earned_used", earnedExpired = "earned_expired"
        case collectedVerified = "collected_verified", collectedAwaiting = "collected_awaiting"
        case fieldCashHeld = "field_cash_held", fieldCashHandedOver = "field_cash_handed_over"
        case unpaidCredit = "unpaid_credit"
    }
}

/// `UnusedHoursMovementDto`: money value of customers' unused hours (owed as work), each hour at its order's price.
/// opening + activated + corrections − cancelled − used − expired − refunded = closing.
public struct UnusedHoursMovementDTO: Codable, Hashable, Sendable {
    public let opening: DecimalString
    public let activated: DecimalString
    /// Approved corrections, net (given back less taken away).
    public let corrections: DecimalString
    public let cancelled: DecimalString
    public let used: DecimalString
    public let expired: DecimalString
    public let refunded: DecimalString
    public let closing: DecimalString
}

/// `UnpaidCreditMovementDto`: credit invoices still owed. opening + invoiced − paid (verified) = closing.
public struct UnpaidCreditMovementDTO: Codable, Hashable, Sendable {
    public let opening: DecimalString
    public let invoiced: DecimalString
    public let paid: DecimalString
    public let closing: DecimalString
}

/// `RevenueRowDto`: one customer or machine in one currency.
public struct RevenueRowDTO: Codable, Hashable, Sendable {
    public let key: UUID
    public let label: String
    public let currency: String
    public let sold: DecimalString
    public let earnedUsed: DecimalString
    public let earnedExpired: DecimalString
    public let earned: DecimalString
    public let unusedClosing: DecimalString
    /// Customers only; nil by machine.
    public let unpaidCreditClosing: DecimalString?

    enum CodingKeys: String, CodingKey {
        case key, label, currency, sold, earned
        case earnedUsed = "earned_used", earnedExpired = "earned_expired", unusedClosing = "unused_closing"
        case unpaidCreditClosing = "unpaid_credit_closing"
    }
}
