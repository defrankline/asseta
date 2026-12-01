"""Tenant hire finance DTOs. Money is serialized as decimal strings; every amount carries its currency."""

import uuid
from datetime import date, datetime
from decimal import Decimal
from enum import StrEnum
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, model_validator

from asseta.modules.finance.deposit_models import RemittanceMethod
from asseta.modules.finance.models import (
    CustodyEntryType,
    HirePaymentMethod,
    SettlementStatus,
)
from asseta.modules.platform_billing.dto import CurrencyCode, Money


class RemittanceEvidenceStatus(StrEnum):
    """Guideline 4.5: declared by the field employee, supported by evidence, independently confirmed by the company."""

    DECLARED = "DECLARED"
    SUPPORTED = "SUPPORTED"
    CONFIRMED = "CONFIRMED"


PositiveAmount = Annotated[Decimal, Field(gt=0, max_digits=18, decimal_places=4)]
Note = Annotated[str, StringConstraints(max_length=1000, strip_whitespace=True)]
Ref = Annotated[str, StringConstraints(min_length=1, max_length=120, strip_whitespace=True)]


class Dto(BaseModel):
    model_config = ConfigDict(from_attributes=True)


# --- customer payments --------------------------------------------------------------------------------------
class CustomerPaymentIn(BaseModel):
    customer_id: uuid.UUID
    amount: PositiveAmount
    currency: CurrencyCode | None = Field(default=None, description="Defaults to the tenant currency")
    method: HirePaymentMethod
    reference: Ref | None = Field(default=None, description="Bank or mobile-money transaction reference (optional)")
    received_at: datetime
    received_by_staff_id: uuid.UUID | None = None
    note: Note | None = None
    client_id: uuid.UUID | None = Field(default=None, description="Device/client id (offline idempotency)")


class CashCollectionIn(BaseModel):
    """Cash a supervisor received from a customer (enters that supervisor's custody)."""

    client_id: uuid.UUID | None = None
    customer_id: uuid.UUID
    amount: PositiveAmount
    currency: CurrencyCode | None = None
    received_at: datetime
    staff_member_id: uuid.UUID | None = Field(default=None, description="Defaults to the caller's staff record")
    reference: Ref | None = None
    note: Note | None = None
    purchase_id: uuid.UUID | None = Field(
        default=None,
        description="The hours purchase this cash pays for: its id, or its offline client id (DEC-032). Links up to "
        "the purchase's open amount; anything above stays as customer credit",
    )


class PurchaseLinkDto(BaseModel):
    """The hours purchase a customer payment is linked to."""

    purchase_id: uuid.UUID
    purchase_number: str
    amount: Money


class CustomerPaymentDto(Dto):
    id: uuid.UUID
    customer_id: uuid.UUID
    customer_name: str | None = None
    client_id: uuid.UUID | None
    amount: Money
    currency: str
    method: HirePaymentMethod
    reference: str | None
    received_at: datetime
    received_by_staff_id: uuid.UUID | None
    received_by_staff_name: str | None = None
    status: SettlementStatus
    note: str | None
    source: str
    recorded_by: uuid.UUID | None
    recorded_by_name: str | None = None
    recorded_at: datetime
    verified_by: uuid.UUID | None
    verified_by_name: str | None = None
    verified_at: datetime | None
    decision_note: str | None
    reversed_at: datetime | None = None  # a verified payment taken back by an approved reversal (DEC-032 B4)
    reversal_id: uuid.UUID | None = None  # the adjustment request that reversed it
    collection_number: str | None = None
    purchase_links: list[PurchaseLinkDto] | None = None
    # CUSTOMER_HOURS cash_activation: how the system verified this cash payment of an hours sale (null when a person
    # verified it): ON_HANDOVER (the confirmed handover below covered it) or ON_RECORDING (accepted when recorded).
    verified_automatically: Literal["ON_HANDOVER", "ON_RECORDING"] | None = None
    verified_by_handover_id: uuid.UUID | None = None
    verified_by_remittance_number: str | None = None
    verifies_on_handover: bool = Field(
        default=False,
        description="Claimed cash of an hours sale the tenant verifies when the custodian's handover covering it is "
        "confirmed (cash_activation ON_HANDOVER): no one verifies it by hand",
    )


class SettlementDecisionIn(BaseModel):
    verified: bool
    note: Note | None = None


