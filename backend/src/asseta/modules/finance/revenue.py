"""Revenue for a tenant-local period, per currency (never mixed): what was sold, earned, collected and is still owed
either way. A read model over the hours orders, the hours ledger, customer payments, credit invoices and cash
custody (nothing stored).

- Sold: hours orders placed in the period (not cancelled), at their amount.
- Earned: hours used in approved machine reports, plus hours that expired unused when the company counts expired
  hours as earned (CUSTOMER_HOURS.expired_hours_earned). Each hour at its order's effective price, dated when the
  ledger entry was written. Used hours belong to the machine that did the work (the report's machine); every other
  movement to the machine the hours are on.
- Collected: customer payments received in the period, verified or still awaiting verification (not rejected, not
  reversed); and, at the end of the period, cash still with field staff and cash handed over awaiting the office.
- Unused hours (owed as work): the value of activated hours not yet used. Every ledger entry is valued and rounded
  once, so opening + movements = closing always holds. Transfers move value between machines and net to zero.
- Unpaid credit (owed to us): credit invoices less their verified payments, as on the customer statement."""

import uuid
from collections import defaultdict
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import date, datetime
from decimal import Decimal

from sqlalchemy import ColumnElement, and_, func, select
from sqlalchemy.orm import Session

from asseta.core.money import quantize
from asseta.modules.customers.models import Customer
from asseta.modules.finance.cash_service import CashCustodyService
from asseta.modules.finance.common import ZERO, local_bounds, tenant_settings
from asseta.modules.finance.dto import (
    RevenueDto,
    RevenueRowDto,
    RevenueSummaryDto,
    UnpaidCreditMovementDto,
    UnusedHoursMovementDto,
)
from asseta.modules.finance.models import CustomerPayment, SettlementStatus
from asseta.modules.fleet.models import Machine
from asseta.modules.hours.engine import hours_policy
from asseta.modules.hours.models import (
    SIGN,
    CreditInvoice,
    CreditInvoicePayment,
    HoursLedgerEntry,
    HoursPurchase,
    LedgerEntryType,
)
from asseta.modules.identity.principal import RequestContext
from asseta.modules.machine_reports.models import MachineReport
from asseta.modules.platform_billing.models_commercial import Currency

T = LedgerEntryType
# Unused-hours movement each ledger entry type feeds (transfers net to zero tenant-wide).
_MOVEMENT: dict[LedgerEntryType, str] = {
    T.ACTIVATED: "activated",
    T.CORRECTION_ADD: "corrections",
    T.CORRECTION_DEDUCT: "corrections",
    T.REVERSAL: "cancelled",
    T.CONSUMED: "used",
    T.EXPIRED: "expired",
    T.REFUNDED: "refunded",
}


@dataclass
class _Row:
    sold: Decimal = ZERO
    used: Decimal = ZERO
    expired: Decimal = ZERO
    unused: Decimal = ZERO
    credit: Decimal = ZERO


@dataclass
class _Totals:
    sold: Decimal = ZERO
    sold_hours: Decimal = ZERO
    collected_verified: Decimal = ZERO
    collected_awaiting: Decimal = ZERO
    unused: dict[str, Decimal] = field(default_factory=lambda: defaultdict(lambda: ZERO))
    credit: dict[str, Decimal] = field(default_factory=lambda: defaultdict(lambda: ZERO))


def _counted_payment() -> ColumnElement[bool]:
    return and_(CustomerPayment.status != SettlementStatus.REJECTED, CustomerPayment.reversed_at.is_(None))


