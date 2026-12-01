/** Policy field catalogues for the accountability controls (cash custody chain, oversight dashboard). */
import type { FieldOption, PolicyFieldDef } from './policyFields';

const REMITTANCE_METHOD_CHOICES: readonly FieldOption[] = [
  { value: 'BANK_DEPOSIT', label: 'Bank deposit' },
  { value: 'CASH_TO_OFFICE', label: 'Cash to the office' },
  { value: 'MOBILE_MONEY', label: 'Mobile money' },
];

export const CASH_CUSTODY_FIELDS: readonly PolicyFieldDef[] = [
  {
    key: 'enabled',
    label: 'Cash custody controls switched on',
    kind: 'bool',
    help: 'Off: transfers, acknowledgements, variances, retentions, adjustments, cash reasons and the remittance cut-off are hidden; collections, floats, remittances and reconciliation stay.',
  },
  {
    key: 'recorders_may_record_for_others',
    label: 'Recorders record for any custodian',
    kind: 'bool',
    help: 'Field recorders may record cash for staff without a login (otherwise own custody only).',
  },
  { key: 'transfer_ack_required', label: 'Receiver acknowledges transfers', kind: 'bool' },
  {
    key: 'recorder_receiver_counts_as_ack',
    label: 'Recording a transfer you receive acknowledges it',
    kind: 'bool',
  },
  { key: 'float_ack_required', label: 'Receiver acknowledges floats', kind: 'bool' },
  {
    key: 'remit_full_balance',
    label: 'Remit the full balance',
    kind: 'bool',
    help: 'A remittance leaving unretained cash with the custodian is flagged.',
  },
  {
    key: 'remittance_cutoff_hour',
    label: 'Daily remittance cut-off',
    kind: 'nullableNumber',
    unit: 'h',
    help: 'Tenant-local hour; leave empty for no daily cut-off.',
  },
  {
    key: 'variance_case_threshold',
    label: 'Open a case for differences above',
    kind: 'nullableDecimal',
    help: 'Leave empty to never open a case automatically.',
  },
  { key: 'writeoff_requires_approval', label: 'Write-offs need a second approver', kind: 'bool' },
  { key: 'retention_allowed', label: 'Approved retentions allowed', kind: 'bool' },
  { key: 'variance_evidence_required', label: 'Closing a variance needs evidence', kind: 'bool' },
  {
    key: 'custody_adjustment_evidence_required',
    label: 'Custody adjustments need evidence',
    kind: 'bool',
  },
  {
    key: 'spend_from_collections_allowed',
    label: 'Staff may spend from cash collected from customers',
    kind: 'bool',
    help: 'Off: refused online; from a phone offline it waits for approval and is flagged.',
  },
  {
    key: 'collection_link_required',
    label: 'Every collection names its purchase or invoice',
    kind: 'bool',
  },
  {
    key: 'variance_closure_requires_second_person',
    label: 'Variance closure needs a second person',
    kind: 'bool',
  },
  {
    key: 'remittance_evidence_required',
    label: 'Bank and mobile-money handovers need a photo of the deposit slip or confirmation',
    kind: 'bool',
    help: 'Cash handed to the office never needs one.',
  },
  {
    key: 'remittance_account_required',
    label: 'Require the company account the money was paid into',
    kind: 'bool',
  },
  {
    key: 'default_remittance_method',
    label: 'A new handover starts with',
    kind: 'enum',
    options: REMITTANCE_METHOD_CHOICES,
    help: 'The person can change it or split the handover into parts.',
  },
  {
    key: 'deposit_accounts_enabled',
    label: 'Deposit accounts',
    kind: 'bool',
    help: 'Off: the company deposit accounts and the account picker are hidden, and no account is required on a remittance.',
  },
  {
    key: 'max_holding_days',
    label: 'Days a custodian may hold unremitted cash',
    kind: 'nullableNumber',
    unit: 'days',
    help: 'Leave empty for no limit. Cash covered by an approved retention does not count. Site and staff overrides allowed.',
  },
];

