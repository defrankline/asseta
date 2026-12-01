import { afterEach, describe, expect, it, vi } from 'vitest';
import { creditInvoiceService } from './creditInvoiceService';

const mocks = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock('../client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../client')>();
  return { ...actual, http: { get: mocks.get } };
});

afterEach(() => {
  vi.clearAllMocks();
});

describe('creditInvoiceService.downloadPdf', () => {
  it('fetches the invoice PDF as a blob with the signed-in client', async () => {
    const blob = new Blob(['%PDF'], { type: 'application/pdf' });
    mocks.get.mockResolvedValue({
      status: 200,
      data: blob,
      headers: { 'content-disposition': 'attachment; filename="CI-2026-00001.pdf"' },
    });
    const file = await creditInvoiceService.downloadPdf('i1', 'CI-2026-00001');
    expect(mocks.get).toHaveBeenCalledWith(
      '/tenant/credit-invoices/i1.pdf',
      expect.objectContaining({ responseType: 'blob', tenantScoped: true }),
    );
    expect(file).toEqual({ blob, filename: 'CI-2026-00001.pdf' });
  });

  it('names the file after the invoice number when the server sends no name', async () => {
    mocks.get.mockResolvedValue({ status: 200, data: new Blob(['%PDF']), headers: {} });
    const file = await creditInvoiceService.downloadPdf('i1', 'CI-2026-00002');
    expect(file.filename).toBe('CI-2026-00002.pdf');
  });

  it('rejects on an error response', async () => {
    const body = JSON.stringify({
      error: { code: 'NOT_FOUND', message: 'nope', correlation_id: 'c1', details: [] },
    });
    mocks.get.mockResolvedValue({
      status: 404,
      data: new Blob([body], { type: 'application/json' }),
      headers: {},
    });
    await expect(creditInvoiceService.downloadPdf('i9', 'CI-X')).rejects.toMatchObject({
      status: 404,
    });
  });
});
