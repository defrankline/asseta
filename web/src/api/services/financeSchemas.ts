/**
 * Runtime (Yup) response schemas for tenant hire finance: customer payments, balances, statements,
 * cash custody, handovers, reconciliation and profitability.
 * Money values are decimal strings and stay strings.
 */
import { array, mixed, object, string, type Schema } from 'yup';
import type {
  CashCustodyBalanceDto,
  CashCustodyEntryDto,
  CashHandoverDto,
  CashReconciliationDto,
  CashSupervisorSummaryDto,
  CustodyEntryType,
  CustomerBalanceDto,
  CustomerPaymentDto,
  CustomerStatementDto,
  HirePaymentMethod,
  ProfitabilityDto,
  ProfitabilityGroupBy,
  RevenueDto,
  SettlementStatus,
  StatementLineKind,
} from '../types';
import type { RemittanceEvidenceStatus } from '../custodyTypes';
import type { RemittanceMethod } from '../custodyTypes';
import { bool, id, int, nullableId, nullableOneOf, nullableText, oneOf, text } from './schemaKit';

export const PAYMENT_METHODS: readonly HirePaymentMethod[] = ['CASH', 'BANK', 'MOBILE_MONEY'];
export const SETTLEMENT_STATUSES: readonly SettlementStatus[] = ['CLAIMED', 'VERIFIED', 'REJECTED'];
export const STATEMENT_KINDS: readonly StatementLineKind[] = ['INVOICE', 'PAYMENT'];
export const FLOAT_ACK_STATUSES: readonly CashCustodyEntryDto['ack_status'][] = [
  'NOT_REQUIRED',
  'PENDING',
  'ACKNOWLEDGED',
  'DISPUTED',
];
export const CUSTODY_ENTRY_TYPES: readonly CustodyEntryType[] = ['OPENING_BALANCE', 'FLOAT_ISSUED'];
/** DEC-031 D2: how a remittance reached the company. */
export const REMITTANCE_METHODS: readonly RemittanceMethod[] = [
  'CASH_TO_OFFICE',
  'BANK_DEPOSIT',
  'MOBILE_MONEY',
];
/** By machine and by customer (ADR-008 dropped the per-job grouping). */
export const GROUP_BYS: readonly ProfitabilityGroupBy[] = ['MACHINE', 'CUSTOMER'];

export const customerPaymentSchema: Schema<CustomerPaymentDto> = object({
  id: id(),
  customer_id: id(),
  client_id: nullableId(),
  amount: text(),
  currency: text(),
  method: oneOf(PAYMENT_METHODS),
  reference: nullableText(),
  received_at: text(),
  received_by_staff_id: nullableId(),
  status: oneOf(SETTLEMENT_STATUSES),
  note: nullableText(),
  source: text(),
  recorded_by: nullableId(),
  recorded_at: text(),
  verified_by: nullableId(),
  verified_at: nullableText(),
  decision_note: nullableText(),
  reversed_at: string().nullable().default(null),
  reversal_id: string().nullable().default(null),
  collection_number: nullableText().default(null),
  purchase_links: array(
    object({ purchase_id: id(), purchase_number: text(), amount: text() }),
  ).default([]),
  verified_automatically: nullableOneOf(['ON_HANDOVER', 'ON_RECORDING'] as const).default(null),
  verified_by_handover_id: string().nullable().default(null),
  verified_by_remittance_number: string().nullable().default(null),
  verifies_on_handover: bool().default(false),
});

export const customerBalanceSchema: Schema<CustomerBalanceDto> = object({
  customer_id: id(),
  currency: text(),
  invoiced: text(),
  verified_payments: text(),
  balance: text(),
  unallocated_credit: text(),
  claimed_unverified: text(),
  open_invoices: int(),
});

export const customerStatementSchema: Schema<CustomerStatementDto> = object({
  customer_id: id(),
  currency: text(),
  period_from: text(),
  period_to: text(),
  opening_balance: text(),
  lines: array(
    object({
      at: text(),
      kind: oneOf(STATEMENT_KINDS),
      reference: text(),
      description: text(),
      debit: text(),
      credit: text(),
      running_balance: text(),
    }),
  ).required(),
  total_debits: text(),
  total_credits: text(),
  closing_balance: text(),
  claimed_unverified: array(customerPaymentSchema).required(),
  claimed_unverified_total: text(),
});

export const custodyEntrySchema: Schema<CashCustodyEntryDto> = object({
  id: id(),
  staff_member_id: id(),
  entry_type: oneOf(CUSTODY_ENTRY_TYPES),
  amount: text(),
  currency: text(),
  occurred_at: text(),
  reference: nullableText(),
  note: nullableText(),
  ack_required: bool(),
  ack_status: oneOf(FLOAT_ACK_STATUSES),
  amount_received: nullableText(),
  acknowledged_by: nullableId(),
  acknowledged_at: nullableText(),
  created_by: nullableId(),
});

export const custodyBalanceSchema: Schema<CashCustodyBalanceDto> = object({
  staff_member_id: id(),
  currency: text(),
  outstanding: text(),
  claimed_unverified_handovers: text(),
  pending_spending: text(),
  in_transit_out: text(),
  in_transit_in: text(),
  pending_floats: text(),
  approved_retention: text(),
  as_of: text(),
});