/** Accountability dashboard tiles (backend `accountability.service.TILES`). */
const DASHBOARD_TILES: readonly FieldOption[] = [
  { value: 'customer_hours', label: 'Customer hours' },
  { value: 'hours_awaiting_activation', label: 'Hours awaiting activation' },
  { value: 'engine_hours', label: 'Engine hours' },
  { value: 'unexplained_hours', label: 'Unexplained engine hours' },
  { value: 'missing_daily_reports', label: 'Missing daily reports' },
  { value: 'idle_machines', label: 'Idle machines' },
  { value: 'investigations', label: 'Investigations' },
  { value: 'cash', label: 'Cash' },
  { value: 'payments', label: 'Payments' },
  { value: 'discrepancies', label: 'Discrepancies' },
  { value: 'unauthorized_attempts', label: 'Refused attempts' },
  { value: 'outstanding_approvals', label: 'Outstanding approvals' },
];

const SCORECARD_ITEMS: readonly FieldOption[] = [
  { value: 'MISSING_DAILY_REPORT', label: 'Missing daily reports' },
  { value: 'LATE_DAILY_REPORT', label: 'Late daily reports' },
  { value: 'UNEXPLAINED_HOURS', label: 'Unexplained engine hours' },
  { value: 'ALERT', label: 'Tracking alerts' },
  { value: 'CASH_HELD_TOO_LONG', label: 'Cash held too long' },
  { value: 'CASH_DIFFERENCE', label: 'Cash differences' },
  { value: 'REFUSED_ATTEMPT', label: 'Refused attempts' },
];

/** DEC-031 Phase 5 (all off by default): people scorecard and idle machines. */
const PHASE5_OVERSIGHT_FIELDS: readonly PolicyFieldDef[] = [
  {
    key: 'scorecard_enabled',
    label: 'People scorecard',
    kind: 'bool',
    help: 'Per-person figures (daily reports, unexplained hours, alerts, cash, differences, refused attempts) under Overview.',
  },
  {
    key: 'near_threshold_percent',
    label: 'Cash difference counted as just under the case threshold from',
    kind: 'nullableDecimal',
    unit: '%',
    help: 'Share of the cash case threshold; leave empty not to count them.',
  },
  {
    key: 'repeat_pattern_count',
    label: 'Repeated items that open a case',
    kind: 'nullableNumber',
    help: 'This many items of one kind for one person within the window raise a signal for review. Empty = off.',
  },
  { key: 'repeat_pattern_window_days', label: 'Repeated items window', kind: 'int', unit: 'days' },
  {
    key: 'repeat_pattern_items',
    label: 'Kinds of item counted for repeats',
    kind: 'multiEnum',
    options: SCORECARD_ITEMS,
    minItems: 0,
  },
  {
    key: 'idle_after_days',
    label: 'Machine idle after',
    kind: 'nullableNumber',
    unit: 'days',
    help: 'Active machines with no approved report hours for this many days are listed. Empty = off.',
  },
];

export const OVERSIGHT_FIELDS: readonly PolicyFieldDef[] = [
  {
    key: 'insights_enabled',
    label: 'Insights',
    kind: 'bool',
    help: 'Off: the Insights page (fuel, utilisation, cash trend, manual overrides, observations) is hidden.',
  },
  {
    key: 'investigations_enabled',
    label: 'Investigations',
    kind: 'bool',
    help: 'Off: Investigations are hidden and no new cases are opened; cash differences are still recorded.',
  },
  {
    key: 'case_closure_requires_second_person',
    label: 'Case resolution needs a second person',
    kind: 'bool',
  },
  {
    key: 'managed_service_enabled',
    label: 'Managed service page',
    kind: 'bool',
    help: 'Off: only hides your company’s Managed service page. It does not revoke or end a mandate, and the platform keeps its governance screens. Switch it back on to see or revoke a mandate.',
  },
  {
    key: 'hidden_dashboard_tiles',
    label: 'Hidden dashboard tiles',
    kind: 'multiEnum',
    options: DASHBOARD_TILES,
    minItems: 0,
    help: 'Ticked tiles are hidden from the accountability dashboard.',
  },
  {
    key: 'security_event_window_days',
    label: 'Refused-attempts window',
    kind: 'int',
    unit: 'days',
  },
  ...PHASE5_OVERSIGHT_FIELDS,
];
