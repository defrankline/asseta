import { Alert, Chip, Paper, Stack, Typography } from '@mui/material';
import { useCallback, useState } from 'react';
import { object, string } from 'yup';
import { PERMISSIONS } from '../../../access/permissionCodes';
import { platformPeopleService } from '../../../api/services/platformPeopleService';
import type { MemberDto } from '../../../api/types';
import type { DataColumn } from '../../../components/data/ServerDataTable';
import { StaticTable } from '../../../components/data/StaticTable';
import { AsyncContent } from '../../../components/feedback/AsyncContent';
import { FormDialog } from '../../../components/forms/FormDialog';
import { FormikTextField } from '../../../components/forms/FormikTextField';
import { ActiveChip } from '../../../components/lifecycle/ActiveChip';
import { RowActionsMenu } from '../../../components/lifecycle/RowActionsMenu';
import { useAsyncResource } from '../../../hooks/useAsyncResource';
import { useIdempotencyKey } from '../../../hooks/useIdempotencyKey';
import { useNotify } from '../../../notifications/useNotify';
import { useSession } from '../../../session/useSession';
import { roleLabel } from '../../tenant/access/accessForm';
import { OneTimePasswordDialog } from '../../tenant/access/OneTimePasswordDialog';

type ResetKind = 'email' | 'temporary';

interface Resetting {
  kind: ResetKind;
  member: MemberDto;
}

const reasonSchema = object({
  reason: string()
    .trim()
    .required('Say why, e.g. who asked and how')
    .min(5, 'Say a little more')
    .max(500),
});

interface ResetDialogProps {
  tenantId: string;
  resetting: Resetting;
  onClose: () => void;
  onEmailed: (email: string) => void;
  onPassword: (password: string) => void;
}

/** Confirms a reset with a reason; the company sees it in its audit log and its admins are told. */
function ResetDialog({ tenantId, resetting, onClose, onEmailed, onPassword }: ResetDialogProps) {
  const keyFor = useIdempotencyKey();
  const { kind, member: m } = resetting;
  const email = kind === 'email';
  return (
    <FormDialog
      open
      title={
        email ? `E-mail ${m.display_name} a reset link?` : `Reset ${m.display_name}'s password?`
      }
      initialValues={{ reason: '' }}
      validationSchema={reasonSchema}
      submitLabel={email ? 'Send reset link' : 'Reset password'}
      onClose={onClose}
      onSubmit={async (v) => {
        const body = { reason: v.reason.trim() };
        const key = keyFor({ reset: m.user_id, kind, at: Date.now() });
        if (email) {
          const sent = await platformPeopleService.emailResetLink(tenantId, m.user_id, body, key);
          onEmailed(sent.email);
        } else {
          const result = await platformPeopleService.temporaryPassword(
            tenantId,
            m.user_id,
            body,
            key,
          );
          onPassword(result.temporary_password);
        }
      }}
    >
      <Typography variant="body2">
        {email ? (
          <>
            <strong>{m.email}</strong> gets an e-mail with a link to choose a new password (valid
            for a day). Their current password keeps working until they use it. Nobody sees a
            password.
          </>
        ) : (
          <>
            For someone who cannot receive e-mail at <strong>{m.email}</strong>. They are signed out
            of the apps and the website, and you get a one-time password to give them; they choose
            their own when they sign in.
          </>
        )}
      </Typography>
      <Alert severity="info">
        The company sees this in its audit log, and the people who manage its users are told, with
        your reason.
      </Alert>
      <FormikTextField
        name="reason"
        label="Reason"
        required
        multiline
        minRows={2}
        placeholder="e.g. Owner phoned on 9 Dec: forgot the password"
      />
    </FormDialog>
  );
}

interface PeoplePanelProps {
  tenantId: string;
  companyName: string;
}

/** The company's people, and the platform's help when one of them cannot sign in. */
export function PeoplePanel({ tenantId, companyName }: PeoplePanelProps) {
  const notify = useNotify();
  const { hasPermission } = useSession();
  const canReset = hasPermission(PERMISSIONS.platformTenantMemberPasswordReset);
  const load = useCallback(
    (signal: AbortSignal) => platformPeopleService.list(tenantId, signal),
    [tenantId],
  );
  const people = useAsyncResource(load);
  const [resetting, setResetting] = useState<Resetting | null>(null);
  const [password, setPassword] = useState<{ person: string; password: string } | null>(null);

  const columns: DataColumn<MemberDto>[] = [
    {
      id: 'user',
      header: 'Person',
      render: (m) => (
        <>
          <strong>{m.display_name}</strong>
          <br />
          {m.email}
        </>
      ),
    },
    {
      id: 'roles',
      header: 'Roles',
      render: (m) => (
        <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap' }}>
          {m.roles.map((r) => (
            <Chip key={r.role_key} size="small" label={roleLabel(r.role_key)} />
          ))}
        </Stack>
      ),
    },
    {
      id: 'state',
      header: 'State',
      render: (m) => <ActiveChip active={m.status === 'ACTIVE'} />,
    },
    {
      id: 'actions',
      header: '',
      align: 'right',
      render: (m) => (
        <RowActionsMenu
          label={m.display_name}
          actions={[
            {
              key: 'email',
              label: 'E-mail a reset link',
              hidden: !canReset || m.status !== 'ACTIVE',
              onClick: () => {
                setResetting({ kind: 'email', member: m });
              },
            },
            {
              key: 'temporary',
              label: 'Set a one-time password',
              hidden: !canReset || m.status !== 'ACTIVE',
              onClick: () => {
                setResetting({ kind: 'temporary', member: m });
              },
            },
          ]}
        />
      ),
    },
  ];

  return (
    <Paper variant="outlined" className="p-4">
      <Typography variant="h6" component="h2" className="mb-1">
        People
      </Typography>
      <Typography variant="body2" color="text.secondary" className="mb-3">
        Who can sign in to {companyName}. When someone cannot sign in and nobody in the company can
        reset them (usually the owner), help from here.
      </Typography>
      <AsyncContent
        resource={people}
        isEmpty={(rows) => rows.length === 0}
        emptyTitle="No people yet"
        errorTitle="Could not load the people"
        loadingLabel="Loading people"
      >
        {(rows) => (
          <StaticTable
            columns={columns}
            rows={rows}
            getRowId={(m) => m.user_id}
            ariaLabel="People"
            isRowMuted={(m) => m.status !== 'ACTIVE'}
          />
        )}
      </AsyncContent>
      {resetting !== null && (
        <ResetDialog
          tenantId={tenantId}
          resetting={resetting}
          onClose={() => {
            setResetting(null);
          }}
          onEmailed={(email) => {
            notify.success(`Reset link sent to ${email}.`);
          }}
          onPassword={(p) => {
            setPassword({ person: resetting.member.display_name, password: p });
          }}
        />
      )}
      {password !== null && (
        <OneTimePasswordDialog
          title="Password reset"
          person={password.person}
          password={password.password}
          onClose={() => {
            setPassword(null);
          }}
        />
      )}
    </Paper>
  );
}
