import {
  Alert,
  Box,
  Link,
  Paper,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material';
import dayjs from 'dayjs';
import { useCallback, useState } from 'react';
import { Link as RouterLink } from 'react-router';
import { revenueService } from '../../../api/services/financeService';
import type { RevenueRowDto } from '../../../api/types';
import { ExportMenu } from '../../../components/data/ExportMenu';
import { MoneyText } from '../../../components/display/MoneyText';
import { AsyncContent } from '../../../components/feedback/AsyncContent';
import { PageHeader } from '../../../components/feedback/PageHeader';
import { useAsyncResource } from '../../../hooks/useAsyncResource';
import { creditInvoicesPath } from '../../../navigation/hoursRoutes';
import { customerDetailPath, machineDetailPath } from '../../../navigation/routes';
import { isIsoDate, todayIsoDate } from '../../../utils/dates';
import { RevenueSummaryCard } from './RevenueSummaryCard';

type By = 'CUSTOMER' | 'MACHINE';

/** A customer's hours statement (Customer → Hours statement tab). */
const customerHoursPath = (id: string) => `${customerDetailPath(id)}?tab=hours`;

function RowsTable({ by, rows }: { by: By; rows: readonly RevenueRowDto[] }) {
  const customers = by === 'CUSTOMER';
  if (rows.length === 0) {
    return (
      <Typography variant="body2" color="text.secondary" className="p-3">
        Nothing sold or earned in this period.
      </Typography>
    );
  }
  return (
    <TableContainer>
      <Table size="small" aria-label={customers ? 'Revenue by customer' : 'Revenue by machine'}>
        <TableHead>
          <TableRow>
            <TableCell>{customers ? 'Customer' : 'Machine'}</TableCell>
            <TableCell align="right">Sold</TableCell>
            <TableCell align="right">Earned: hours used</TableCell>
            <TableCell align="right">Earned: hours expired</TableCell>
            <TableCell align="right">Total earned</TableCell>
            <TableCell align="right">Unused hours at the end</TableCell>
            {customers && <TableCell align="right">Unpaid credit at the end</TableCell>}
          </TableRow>
        </TableHead>
        <TableBody>
          {rows.map((r) => {
            const m = (v: string, strong = false) => (
              <MoneyText amount={v} currency={r.currency} strong={strong} />
            );
            return (
              <TableRow key={`${r.key}-${r.currency}`}>
                <TableCell>
                  <Link
                    component={RouterLink}
                    to={customers ? customerHoursPath(r.key) : machineDetailPath(r.key)}
                  >
                    {r.label}
                  </Link>
                </TableCell>
                <TableCell align="right">{m(r.sold)}</TableCell>
                <TableCell align="right">{m(r.earned_used)}</TableCell>
                <TableCell align="right">{m(r.earned_expired)}</TableCell>
                <TableCell align="right">{m(r.earned, true)}</TableCell>
                <TableCell align="right">{m(r.unused_closing)}</TableCell>
                {customers && (
                  <TableCell align="right">
                    {r.unpaid_credit_closing === null ? (
                      '—'
                    ) : (
                      <Link
                        component={RouterLink}
                        to={creditInvoicesPath({ customer_id: r.key })}
                        aria-label={`Credit invoices of ${r.label}`}
                      >
                        {m(r.unpaid_credit_closing)}
                      </Link>
                    )}
                  </TableCell>
                )}
              </TableRow>
            );
          })}
        </TableBody>
      </Table>
    </TableContainer>
  );
}

/**
 * Revenue (customer hours): what was sold, what was earned (hours used, and expired hours when the
 * company counts them), what was collected, and what is owed both ways — per currency, never summed.
 */
export function RevenuePage() {
  const [from, setFrom] = useState(() => dayjs().startOf('month').format('YYYY-MM-DD'));
  const [to, setTo] = useState(todayIsoDate);
  const [by, setBy] = useState<By>('CUSTOMER');
  const valid = isIsoDate(from) && isIsoDate(to) && from <= to;
  const load = useCallback(
    (signal: AbortSignal) => revenueService.report(from, to, signal),
    [from, to],
  );
  const res = useAsyncResource(load, [], valid);
  return (
    <>
      <PageHeader
        title="Revenue"
        subtitle="Hours sold, earned and collected in the period, and what is owed: unused hours to work off and unpaid credit to collect"
        actions={
          <ExportMenu
            reports={[
              { code: 'revenue', filters: { from, to } },
              { code: 'revenue_by', filters: { from, to, group_by: by } },
            ]}
          />
        }
      />
      <Box className="flex flex-col gap-3">
        <Box className="flex flex-wrap items-center gap-3">
          <TextField
            size="small"
            type="date"
            label="From"
            value={from}
            onChange={(e) => {
              setFrom(e.target.value);
            }}
            slotProps={{ inputLabel: { shrink: true } }}
          />
          <TextField
            size="small"
            type="date"
            label="To"
            value={to}
            onChange={(e) => {
              setTo(e.target.value);
            }}
            slotProps={{ inputLabel: { shrink: true } }}
          />
        </Box>
        {!valid && (
          <Alert severity="error">Choose a valid period (from must not be after to).</Alert>
        )}
        <AsyncContent
          resource={res}
          isEmpty={(d) => d.summaries.length === 0}
          emptyTitle="Nothing sold, earned or owed in this period"
          errorTitle="Could not load revenue"
        >
          {(d) => (
            <Box className="flex flex-col gap-3">
              <Typography variant="body2" color="text.secondary">
                {d.period_from} to {d.period_to}, company-local days ({d.timezone}). Earned means
                hours used in approved machine reports
                {d.expired_hours_earned
                  ? ', plus hours that expired unused'
                  : '; expired hours are shown but not counted as earned'}
                . Each currency is reported separately.
              </Typography>
              <Box className="grid gap-3 md:grid-cols-2">
                {d.summaries.map((s) => (
                  <RevenueSummaryCard
                    key={s.currency}
                    summary={s}
                    period={{ from: d.period_from, to: d.period_to }}
                    expiredEarned={d.expired_hours_earned}
                  />
                ))}
              </Box>
              <Paper variant="outlined">
                <Tabs
                  value={by}
                  aria-label="Revenue breakdown"
                  onChange={(_e, v: By) => {
                    setBy(v);
                  }}
                >
                  <Tab value="CUSTOMER" label="By customer" />
                  <Tab value="MACHINE" label="By machine" />
                </Tabs>
                <RowsTable by={by} rows={by === 'CUSTOMER' ? d.by_customer : d.by_machine} />
              </Paper>
            </Box>
          )}
        </AsyncContent>
      </Box>
    </>
  );
}
