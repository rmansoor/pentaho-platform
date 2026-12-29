/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DatasetError, httpDatasetSource } from './datasets';
import { resetCsrfCache } from './http';

type Call = { url: string; method: string; headers: Record<string, string>; body?: BodyInit | null; signal?: AbortSignal | null };

/** Answers each request with the next response; the CSRF token request gets 204 without a token. */
function serve(...responses: Response[]) {
  const calls: Call[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit = {}) => {
      if (url.includes('/csrf/token')) return new Response(null, { status: 204 });
      calls.push({ url, method: init.method ?? 'GET', headers: (init.headers ?? {}) as Record<string, string>, body: init.body, signal: init.signal });
      return responses.shift()!;
    }),
  );
  return calls;
}
const json = (body: unknown, status = 200, etag?: string) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...(etag ? { ETag: etag } : {}) } });

describe('the datasets API client', () => {
  beforeEach(() => resetCsrfCache());
  afterEach(() => vi.unstubAllGlobals());

  it('reads the version from the ETag and sends it back as If-Match', async () => {
    const calls = serve(json({ name: 'Orders', id: 'orders' }, 200, '"7"'), json({ name: 'Orders 2', id: 'orders' }, 200, 'W/"8"'));
    const stored = await httpDatasetSource.get('orders');
    expect(stored.version).toBe('7');
    const updated = await httpDatasetSource.update('orders', { ...stored.definition, name: 'Orders 2' }, stored.version);
    expect(updated.version).toBe('8');
    expect(calls[1]).toMatchObject({ method: 'PUT', url: '/pentaho/plugin/data-access/api/v2/datasets/orders' });
    expect(calls[1]!.headers['If-Match']).toBe('"7"');
    expect(JSON.parse(String(calls[1]!.body))).toEqual({ name: 'Orders 2', id: 'orders' });
  });

  it('turns the API error body into a DatasetError with every problem', async () => {
    serve(json({ code: 'validation-failed', message: 'The source can\'t be read yet', path: 'source.sql', problems: [{ path: 'source.sql', message: 'is required' }] }, 422));
    const error = await httpDatasetSource.sample('orders').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(DatasetError);
    expect(error).toMatchObject({ status: 422, code: 'validation-failed', path: 'source.sql', problems: [{ path: 'source.sql', message: 'is required' }] });
  });

  it('passes on a refused VFS connection delete, such as one a dataset uses (CWBA-1004)', async () => {
    // the answer was dropped: the dialog closed, the connection stayed, and no warning was shown
    serve(json({ code: 'in-use', message: '1 dataset(s) read from Sales bucket', path: '', problems: [{ path: 'datasets.d0', message: 'Sales' }] }, 409));
    const error = await httpDatasetSource.deleteVfsConnection('c1', false).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(DatasetError);
    expect(error).toMatchObject({ status: 409, code: 'in-use', message: '1 dataset(s) read from Sales bucket', problems: [{ path: 'datasets.d0', message: 'Sales' }] });
    // another refusal, such as no permission, reaches the caller too
    serve(json({ code: 'forbidden', message: 'Managing connections needs the Manage Data Sources permission' }, 403));
    await expect(httpDatasetSource.deleteVfsConnection('c1', true)).rejects.toMatchObject({ status: 403, code: 'forbidden' });
    serve(new Response(null, { status: 204 }));
    await expect(httpDatasetSource.deleteVfsConnection('c1', true)).resolves.toBeUndefined();
  });

  it('reads values the server sends as null as absent', async () => {
    serve(
      json({ connection: 'Hibernate', schema: null, saved: {}, defaults: { connection: 'Hibernate', schema: null } }),
      json({ tables: [{ schema: null, name: 'ORDERS', type: 'TABLE', qualifiedName: 'ORDERS' }], truncated: false }),
    );
    expect(await httpDatasetSource.staging()).toEqual({ connection: 'Hibernate', saved: {}, defaults: { connection: 'Hibernate' } });
    expect((await httpDatasetSource.tables('SampleData')).tables[0]).toEqual({ name: 'ORDERS', type: 'TABLE', qualifiedName: 'ORDERS' });
  });

  it('lists the wizard sources, opens one read-only and upgrades it', async () => {
    const calls = serve(
      json({ sources: [{ domainId: 'Sales.xmi', name: 'Sales', kind: 'SQL', status: 'READY' }, { domainId: 'Old.xmi', kind: 'CSV', status: 'UNREADABLE', reason: 'damaged' }] }),
      json({ domainId: 'Sales.xmi', name: 'Sales', kind: 'SQL', definition: { name: 'Sales' }, notes: ['n'], publish: { differences: [] } }),
      json({ name: 'Sales', id: 'sales' }, 201, '"1"'),
      json({ name: 'Sales', id: 'sales' }, 200, '"1"'),
    );
    expect(await httpDatasetSource.wizardSources()).toEqual([
      { domainId: 'Sales.xmi', name: 'Sales', kind: 'SQL', status: 'READY' },
      { domainId: 'Old.xmi', kind: 'CSV', status: 'UNREADABLE', reason: 'damaged' },
    ]);
    expect((await httpDatasetSource.wizardSource('Sales.xmi')).notes).toEqual(['n']);
    expect(await httpDatasetSource.upgradeWizardSource('Sales.xmi')).toEqual({ definition: { name: 'Sales', id: 'sales' }, version: '1', created: true });
    expect((await httpDatasetSource.upgradeWizardSource('Sales.xmi')).created).toBe(false);
    expect(calls.map((c) => `${c.method} ${c.url}`)).toEqual([
      'GET /pentaho/plugin/data-access/api/v2/datasets/wizard-sources',
      'GET /pentaho/plugin/data-access/api/v2/datasets/wizard-sources/Sales.xmi',
      'POST /pentaho/plugin/data-access/api/v2/datasets/wizard-sources/Sales.xmi/upgrade',
      'POST /pentaho/plugin/data-access/api/v2/datasets/wizard-sources/Sales.xmi/upgrade',
    ]);
    expect(httpDatasetSource.wizardOriginalUrl('sales')).toBe('/pentaho/plugin/data-access/api/v2/datasets/sales/wizard-original');
  });

  it('only lists the wizard sources of a server that can\'t upgrade them', async () => {
    // Before CWBA-64 "wizard-sources" reads as a dataset id.
    const calls = serve(json({ code: 'not-found', message: 'No dataset with id "wizard-sources"' }, 404), json({ Item: ['Sales.xmi', 'Old.xmi'] }));
    expect(await httpDatasetSource.wizardSources()).toEqual([
      { domainId: 'Sales.xmi', name: 'Sales', status: 'LISTED' },
      { domainId: 'Old.xmi', name: 'Old', status: 'LISTED' },
    ]);
    expect(calls[1]!.url).toBe('/pentaho/plugin/data-access/api/datasource/dsw/ids');
  });

  it('previews with the draft, and can be aborted when a newer preview replaces it', async () => {
    const preview = { columns: [{ name: 'STATUS', label: 'Status', role: 'FIELD', type: 'STRING' }], rows: [['Shipped']], truncated: false, millis: 9 };
    const calls = serve(json(preview));
    const abort = new AbortController();
    const got = await httpDatasetSource.previewModel('orders', { fields: ['STATUS'], measures: [], definition: { name: 'Orders' } }, abort.signal);
    expect(got.rows).toEqual([['Shipped']]);
    expect(calls[0]).toMatchObject({ method: 'POST', url: '/pentaho/plugin/data-access/api/v2/datasets/orders/preview' });
    expect(JSON.parse(String(calls[0]!.body))).toEqual({ fields: ['STATUS'], measures: [], definition: { name: 'Orders' } });
    expect(calls[0]!.signal).toBe(abort.signal);
  });

  it('publishes with the version and returns what was published', async () => {
    const calls = serve(json({ domainId: 'sales.xmi', modelId: 'MODEL_1', catalogName: 'Sales', analysis: true, warnings: [] }, 200, '"4"'));
    const result = await httpDatasetSource.publish('sales', '3');
    expect(result).toEqual({ version: '4', published: { domainId: 'sales.xmi', modelId: 'MODEL_1', catalogName: 'Sales', analysis: true, warnings: [] } });
    expect(calls[0]).toMatchObject({ method: 'POST', url: '/pentaho/plugin/data-access/api/v2/datasets/sales/publish' });
    expect(calls[0]!.headers['If-Match']).toBe('"3"');
  });

  it('stages with the version and returns the new one', async () => {
    const calls = serve(json({ connection: 'Hibernate', table: 'DS_A_1', rows: 3, columns: [], warnings: [] }, 200, '"9"'));
    const result = await httpDatasetSource.stage('a', '8');
    expect(result).toEqual({ version: '9', table: { connection: 'Hibernate', table: 'DS_A_1', rows: 3, columns: [], warnings: [] } });
    expect(calls[0]).toMatchObject({ method: 'POST', url: '/pentaho/plugin/data-access/api/v2/datasets/a/stage' });
    expect(calls[0]!.headers['If-Match']).toBe('"8"');
  });

  it('uploads the file as the body, with its name and the version, and explains a refusal', async () => {
    const calls = serve(
      json({ name: 'Sales', id: 'sales', source: { type: 'FILE', file: { path: 'sales/1.csv', originalName: 'Q1 Sales.csv' } } }, 200, '"3"'),
      json({ code: 'too-large', message: 'The file is larger than 500 MB, the most this server accepts', path: 'file' }, 413),
    );
    const file = new File(['region,units\n'], 'Q1 Sales.csv', { type: 'text/csv' });
    const stored = await httpDatasetSource.uploadFile('sales', '2', file);
    expect(stored.version).toBe('3');
    expect(stored.definition.source?.file?.originalName).toBe('Q1 Sales.csv');
    expect(calls[0]).toMatchObject({ method: 'PUT', url: '/pentaho/plugin/data-access/api/v2/datasets/sales/file?name=Q1%20Sales.csv', body: file });
    expect(calls[0]!.headers).toMatchObject({ 'If-Match': '"2"', 'Content-Type': 'text/csv' });
    await expect(httpDatasetSource.uploadFile('sales', '3', file)).rejects.toMatchObject({ status: 413, code: 'too-large' });
  });
});
