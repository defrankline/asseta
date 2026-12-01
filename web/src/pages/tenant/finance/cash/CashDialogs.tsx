import { Alert } from '@mui/material';
import { useCallback, useMemo, useRef, useState } from 'react';
import { newIdempotencyKey, newUuid } from '../../../../api/ids';
import { cashService } from '../../../../api/services/cashService';
import type { CashCustodyEntryDto, CashHandoverDto, StaffDto } from '../../../../api/types';
import type { CustodianDto, DepositAccountDto } from '../../../../api/custodyTypes';
import { KeyValueGrid } from '../../../../components/display/KeyValueGrid';
import { FormikDateTimeField } from '../../../../components/forms/FormikDateTimeField';
import { FormikSelectField } from '../../../../components/forms/FormikSelectField';
import { FormikTextField } from '../../../../components/forms/FormikTextField';
import { StepperFormDialog } from '../../../../components/forms/StepperFormDialog';
import { useIdempotencyKey } from '../../../../hooks/useIdempotencyKey';
import { formatEnteredMoney } from '../../../../utils/money';
import { formatInstantIn } from '../../../../utils/time';
import { withErrorCode } from '../../shared/errorHints';
import { CURRENCY_OPTIONS, FINANCE_ERROR_HINTS } from '../../shared/financeDisplay';
import { FormikStaffIdPicker } from '../../shared/financePickers';
import {
  ENTRY_TYPE_OPTIONS,
  FALLBACK_REMITTANCE_METHOD,
  floatSchema,
  handoverSchemaFor,
  handoverTotal,
  partFieldsFor,
  REMITTANCE_METHOD_LABELS,
  toFloatPayload,
  toHandoverPayload,
  toSplitPayloads,
  type FloatValues,
  type HandoverValues,
} from './cashForms';
import { useCashPolicy } from './custodyHooks';
import { FormikCustodianIdPicker } from './custodyPickers';
import { RemittanceDepositFields, RemittanceRequirementsNote } from './remittanceDeposit';
import { DefaultMethod, RemittancePartsFields, SplitToggle } from './remittanceParts';
import { PartialRemittanceFields } from './remittancePartial';
import { useRemittanceRequirements } from './remittanceDetails';
import { depositAccountLabel } from '../depositAccounts/depositAccountForm';

const amountText = (amount: string, currency: string) => formatEnteredMoney(amount, currency);

interface FloatDialogProps {
  staffMemberId?: string;
  timeZone: string;
  onClose: () => void;
  onRecorded: (entry: CashCustodyEntryDto) => void;
}

/** Office issues a float (or records an opening balance) into a supervisor's custody. */
export function FloatDialog({
  staffMemberId = '',
  timeZone,
  onClose,
  onRecorded,
}: FloatDialogProps) {
  const keyFor = useIdempotencyKey();
  const [staff, setStaff] = useState<StaffDto | null>(null);
  const [initial] = useState<FloatValues>(() => ({
    staff_member_id: staffMemberId,
    entry_type: 'FLOAT_ISSUED',
    amount: '',
    currency: '',
    occurred_at: new Date().toISOString(),
    reference: '',
    note: '',
  }));
  return (
    <StepperFormDialog<FloatValues>
      open
      title="Record cash float"
      initialValues={initial}
      validationSchema={floatSchema}
      submitLabel="Record float"
      onClose={onClose}
      steps={[
        {
          label: 'Float',
          fields: ['staff_member_id', 'entry_type', 'amount', 'currency'],
          render: () => (
            <>
              <FormikStaffIdPicker
                name="staff_member_id"
                label="Supervisor (custodian)"
                supervisorsOnly
                required
                onOptionChange={setStaff}
              />
              <FormikSelectField name="entry_type" label="Entry" options={ENTRY_TYPE_OPTIONS} />
              <FormikTextField name="amount" label="Amount" required />
              <FormikSelectField name="currency" label="Currency" options={CURRENCY_OPTIONS} />
            </>
          ),
        },
        {
          label: 'Details',
          fields: ['occurred_at', 'reference', 'note'],
          render: () => (
            <>
              <FormikDateTimeField
                name="occurred_at"
                label="Issued at"
                timeZone={timeZone}
                required
              />
              <FormikTextField name="reference" label="Reference (optional)" />
              <FormikTextField name="note" label="Note (optional)" multiline minRows={2} />
            </>
          ),
        },
      ]}
      renderReview={(v) => (
        <>
          <KeyValueGrid
            columns={2}
            items={[
              { label: 'Supervisor', value: staff?.full_name ?? v.staff_member_id },
              {
                label: 'Entry',
                value: v.entry_type === 'FLOAT_ISSUED' ? 'Float issued' : 'Opening balance',
              },
              { label: 'Amount', value: amountText(v.amount, v.currency) },
              { label: 'Issued at', value: formatInstantIn(v.occurred_at, timeZone) },
            ]}
          />
          <Alert severity="info">
            The amount is added to the supervisor’s outstanding cash accountability.
          </Alert>
        </>
      )}
      onSubmit={async (v) => {
        const body = toFloatPayload(v);
        try {
          onRecorded(await cashService.issueFloat(body, keyFor(body)));
        } catch (err) {
          throw withErrorCode(err, FINANCE_ERROR_HINTS);
        }
      }}
    />
  );
}