export const EVIDENCE_STATUSES: readonly RemittanceEvidenceStatus[] = [
  'DECLARED',
  'SUPPORTED',
  'CONFIRMED',
];

const partialApprovalSchema = object({
  id: id(),
  status: oneOf(['PENDING', 'APPROVED', 'REJECTED'] as const),
  reason_id: nullableId(),
  reason: text(),
  created_by: nullableId(),
  created_by_name: nullableText().default(null),
  created_at: text(),
  decided_by: nullableId(),
  decided_by_name: nullableText().default(null),
  decided_at: nullableText(),
  decision_note: nullableText(),
});

export const handoverSchema: Schema<CashHandoverDto> = object({
  id: id(),
  client_id: nullableId(),
  staff_member_id: id(),
  amount: text(),
  currency: text(),
  handed_at: text(),
  reference: nullableText(),
  note: nullableText(),
  status: oneOf(SETTLEMENT_STATUSES),
  source: text(),
  recorded_by: nullableId(),
  recorded_at: text(),
  verified_by: nullableId(),
  verified_at: nullableText(),
  decision_note: nullableText(),
  amount_received: nullableText(),
  expected_balance: nullableText(),
  partial_shortfall: nullableText(),
  method: nullableOneOf(REMITTANCE_METHODS).optional(),
  deposit_account_id: nullableId().optional(),
  deposit_account_name: nullableText().optional(),
  evidence_attachment_ids: array(string().required()).default([]),
  remittance_number: nullableText().default(null),
  evidence_status: nullableOneOf(EVIDENCE_STATUSES).default(null),
  outstanding_difference: nullableText().default(null),
  partial_approval: partialApprovalSchema.nullable().default(null),
});

export const reconciliationSchema: Schema<CashReconciliationDto> = object({
  staff_member_id: id(),
  currency: text(),
  timezone: text(),
  days: array(
    object({
      day: text(),
      opening: text(),
      floats_issued: text(),
      collections: text(),
      approved_spending: text(),
      verified_handovers: text(),
      outstanding: text(),
      claimed_unverified_handovers: text(),
      pending_spending: text(),
      unverified_collections: text(),
      outstanding_if_claims_verified: text(),
      transfers_in: text(),
      transfers_out: text(),
      adjustments: text(),
      written_off: text(),
      in_transit_out: text(),
      in_transit_in: text(),
      pending_floats: text(),
      pending_adjustments: text(),
    }),
  ).required(),
});

export const supervisorSummarySchema: Schema<CashSupervisorSummaryDto> = object({
  staff_member_id: id(),
  staff_name: text(),
  currency: text(),
  period_from: text(),
  period_to: text(),
  opening: text(),
  floats_issued: text(),
  collections: text(),
  approved_spending: text(),
  verified_handovers: text(),
  closing_outstanding: text(),
  claimed_unverified_handovers: text(),
  pending_spending: text(),
  unverified_collections: text(),
  transfers_in: text(),
  transfers_out: text(),
  adjustments: text(),
  written_off: text(),
});

function isStringRecord(value: unknown): value is Record<string, string> {
  return (
    typeof value === 'object' &&
    value !== null &&
    !Array.isArray(value) &&
    Object.values(value).every((v) => typeof v === 'string')
  );
}

export const profitabilitySchema: Schema<ProfitabilityDto> = object({
  group_by: oneOf(GROUP_BYS),
  period_from: text(),
  period_to: text(),
  timezone: text(),
  rows: array(
    object({
      group_key: string().nullable().defined(),
      label: text(),
      currency: text(),
      revenue: text(),
      expired_revenue: text().default('0'),
      net_revenue: text(),
      expense_cost: text(),
      fuel_cost: text(),
      direct_cost: text(),
      margin: text(),
      cost_by_category: mixed<Record<string, string>>(isStringRecord).required(),
    }),
  ).required(),
});

const revenueRowSchema = object({
  key: id(),
  label: text(),
  currency: text(),
  sold: text(),
  earned_used: text(),
  earned_expired: text(),
  earned: text(),
  unused_closing: text(),
  unpaid_credit_closing: nullableText().default(null),
});

/** Revenue (getRevenue): per currency, never summed across currencies. */
export const revenueSchema: Schema<RevenueDto> = object({
  period_from: text(),
  period_to: text(),
  timezone: text(),
  expired_hours_earned: bool(),
  summaries: array(
    object({
      currency: text(),
      sold: text(),
      sold_hours: text(),
      earned_used: text(),
      earned_expired: text(),
      expired: text(),
      earned: text(),
      refunded: text(),
      collected_verified: text(),
      collected_awaiting: text(),
      field_cash_held: text(),
      field_cash_handed_over: text(),
      unused: object({
        opening: text(),
        activated: text(),
        corrections: text(),
        cancelled: text(),
        used: text(),
        expired: text(),
        refunded: text(),
        closing: text(),
      }),
      unpaid_credit: object({
        opening: text(),
        invoiced: text(),
        paid: text(),
        closing: text(),
      }),
    }),
  ).required(),
  by_customer: array(revenueRowSchema).required(),
  by_machine: array(revenueRowSchema).required(),
});
