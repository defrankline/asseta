import { Alert, Box, Chip, ToggleButton, ToggleButtonGroup } from '@mui/material';
import { CAPABILITY, useCapabilityEnabled } from '../../../../access/capabilities';
import { useCallback, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { cashService } from '../../../../api/services/cashService';
import type { CashHandoverDto, SettlementStatus } from '../../../../api/types';
import type { CustodianDto } from '../../../../api/custodyTypes';
import { ServerDataTable, type DataColumn } from '../../../../components/data/ServerDataTable';
import type { FetchPage } from '../../../../components/data/useServerPage';
import { MoneyText } from '../../../../components/display/MoneyText';
import { RowActionsMenu } from '../../../../components/lifecycle/RowActionsMenu';
import { recordPath } from '../../../../navigation/recordRoutes';
import { formatInstantIn } from '../../../../utils/time';
import { PersonName } from '../../shared/PersonName';
import { ENTITY } from '../../../../realtime/entities';
import { useLiveRefresh } from '../../../../realtime/hooks';
import { CustodianFilter } from './custodyPickers';
import { urlPeriod } from '../../shared/urlPeriod';
import { UrlPeriodChip } from '../../shared/UrlPeriodChip';
import { remittanceAccountText, remittanceMethodText } from './remittanceDetails';
import { SplitPartNote } from './remittanceParts';
import {
  remittanceChip,
  remittanceCustodian,
  remittanceEvidenceChip,
  useRemittanceActions,
} from './remittanceRecord';

type View = SettlementStatus | 'ALL';

/**
 * Remittances (cash handed to the company): claimed vs confirmed; the office confirms with the amount
 * actually received (a difference opens a variance) or rejects. Never your own.
 */
const evidenceColumn: DataColumn<CashHandoverDto> = {
  id: 'evidence',
  header: 'Evidence',
  render: remittanceEvidenceChip,
};

const shortfallColumn: DataColumn<CashHandoverDto> = {
  id: 'shortfall',
  header: 'Short of full balance',
  align: 'right',
  render: (h) =>
    h.partial_shortfall === null || h.partial_shortfall === undefined ? (
      '—'
    ) : (
      <MoneyText amount={h.partial_shortfall} currency={h.currency} />
    ),
};

export function HandoversTab({ timeZone }: { timeZone: string }) {
  const controlsOn = useCapabilityEnabled(CAPABILITY.cashCustody);
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const { dateFrom, dateTo } = urlPeriod(params);
  const partialPending = params.get('partial_reason_pending') === 'true';
  const [view, setView] = useState<View>(() => {
    const s = params.get('status');
    if (s === 'CLAIMED' || s === 'VERIFIED' || s === 'REJECTED' || s === 'ALL') return s;
    return partialPending || dateFrom !== undefined || dateTo !== undefined ? 'ALL' : 'CLAIMED';
  });
  const [staff, setStaff] = useState<CustodianDto | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const liveReload = useCallback(() => {
    setReloadKey((k) => k + 1);
  }, []);
  useLiveRefresh([ENTITY.cashHandover], liveReload);
  const fetchPage = useCallback<FetchPage<CashHandoverDto>>(
    (query, signal) => cashService.listHandovers(query, signal),
    [],
  );
  const { actionsFor, dialog } = useRemittanceActions(liveReload);
  const open = (h: CashHandoverDto) => {
    void navigate(recordPath('CASH_REMITTANCE', h.id));
  };
  const columns: DataColumn<CashHandoverDto>[] = [
    {
      id: 'number',
      header: 'Number',
      render: (h) => (
        <>
          <strong>{h.remittance_number ?? '—'}</strong>
          <SplitPartNote handover={h} />
        </>
      ),
    },
    { id: 'at', header: 'Handed over', render: (h) => formatInstantIn(h.handed_at, timeZone) },
    { id: 'staff', header: 'Custodian', render: remittanceCustodian },
    { id: 'method', header: 'Paid by', render: remittanceMethodText },
    { id: 'account', header: 'Company account', render: remittanceAccountText },
    { id: 'ref', header: 'Bank / mobile reference', render: (h) => h.reference ?? '—' },
    { id: 'status', header: 'Status', render: remittanceChip },
    ...(controlsOn ? [evidenceColumn] : []),
    {
      id: 'by',
      header: 'Recorded by',
      render: (h) => <PersonName userId={h.recorded_by} name={h.recorded_by_name} />,
    },
    {
      id: 'amount',
      header: 'Declared',
      align: 'right',
      render: (h) => <MoneyText amount={h.amount} currency={h.currency} />,
    },
    {
      id: 'received',
      header: 'Received',
      align: 'right',
      render: (h) =>
        h.amount_received === null || h.amount_received === undefined ? (
          '—'
        ) : (
          <MoneyText amount={h.amount_received} currency={h.currency} />
        ),
    },
    // The partial-remittance flag is a cash custody control.
    ...(controlsOn ? [shortfallColumn] : []),
    { id: 'note', header: 'Decision note', render: (h) => h.decision_note ?? '—' },
    {
      id: 'actions',
      header: '',
      align: 'right',
      render: (h) => (
        <RowActionsMenu
          label={`remittance ${h.remittance_number ?? h.reference ?? remittanceCustodian(h)}`}
          actions={[
            {
              key: 'view',
              label: 'View details',
              onClick: () => {
                open(h);
              },
            },
            ...actionsFor(h),
          ]}
        />
      ),
    },
  ];
  return (
    <Box className="flex flex-col gap-3">
      <ToggleButtonGroup
        exclusive
        size="small"
        value={view}
        aria-label="Remittance status"
        onChange={(_e, v: View | null) => {
          if (v !== null) setView(v);
        }}
      >
        <ToggleButton value="CLAIMED">Awaiting confirmation</ToggleButton>
        <ToggleButton value="VERIFIED">Confirmed</ToggleButton>
        <ToggleButton value="REJECTED">Rejected</ToggleButton>
        <ToggleButton value="ALL">All</ToggleButton>
      </ToggleButtonGroup>
      {view === 'CLAIMED' && (
        <Alert severity="warning">
          Remittances awaiting confirmation do not reduce a custodian’s outstanding cash until
          someone other than the recorder confirms the amount received.
        </Alert>
      )}
      <ServerDataTable
        columns={columns}
        fetchPage={fetchPage}
        getRowId={(h) => h.id}
        searchPlaceholder="Search remittance number or bank reference"
        reloadKey={reloadKey}
        filters={{
          status: view === 'ALL' ? undefined : view,
          staff_member_id: staff?.staff_member_id,
          partial_reason_pending: partialPending ? 'true' : undefined,
          date_from: dateFrom,
          date_to: dateTo,
        }}
        emptyTitle="No remittances"
        isRowMuted={(h) => h.status === 'REJECTED'}
        onRowClick={open}
        toolbar={
          <Box className="flex flex-wrap items-center gap-3">
            <Box sx={{ minWidth: 240 }}>
              <CustodianFilter value={staff} onChange={setStaff} />
            </Box>
            {partialPending && (
              <Chip
                size="small"
                label="Partial reason awaiting a decision"
                onDelete={() => {
                  const next = new URLSearchParams(params);
                  next.delete('partial_reason_pending');
                  setParams(next, { replace: true });
                }}
              />
            )}
            <UrlPeriodChip params={params} setParams={setParams} />
          </Box>
        }
      />
      {dialog}
    </Box>
  );
}
