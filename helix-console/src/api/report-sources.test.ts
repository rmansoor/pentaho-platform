/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { ReportSourcesChanged, fetchReportSources, saveReportSources, withConnection } from './report-sources';

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const csrf = () => new Response(null, { status: 204 });

afterEach(() => vi.restoreAllMocks());

describe('report data sources (CWBA-1281)', () => {
  const approved = { sql: [{ name: 'Sales', label: 'Sales data' }, { name: 'HR', label: 'HR' }], olap: [{ name: 'Cube', label: 'Cube' }] };

  it('allows one connection and keeps every other entry, and the cubes, as they were', () => {
    expect(withConnection(approved, 'Finance', true)).toEqual({
      sql: [{ name: 'Sales', label: 'Sales data' }, { name: 'HR', label: 'HR' }, { name: 'Finance', label: 'Finance' }],
      olap: [{ name: 'Cube', label: 'Cube' }],
    });
    // already allowed: its label stays
    expect(withConnection(approved, 'Sales', true).sql).toContainEqual({ name: 'Sales', label: 'Sales data' });
    expect(withConnection(approved, 'Sales', true).sql).toHaveLength(2);
  });

  it("keeps what the server stores with each entry, such as its connection's id (CWBA-1295)", async () => {
    const stored = { approved: { sql: [{ name: 'Sales', label: 'Sales', id: 'id-1' }], olap: [] }, admin: true };
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(stored));
    const info = await fetchReportSources();
    expect(withConnection(info!.approved, 'HR', true).sql).toEqual([{ name: 'Sales', label: 'Sales', id: 'id-1' }, { name: 'HR', label: 'HR' }]);
  });

  it('removes only that connection', () => {
    expect(withConnection(approved, 'Sales', false)).toEqual({ sql: [{ name: 'HR', label: 'HR' }], olap: [{ name: 'Cube', label: 'Cube' }] });
    expect(withConnection(approved, 'Nope', false)).toEqual({ sql: approved.sql, olap: approved.olap });
  });

  it('has no list without Studio Reporting', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('', { status: 404 }));
    expect(await fetchReportSources()).toBeNull();
  });

  it('reads the list, and whether the user may change it', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json({ approved, admin: true, author: true, candidates: { sql: ['Sales', 'HR'], olap: [] } }));
    const info = await fetchReportSources();
    expect(info?.admin).toBe(true);
    expect(info?.approved).toEqual(approved);
  });

  it("saves with PUT and shows the server's own message when it refuses", async () => {
    const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      if (String(input).includes('/csrf/token')) return csrf();
      expect(init?.method).toBe('PUT');
      expect(JSON.parse(String(init?.body))).toEqual({ sql: [], olap: [] });
      return json({ error: 'Only administrators choose the data sources reports may use' }, 403);
    });
    await expect(saveReportSources({ sql: [], olap: [] }, '"v1"')).rejects.toThrow('Only administrators choose the data sources reports may use');
    expect(fetch).toHaveBeenCalled();
  });

  it('reads the list’s version and saves from it with If-Match (CWBA-1283)', async () => {
    const seen: (string | null)[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      if (String(input).includes('/csrf/token')) return csrf();
      if (init?.method === 'PUT') {
        seen.push(new Headers(init.headers).get('If-Match'));
        return json({ sql: [], olap: [] });
      }
      return new Response(JSON.stringify({ approved, admin: true }), { headers: { 'Content-Type': 'application/json', ETag: '"v1"' } });
    });
    const info = await fetchReportSources();
    expect(info?.version).toBe('"v1"');
    await saveReportSources({ sql: [], olap: [] }, info!.version);
    expect(seen).toEqual(['"v1"']);
  });

  it('says the list changed, with the list as it is now and its version (CWBA-1283)', async () => {
    const now = { sql: [{ name: 'Finance', label: 'Finance', id: 'id-f' }], olap: [] };
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) =>
      String(input).includes('/csrf/token')
        ? csrf()
        : new Response(JSON.stringify({ error: 'Another administrator changed the report data sources. Reload and try again.', code: 'changed', approved: now }), {
            status: 409,
            headers: { 'Content-Type': 'application/json', ETag: '"v3"' },
          }),
    );
    const e = await saveReportSources({ sql: [], olap: [] }, '"v1"').catch((x: unknown) => x);
    expect(e).toBeInstanceOf(ReportSourcesChanged);
    expect((e as ReportSourcesChanged).approved).toEqual(now);
    expect((e as ReportSourcesChanged).version).toBe('"v3"');
  });

  it('treats a save that named no version (428, CWBA-1391) like a changed list', async () => {
    const now = { sql: [{ name: 'Sales', label: 'Sales', id: 'id-s' }], olap: [] };
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) =>
      String(input).includes('/csrf/token')
        ? csrf()
        : new Response(JSON.stringify({ error: 'Say which version', code: 'required', approved: now }), {
            status: 428,
            headers: { 'Content-Type': 'application/json', ETag: '"v4"' },
          }),
    );
    const e = await saveReportSources({ sql: [], olap: [] }, undefined).catch((x: unknown) => x);
    expect(e).toBeInstanceOf(ReportSourcesChanged);
    expect([(e as ReportSourcesChanged).status, (e as ReportSourcesChanged).version]).toEqual([428, '"v4"']);
    expect((e as ReportSourcesChanged).approved).toEqual(now);
  });
});