class RevenueService:
    def __init__(self, session: Session, ctx: RequestContext, now: datetime):
        assert ctx.tenant_id is not None
        self._s, self._ctx, self._tid, self._now = session, ctx, ctx.tenant_id, now

    def report(self, first: date, last: date) -> RevenueDto:
        tz = tenant_settings(self._s, self._tid).timezone
        start, end = local_bounds(tz, first, last)
        expired_earned = hours_policy(self._s, self._tid, self._now).policy.expired_hours_earned
        units = {c: int(m) for c, m in self._s.execute(select(Currency.code, Currency.minor_units)).tuples()}
        totals: dict[str, _Totals] = defaultdict(_Totals)
        customers: dict[tuple[uuid.UUID, str], _Row] = defaultdict(_Row)
        machines: dict[tuple[uuid.UUID, str], _Row] = defaultdict(_Row)

        # Sold: orders placed in the period, not cancelled.
        for customer_id, machine_id, currency, hours, amount in self._s.execute(
            select(
                HoursPurchase.customer_id,
                HoursPurchase.machine_id,
                HoursPurchase.currency,
                HoursPurchase.hours,
                HoursPurchase.amount,
            ).where(
                HoursPurchase.cancelled_at.is_(None),
                HoursPurchase.created_at >= start,
                HoursPurchase.created_at < end,
            )
        ).tuples():
            t = totals[currency]
            t.sold += amount
            t.sold_hours += hours
            customers[(customer_id, currency)].sold += amount
            machines[(machine_id, currency)].sold += amount

        # Unused hours and earned: every ledger entry up to the end of the period, valued at its order's price.
        for entry_type, hours, at, customer_id, machine_id, report_machine, currency, rate in self._s.execute(
            select(
                HoursLedgerEntry.entry_type,
                HoursLedgerEntry.hours,
                HoursLedgerEntry.occurred_at,
                HoursLedgerEntry.customer_id,
                HoursLedgerEntry.machine_id,
                MachineReport.machine_id,
                HoursPurchase.currency,
                HoursPurchase.effective_rate,
            )
            .join(HoursPurchase, HoursPurchase.id == HoursLedgerEntry.purchase_id)
            .outerjoin(MachineReport, MachineReport.id == HoursLedgerEntry.machine_report_id)
            .where(HoursLedgerEntry.occurred_at < end)
        ).tuples():
            value = SIGN[entry_type] * quantize(hours * rate, units.get(currency, 2))
            customers[(customer_id, currency)].unused += value
            machines[(machine_id, currency)].unused += value
            t = totals[currency]
            if at < start:
                t.unused["opening"] += value
                continue
            movement = _MOVEMENT.get(entry_type)
            if movement is not None:
                t.unused[movement] += abs(value) if movement != "corrections" else value
            if entry_type is T.CONSUMED:
                customers[(customer_id, currency)].used -= value
                machines[(report_machine or machine_id, currency)].used -= value
            elif entry_type is T.EXPIRED:
                customers[(customer_id, currency)].expired -= value
                machines[(machine_id, currency)].expired -= value

        # Collected: payments received in the period.
        for currency, status, amount in self._s.execute(
            select(CustomerPayment.currency, CustomerPayment.status, func.sum(CustomerPayment.amount))
            .where(_counted_payment(), CustomerPayment.received_at >= start, CustomerPayment.received_at < end)
            .group_by(CustomerPayment.currency, CustomerPayment.status)
        ).tuples():
            t = totals[currency]
            if status == SettlementStatus.VERIFIED:
                t.collected_verified += amount
            else:
                t.collected_awaiting += amount

        self._credit(start, end, totals, customers)
        field_cash = CashCustodyService(self._s, self._ctx, self._now).field_cash_at(end)
        for currency in field_cash:  # a currency only held as cash still gets its summary
            totals.setdefault(currency, _Totals())

        summaries = [
            self._summary(currency, t, field_cash.get(currency, (ZERO, ZERO)), expired_earned)
            for currency, t in sorted(totals.items())
        ]
        return RevenueDto(
            period_from=first,
            period_to=last,
            timezone=tz,
            expired_hours_earned=expired_earned,
            summaries=summaries,
            by_customer=self._rows(customers, self._customer_labels, expired_earned, with_credit=True),
            by_machine=self._rows(machines, self._machine_labels, expired_earned, with_credit=False),
        )

    def _credit(
        self,
        start: datetime,
        end: datetime,
        totals: dict[str, _Totals],
        customers: dict[tuple[uuid.UUID, str], _Row],
    ) -> None:
        open_invoice = (
            HoursPurchase.id == CreditInvoice.purchase_id,
            HoursPurchase.cancelled_at.is_(None),
            CreditInvoice.rejected_at.is_(None),
        )
        for customer_id, currency, at, amount in self._s.execute(
            select(CreditInvoice.customer_id, CreditInvoice.currency, CreditInvoice.issued_at, CreditInvoice.amount)
            .join(HoursPurchase, open_invoice[0])
            .where(*open_invoice[1:], CreditInvoice.issued_at < end)
        ).tuples():
            totals[currency].credit["opening" if at < start else "invoiced"] += amount
            customers[(customer_id, currency)].credit += amount
        for customer_id, currency, at, amount in self._s.execute(
            select(
                CreditInvoice.customer_id,
                CreditInvoice.currency,
                CustomerPayment.received_at,
                CreditInvoicePayment.amount,
            )
            .join(CustomerPayment, CustomerPayment.id == CreditInvoicePayment.payment_id)
            .join(CreditInvoice, CreditInvoice.id == CreditInvoicePayment.invoice_id)
            .join(HoursPurchase, open_invoice[0])
            .where(
                *open_invoice[1:],
                CustomerPayment.status == SettlementStatus.VERIFIED,
                CustomerPayment.reversed_at.is_(None),
                CustomerPayment.received_at < end,
            )
        ).tuples():
            if at < start:
                totals[currency].credit["opening"] -= amount
            else:
                totals[currency].credit["paid"] += amount
            customers[(customer_id, currency)].credit -= amount

    @staticmethod
    def _summary(
        currency: str, t: _Totals, field_cash: tuple[Decimal, Decimal], expired_earned: bool
    ) -> RevenueSummaryDto:
        u, c = t.unused, t.credit
        earned_expired = u["expired"] if expired_earned else ZERO
        closing = (
            u["opening"] + u["activated"] + u["corrections"] - u["cancelled"] - u["used"] - u["expired"] - u["refunded"]
        )
        return RevenueSummaryDto(
            currency=currency,
            sold=t.sold,
            sold_hours=t.sold_hours,
            earned_used=u["used"],
            earned_expired=earned_expired,
            expired=u["expired"],
            earned=u["used"] + earned_expired,
            refunded=u["refunded"],
            collected_verified=t.collected_verified,
            collected_awaiting=t.collected_awaiting,
            field_cash_held=field_cash[0],
            field_cash_handed_over=field_cash[1],
            unused=UnusedHoursMovementDto(
                opening=u["opening"],
                activated=u["activated"],
                corrections=u["corrections"],
                cancelled=u["cancelled"],
                used=u["used"],
                expired=u["expired"],
                refunded=u["refunded"],
                closing=closing,
            ),
            unpaid_credit=UnpaidCreditMovementDto(
                opening=c["opening"],
                invoiced=c["invoiced"],
                paid=c["paid"],
                closing=c["opening"] + c["invoiced"] - c["paid"],
            ),
        )

    def _customer_labels(self, ids: set[uuid.UUID]) -> dict[uuid.UUID, str]:
        return dict(self._s.execute(select(Customer.id, Customer.name).where(Customer.id.in_(ids))).tuples().all())

    def _machine_labels(self, ids: set[uuid.UUID]) -> dict[uuid.UUID, str]:
        rows = self._s.execute(select(Machine.id, Machine.asset_code, Machine.name).where(Machine.id.in_(ids)))
        return {i: f"{code} {name}" for i, code, name in rows.tuples()}

    @staticmethod
    def _rows(
        rows: dict[tuple[uuid.UUID, str], _Row],
        labels_of: Callable[[set[uuid.UUID]], dict[uuid.UUID, str]],
        expired_earned: bool,
        with_credit: bool,
    ) -> list[RevenueRowDto]:
        live = {
            k: r for k, r in rows.items() if r.sold or r.used or r.expired or r.unused or (with_credit and r.credit)
        }
        labels: dict[uuid.UUID, str] = labels_of({k for k, _ in live}) if live else {}
        out = []
        for (key, currency), r in live.items():
            earned_expired = r.expired if expired_earned else ZERO
            out.append(
                RevenueRowDto(
                    key=key,
                    label=labels.get(key, ""),
                    currency=currency,
                    sold=r.sold,
                    earned_used=r.used,
                    earned_expired=earned_expired,
                    earned=r.used + earned_expired,
                    unused_closing=r.unused,
                    unpaid_credit_closing=r.credit if with_credit else None,
                )
            )
        return sorted(out, key=lambda r: (r.currency, -r.earned, r.label))