class CustomerBalanceDto(BaseModel):
    """What the customer owes on credit invoices (ADR-008 §1): invoiced minus verified payments of those invoices."""

    customer_id: uuid.UUID
    currency: str
    invoiced: Money = Field(description="Credit invoices (orders not cancelled)")
    verified_payments: Money = Field(description="Verified, not reversed, payments of those invoices")
    balance: Money
    unallocated_credit: Money = Field(description="Verified money linked to no order (deposits, overpayment)")
    claimed_unverified: Money  # shown separately; never reduces the balance
    open_invoices: int


class StatementLineDto(BaseModel):
    at: datetime
    kind: Literal["INVOICE", "PAYMENT"]
    reference: str
    description: str
    debit: Money
    credit: Money
    running_balance: Money


class CustomerStatementDto(BaseModel):
    customer_id: uuid.UUID
    currency: str
    period_from: date
    period_to: date  # inclusive, tenant local dates
    opening_balance: Money
    lines: list[StatementLineDto]
    total_debits: Money
    total_credits: Money
    closing_balance: Money
    claimed_unverified: list[CustomerPaymentDto]
    claimed_unverified_total: Money


# --- supervisor cash custody --------------------------------------------------------------------------------
class CashFloatIn(BaseModel):
    staff_member_id: uuid.UUID
    amount: PositiveAmount
    currency: CurrencyCode | None = None
    entry_type: CustodyEntryType = CustodyEntryType.FLOAT_ISSUED
    occurred_at: datetime | None = None
    reference: Ref | None = None
    note: Note | None = None


class CashCustodyEntryDto(Dto):
    id: uuid.UUID
    staff_member_id: uuid.UUID
    staff_member_name: str | None = None
    entry_type: CustodyEntryType
    amount: Money
    currency: str
    occurred_at: datetime
    reference: str | None
    note: str | None
    ack_required: bool = False
    ack_status: Literal["NOT_REQUIRED", "PENDING", "ACKNOWLEDGED", "DISPUTED"] = Field(
        default="NOT_REQUIRED", description="A float needing acknowledgement counts in custody only once ACKNOWLEDGED"
    )
    amount_received: Money | None = None
    acknowledged_by: uuid.UUID | None = None
    acknowledged_by_name: str | None = None
    acknowledged_at: datetime | None = None
    created_by: uuid.UUID | None = None
    created_by_name: str | None = None


class CashHandoverIn(BaseModel):
    client_id: uuid.UUID | None = None
    staff_member_id: uuid.UUID | None = Field(default=None, description="Defaults to the caller's staff record")
    amount: PositiveAmount
    currency: CurrencyCode | None = None
    handed_at: datetime
    reference: Ref | None = Field(
        default=None, description="Not asked for any more (the slip photo is the evidence); kept for older clients"
    )
    note: Note | None = None
    # DEC-031 D2 (all optional unless the tenant's CASH_CUSTODY policy requires them).
    method: RemittanceMethod | None = Field(
        default=None, description="How the money reached the company; omitted = derived from the account, else cash"
    )
    deposit_account_id: uuid.UUID | None = Field(default=None, description="Active company deposit account")
    evidence_attachment_ids: list[uuid.UUID] = Field(
        default_factory=list, max_length=10, description="Uploaded evidence photos (uploadRemittanceEvidence)"
    )
    partial_reason: Annotated[str, StringConstraints(min_length=3, max_length=1000, strip_whitespace=True)] | None = (
        Field(default=None, description="Why less than the full balance is remitted (tenant requires it when on)")
    )
    partial_reason_id: uuid.UUID | None = Field(
        default=None, description="A reason from the tenant's PARTIAL_REMITTANCE list"
    )
    # A handover split into parts (e.g. part bank deposit, part cash to the office): one record per part, all with the
    # same split id and the whole handover's amount. The full-balance check looks at the whole split, once.
    split_id: uuid.UUID | None = Field(default=None, description="Shared by every part of one split handover")
    split_total: PositiveAmount | None = Field(default=None, description="The whole split handover's amount")

    @model_validator(mode="after")
    def _split(self) -> "CashHandoverIn":
        if (self.split_id is None) != (self.split_total is None):
            raise ValueError("split_id and split_total go together")
        if self.split_total is not None and self.split_total < self.amount:
            raise ValueError("A part cannot be more than the whole handover")
        return self


