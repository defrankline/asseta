import { Box, Paper, Tab, Tabs } from '@mui/material';
import { useCallback, useState } from 'react';
import { useParams, useSearchParams } from 'react-router';
import { CAPABILITY, useCapabilityEnabled } from '../../../access/capabilities';
import { PERMISSIONS } from '../../../access/permissionCodes';
import { customerService } from '../../../api/services/customerService';
import { AsyncContent } from '../../../components/feedback/AsyncContent';
import { ActionButtons } from '../../../components/lifecycle/ActionButtons';
import { ActiveChip } from '../../../components/lifecycle/ActiveChip';
import {
  DetailSection,
  EntityDetailsLayout,
} from '../../../components/lifecycle/EntityDetailsLayout';
import { useAsyncResource } from '../../../hooks/useAsyncResource';
import { useDisplayTimeZone } from '../../../hooks/useDisplayTimeZone';
import { ROUTES } from '../../../navigation/routes';
import { useSession } from '../../../session/useSession';
import { formatInstantIn } from '../../../utils/time';
import { HoursStatementPanel } from '../hours/HoursStatementPanel';
import { CustomerBalanceTab, CustomerStatementTab } from './CustomerFinanceTabs';
import { CustomerFields } from './CustomerViews';
import { customerLabel, useCustomerActions } from './useCustomerActions';

type TabKey = 'balance' | 'statement' | 'hours';

/**
 * With `tenant.finance.read` the receivable Balance and Statement (per currency); with
 * `tenant.hours.read` (customer hours on) the prepaid Hours statement.
 */
function CustomerTabs({ customerId }: { customerId: string }) {
  const { hasPermission } = useSession();
  const timeZone = useDisplayTimeZone();
  const hoursOn = useCapabilityEnabled(CAPABILITY.customerHours);
  const finance = hasPermission(PERMISSIONS.tenantFinanceRead);
  const hours = hoursOn && hasPermission(PERMISSIONS.tenantHoursRead);
  const [params] = useSearchParams();
  // `?tab=hours` (e.g. from Revenue by customer) opens the hours statement.
  const [tab, setTab] = useState<TabKey>(() =>
    hours && params.get('tab') === 'hours' ? 'hours' : finance ? 'balance' : 'hours',
  );
  if (!finance && !hours) return null;
  return (
    <Paper variant="outlined">
      <Tabs
        value={tab}
        aria-label="Customer records"
        onChange={(_e, v: TabKey) => {
          setTab(v);
        }}
      >
        {finance && <Tab value="balance" label="Balance" />}
        {finance && <Tab value="statement" label="Statement" />}
        {hours && <Tab value="hours" label="Hours statement" />}
      </Tabs>
      <Box className="p-3">
        {tab === 'balance' && <CustomerBalanceTab customerId={customerId} />}
        {tab === 'statement' && (
          <CustomerStatementTab customerId={customerId} timeZone={timeZone} />
        )}
        {tab === 'hours' && <HoursStatementPanel customerId={customerId} timeZone={timeZone} />}
      </Box>
    </Paper>
  );
}

/** Customer record with its balance and statements; edit, deactivate and reactivate. */
export function CustomerDetailPage() {
  const { customerId = '' } = useParams();
  const timeZone = useDisplayTimeZone();
  const load = useCallback(
    (signal: AbortSignal) => customerService.get(customerId, signal),
    [customerId],
  );
  const resource = useAsyncResource(load);
  const customer = resource.data;
  const { actionsFor, dialogs } = useCustomerActions({
    onChanged: resource.reload,
    onReload: resource.reload,
  });
  return (
    <>
      <EntityDetailsLayout
        title={customer === null ? 'Customer' : customerLabel(customer)}
        subtitle="Customer details"
        back={{ label: 'All customers', to: ROUTES.tenantCustomers }}
        {...(customer !== null
          ? {
              status: <ActiveChip active={customer.is_active} />,
              actions: <ActionButtons actions={actionsFor(customer)} />,
            }
          : {})}
        inactive={
          customer !== null && !customer.is_active
            ? {
                title:
                  'This customer is inactive: no new hours sales. Its history, balance and statement are kept.',
                reason: customer.deactivation_reason ?? null,
                since:
                  customer.deactivated_at == null
                    ? null
                    : formatInstantIn(customer.deactivated_at, timeZone),
              }
            : null
        }
      >
        <AsyncContent
          resource={resource}
          errorTitle="Could not load the customer"
          loadingLabel="Loading customer"
        >
          {(c) => (
            <div className="flex flex-col gap-6">
              <DetailSection title="Customer">
                <CustomerFields customer={c} />
              </DetailSection>
              <CustomerTabs key={c.id} customerId={c.id} />
            </div>
          )}
        </AsyncContent>
      </EntityDetailsLayout>
      {dialogs}
    </>
  );
}
