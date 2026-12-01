import { array, boolean, mixed, object, string, type ObjectSchema } from 'yup';
import type { DepositAccountType, RemittanceMethod } from '../../../../api/custodyTypes';
import type {
  AttachmentDto,
  CashCustodyBalanceDto,
  CashHandoverDto,
  CashFloatIn,
  CashHandoverIn,
  CustodyEntryType,
} from '../../../../api/types';
import { CUSTODY_ENTRY_TYPES, REMITTANCE_METHODS } from '../../../../api/services/financeSchemas';
import { compareDecimal, formatMoney, isDecimalString, sumDecimals } from '../../../../utils/money';
import { positiveDecimalField } from '../../../platform/shared/validators';
import { optionalText, orNull, requiredInstant } from '../../shared/formRules';

export interface FloatValues {
  staff_member_id: string;
  entry_type: CustodyEntryType;
  amount: string;
  currency: string;
  occurred_at: string;
  reference: string;
  note: string;
}

export const ENTRY_TYPE_OPTIONS: readonly { value: CustodyEntryType; label: string }[] = [
  { value: 'FLOAT_ISSUED', label: 'Float issued' },
  { value: 'OPENING_BALANCE', label: 'Opening balance' },
];

export const floatSchema: ObjectSchema<FloatValues> = object({
  staff_member_id: string().required('Choose the supervisor'),
  entry_type: mixed<CustodyEntryType>().oneOf(CUSTODY_ENTRY_TYPES).required(),
  amount: positiveDecimalField('Amount'),
  currency: string().ensure(),
  occurred_at: requiredInstant('Issued at'),
  reference: optionalText('Reference', 120),
  note: optionalText('Note', 1000),
});

export function toFloatPayload(v: FloatValues): CashFloatIn {
  return {
    staff_member_id: v.staff_member_id,
    entry_type: v.entry_type,
    amount: v.amount.trim(),
    currency: orNull(v.currency),
    occurred_at: v.occurred_at,
    reference: orNull(v.reference),
    note: orNull(v.note),
  };
}

/** Remittance requirements of the CASH_CUSTODY policy in force (all off while the controls are off). */
export interface RemittanceRequirements {
  /** Bank and mobile-money handovers need a photo of the deposit slip or confirmation. */
  evidence: boolean;
  account: boolean;
}

export const NO_REMITTANCE_REQUIREMENTS: RemittanceRequirements = {
  evidence: false,
  account: false,
};

/** Effective CASH_CUSTODY values → what a remittance must carry (the master switch gates them all). */
export function remittanceRequirements(
  values: Readonly<Record<string, unknown>> | null,
): RemittanceRequirements {
  if (values?.enabled !== true) return NO_REMITTANCE_REQUIREMENTS;
  return {
    evidence: values.remittance_evidence_required === true,
    account: values.remittance_account_required === true,
  };
}

export const REMITTANCE_METHOD_OPTIONS: readonly { value: RemittanceMethod; label: string }[] = [
  { value: 'CASH_TO_OFFICE', label: 'Cash handed to the office' },
  { value: 'BANK_DEPOSIT', label: 'Bank deposit' },
  { value: 'MOBILE_MONEY', label: 'Mobile money' },
];

export const REMITTANCE_METHOD_LABELS: Readonly<Record<RemittanceMethod, string>> = {
  CASH_TO_OFFICE: 'Cash handed to the office',
  BANK_DEPOSIT: 'Bank deposit',
  MOBILE_MONEY: 'Mobile money',
};

/** The method a new handover starts with when the policy cannot be read (backend default). */
export const FALLBACK_REMITTANCE_METHOD: RemittanceMethod = 'BANK_DEPOSIT';

/** The account type a method pays into (mirrors the backend ACCOUNT_TYPE_METHOD). */
export const METHOD_ACCOUNT_TYPE: Readonly<Record<RemittanceMethod, DepositAccountType>> = {
  CASH_TO_OFFICE: 'CASH_OFFICE',
  BANK_DEPOSIT: 'BANK',
  MOBILE_MONEY: 'MOBILE_MONEY',
};

