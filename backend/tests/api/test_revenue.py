"""Revenue report: sold, earned (used + expired when the company counts it), collected (verified / awaiting, cash with
field staff / handed over) and what is still owed either way, per currency; opening + movements = closing."""

from datetime import timedelta
from decimal import Decimal
from typing import Any
from zoneinfo import ZoneInfo

from asseta.core.db import get_sessionmaker
from asseta.modules.hours.expiry import run_hours_expiry
from tests.support.api import Api
from tests.support.finance import FinCtx
from tests.support.hours import RATE, hours_policy, purchase
from tests.support.machine_reports import T, bought, cust, customer, later, ok, report_body, setup_reports, submit

REVENUE = f"{T}/finance/revenue"
PROFIT = f"{T}/finance/profitability"


def _report(f: FinCtx, first: str, last: str) -> dict[str, Any]:
    out: dict[str, Any] = ok(f.accountant.get(REVENUE, **{"from": first, "to": last}))
    return out


def _tzs(report: dict[str, Any]) -> dict[str, Any]:
    [summary] = [s for s in report["summaries"] if s["currency"] == "TZS"]
    out: dict[str, Any] = summary
    return out


def _d(values: dict[str, Any], *keys: str) -> tuple[Decimal, ...]:
    return tuple(Decimal(values[k]) for k in keys)


def test_revenue_sold_earned_collected_and_owed(api: Api) -> None:
    ctx = setup_reports(api)
    f, m = ctx.f, ctx.machine_id
    day0 = api.clock.now.astimezone(ZoneInfo("Africa/Dar_es_Salaam")).date()
    first, last = str(day0 - timedelta(days=1)), str(day0 + timedelta(days=20))

    bought(api, f, 7)  # bank, verified: 7 h activated
    hours_policy(f, expiry_days=10)
    second = customer(f, "C2", "Second Ltd")
    bought(api, f, 2, customer_id=second)  # expires after 10 days, unused
    # A cash sale by the supervisor: claimed (awaiting the office), the cash is with the supervisor.
    purchase(api, f.supervisor, f, "1", pay=str(RATE), method="CASH", staff_id=f.sup_staff_id)

    rep = submit(f.supervisor, report_body(m, "1006", later(api, 6), [cust(f.customer_id, 6)]))
    ok(f.manager.post(f"{T}/machine-reports/{rep['id']}/approve", {}))
    run_hours_expiry(get_sessionmaker(), api.clock.now + timedelta(days=11))

    report = _report(f, first, last)
    assert report["expired_hours_earned"] is True
    s = _tzs(report)
    assert _d(s, "sold", "sold_hours") == (10 * RATE, 10)
    assert _d(s, "earned_used", "earned_expired", "expired", "earned", "refunded") == (
        6 * RATE,
        2 * RATE,
        2 * RATE,
        8 * RATE,
        0,
    )
    assert _d(s, "collected_verified", "collected_awaiting") == (9 * RATE, RATE)
    assert _d(s, "field_cash_held", "field_cash_handed_over") == (RATE, 0)
    assert _d(s["unused"], "opening", "activated", "used", "expired", "closing") == (
        0,
        9 * RATE,
        6 * RATE,
        2 * RATE,
        RATE,
    )
    assert _d(s["unpaid_credit"], "opening", "invoiced", "paid", "closing") == (0, 0, 0, 0)

    customers = {r["label"]: r for r in report["by_customer"]}
    assert _d(customers["Road Builders Ltd"], "earned_used", "earned", "unused_closing") == (6 * RATE, 6 * RATE, RATE)
    assert _d(customers["Second Ltd"], "earned_expired", "earned", "unused_closing") == (2 * RATE, 2 * RATE, 0)
    [machine] = report["by_machine"]
    assert _d(machine, "sold", "earned") == (10 * RATE, 8 * RATE) and machine["unpaid_credit_closing"] is None

    # Expired hours count in profitability too, while the company counts them as earned.
    profit = ok(f.accountant.get(PROFIT, group_by="CUSTOMER", **{"from": first, "to": last}))
    second_row = next(r for r in profit["rows"] if r["label"] == "Second Ltd")
    assert _d(second_row, "revenue", "expired_revenue") == (2 * RATE, 2 * RATE)

    # Switched off: expired hours are shown but not earned.
    hours_policy(f, expired_hours_earned=False)
    off = _tzs(_report(f, first, last))
    assert _d(off, "earned_expired", "expired", "earned") == (0, 2 * RATE, 6 * RATE)
    profit = ok(f.accountant.get(PROFIT, group_by="CUSTOMER", **{"from": first, "to": last}))
    assert all(r["label"] != "Second Ltd" for r in profit["rows"])

    # A later period opens with what was left unused and moves nothing.
    after = _tzs(_report(f, str(day0 + timedelta(days=15)), str(day0 + timedelta(days=16))))
    assert _d(after["unused"], "opening", "closing") == (RATE, RATE)
    assert _d(after, "sold", "earned", "collected_verified") == (0, 0, 0)
    assert _d(after, "field_cash_held") == (RATE,)

    assert f.supervisor.get(REVENUE, **{"from": first, "to": last}).status_code == 403


def test_revenue_exports(api: Api) -> None:
    ctx = setup_reports(api)
    f = ctx.f
    bought(api, f, 3)
    day = str(api.clock.now.astimezone(ZoneInfo("Africa/Dar_es_Salaam")).date())
    csv = f.accountant.get(f"{T}/reports/revenue.csv", **{"from": day, "to": day})
    assert csv.status_code == 200, csv.text
    assert "Hours orders" in csv.text and str(3 * RATE) in csv.text
    by = f.accountant.get(f"{T}/reports/revenue_by.csv", group_by="MACHINE", **{"from": day, "to": day})
    assert by.status_code == 200 and "Unused hours (end)" in by.text
    pdf = f.accountant.get(f"{T}/reports/revenue.pdf", **{"from": day, "to": day})
    assert pdf.status_code == 200 and pdf.content.startswith(b"%PDF")