class PartialRemittanceApprovalDto(Dto):
    """The approved reason a remittance left part of the balance with the custodian (DEC-032)."""

    id: uuid.UUID
    status: Literal["PENDING", "APPROVED", "REJECTED"]
    reason_id: uuid.UUID | None
    reason: str
    created_by: uuid.UUID | None
    created_by_name: str | None = None
    created_at: datetime
    decided_by: uuid.UUID | None
    decided_by_name: str | None = None
    decided_at: datetime | None
    decision_note: str | None


class CashHandoverDto(Dto):
    id: uuid.UUID
    client_id: uuid.UUID | None
    staff_member_id: uuid.UUID
    staff_member_name: str | None = None
    amount: Money
    currency: str
    handed_at: datetime
    reference: str | None
    note: str | None
    status: SettlementStatus
    source: str
    recorded_by: uuid.UUID | None
    recorded_by_name: str | None = None
    recorded_at: datetime
    verified_by: uuid.UUID | None
    verified_by_name: str | None = None
    verified_at: datetime | None
    decision_note: str | None
    amount_received: Money | None = Field(
        default=None, description="What the office counted when verifying (null = the declared amount)"
    )
    expected_balance: Money | None = Field(default=None, description="Custodian's expected balance when recorded")
    partial_shortfall: Money | None = Field(
        default=None, description="Unretained balance not remitted (PARTIAL_REMITTANCE flag); null = not flagged"
    )
    method: RemittanceMethod | None = None
    deposit_account_id: uuid.UUID | None = None
    deposit_account_name: str | None = None
    evidence_attachment_ids: list[uuid.UUID] = Field(default_factory=list)
    remittance_number: str | None = Field(default=None, description="Generated (RMT-...), not the bank `reference`")
    evidence_status: RemittanceEvidenceStatus | None = None
    outstanding_difference: Money | None = Field(default=None, description="Declared minus confirmed, once confirmed")
    partial_approval: PartialRemittanceApprovalDto | None = None
    split_id: uuid.UUID | None = Field(default=None, description="Parts of one split handover share it")
    split_total: Money | None = Field(default=None, description="The whole split handover's amount")


class RemittanceDecisionIn(SettlementDecisionIn):
    """Verify/reject a remittance (cash handover). `amount_received` is what was actually counted; omitted (older
    clients) = the declared amount. A difference opens a cash variance."""

    amount_received: PositiveAmount | None = None


class CashReconciliationDayDto(BaseModel):
    """outstanding = opening + floats_issued + collections + transfers_in - transfers_out - approved_spending
    - verified_handovers + adjustments - written_off. Each figure drills down to its transactions."""

    day: date
    opening: Money
    floats_issued: Money  # floats counted in custody (acknowledged where acknowledgement is required)
    collections: Money  # claimed or verified (rejected collections excluded)
    transfers_in: Money = Decimal(0)  # acknowledged amount received from other custodians
    transfers_out: Money = Decimal(0)  # acknowledged amount handed to other custodians
    approved_spending: Money  # APPROVED expenses paid from this custody
    verified_handovers: Money  # remittances: the amount the office actually received
    adjustments: Money = Decimal(0)  # approved custody adjustments/reversals (signed)
    written_off: Money = Decimal(0)  # approved write-offs of variances this custodian was accountable for
    outstanding: Money
    claimed_unverified_handovers: Money  # shown separately; not deducted until verified
    pending_spending: Money  # expenses awaiting approval; not deducted
    unverified_collections: Money  # part of `collections` not yet verified by the office
    in_transit_out: Money = Decimal(0)  # transfers awaiting the receiver's acknowledgement (still held here)
    in_transit_in: Money = Decimal(0)  # transfers to this custodian awaiting acknowledgement (not yet counted)
    pending_floats: Money = Decimal(0)  # floats awaiting acknowledgement (not yet counted)
    pending_adjustments: Money = Decimal(0)  # adjustments awaiting approval (not yet counted)
    outstanding_if_claims_verified: Money


class CashReconciliationDto(BaseModel):
    staff_member_id: uuid.UUID
    currency: str
    timezone: str
    days: list[CashReconciliationDayDto]


