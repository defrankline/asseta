import Download from '@mui/icons-material/Download';
import Print from '@mui/icons-material/Print';
import { Button, Stack } from '@mui/material';
import type { CreditInvoiceSummaryDto } from '../../../../api/hoursTypes';
import { useCreditInvoicePdf } from './useCreditInvoicePdf';

/** "Download PDF" and "Print" for one credit invoice (e.g. under the order's invoice summary). */
export function CreditInvoicePdfButtons({
  invoice,
}: {
  invoice: Pick<CreditInvoiceSummaryDto, 'id' | 'invoice_number'>;
}) {
  const pdf = useCreditInvoicePdf();
  const busy = pdf.busy(invoice);
  return (
    <Stack direction="row" spacing={1}>
      <Button
        size="small"
        variant="outlined"
        startIcon={<Download />}
        disabled={busy}
        onClick={() => {
          pdf.download(invoice);
        }}
      >
        Download PDF
      </Button>
      <Button
        size="small"
        variant="outlined"
        startIcon={<Print />}
        disabled={busy}
        onClick={() => {
          pdf.print(invoice);
        }}
      >
        Print
      </Button>
    </Stack>
  );
}
