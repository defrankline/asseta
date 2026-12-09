import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PERMISSIONS as P } from '../../../access/permissionCodes';
import type { platformPeopleService } from '../../../api/services/platformPeopleService';
import type { MemberDto } from '../../../api/types';
import { renderWithProviders } from '../../../test/renderWithProviders';
import { PeoplePanel } from './PeoplePanel';

const m = vi.hoisted(() => ({
  list: vi.fn<typeof platformPeopleService.list>(),
  emailResetLink: vi.fn<typeof platformPeopleService.emailResetLink>(),
  temporaryPassword: vi.fn<typeof platformPeopleService.temporaryPassword>(),
}));
vi.mock('../../../api/services/platformPeopleService', () => ({ platformPeopleService: m }));

const TID = 't-1';
const person = (id: string, name: string, status: 'ACTIVE' | 'INACTIVE', role: string) =>
  ({
    user_id: id,
    email: `${id}@client.test`,
    display_name: name,
    status,
    roles: [{ role_key: role, since: '2026-01-01T00:00:00Z', carries_approvals: false }],
  }) satisfies MemberDto;
const OWNER = person('owner-1', 'Asha Owner', 'ACTIVE', 'owner');
const GONE = person('sup-1', 'Old Supervisor', 'INACTIVE', 'supervisor');
const BOTH = [P.platformTenantMemberRead, P.platformTenantMemberPasswordReset];
const REASON = 'Owner phoned: forgot the password';

beforeEach(() => {
  vi.clearAllMocks();
  m.list.mockResolvedValue([OWNER, GONE]);
});

const open = async (name: string) => {
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: `Actions for ${name}` }));
  return user;
};

describe('PeoplePanel', () => {
  it('e-mails a reset link with a reason', async () => {
    m.emailResetLink.mockResolvedValue({ email: OWNER.email });
    renderWithProviders(<PeoplePanel tenantId={TID} companyName="Acme" />, { permissions: BOTH });
    const user = await open('Asha Owner');
    await user.click(screen.getByRole('menuitem', { name: 'E-mail a reset link' }));
    await user.click(screen.getByRole('button', { name: 'Send reset link' }));
    expect(await screen.findByText('Say why, e.g. who asked and how')).toBeInTheDocument();
    expect(m.emailResetLink).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/Reason/), REASON);
    await user.click(screen.getByRole('button', { name: 'Send reset link' }));
    await waitFor(() => {
      expect(m.emailResetLink).toHaveBeenCalled();
    });
    expect(m.emailResetLink.mock.calls[0]?.slice(0, 3)).toEqual([
      TID,
      OWNER.user_id,
      { reason: REASON },
    ]);
    expect(await screen.findByText(`Reset link sent to ${OWNER.email}.`)).toBeInTheDocument();
  });

  it('shows a one-time password once', async () => {
    m.temporaryPassword.mockResolvedValue({ temporary_password: 'Tmp-123-xyz' });
    renderWithProviders(<PeoplePanel tenantId={TID} companyName="Acme" />, { permissions: BOTH });
    const user = await open('Asha Owner');
    await user.click(screen.getByRole('menuitem', { name: 'Set a one-time password' }));
    await user.type(screen.getByLabelText(/Reason/), REASON);
    await user.click(screen.getByRole('button', { name: 'Reset password' }));
    expect(await screen.findByText('Tmp-123-xyz')).toBeInTheDocument();
  });

  it('offers no reset for deactivated people or without the permission', async () => {
    const { unmount } = renderWithProviders(<PeoplePanel tenantId={TID} companyName="Acme" />, {
      permissions: BOTH,
    });
    expect(await screen.findByText('Old Supervisor')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Actions for Old Supervisor' })).toBeNull();
    unmount();
    renderWithProviders(<PeoplePanel tenantId={TID} companyName="Acme" />, {
      permissions: [P.platformTenantMemberRead],
    });
    expect(await screen.findByText('Asha Owner')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Actions for Asha Owner' })).toBeNull();
  });
});
