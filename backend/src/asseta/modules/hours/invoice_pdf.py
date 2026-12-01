"""Credit invoice as a PDF (to print or send to the customer): who it is from and to, the invoice and order numbers,
issue and due dates, the hours line (machine, hours, rate, amount), the payments recorded so far and the balance due,
and the company accounts to pay into. Same layout as the other Asseta documents (report header and footer)."""

from decimal import Decimal

from asseta.modules.customers.models import Customer
from asseta.modules.finance.deposit_models import CompanyDepositAccount
from asseta.modules.hours.dto import CreditInvoiceDto
from asseta.modules.reports.definitions import ReportEnv, format_value
from asseta.modules.reports.render import PdfColumn, PdfSection, document_pdf
from asseta.modules.tenancy.models import Tenant

STATUS = {"UNPAID": "Unpaid", "PART_PAID": "Part paid", "PAID": "Paid", "CANCELLED": "Cancelled"}
METHOD = {"CASH": "Cash", "BANK": "Bank", "MOBILE_MONEY": "Mobile money"}


def _money(amount: Decimal, currency: str, tz: str) -> str:
    return f"{currency} {format_value(amount, 'money', tz, human=True)}"


def _hours(value: Decimal) -> str:
    text = format(value.normalize(), "f") if value == value.to_integral() else format(value, "f").rstrip("0")
    return text.rstrip(".")


def credit_invoice_pdf(
    dto: CreditInvoiceDto,
    tenant: Tenant | None,
    customer: Customer | None,
    accounts: list[CompanyDepositAccount],
    env: ReportEnv,
) -> bytes:
    tz, cur = env.timezone, dto.currency
    status = STATUS.get(str(dto.status), str(dto.status))
    if dto.overdue and str(dto.status) in ("UNPAID", "PART_PAID"):
        status += f", overdue {dto.days_overdue} day{'s' if dto.days_overdue != 1 else ''}"
    meta: list[str] = []
    if tenant is not None:
        reg = f" (reg. {tenant.registration_number})" if tenant.registration_number else ""
        meta.append(f"From: {tenant.legal_name}{reg}")
        contact = ", ".join(x for x in (tenant.contact_phone, tenant.contact_email) if x)
        if contact:
            meta.append(f"         {contact}")
    to = customer.name if customer is not None else (dto.customer_name or str(dto.customer_id))
    meta.append(f"Bill to: {to}" + (f" (TIN {customer.tax_id})" if customer is not None and customer.tax_id else ""))
    if customer is not None:
        contact = ", ".join(x for x in (customer.contact_name, customer.contact_phone, customer.contact_email) if x)
        if contact:
            meta.append(f"         {contact}")
    meta += [
        f"Invoice number: {dto.invoice_number}",
        f"Order: {dto.purchase_number or dto.purchase_id}",
        f"Issued: {format_value(dto.issued_at, 'instant', tz, human=True)}",
        f"Due: {dto.due_date.isoformat()} ({dto.payment_terms_days} days)",
        f"Status: {status}",
    ]
    summary = [
        ("Amount", _money(dto.amount, cur, tz)),
        ("Paid", _money(dto.paid, cur, tz)),
        ("Balance due", _money(dto.balance, cur, tz)),
    ]
    machine = " - ".join(x for x in (dto.machine_code, dto.machine_name) if x) or "-"
    sections = [
        PdfSection(
            "Invoice",
            (
                PdfColumn("Description", 40),
                PdfColumn("Hours", 10, True),
                PdfColumn("Rate per hour", 16, True),
                PdfColumn("Amount", 18, True),
            ),
            [
                [
                    f"Machine hire hours on credit - {machine}",
                    _hours(dto.hours),
                    _money(dto.unit_price, cur, tz),
                    _money(dto.amount, cur, tz),
                ]
            ],
        )
    ]
    payments = [p for p in dto.payments if p.counts]
    if payments:
        sections.append(
            PdfSection(
                "Payments received",
                (
                    PdfColumn("Date", 18),
                    PdfColumn("Number", 16),
                    PdfColumn("Method", 14),
                    PdfColumn("Reference", 18),
                    PdfColumn("Amount", 18, True),
                ),
                [
                    [
                        format_value(p.received_at, "instant", tz, human=True),
                        p.collection_number or "-",
                        METHOD.get(str(p.method), str(p.method)),
                        p.reference or "-",
                        _money(p.amount, cur, tz),
                    ]
                    for p in payments
                ],
            )
        )
    if accounts and dto.balance > 0:
        sections.append(
            PdfSection(
                "Pay into",
                (PdfColumn("Account", 30), PdfColumn("Bank / operator", 24), PdfColumn("Account number", 20)),
                [[a.name, a.institution or "-", a.account_number_masked or "-"] for a in accounts],
            )
        )
    return document_pdf(f"Credit invoice {dto.invoice_number}", env, meta, summary, sections)
