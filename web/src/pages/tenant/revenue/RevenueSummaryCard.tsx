import { Box, Divider, Link, Paper, Typography } from '@mui/material';
import { Link as RouterLink } from 'react-router';
import type { RevenueSummaryDto } from '../../../api/types';
import { MoneyText } from '../../../components/display/MoneyText';
import { withQuery } from '../../../navigation/urlFilters';
import { cashTabPath, ROUTES } from '../../../navigation/routes';
import { creditInvoicesPath, HOURS_ROUTES, hoursLedgerPath } from '../../../navigation/hoursRoutes';
import { hoursText } from '../hours/hoursDisplay';

interface Period {
  from: string;
  to: string;
}

interface Line {
  label: string;
  amount: string;
  /** The page holding the records behind the figure, when there is one. */
  to?: string;
  /** Extra words after the amount (e.g. the hours sold). */
  extra?: string;
  strong?: boolean;
  /** Movement sign shown before the label ("+" / "−"). */
  sign?: '+' | '−';
}

/** Ledger entries of one kind in the period. */
const ledger = (entryType: string, p: Period) =>
  hoursLedgerPath({ entry_type: entryType, date_from: p.from, date_to: p.to });

/** Lines of one currency, in the order the office reads them. */
function summarySections(
  s: RevenueSummaryDto,
  p: Period,
  expiredEarned: boolean,
): { title: string; note?: string; lines: Line[] }[] {
  const period = { date_from: p.from, date_to: p.to };
  return [
    {
      title: 'Sold and earned',
      lines: [
        {
          label: 'Sold (hours orders)',
          amount: s.sold,
          extra: hoursText(s.sold_hours),
          to: withQuery(HOURS_ROUTES.purchases, period),
        },
        { label: 'Earned: hours used', amount: s.earned_used, to: ledger('CONSUMED', p) },
        expiredEarned
          ? { label: 'Earned: hours expired', amount: s.earned_expired, to: ledger('EXPIRED', p) }
          : {
              label: 'Hours expired (not counted as earned)',
              amount: s.expired,
              to: ledger('EXPIRED', p),
            },
        { label: 'Refunded', amount: s.refunded, to: ledger('REFUNDED', p) },
        { label: 'Total earned', amount: s.earned, strong: true },
      ],
    },
    {
      title: 'Collected',
      note: 'Cash figures are at the end of the period.',
      lines: [
        {
          label: 'Collected: verified by the office',
          amount: s.collected_verified,
          to: withQuery(ROUTES.tenantCustomerPayments, { status: 'VERIFIED', ...period }),
        },
        {
          label: 'Awaiting verification',
          amount: s.collected_awaiting,
          to: withQuery(ROUTES.tenantCustomerPayments, { status: 'CLAIMED', ...period }),
        },
        {
          label: 'Cash still with field staff',
          amount: s.field_cash_held,
          to: cashTabPath('reconciliation'),
        },
        {
          label: 'Handed over — not yet checked',
          amount: s.field_cash_handed_over,
          to: cashTabPath('handovers', { status: 'CLAIMED' }),
        },
      ],
    },
    {
      title: 'Unused hours (owed as work)',
      lines: [
        { label: 'At the start', amount: s.unused.opening },
        { label: 'Activated', sign: '+', amount: s.unused.activated, to: ledger('ACTIVATED', p) },
        { label: 'Corrections', sign: '+', amount: s.unused.corrections },
        {
          label: 'Cancelled',
          sign: '−',
          amount: s.unused.cancelled,
          to: HOURS_ROUTES.cancellations,
        },
        { label: 'Used', sign: '−', amount: s.unused.used, to: ledger('CONSUMED', p) },
        { label: 'Expired', sign: '−', amount: s.unused.expired, to: ledger('EXPIRED', p) },
        { label: 'Refunded', sign: '−', amount: s.unused.refunded, to: ledger('REFUNDED', p) },
        { label: 'At the end', amount: s.unused.closing, strong: true, to: HOURS_ROUTES.balances },
      ],
    },
    {
      title: 'Unpaid credit (owed to us)',
      lines: [
        { label: 'At the start', amount: s.unpaid_credit.opening },
        {
          label: 'Invoiced',
          sign: '+',
          amount: s.unpaid_credit.invoiced,
          to: creditInvoicesPath(period),
        },
        { label: 'Paid', sign: '−', amount: s.unpaid_credit.paid },
        {
          label: 'At the end',
          amount: s.unpaid_credit.closing,
          strong: true,
          to: creditInvoicesPath(),
        },
      ],
    },
  ];
}

function SummaryLine({ line, currency }: { line: Line; currency: string }) {
  const label = line.sign === undefined ? line.label : `${line.sign} ${line.label}`;
  const amount = <MoneyText amount={line.amount} currency={currency} strong={line.strong} />;
  return (
    <Box className="flex items-baseline justify-between gap-3" component="li">
      <Typography variant="body2" sx={{ fontWeight: line.strong ? 600 : undefined }}>
        {label}
      </Typography>
      <Box className="flex items-baseline gap-2">
        {line.extra !== undefined && (
          <Typography variant="body2" color="text.secondary">
            {line.extra}
          </Typography>
        )}
        {line.to === undefined ? (
          amount
        ) : (
          <Link component={RouterLink} to={line.to} aria-label={`${label}: open the records`}>
            {amount}
          </Link>
        )}
      </Box>
    </Box>
  );
}

/** One currency's revenue: sold and earned, collected, and what is owed both ways (start → end). */
export function RevenueSummaryCard({
  summary,
  period,
  expiredEarned,
}: {
  summary: RevenueSummaryDto;
  period: Period;
  expiredEarned: boolean;
}) {
  const sections = summarySections(summary, period, expiredEarned);
  return (
    <Paper
      variant="outlined"
      component="section"
      aria-label={`Revenue in ${summary.currency}`}
      className="flex flex-col gap-2 p-3"
    >
      <Typography variant="subtitle1" sx={{ fontWeight: 600 }}>
        {summary.currency}
      </Typography>
      {sections.map((sec, i) => (
        <Box key={sec.title} className="flex flex-col gap-1">
          {i > 0 && <Divider className="my-1" />}
          <Typography variant="subtitle2">{sec.title}</Typography>
          {sec.note !== undefined && (
            <Typography variant="caption" color="text.secondary">
              {sec.note}
            </Typography>
          )}
          <Box component="ul" className="m-0 flex list-none flex-col gap-1 p-0">
            {sec.lines.map((line) => (
              <SummaryLine key={line.label} line={line} currency={summary.currency} />
            ))}
          </Box>
        </Box>
      ))}
    </Paper>
  );
}