export const ACCOUNT_TYPE_METHOD: Readonly<Record<DepositAccountType, RemittanceMethod>> = {
  CASH_OFFICE: 'CASH_TO_OFFICE',
  BANK: 'BANK_DEPOSIT',
  MOBILE_MONEY: 'MOBILE_MONEY',
};

/** Bank and mobile-money remittances carry a slip or confirmation; cash to the office is counted there. */
export const hasSlip = (method: RemittanceMethod) => method !== 'CASH_TO_OFFICE';

/** Whether a remittance by `method` must carry a photo under the policy in force. */
export const evidenceRequired = (req: RemittanceRequirements, method: RemittanceMethod) =>
  req.evidence && hasSlip(method);

export const MAX_REMITTANCE_EVIDENCE = 10;

export const EVIDENCE_REQUIRED_TEXT =
  'Add a photo of the deposit slip or payment confirmation (needed for bank and mobile-money handovers)';
export const ACCOUNT_REQUIRED_TEXT =
  'Your organisation requires the company account the money was paid into';

/** One part of a split handover: its own method, account, photos and amount. */
export interface RemittancePart {
  /** Stable per part: the React key and the part's client_id. */
  key: string;
  method: RemittanceMethod;
  deposit_account_id: string;
  evidence: AttachmentDto[];
  amount: string;
}

export interface HandoverValues {
  staff_member_id: string;
  /** The whole amount (single handover); a split handover uses the parts' amounts. */
  amount: string;
  currency: string;
  method: RemittanceMethod;
  deposit_account_id: string;
  /** Uploaded immediately; only the ids are sent. */
  evidence: AttachmentDto[];
  handed_at: string;
  note: string;
  /** "Split into parts": e.g. part bank deposit, part cash to the office. */
  split: boolean;
  parts: RemittancePart[];
  /** Set from the custodian's balance when this remittance leaves cash behind under the full-balance policy. */
  partial_required: boolean;
  partial_reason_id: string;
  partial_reason: string;
}

export function newRemittancePart(
  key: string,
  method: RemittanceMethod,
  amount = '',
): RemittancePart {
  return { key, method, deposit_account_id: '', evidence: [], amount };
}

const evidenceList = () =>
  array(mixed<AttachmentDto>().required())
    .max(MAX_REMITTANCE_EVIDENCE, `At most ${String(MAX_REMITTANCE_EVIDENCE)} photos`)
    .required();

const methodField = () =>
  mixed<RemittanceMethod>().oneOf(REMITTANCE_METHODS).required('Choose how it was paid');

function partSchemaFor(req: RemittanceRequirements): ObjectSchema<RemittancePart> {
  return object({
    key: string().required(),
    method: methodField(),
    deposit_account_id: string()
      .ensure()
      .test('account-required', ACCOUNT_REQUIRED_TEXT, (v) => !req.account || v !== ''),
    evidence: evidenceList().test('evidence-required', EVIDENCE_REQUIRED_TEXT, function (v) {
      const method = (this.parent as RemittancePart).method;
      return !evidenceRequired(req, method) || v.length > 0;
    }),
    amount: positiveDecimalField('Amount'),
  });
}

/** Single handover fields are checked only when not split; parts only when split. */
const single = (parent: unknown) => !(parent as HandoverValues).split;

/** The tenant's remittance requirements are checked here too, so the form explains them before submit. */
export function handoverSchemaFor(req: RemittanceRequirements): ObjectSchema<HandoverValues> {
  return object({
    staff_member_id: string().ensure(),
    amount: string()
      .ensure()
      .when('split', { is: false, then: () => positiveDecimalField('Amount') }),
    currency: string().ensure(),
    method: methodField(),
    deposit_account_id: string()
      .ensure()
      .test('account-required', ACCOUNT_REQUIRED_TEXT, function (v) {
        return !single(this.parent) || !req.account || v !== '';
      }),
    evidence: evidenceList().test('evidence-required', EVIDENCE_REQUIRED_TEXT, function (v) {
      const parent = this.parent as HandoverValues;
      return !single(parent) || !evidenceRequired(req, parent.method) || v.length > 0;
    }),
    handed_at: requiredInstant('Handed over at'),
    note: optionalText('Note', 1000),
    split: boolean().required(),
    parts: array(partSchemaFor(req))
      .required()
      // Turning "Split into parts" off empties the parts, so they are checked only when split.
      .when('split', {
        is: true,
        then: (s) => s.min(2, 'Add at least two parts, or turn off "Split into parts"'),
      }),
    partial_required: boolean().required(),
    partial_reason_id: string().ensure(),
    partial_reason: optionalText('Reason', 1000).when('partial_required', {
      is: true,
      then: (s) =>
        s
          .required('Say why part of the balance stays with the custodian')
          .min(3, 'At least 3 characters'),
    }),
  });
}

