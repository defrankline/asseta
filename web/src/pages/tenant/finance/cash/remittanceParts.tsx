import { Alert, Box, Button, Checkbox, FormControlLabel, Paper, Typography } from '@mui/material';
import { useFormikContext } from 'formik';
import { useEffect, type RefObject } from 'react';
import type { DepositAccountDto, RemittanceMethod } from '../../../../api/custodyTypes';
import { newUuid } from '../../../../api/ids';
import { FormikTextField } from '../../../../components/forms/FormikTextField';
import type { CashHandoverDto } from '../../../../api/types';
import { formatEnteredMoney } from '../../../../utils/money';
import {
  newRemittancePart,
  partsTotal,
  splitPartText,
  type HandoverValues,
  type RemittancePart,
  type RemittanceRequirements,
} from './cashForms';
import { RemittanceDepositFields, RemittanceRequirementsNote } from './remittanceDeposit';

/** The other method a second part most often uses (part bank deposit, part cash to the office). */
const secondMethod = (first: RemittanceMethod): RemittanceMethod =>
  first === 'CASH_TO_OFFICE' ? 'BANK_DEPOSIT' : 'CASH_TO_OFFICE';

/**
 * "Split into parts": on, the first part takes the method and amount entered so far and a second
 * part is added; off, the parts are dropped (they are then not checked).
 */
export function SplitToggle() {
  const { values, setFieldValue } = useFormikContext<HandoverValues>();
  return (
    <FormControlLabel
      control={
        <Checkbox
          checked={values.split}
          onChange={(e) => {
            const on = e.target.checked;
            void setFieldValue('split', on);
            void setFieldValue(
              'parts',
              on
                ? [
                    newRemittancePart(newUuid(), values.method, values.amount.trim()),
                    newRemittancePart(newUuid(), secondMethod(values.method)),
                  ]
                : [],
            );
          }}
        />
      }
      label="Split into parts (for example part bank deposit, part cash to the office)"
    />
  );
}

/**
 * Applies the policy's default method once it is known, unless the person already changed it
 * (the dialog opens before the policy has loaded).
 */
export function DefaultMethod({
  method,
  initial,
  appliedRef,
}: {
  method: RemittanceMethod | null;
  initial: RemittanceMethod;
  /** Owned by the dialog, so going back a step never re-applies it over the person's choice. */
  appliedRef: RefObject<boolean>;
}) {
  const { values, setFieldValue } = useFormikContext<HandoverValues>();
  useEffect(() => {
    if (method === null || appliedRef.current) return;
    appliedRef.current = true;
    if (!values.split && values.method === initial && method !== initial) {
      void setFieldValue('method', method, false);
    }
  }, [method, initial, appliedRef, values.split, values.method, setFieldValue]);
  return null;
}

interface PartsProps {
  requirements: RemittanceRequirements;
  /** Chosen account per part key (for the Review step). */
  accounts: Readonly<Record<string, DepositAccountDto | null>>;
  onAccountChange: (partKey: string, account: DepositAccountDto | null) => void;
  defaultMethod: RemittanceMethod;
}

/** Each part with its own method, company account, photos and amount; the total of the parts below. */
export function RemittancePartsFields({
  requirements,
  accounts,
  onAccountChange,
  defaultMethod,
}: PartsProps) {
  const { values, setFieldValue, errors } = useFormikContext<HandoverValues>();
  const partsError = typeof errors.parts === 'string' ? errors.parts : null;
  const setParts = (parts: RemittancePart[]) => {
    void setFieldValue('parts', parts);
  };
  return (
    <>
      <RemittanceRequirementsNote requirements={requirements} />
      {values.parts.map((part, i) => {
        const n = String(i + 1);
        return (
          <Paper
            key={part.key}
            variant="outlined"
            component="section"
            aria-label={`Part ${n}`}
            className="flex flex-col gap-3 p-3"
          >
            <Box className="flex items-center justify-between">
              <Typography variant="subtitle2">Part {n}</Typography>
              {values.parts.length > 2 && (
                <Button
                  size="small"
                  onClick={() => {
                    setParts(values.parts.filter((p) => p.key !== part.key));
                  }}
                >
                  Remove part {n}
                </Button>
              )}
            </Box>
            <RemittanceDepositFields
              requirements={requirements}
              prefix={`parts[${String(i)}].`}
              labelPrefix={`Part ${n}: `}
              account={accounts[part.key] ?? null}
              onAccountChange={(a) => {
                onAccountChange(part.key, a);
              }}
            />
            <FormikTextField
              name={`parts[${String(i)}].amount`}
              label={`Part ${n}: Amount`}
              required
              slotProps={{ htmlInput: { inputMode: 'decimal' } }}
            />
          </Paper>
        );
      })}
      <Box className="flex flex-wrap items-center justify-between gap-2">
        <Button
          variant="outlined"
          onClick={() => {
            setParts([...values.parts, newRemittancePart(newUuid(), defaultMethod)]);
          }}
        >
          Add part
        </Button>
        <Typography variant="body1" sx={{ fontWeight: 600 }} aria-live="polite">
          Total of the parts: {formatEnteredMoney(partsTotal(values.parts), values.currency)}
        </Typography>
      </Box>
      {partsError !== null && <Alert severity="error">{partsError}</Alert>}
      <Typography variant="body2" color="text.secondary">
        Each part is recorded as its own remittance and checked by the office on its own.
      </Typography>
    </>
  );
}

/** "Part of a split handover (total X)" under a remittance that is one part of a split. */
export function SplitPartNote({ handover: h }: { handover: CashHandoverDto }) {
  if (h.split_id == null) return null;
  return (
    <Typography variant="caption" color="text.secondary" component="div">
      {splitPartText(h)}
    </Typography>
  );
}
