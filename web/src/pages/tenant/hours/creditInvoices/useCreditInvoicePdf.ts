import { useState } from 'react';
import type { CreditInvoiceSummaryDto } from '../../../../api/hoursTypes';
import { creditInvoiceService } from '../../../../api/services/creditInvoiceService';
import { saveBlob } from '../../../../components/data/exportFile';
import { useNotify } from '../../../../notifications/useNotify';

type InvoiceRef = Pick<CreditInvoiceSummaryDto, 'id' | 'invoice_number'>;

/** Object URLs of opened PDFs live long enough for the new tab to load and print them. */
const PRINT_URL_LIFETIME_MS = 60_000;

/**
 * Download or print a credit invoice PDF (fetched with the signed-in client, so it carries the
 * session and tenant). Print opens the PDF in a new tab, where the browser's viewer prints it.
 */
export function useCreditInvoicePdf() {
  const notify = useNotify();
  const [busyId, setBusyId] = useState<string | null>(null);
  const fail = (invoice: InvoiceRef) => {
    notify.error(
      new Error(`Could not get the PDF of ${invoice.invoice_number}. Please try again.`),
    );
  };
  const download = async (invoice: InvoiceRef) => {
    setBusyId(invoice.id);
    try {
      const file = await creditInvoiceService.downloadPdf(invoice.id, invoice.invoice_number);
      saveBlob(file.blob, `${invoice.invoice_number}.pdf`);
    } catch {
      fail(invoice);
    } finally {
      setBusyId(null);
    }
  };
  const print = async (invoice: InvoiceRef) => {
    setBusyId(invoice.id);
    // Opened during the click so pop-up blockers allow it; pointed at the PDF once it arrives.
    const tab = window.open('', '_blank');
    try {
      const file = await creditInvoiceService.downloadPdf(invoice.id, invoice.invoice_number);
      const url = URL.createObjectURL(file.blob);
      if (tab !== null) tab.location.href = url;
      else if (window.open(url, '_blank') === null)
        saveBlob(file.blob, `${invoice.invoice_number}.pdf`);
      setTimeout(() => {
        URL.revokeObjectURL(url);
      }, PRINT_URL_LIFETIME_MS);
    } catch {
      tab?.close();
      fail(invoice);
    } finally {
      setBusyId(null);
    }
  };
  return {
    busy: (invoice: InvoiceRef) => busyId === invoice.id,
    download: (invoice: InvoiceRef) => {
      void download(invoice);
    },
    print: (invoice: InvoiceRef) => {
      void print(invoice);
    },
  };
}