/** Sum of the parts with a valid amount ('0' when none). */
export function partsTotal(parts: readonly RemittancePart[]): string {
  const amounts = parts.map((p) => p.amount.trim()).filter((a) => isDecimalString(a));
  return amounts.length === 0 ? '0' : sumDecimals(amounts);
}

/** What the custodian hands over in all: the amount, or the total of the parts. */
export function handoverTotal(v: Pick<HandoverValues, 'split' | 'amount' | 'parts'>): string {
  return v.split ? partsTotal(v.parts) : v.amount.trim();
}

/** recordCashHandover body of a single handover (no transaction reference is asked for). */
export function toHandoverPayload(v: HandoverValues, clientId: string): CashHandoverIn {
  return {
    staff_member_id: orNull(v.staff_member_id),
    amount: v.amount.trim(),
    currency: orNull(v.currency),
    method: v.method,
    deposit_account_id: orNull(v.deposit_account_id),
    handed_at: v.handed_at,
    evidence_attachment_ids: v.evidence.map((a) => a.id),
    note: orNull(v.note),
    partial_reason: orNull(v.partial_reason),
    partial_reason_id: orNull(v.partial_reason_id),
    client_id: clientId,
  };
}

/**
 * One body per part of a split handover: each its own method, account, photos, amount and client id
 * (the part's key); all share `split_id` and send `split_total` = the whole amount. The partial
 * reason (if any) covers the whole split and is sent on every part.
 */
export function toSplitPayloads(v: HandoverValues, splitId: string): CashHandoverIn[] {
  const total = partsTotal(v.parts);
  return v.parts.map((p) => ({
    staff_member_id: orNull(v.staff_member_id),
    amount: p.amount.trim(),
    currency: orNull(v.currency),
    method: p.method,
    deposit_account_id: orNull(p.deposit_account_id),
    handed_at: v.handed_at,
    evidence_attachment_ids: p.evidence.map((a) => a.id),
    note: orNull(v.note),
    partial_reason: orNull(v.partial_reason),
    partial_reason_id: orNull(v.partial_reason_id),
    client_id: p.key,
    split_id: splitId,
    split_total: total,
  }));
}

/** Same sum as the server: what is held, less what is already on its way or allowed to be kept. */
export function isPartialRemittance(balance: CashCustodyBalanceDto, amount: string): boolean {
  if (!isDecimalString(amount)) return false;
  const accounted = sumDecimals([
    balance.claimed_unverified_handovers,
    balance.in_transit_out,
    balance.approved_retention,
    amount,
  ]);
  return compareDecimal(balance.outstanding, accounted) > 0;
}

/** Field paths of the split step, one set per part, so each part shows its errors before Next. */
export function partFieldsFor(v: HandoverValues): string[] {
  return [
    'parts',
    ...v.parts.flatMap((_, i) => [
      `parts[${String(i)}].method`,
      `parts[${String(i)}].deposit_account_id`,
      `parts[${String(i)}].evidence`,
      `parts[${String(i)}].amount`,
    ]),
  ];
}

/** "Part of a split handover (total X)" for a remittance that is one part of a split. */
export const splitPartText = (h: CashHandoverDto): string =>
  h.split_total == null
    ? 'Part of a split handover'
    : `Part of a split handover (total ${formatMoney(h.split_total, h.currency)})`;