class CashCustodyBalanceDto(BaseModel):
    staff_member_id: uuid.UUID
    currency: str
    outstanding: Money
    claimed_unverified_handovers: Money
    pending_spending: Money
    in_transit_out: Money = Decimal(0)
    in_transit_in: Money = Decimal(0)
    pending_floats: Money = Decimal(0)
    approved_retention: Money = Decimal(0)  # currently authorised to keep (full-remittance exception)
    as_of: datetime


class CashSupervisorSummaryDto(BaseModel):
    """One custodian x currency over a tenant-local period: the daily reconciliation, totalled.
    closing_outstanding = opening + floats_issued + collections - approved_spending - verified_handovers."""

    staff_member_id: uuid.UUID
    staff_name: str
    currency: str
    period_from: date
    period_to: date
    opening: Money
    floats_issued: Money
    collections: Money
    transfers_in: Money = Decimal(0)
    transfers_out: Money = Decimal(0)
    approved_spending: Money
    verified_handovers: Money
    adjustments: Money = Decimal(0)
    written_off: Money = Decimal(0)
    closing_outstanding: Money
    claimed_unverified_handovers: Money
    pending_spending: Money
    unverified_collections: Money


# --- profitability ------------------------------------------------------------------------------------------
class ProfitabilityRowDto(BaseModel):
    group_key: uuid.UUID | None  # None = costs not attributable to this grouping
    label: str
    currency: str
    revenue: Money  # used hours (approved machine reports) + expired hours when counted as earned, at order prices
    expired_revenue: Money = Decimal(0)  # the expired-hours part of `revenue` (0 when expired hours are not earned)
    net_revenue: Money
    expense_cost: Money
    fuel_cost: Money
    direct_cost: Money
    margin: Money
    cost_by_category: dict[str, Money]


class ProfitabilityDto(BaseModel):
    group_by: Literal["MACHINE", "CUSTOMER"]
    period_from: date
    period_to: date
    timezone: str
    rows: list[ProfitabilityRowDto]


# --- revenue ------------------------------------------------------------------------------------------------
class UnusedHoursMovementDto(BaseModel):
    """Money value of customers' unused hours (owed as work), each hour at its order's price:
    opening + activated + corrections - cancelled - used - expired - refunded = closing."""

    opening: Money
    activated: Money = Field(description="Hours that became usable (verified payment or approved credit)")
    corrections: Money = Field(description="Approved corrections, net (given back less taken away)")
    cancelled: Money = Field(description="Hours withdrawn by approved cancellations")
    used: Money
    expired: Money
    refunded: Money
    closing: Money


class UnpaidCreditMovementDto(BaseModel):
    """Credit invoices still owed: opening + invoiced - paid (verified) = closing."""

    opening: Money
    invoiced: Money
    paid: Money
    closing: Money


class RevenueSummaryDto(BaseModel):
    currency: str
    sold: Money = Field(description="Hours orders placed in the period, not cancelled")
    sold_hours: Decimal
    earned_used: Money = Field(description="Hours used in approved machine reports x their order's price")
    earned_expired: Money = Field(description="Hours that expired unused (0 when expired hours are not earned)")
    expired: Money = Field(description="Value of hours that expired, whether or not counted as earned")
    earned: Money = Field(description="earned_used + earned_expired")
    refunded: Money = Field(description="Unused hours refunded, at their order's price")
    collected_verified: Money = Field(description="Customer payments received in the period and verified")
    collected_awaiting: Money = Field(description="Customer payments received in the period, not yet verified")
    field_cash_held: Money = Field(description="Cash with field staff at the end of the period")
    field_cash_handed_over: Money = Field(description="Handed over to the office, awaiting its check, at the end")
    unused: UnusedHoursMovementDto
    unpaid_credit: UnpaidCreditMovementDto


class RevenueRowDto(BaseModel):
    key: uuid.UUID
    label: str
    currency: str
    sold: Money
    earned_used: Money
    earned_expired: Money
    earned: Money
    unused_closing: Money
    unpaid_credit_closing: Money | None = Field(description="Customers only; null by machine")


class RevenueDto(BaseModel):
    period_from: date
    period_to: date
    timezone: str
    expired_hours_earned: bool = Field(description="The company counts expired hours as earned")
    summaries: list[RevenueSummaryDto]
    by_customer: list[RevenueRowDto]
    by_machine: list[RevenueRowDto]
