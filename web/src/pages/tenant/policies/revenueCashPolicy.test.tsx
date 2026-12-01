import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { renderWithProviders } from '../../../test/renderWithProviders';
import { parseCashPolicy } from '../finance/cash/custodyHooks';
import { EffectivePolicyView } from './EffectivePolicyView';
import { allowedFields, findField, formatPolicyValue, inputError } from './policyFields';

describe('revenue and handover policy fields', () => {
  it('offers "Expired hours count as earned" on customer hours', () => {
    const def = findField('CUSTOMER_HOURS', 'expired_hours_earned');
    expect(def).toMatchObject({ kind: 'bool', label: 'Expired hours count as earned' });
    expect(formatPolicyValue(def, true)).toBe('Yes');
  });

  it('offers the method a new handover starts with as a choice', () => {
    const def = findField('CASH_CUSTODY', 'default_remittance_method');
    if (def === undefined) throw new Error('default_remittance_method missing');
    expect(def.kind).toBe('enum');
    expect(def.options?.map((o) => o.label)).toEqual([
      'Bank deposit',
      'Cash to the office',
      'Mobile money',
    ]);
    expect(formatPolicyValue(def, 'CASH_TO_OFFICE')).toBe('Cash to the office');
    expect(inputError(def, 'CHEQUE')).not.toBeNull();
    expect(inputError(def, 'MOBILE_MONEY')).toBeNull();
  });

  it('no longer offers the transaction reference rule; the photo rule covers bank and mobile money', () => {
    const keys = allowedFields('CASH_CUSTODY', 'TENANT').map((f) => f.key);
    expect(keys).not.toContain('remittance_reference_required');
    expect(findField('CASH_CUSTODY', 'remittance_evidence_required')?.label).toBe(
      'Bank and mobile-money handovers need a photo of the deposit slip or confirmation',
    );
  });

  it('reads the default method, falling back to bank deposit', () => {
    expect(parseCashPolicy({}).defaultRemittanceMethod).toBe('BANK_DEPOSIT');
    expect(parseCashPolicy({ default_remittance_method: 'BOGUS' }).defaultRemittanceMethod).toBe(
      'BANK_DEPOSIT',
    );
    expect(
      parseCashPolicy({ default_remittance_method: 'CASH_TO_OFFICE' }).defaultRemittanceMethod,
    ).toBe('CASH_TO_OFFICE');
  });

  it('hides the retired reference key from the effective values', () => {
    renderWithProviders(
      <EffectivePolicyView
        policy={{
          policy_type: 'CASH_CUSTODY',
          version_stamp: 'v3',
          values: {
            enabled: true,
            remittance_reference_required: true,
            default_remittance_method: 'BANK_DEPOSIT',
          },
        }}
      />,
    );
    expect(screen.queryByText('remittance_reference_required')).not.toBeInTheDocument();
    expect(screen.getByText('A new handover starts with')).toBeInTheDocument();
    expect(screen.getAllByText('Bank deposit').length).toBeGreaterThan(0);
  });
});
