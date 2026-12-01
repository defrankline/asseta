import { describe, expect, it } from 'vitest';
import { emptyPaymentValues, paymentFormSchema } from '../finance/payments/paymentForm';
import {
  emptyInvoicePayment,
  invoicePaymentSchema,
  toInvoicePaymentPayload,
} from './creditInvoices/invoicePaymentForm';
import { emptyPaymentLine, emptyPurchaseValues, purchaseSchema } from './purchaseForm';

const NOW = '2026-11-20T08:00:00Z';

describe('bank and mobile-money payment references are optional', () => {
  it('customer payments', async () => {
    for (const method of ['BANK', 'MOBILE_MONEY'] as const) {
      const v = { ...emptyPaymentValues(NOW, { method, customerId: 'c1' }), amount: '100' };
      await expect(paymentFormSchema.validateAt('reference', v)).resolves.toBe('');
      expect(paymentFormSchema.isValidSync(v)).toBe(true);
    }
  });

  it('hours sale payment lines', async () => {
    for (const method of ['BANK', 'MOBILE_MONEY'] as const) {
      const v = { ...emptyPurchaseValues(), payments: [emptyPaymentLine(method, '100', NOW)] };
      await expect(purchaseSchema.validateAt('payments[0].reference', v)).resolves.toBe('');
    }
  });

  it('credit invoice payments, sent without a reference', async () => {
    for (const method of ['BANK', 'MOBILE_MONEY'] as const) {
      const v = { ...emptyInvoicePayment('500', NOW), method };
      expect(invoicePaymentSchema.isValidSync(v)).toBe(true);
      await expect(invoicePaymentSchema.validateAt('reference', v)).resolves.toBe('');
      expect(toInvoicePaymentPayload(v, 'client-1', { office: true }).reference).toBeNull();
    }
  });
});
