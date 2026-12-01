import { screen, waitFor, within } from '@testing-library/react';
import userEvent, { type UserEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PERMISSIONS as P } from '../../../../access/permissionCodes';
import { ApiError } from '../../../../api/ApiError';
import type { DepositAccountDto } from '../../../../api/custodyTypes';
import type { cashService } from '../../../../api/services/cashService';
import type { depositAccountService } from '../../../../api/services/depositAccountService';
import type { policyService } from '../../../../api/services/policyService';
import { makeHandover, page } from '../../../../test/financeFixtures';
import { renderWithProviders } from '../../../../test/renderWithProviders';
import { HandoverDialog } from './CashDialogs';
import { RemittanceDecisionDialog } from './CustodyDialogs';
import type { CashHandoverIn } from '../../../../api/types';
import {
  handoverSchemaFor,
  newRemittancePart,
  NO_REMITTANCE_REQUIREMENTS,
  remittanceRequirements,
  toHandoverPayload,
  toSplitPayloads,
  type HandoverValues,
} from './cashForms';

const m = vi.hoisted(() => ({
  recordHandover: vi.fn<typeof cashService.recordHandover>(),
  uploadRemittanceEvidence: vi.fn<typeof cashService.uploadRemittanceEvidence>(),
  myCustody: vi.fn<typeof cashService.myCustody>(),
  remittanceEvidenceUrl: vi.fn<typeof cashService.remittanceEvidenceUrl>(),
  effective: vi.fn<typeof policyService.effective>(),
  list: vi.fn<typeof depositAccountService.list>(),
  get: vi.fn<typeof depositAccountService.get>(),
}));
vi.mock('../../../../api/services/cashService', () => ({
  cashService: {
    recordHandover: m.recordHandover,
    myCustody: m.myCustody,
    uploadRemittanceEvidence: m.uploadRemittanceEvidence,
    remittanceEvidenceUrl: m.remittanceEvidenceUrl,
  },
}));
vi.mock('../../../../api/services/policyService', () => ({
  policyService: { effective: m.effective },
}));
vi.mock('../../../../api/services/depositAccountService', () => ({
  depositAccountService: { list: m.list, get: m.get },
  DEPOSIT_ACCOUNT_TYPES: ['BANK', 'MOBILE_MONEY', 'CASH_OFFICE'],
}));

const ACCOUNT: DepositAccountDto = {
  id: 'dddddddd-0000-4000-8000-000000000001',
  name: 'CRDB main',
  account_type: 'BANK',
  institution: 'CRDB',
  account_number_masked: '•••• 4821',
  currency: 'TZS',
  note: null,
  is_active: true,
  version: 1,
  created_at: '2026-10-20T08:00:00Z',
  created_by: null,
  created_by_name: null,
  updated_at: '2026-10-20T08:00:00Z',
  deactivated_at: null,
  deactivated_by: null,
  deactivated_by_name: null,
  deactivation_reason: null,
};

const ALL_ON = {
  enabled: true,
  remittance_evidence_required: true,
  remittance_account_required: true,
};

function policy(values: Record<string, unknown>) {
  m.effective.mockResolvedValue({
    policy_type: 'CASH_CUSTODY',
    version_stamp: 'v2',
    values,
  } as unknown as Awaited<ReturnType<typeof policyService.effective>>);
}

function renderDialog(permissions: string[] = [P.tenantCollectionRecord]) {
  const onRecorded = vi.fn();
  renderWithProviders(
    <HandoverDialog ownCustody timeZone="UTC" onClose={vi.fn()} onRecorded={onRecorded} />,
    { tenantPermissions: permissions },
  );
  return onRecorded;
}

async function pick(user: UserEvent, label: RegExp, option: string | RegExp) {
  await user.click(screen.getByRole('combobox', { name: label }));
  await user.click(await screen.findByRole('option', { name: option }));
}

async function toDeposit(user: UserEvent) {
  await user.type(screen.getByRole('textbox', { name: /Amount/ }), '50000');
  await user.click(screen.getByRole('button', { name: 'Next' }));
  await screen.findByRole('combobox', { name: /How was it paid/ });
}

