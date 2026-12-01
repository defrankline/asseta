import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PERMISSIONS as P } from '../../../access/permissionCodes';
import type { revenueService } from '../../../api/services/financeService';
import type { RevenueDto, RevenueSummaryDto } from '../../../api/types';
import { renderWithProviders } from '../../../test/renderWithProviders';
import { RevenuePage } from './RevenuePage';

const mocks = vi.hoisted(() => ({ report: vi.fn<typeof revenueService.report>() }));
vi.mock('../../../api/services/financeService', () => ({ revenueService: mocks }));

const CUSTOMER = 'cccccccc-0000-4000-8000-000000000001';
const MACHINE = 'aaaaaaaa-0000-4000-8000-000000000001';

const summary = (o: Partial<RevenueSummaryDto> = {}): RevenueSummaryDto => ({
  currency: 'TZS',
  sold: '1500000.0000',
  sold_hours: '30.00',
  earned_used: '900000.0000',
  earned_expired: '100000.0000',
  expired: '100000.0000',
  earned: '1000000.0000',
  refunded: '50000.0000',
  collected_verified: '800000.0000',
  collected_awaiting: '200000.0000',
  field_cash_held: '120000.0000',
  field_cash_handed_over: '30000.0000',
  unused: {
    opening: '400000.0000',
    activated: '1500000.0000',
    corrections: '0.0000',
    cancelled: '0.0000',
    used: '900000.0000',
    expired: '100000.0000',
    refunded: '50000.0000',
    closing: '850000.0000',
  },
  unpaid_credit: {
    opening: '0.0000',
    invoiced: '300000.0000',
    paid: '100000.0000',
    closing: '200000.0000',
  },
  ...o,
});

const dto = (o: Partial<RevenueDto> = {}): RevenueDto => ({
  period_from: '2026-11-01',
  period_to: '2026-11-20',
  timezone: 'Africa/Dar_es_Salaam',
  expired_hours_earned: true,
  summaries: [summary(), summary({ currency: 'USD', sold: '500.0000', earned: '400.0000' })],
  by_customer: [
    {
      key: CUSTOMER,
      label: 'Mzalendo Builders',
      currency: 'TZS',
      sold: '1500000.0000',
      earned_used: '900000.0000',
      earned_expired: '100000.0000',
      earned: '1000000.0000',
      unused_closing: '850000.0000',
      unpaid_credit_closing: '200000.0000',
    },
  ],
  by_machine: [
    {
      key: MACHINE,
      label: 'EX-01 · Excavator',
      currency: 'TZS',
      sold: '1500000.0000',
      earned_used: '900000.0000',
      earned_expired: '100000.0000',
      earned: '1000000.0000',
      unused_closing: '850000.0000',
      unpaid_credit_closing: null,
    },
  ],
  ...o,
});

const render = () =>
  renderWithProviders(<RevenuePage />, { tenantPermissions: [P.tenantFinanceReport] });

beforeEach(() => {
  mocks.report.mockResolvedValue(dto());
});

describe('RevenuePage', () => {
  it('shows one summary per currency with every line in order, never mixed', async () => {
    render();
    const tzs = await screen.findByRole('region', { name: 'Revenue in TZS' });
    const usd = screen.getByRole('region', { name: 'Revenue in USD' });
    const labels = [
      'Sold (hours orders)',
      'Earned: hours used',
      'Earned: hours expired',
      'Refunded',
      'Total earned',
      'Collected: verified by the office',
      'Awaiting verification',
      'Cash still with field staff',
      'Handed over — not yet checked',
    ];
    const text = tzs.textContent;
    let last = -1;
    for (const label of labels) {
      const at = text.indexOf(label);
      expect(at, label).toBeGreaterThan(last);
      last = at;
    }
    expect(within(tzs).getByText('30.00 h')).toBeInTheDocument();
    expect(within(tzs).getByText('Unused hours (owed as work)')).toBeInTheDocument();
    expect(within(tzs).getByText('Unpaid credit (owed to us)')).toBeInTheDocument();
    expect(within(tzs).queryByText(/USD/)).not.toBeInTheDocument();
    expect(within(usd).getByText('USD 400.00')).toBeInTheDocument();
    expect(mocks.report).toHaveBeenCalledWith(
      expect.stringMatching(/^\d{4}-\d{2}-01$/),
      expect.any(String),
      expect.any(AbortSignal),
    );
  });

  it('links each figure to the records behind it', async () => {
    render();
    const tzs = await screen.findByRole('region', { name: 'Revenue in TZS' });
    expect(
      within(tzs).getByRole('link', { name: 'Sold (hours orders): open the records' }),
    ).toHaveAttribute('href', '/tenant/hours/purchases?date_from=2026-11-01&date_to=2026-11-20');
    expect(
      within(tzs).getByRole('link', { name: 'Awaiting verification: open the records' }),
    ).toHaveAttribute(
      'href',
      '/tenant/customer-payments?status=CLAIMED&date_from=2026-11-01&date_to=2026-11-20',
    );
    expect(
      within(tzs).getByRole('link', { name: 'Handed over — not yet checked: open the records' }),
    ).toHaveAttribute('href', '/tenant/finance/cash?tab=handovers&status=CLAIMED');
    expect(screen.getByRole('link', { name: 'Mzalendo Builders' })).toHaveAttribute(
      'href',
      `/tenant/customers/${CUSTOMER}?tab=hours`,
    );
  });

  it('says expired hours are not counted when the company does not earn them', async () => {
    mocks.report.mockResolvedValue(dto({ expired_hours_earned: false }));
    render();
    const tzs = await screen.findByRole('region', { name: 'Revenue in TZS' });
    expect(within(tzs).getByText('Hours expired (not counted as earned)')).toBeInTheDocument();
    expect(within(tzs).queryByText('Earned: hours expired')).not.toBeInTheDocument();
  });

  it('shows unpaid credit for customers only, and reloads for a new period', async () => {
    const user = userEvent.setup();
    render();
    const byCustomer = await screen.findByRole('table', { name: 'Revenue by customer' });
    expect(within(byCustomer).getByText('Unpaid credit at the end')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: 'By machine' }));
    const byMachine = screen.getByRole('table', { name: 'Revenue by machine' });
    expect(within(byMachine).queryByText('Unpaid credit at the end')).not.toBeInTheDocument();
    expect(within(byMachine).getByText('EX-01 · Excavator')).toBeInTheDocument();
    const from = screen.getByLabelText('From');
    await user.clear(from);
    await user.type(from, '2026-09-01');
    await waitFor(() => {
      expect(mocks.report).toHaveBeenLastCalledWith(
        '2026-09-01',
        expect.any(String),
        expect.any(AbortSignal),
      );
    });
  });
});
