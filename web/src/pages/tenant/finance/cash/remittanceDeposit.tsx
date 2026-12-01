import { Alert, Box, Chip, Typography } from '@mui/material';
import { getIn, useField, useFormikContext } from 'formik';
import { useCallback, useEffect } from 'react';
import { CAPABILITY, useCapabilityEnabled } from '../../../../access/capabilities';
import type { DepositAccountDto, RemittanceMethod } from '../../../../api/custodyTypes';
import { newIdempotencyKey } from '../../../../api/ids';
import { cashService } from '../../../../api/services/cashService';
import type { AttachmentDto, CashHandoverDto } from '../../../../api/types';
import { FormikSelectField } from '../../../../components/forms/FormikSelectField';
import { AttachmentPhoto } from '../../../../components/meter/AttachmentPhoto';
import { AttachmentUpload } from '../../../../components/meter/AttachmentUpload';
import { FormikDepositAccountIdPicker } from '../depositAccounts/depositAccountPickers';
import {
  evidenceRequired,
  hasSlip,
  MAX_REMITTANCE_EVIDENCE,
  METHOD_ACCOUNT_TYPE,
  REMITTANCE_METHOD_LABELS,
  REMITTANCE_METHOD_OPTIONS,
  type HandoverValues,
  type RemittanceRequirements,
} from './cashForms';
import { requirementLines } from './remittanceDetails';

/** The policy's requirements in plain words (shown once above the deposit fields). */
export function RemittanceRequirementsNote({
  requirements,
}: {
  requirements: RemittanceRequirements;
}) {
  const lines = requirementLines(requirements);
  if (lines.length === 0) return null;
  return <Alert severity="info">Your organisation requires {lines.join('; ')}.</Alert>;
}

interface DepositFieldsProps {
  requirements: RemittanceRequirements;
  onAccountChange: (account: DepositAccountDto | null) => void;
  account: DepositAccountDto | null;
  /** Field path prefix: '' for a single handover, `parts[i].` for one part of a split handover. */
  prefix?: string;
  /** Distinguishes the labels of each part ("Part 2: How was it paid?"). */
  labelPrefix?: string;
}

/** Method → company account → evidence photos (uploaded immediately). No transaction reference. */
export function RemittanceDepositFields({
  requirements: req,
  onAccountChange,
  account,
  prefix = '',
  labelPrefix = '',
}: DepositFieldsProps) {
  const { values, setFieldValue } = useFormikContext<HandoverValues>();
  const accountsOn = useCapabilityEnabled(CAPABILITY.depositAccounts);
  const method = getIn(values, `${prefix}method`) as RemittanceMethod;
  const evidence = (getIn(values, `${prefix}evidence`) ?? []) as AttachmentDto[];
  const [, evidenceMeta] = useField<AttachmentDto[]>(`${prefix}evidence`);
  const accountType = METHOD_ACCOUNT_TYPE[method];
  // A method change never leaves an account of another type selected.
  useEffect(() => {
    if (account !== null && account.account_type !== accountType) {
      void setFieldValue(`${prefix}deposit_account_id`, '');
      onAccountChange(null);
    }
  }, [account, accountType, setFieldValue, onAccountChange, prefix]);
  const photoRequired = evidenceRequired(req, method);
  const upload = (file: File) => cashService.uploadRemittanceEvidence(file, newIdempotencyKey());
  const evidenceError =
    evidenceMeta.touched && typeof evidenceMeta.error === 'string' ? evidenceMeta.error : null;
  return (
    <>
      <FormikSelectField
        name={`${prefix}method`}
        label={`${labelPrefix}How was it paid?`}
        options={REMITTANCE_METHOD_OPTIONS}
        required
      />
      {accountsOn && (
        <FormikDepositAccountIdPicker
          name={`${prefix}deposit_account_id`}
          label={`${labelPrefix}${req.account ? 'Company account' : 'Company account (optional)'}`}
          accountType={accountType}
          currency={values.currency}
          required={req.account}
          onOptionChange={(a) => {
            onAccountChange(a);
            if (a !== null && values.currency !== a.currency) {
              void setFieldValue('currency', a.currency);
            }
          }}
          helperText={`${REMITTANCE_METHOD_LABELS[method]}: only active accounts of that kind are listed.`}
        />
      )}
      <Box className="flex flex-col gap-1">
        <Typography variant="body2">
          {hasSlip(method)
            ? `Photo of the deposit slip or payment confirmation (${photoRequired ? 'required' : 'optional'})`
            : 'Photo (optional): cash handed to the office is counted there'}
        </Typography>
        <Box className="flex flex-wrap gap-1">
          {evidence.map((a, i) => (
            <Chip
              key={a.id}
              label={`${labelPrefix}Photo ${String(i + 1)}`}
              onDelete={() => {
                void setFieldValue(
                  `${prefix}evidence`,
                  evidence.filter((x) => x.id !== a.id),
                );
              }}
            />
          ))}
        </Box>
        <AttachmentUpload
          label={`${labelPrefix}Add photo`}
          value={null}
          onChange={(a) => {
            if (a !== null) void setFieldValue(`${prefix}evidence`, [...evidence, a]);
          }}
          upload={upload}
          accept="image/*,application/pdf"
          capture="environment"
          helperText={`Up to ${String(MAX_REMITTANCE_EVIDENCE)} photos; originals are stored unchanged.`}
          disabled={evidence.length >= MAX_REMITTANCE_EVIDENCE}
        />
        {evidenceError !== null && <Alert severity="error">{evidenceError}</Alert>}
      </Box>
    </>
  );
}

/** The remittance's evidence photos, each fetched as a short-lived URL on demand. */
export function RemittanceEvidence({ handover: h }: { handover: CashHandoverDto }) {
  const ids = h.evidence_attachment_ids ?? [];
  const fetchUrl = useCallback(
    (attachmentId: string) => cashService.remittanceEvidenceUrl(h.id, attachmentId),
    [h.id],
  );
  if (ids.length === 0) return <>No photo</>;
  return (
    <Box className="flex flex-wrap gap-2">
      {ids.map((id, i) => (
        <AttachmentPhoto
          key={id}
          attachmentId={id}
          fetchUrl={fetchUrl}
          label={`View photo ${String(i + 1)}`}
        />
      ))}
    </Box>
  );
}