beforeEach(() => {
  m.list.mockResolvedValue(page([ACCOUNT]));
  m.get.mockResolvedValue(ACCOUNT);
  m.uploadRemittanceEvidence.mockResolvedValue({
    id: 'aaaaaaaa-0000-4000-8000-000000000001',
    sha256: 'abc123abc123abc123',
    content_type: 'image/jpeg',
    size_bytes: 1200,
    purpose: 'REMITTANCE_EVIDENCE',
    uploaded_at: '2026-10-21T15:00:00Z',
  });
  m.recordHandover.mockResolvedValue(makeHandover());
  m.myCustody.mockResolvedValue([]);
});

const BASE: HandoverValues = {
  staff_member_id: '',
  amount: '100',
  currency: '',
  method: 'CASH_TO_OFFICE',
  deposit_account_id: '',
  evidence: [],
  handed_at: '2026-10-21T15:00:00Z',
  note: '',
  split: false,
  parts: [],
  partial_required: false,
  partial_reason_id: '',
  partial_reason: '',
};

describe('remittance requirements', () => {
  it('reads every switch as off while the cash custody controls are off', () => {
    expect(remittanceRequirements({ ...ALL_ON, enabled: false })).toEqual(
      NO_REMITTANCE_REQUIREMENTS,
    );
    expect(remittanceRequirements(null)).toEqual(NO_REMITTANCE_REQUIREMENTS);
    expect(remittanceRequirements(ALL_ON)).toEqual({ evidence: true, account: true });
  });

  it('asks for a slip photo for bank and mobile money, never for cash to the office', () => {
    const schema = handoverSchemaFor({ evidence: true, account: false });
    expect(schema.isValidSync(BASE)).toBe(true);
    expect(schema.isValidSync({ ...BASE, method: 'MOBILE_MONEY' })).toBe(false);
    expect(schema.isValidSync({ ...BASE, method: 'BANK_DEPOSIT' })).toBe(false);
    expect(
      schema.isValidSync({ ...BASE, method: 'BANK_DEPOSIT', evidence: [{ id: 'a1' } as never] }),
    ).toBe(true);
  });

  it('checks each part of a split handover on its own', () => {
    const schema = handoverSchemaFor({ evidence: true, account: false });
    const bank = newRemittancePart('p1', 'BANK_DEPOSIT', '60');
    const cash = newRemittancePart('p2', 'CASH_TO_OFFICE', '40');
    const split: HandoverValues = { ...BASE, amount: '', split: true, parts: [bank, cash] };
    expect(schema.isValidSync(split)).toBe(false); // the bank part has no photo
    const bankWithPhoto = { ...bank, evidence: [{ id: 'a1' } as never] };
    expect(schema.isValidSync({ ...split, parts: [bankWithPhoto, cash] })).toBe(true);
    expect(schema.isValidSync({ ...split, parts: [bankWithPhoto] })).toBe(false);
  });

  it('sends method, account and photo ids, and no transaction reference', () => {
    const body = toHandoverPayload(
      {
        ...BASE,
        amount: ' 100 ',
        currency: 'TZS',
        method: 'BANK_DEPOSIT',
        deposit_account_id: ACCOUNT.id,
        evidence: [{ id: 'a1' } as never, { id: 'a2' } as never],
      },
      'client-1',
    );
    expect(body).toMatchObject({
      amount: '100',
      method: 'BANK_DEPOSIT',
      deposit_account_id: ACCOUNT.id,
      evidence_attachment_ids: ['a1', 'a2'],
      client_id: 'client-1',
    });
    expect(body).not.toHaveProperty('reference');
    expect(body).not.toHaveProperty('split_id');
  });

  it('builds one body per part sharing the split id and the whole amount', () => {
    const bodies = toSplitPayloads(
      {
        ...BASE,
        currency: 'TZS',
        split: true,
        partial_reason: 'Fuel bought on site',
        parts: [
          newRemittancePart('p1', 'BANK_DEPOSIT', '60000'),
          newRemittancePart('p2', 'CASH_TO_OFFICE', '40000.5'),
        ],
      },
      'split-1',
    );
    expect(bodies).toHaveLength(2);
    expect(bodies.map((b) => [b.client_id, b.method, b.amount])).toEqual([
      ['p1', 'BANK_DEPOSIT', '60000'],
      ['p2', 'CASH_TO_OFFICE', '40000.5'],
    ]);
    for (const b of bodies) {
      expect(b).toMatchObject({
        split_id: 'split-1',
        split_total: '100000.5',
        partial_reason: 'Fuel bought on site',
      });
      expect(b).not.toHaveProperty('reference');
    }
  });
});