interface HandoverDialogProps {
  staffMemberId?: string;
  /** Field work: the caller hands over their own cash (no custodian picker). */
  ownCustody?: boolean;
  timeZone: string;
  onClose: () => void;
  onRecorded: (handover: CashHandoverDto) => void;
}

const photosText = (n: number) => (n === 0 ? 'None' : String(n));

/**
 * A custodian remits cash to the company (how it was paid, into which company account and photos of
 * the slip); CLAIMED until someone else confirms the amount received. "Split into parts" records one
 * remittance per part (e.g. part bank deposit, part cash to the office) sharing one split id.
 */
export function HandoverDialog({
  staffMemberId = '',
  ownCustody = false,
  timeZone,
  onClose,
  onRecorded,
}: HandoverDialogProps) {
  const keyFor = usePartIdempotencyKeys();
  const [clientId] = useState(() => newUuid());
  const [splitId] = useState(() => newUuid());
  // Parts already recorded (a retry after a failed part sends only the rest).
  const recorded = useRef(new Map<string, CashHandoverDto>());
  const [staff, setStaff] = useState<CustodianDto | null>(null);
  const [account, setAccount] = useState<DepositAccountDto | null>(null);
  const [partAccounts, setPartAccounts] = useState<Record<string, DepositAccountDto | null>>({});
  const onPartAccount = useCallback((key: string, a: DepositAccountDto | null) => {
    setPartAccounts((prev) => (prev[key] === a ? prev : { ...prev, [key]: a }));
  }, []);
  const requirements = useRemittanceRequirements();
  const policyMethod = useCashPolicy()?.defaultRemittanceMethod ?? null;
  const defaultMethod = policyMethod ?? FALLBACK_REMITTANCE_METHOD;
  const schema = useMemo(() => handoverSchemaFor(requirements), [requirements]);
  const [initial] = useState<HandoverValues>(() => ({
    staff_member_id: staffMemberId,
    amount: '',
    currency: '',
    method: FALLBACK_REMITTANCE_METHOD,
    deposit_account_id: '',
    evidence: [],
    handed_at: new Date().toISOString(),
    note: '',
    split: false,
    parts: [],
    partial_required: false,
    partial_reason_id: '',
    partial_reason: '',
  }));
  const defaultApplied = useRef(false);
  const defaults = (
    <DefaultMethod
      method={policyMethod}
      initial={FALLBACK_REMITTANCE_METHOD}
      appliedRef={defaultApplied}
    />
  );
  const accountText = (a: DepositAccountDto | null | undefined, id: string) =>
    a !== null && a !== undefined && a.id === id ? depositAccountLabel(a) : '—';
  return (
    <StepperFormDialog<HandoverValues>
      open
      title="Record remittance"
      initialValues={initial}
      validationSchema={schema}
      submitLabel="Record remittance"
      onClose={onClose}
      steps={[
        {
          label: 'Handover',
          fields: ['staff_member_id', 'amount', 'currency', 'split'],
          render: ({ values }) => (
            <>
              {defaults}
              {!ownCustody && (
                <FormikCustodianIdPicker
                  name="staff_member_id"
                  label="Handed over by (custodian)"
                  onOptionChange={setStaff}
                  helperText="Leave empty for your own custody. Someone else's needs office cash permission or the tenant's permission for recorders."
                />
              )}
              <SplitToggle />
              {!values.split && <FormikTextField name="amount" label="Amount" required />}
              {values.split && (
                <Alert severity="info">Enter each part’s amount on the next step.</Alert>
              )}
              <FormikSelectField name="currency" label="Currency" options={CURRENCY_OPTIONS} />
            </>
          ),
        },
        {
          label: 'Deposit',
          fields: ['method', 'deposit_account_id', 'evidence'],
          fieldsFor: (v) =>
            v.split ? partFieldsFor(v) : ['method', 'deposit_account_id', 'evidence'],
          render: ({ values }) =>
            values.split ? (
              <RemittancePartsFields
                requirements={requirements}
                accounts={partAccounts}
                onAccountChange={onPartAccount}
                defaultMethod={defaultMethod}
              />
            ) : (
              <>
                {defaults}
                <RemittanceRequirementsNote requirements={requirements} />
                <RemittanceDepositFields
                  requirements={requirements}
                  account={account}
                  onAccountChange={setAccount}
                />
              </>
            ),
        },
        {
          label: 'Details',
          fields: ['handed_at', 'note', 'partial_reason_id', 'partial_reason'],
          render: () => (
            <>
              <FormikDateTimeField
                name="handed_at"
                label="Handed over at"
                timeZone={timeZone}
                required
              />
              <FormikTextField name="note" label="Note (optional)" multiline minRows={2} />
              <PartialRemittanceFields ownCustody={ownCustody} staffId={staffMemberId} />
            </>
          ),
        },
      ]}
      renderReview={(v) => (
        <>
          <KeyValueGrid
            columns={2}
            items={[
              { label: 'Custodian', value: staff?.full_name ?? 'Me (my custody)' },
              {
                label: v.split ? 'Total of the parts' : 'Amount',
                value: amountText(handoverTotal(v), v.currency),
              },
              ...(v.split
                ? []
                : [
                    { label: 'Paid by', value: REMITTANCE_METHOD_LABELS[v.method] },
                    { label: 'Company account', value: accountText(account, v.deposit_account_id) },
                    { label: 'Photos', value: photosText(v.evidence.length) },
                  ]),
              { label: 'Handed over at', value: formatInstantIn(v.handed_at, timeZone) },
              ...(v.partial_reason.trim() === ''
                ? []
                : [{ label: 'Why part stays', value: v.partial_reason.trim() }]),
            ]}
          />
          {v.split &&
            v.parts.map((p, i) => (
              <KeyValueGrid
                key={p.key}
                columns={2}
                items={[
                  {
                    label: `Part ${String(i + 1)}`,
                    value: amountText(p.amount.trim(), v.currency),
                  },
                  { label: 'Paid by', value: REMITTANCE_METHOD_LABELS[p.method] },
                  {
                    label: 'Company account',
                    value: accountText(partAccounts[p.key], p.deposit_account_id),
                  },
                  { label: 'Photos', value: photosText(p.evidence.length) },
                ]}
              />
            ))}
          <Alert severity="info">
            {v.split
              ? 'Each part is recorded as awaiting confirmation and checked by the office on its own. Cash leaves the custodian’s outstanding balance only after someone else confirms the amount received.'
              : 'Recorded as awaiting confirmation. It reduces the custodian’s outstanding cash only after someone else confirms the amount received (segregation of duties).'}
          </Alert>
        </>
      )}
      onSubmit={async (v) => {
        try {
          if (!v.split) {
            const body = toHandoverPayload(v, clientId);
            onRecorded(await cashService.recordHandover(body, keyFor(clientId, body)));
            return;
          }
          const bodies = toSplitPayloads(v, splitId);
          for (const body of bodies) {
            const partKey = body.client_id ?? '';
            if (recorded.current.has(partKey)) continue;
            recorded.current.set(
              partKey,
              await cashService.recordHandover(body, keyFor(partKey, body)),
            );
          }
          const first = recorded.current.values().next().value;
          if (first !== undefined) onRecorded(first);
        } catch (err) {
          throw withErrorCode(err, FINANCE_ERROR_HINTS);
        }
      }}
    />
  );
}

/**
 * One Idempotency-Key per part (keyed by the part's client id): retrying the same part body reuses
 * its key, a changed body gets a fresh one (the server rejects a reused key with a different body).
 */
function usePartIdempotencyKeys(): (slot: string, payload: unknown) => string {
  const slots = useRef(new Map<string, { key: string; fingerprint: string }>());
  return useCallback((slot: string, payload: unknown) => {
    const fingerprint = JSON.stringify(payload ?? null);
    const current = slots.current.get(slot);
    if (current?.fingerprint === fingerprint) return current.key;
    const key = newIdempotencyKey();
    slots.current.set(slot, { key, fingerprint });
    return key;
  }, []);
}
