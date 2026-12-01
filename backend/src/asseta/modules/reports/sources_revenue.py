"""Revenue report exports: the summary (sold, earned, collected, still owed either way) and the same figures per
customer or per machine. Both read the Revenue service the web and Owner apps show (`getRevenue`)."""

from datetime import datetime
from typing import Any, Literal

from pydantic import ConfigDict, Field
from sqlalchemy.orm import Session

from asseta.modules.finance.common import local_date, tenant_settings
from asseta.modules.finance.revenue import RevenueService
from asseta.modules.identity.catalog import PermissionScope as S
from asseta.modules.identity.principal import RequestContext
from asseta.modules.reports.definitions import ReportColumn as C
from asseta.modules.reports.definitions import ReportDefinition
from asseta.modules.reports.sources_hours import _Period


def _revenue(session: Session, ctx: RequestContext, now: datetime, f: _Period) -> Any:
    assert ctx.tenant_id is not None
    today = local_date(tenant_settings(session, ctx.tenant_id).timezone, now)
    return RevenueService(session, ctx, now).report(f.period_from or today.replace(day=1), f.period_to or today)


def _summary(session: Session, ctx: RequestContext, now: datetime, f: Any, limit: int) -> list[dict[str, Any]]:
    report = _revenue(session, ctx, now, f)
    rows: list[dict[str, Any]] = []
    for s in report.summaries:
        expired_label = "Earned: hours expired" if report.expired_hours_earned else "Hours expired (not counted)"
        lines = (
            ("Sold", "Hours orders", s.sold),
            ("Earned", "Hours used", s.earned_used),
            ("Earned", expired_label, s.expired),
            ("Earned", "Total earned", s.earned),
            ("Earned", "Refunded", s.refunded),
            ("Collected", "Verified by the office", s.collected_verified),
            ("Collected", "Awaiting verification", s.collected_awaiting),
            ("Collected", "Cash still with field staff (end)", s.field_cash_held),
            ("Collected", "Handed over, not yet checked (end)", s.field_cash_handed_over),
            ("Unused hours (owed as work)", "At the start", s.unused.opening),
            ("Unused hours (owed as work)", "Activated", s.unused.activated),
            ("Unused hours (owed as work)", "Corrections", s.unused.corrections),
            ("Unused hours (owed as work)", "Cancelled", s.unused.cancelled),
            ("Unused hours (owed as work)", "Used", s.unused.used),
            ("Unused hours (owed as work)", "Expired", s.unused.expired),
            ("Unused hours (owed as work)", "Refunded", s.unused.refunded),
            ("Unused hours (owed as work)", "At the end", s.unused.closing),
            ("Unpaid credit (owed to us)", "At the start", s.unpaid_credit.opening),
            ("Unpaid credit (owed to us)", "Invoiced", s.unpaid_credit.invoiced),
            ("Unpaid credit (owed to us)", "Paid", s.unpaid_credit.paid),
            ("Unpaid credit (owed to us)", "At the end", s.unpaid_credit.closing),
        )
        rows += [{"section": a, "line": b, "currency": s.currency, "amount": v} for a, b, v in lines]
    return rows[: limit + 1]


class RevenueByFilters(_Period):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    group_by: Literal["CUSTOMER", "MACHINE"] = Field(default="CUSTOMER", description="Per customer or per machine")


def _by(session: Session, ctx: RequestContext, now: datetime, f: Any, limit: int) -> list[dict[str, Any]]:
    report = _revenue(session, ctx, now, f)
    rows = report.by_customer if f.group_by == "CUSTOMER" else report.by_machine
    return [r.model_dump() for r in rows][: limit + 1]


REVENUE = ReportDefinition(
    code="revenue",
    title="Revenue",
    description="Sold, earned (hours used and expired), collected and still owed, as work or as money",
    scope=S.TENANT,
    permission="tenant.finance.report",
    columns=(
        C("section", "Section", width=1.6),
        C("line", "Line", width=1.8),
        C("currency", "Currency", width=0.6),
        C("amount", "Amount", "money"),
    ),
    source=_summary,
    filters=_Period,
    list_operation="getRevenue",
    landscape=False,
    notes=(
        "Each hour is valued at its order's price. Unused hours: start + activated + corrections - cancelled - used "
        "- expired - refunded = end. Unpaid credit: start + invoiced - paid (verified) = end.",
    ),
)

REVENUE_BY = ReportDefinition(
    code="revenue_by",
    title="Revenue by customer or machine",
    description="Sold, earned and still owed per customer or per machine",
    scope=S.TENANT,
    permission="tenant.finance.report",
    columns=(
        C("label", "Customer / machine", width=1.8),
        C("currency", "Currency", width=0.6),
        C("sold", "Sold", "money"),
        C("earned_used", "Earned: used", "money"),
        C("earned_expired", "Earned: expired", "money"),
        C("earned", "Earned", "money"),
        C("unused_closing", "Unused hours (end)", "money"),
        C("unpaid_credit_closing", "Unpaid credit (end)", "money"),
    ),
    source=_by,
    filters=RevenueByFilters,
    list_operation="getRevenue",
    notes=("Used hours count on the machine that did the work; other figures on the machine the hours are on.",),
)