describe('HandoverDialog (record remittance)', () => {
  it('starts at bank deposit and explains the switched-on requirements', async () => {
    const user = userEvent.setup();
    policy(ALL_ON);
    renderDialog();
    await toDeposit(user);
    expect(screen.getByRole('combobox', { name: /How was it paid/ })).toHaveTextContent(
      'Bank deposit',
    );
    expect(
      await screen.findByText(/Your organisation requires the company account the money was paid/),
    ).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /reference/i })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(
      await screen.findByText(
        'Your organisation requires the company account the money was paid into',
      ),
    ).toBeInTheDocument();
    expect(screen.getByText(/Add a photo of the deposit slip/)).toBeInTheDocument();
    expect(m.recordHandover).not.toHaveBeenCalled();
  });

  it('starts at the method the policy names', async () => {
    const user = userEvent.setup();
    policy({ enabled: true, default_remittance_method: 'MOBILE_MONEY' });
    renderDialog();
    await toDeposit(user);
    await waitFor(() => {
      expect(screen.getByRole('combobox', { name: /How was it paid/ })).toHaveTextContent(
        'Mobile money',
      );
    });
  });

  it('records a bank remittance with its account and photo', async () => {
    const user = userEvent.setup();
    policy(ALL_ON);
    const onRecorded = renderDialog();
    await toDeposit(user);
    const account = screen.getByRole('combobox', { name: /Company account/ });
    await user.click(account);
    await user.type(account, 'crdb');
    await user.click(await screen.findByRole('option', { name: /CRDB main · •••• 4821 · TZS/ }));
    await waitFor(() => {
      expect(m.list).toHaveBeenLastCalledWith(
        expect.objectContaining({
          filters: expect.objectContaining({ account_type: 'BANK' }) as unknown,
        }),
        expect.any(AbortSignal),
      );
    });
    await user.upload(
      screen.getByLabelText('Add photo'),
      new File(['x'], 'slip.jpg', { type: 'image/jpeg' }),
    );
    expect(await screen.findByText('Photo 1')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(await screen.findByRole('button', { name: 'Next' }));
    expect(await screen.findByText('CRDB main · •••• 4821 · TZS')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Record remittance' }));
    await waitFor(() => {
      expect(onRecorded).toHaveBeenCalled();
    });
    expect(m.recordHandover).toHaveBeenCalledTimes(1);
    const body = m.recordHandover.mock.lastCall?.[0];
    expect(body).toMatchObject({
      amount: '50000',
      currency: 'TZS',
      method: 'BANK_DEPOSIT',
      deposit_account_id: ACCOUNT.id,
      evidence_attachment_ids: ['aaaaaaaa-0000-4000-8000-000000000001'],
    });
    expect(body).not.toHaveProperty('reference');
    expect(body?.split_id).toBeUndefined();
  });

  it('splits a handover into a bank deposit and cash to the office', async () => {
    const user = userEvent.setup();
    // The office user cannot read the policy: the method starts at bank deposit, nothing is required.
    const onRecorded = renderDialog([P.tenantFinanceCash]);
    await user.type(screen.getByRole('textbox', { name: /Amount/ }), '70000');
    await user.click(screen.getByRole('checkbox', { name: /Split into parts/ }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    const part1 = await screen.findByRole('region', { name: 'Part 1' });
    const part2 = screen.getByRole('region', { name: 'Part 2' });
    expect(within(part1).getByRole('combobox', { name: /How was it paid/ })).toHaveTextContent(
      'Bank deposit',
    );
    expect(within(part2).getByRole('combobox', { name: /How was it paid/ })).toHaveTextContent(
      'Cash handed to the office',
    );
    expect(within(part1).getByRole('textbox', { name: /Amount/ })).toHaveValue('70000');
    const amount1 = within(part1).getByRole('textbox', { name: /Amount/ });
    await user.clear(amount1);
    await user.type(amount1, '50000');
    await user.type(within(part2).getByRole('textbox', { name: /Amount/ }), '20000');
    expect(screen.getByText(/Total of the parts: 70,000/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(await screen.findByRole('button', { name: 'Next' }));
    await user.click(await screen.findByRole('button', { name: 'Record remittance' }));
    await waitFor(() => {
      expect(onRecorded).toHaveBeenCalled();
    });
    expect(m.recordHandover).toHaveBeenCalledTimes(2);
    const [[first, key1], [second, key2]] = m.recordHandover.mock.calls as [
      [CashHandoverIn, string],
      [CashHandoverIn, string],
    ];
    expect(first).toMatchObject({ method: 'BANK_DEPOSIT', amount: '50000', split_total: '70000' });
    expect(second).toMatchObject({
      method: 'CASH_TO_OFFICE',
      amount: '20000',
      split_total: '70000',
    });
    expect(first.split_id).toEqual(expect.any(String));
    expect(second.split_id).toBe(first.split_id);
    expect(first.client_id).not.toBe(second.client_id);
    expect(key1).not.toBe(key2);
  });

  it('shows a server refusal code in plain words', async () => {
    const user = userEvent.setup();
    // The office user cannot read the policy: nothing is enforced client-side, the server explains.
    renderDialog([P.tenantFinanceCash]);
    m.recordHandover.mockRejectedValue(
      new ApiError({
        status: 422,
        code: 'REMITTANCE_EVIDENCE_REQUIRED',
        message: 'Attach a photo of the deposit slip or payment confirmation',
        correlationId: null,
      }),
    );
    await toDeposit(user);
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(await screen.findByRole('button', { name: 'Next' }));
    await user.click(await screen.findByRole('button', { name: 'Record remittance' }));
    expect(
      await screen.findByText(/Add the photo under Deposit/, { exact: false }),
    ).toBeInTheDocument();
    expect(m.effective).not.toHaveBeenCalled();
  });
});

describe('RemittanceDecisionDialog', () => {
  it('shows the account, reference and photos next to the amount received', async () => {
    const user = userEvent.setup();
    m.remittanceEvidenceUrl.mockResolvedValue({
      url: 'https://store.test/slip.jpg',
      expires_in_seconds: 300,
    });
    const h = makeHandover({
      method: 'MOBILE_MONEY',
      deposit_account_id: ACCOUNT.id,
      deposit_account_name: 'M-Pesa till',
      reference: 'MP-123',
      evidence_attachment_ids: ['aaaaaaaa-0000-4000-8000-000000000001'],
    });
    renderWithProviders(
      <RemittanceDecisionDialog
        handover={h}
        custodianName="Sam Supervisor"
        timeZone="UTC"
        onDone={vi.fn()}
        onClose={vi.fn()}
      />,
      { tenantPermissions: [P.tenantFinanceVerify] },
    );
    expect(screen.getByText('Mobile money')).toBeInTheDocument();
    expect(screen.getByText('M-Pesa till')).toBeInTheDocument();
    expect(screen.getByText('MP-123')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'View photo 1' }));
    await waitFor(() => {
      expect(m.remittanceEvidenceUrl).toHaveBeenCalledWith(
        h.id,
        'aaaaaaaa-0000-4000-8000-000000000001',
      );
    });
    await pick(user, /Decision/, /Confirm/);
    expect(screen.getByRole('textbox', { name: /Amount received/ })).toBeInTheDocument();
  });
});
