/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';

const SOURCES = '/plugin/studio-reporting/api/sources';

/** Studio Reporting's list on a fake server; PUTs are recorded, and each answers when `release` is called. */
function reportingServer(start: { sql: { name: string; label?: string }[]; olap: { name: string; label?: string }[] }, admin = true) {
  let approved = start;
  const puts: unknown[] = [];
  let release: () => void = () => {};
  const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const url = String(input);
    if (url.includes('/csrf/token')) return new Response(null, { status: 204 });
    if (!url.includes(SOURCES)) return new Response('', { status: 404 });
    if (init?.method === 'PUT') {
      const body = JSON.parse(String(init.body)) as typeof approved;
      puts.push(body);
      await new Promise<void>((done) => (release = done));
      approved = body;
      return new Response(JSON.stringify(approved), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    const info = { approved, admin, author: true, ...(admin ? { candidates: { sql: ['AgileBI', 'SampleData'], olap: [] } } : {}) };
    return new Response(JSON.stringify(info), { status: 200, headers: { 'Content-Type': 'application/json' } });
  });
  return { fetch, puts, release: () => release() };
}

const row = (name: string) =>
  within(screen.getByRole('list', { name: 'Databases and models' }))
    .getAllByRole('listitem')
    .find((li) => li.querySelector('.font-semibold')?.textContent === name && li.textContent?.includes('Database connection'))!;

afterEach(() => vi.restoreAllMocks());

describe('Allow in reports (CWBA-1281)', () => {
  it('lets an administrator allow a connection, one save at a time, keeping the rest of the list', async () => {
    const server = reportingServer({ sql: [], olap: [{ name: 'SteelWheels', label: 'Steel Wheels' }] });
    const user = userEvent.setup();
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource());
    const toggle = await screen.findByRole('switch', { name: 'Allow SampleData in reports' });
    // every database connection, and no model, gets one
    expect(within(row('AgileBI')).getByRole('switch', { name: 'Allow AgileBI in reports' })).toBeInTheDocument();
    expect(screen.getAllByRole('switch')).toHaveLength(2);
    expect(screen.getByText(/can write queries only on connections allowed in reports/)).toBeInTheDocument();
    expect(toggle).not.toBeChecked();

    await user.click(toggle);
    // disabled while its save is under way
    await waitFor(() => expect(toggle).toBeDisabled());
    expect(toggle).toBeChecked();
    expect(server.puts).toEqual([{ sql: [{ name: 'SampleData', label: 'SampleData' }], olap: [{ name: 'SteelWheels', label: 'Steel Wheels' }] }]);
    server.release();

    await waitFor(() => expect(toggle).toBeEnabled());
    expect(toggle).toBeChecked();
    expect(within(row('SampleData')).getByText('Allowed in reports')).toBeInTheDocument();
    expect(await screen.findByText('"SampleData" is now allowed in reports')).toBeInTheDocument();
  });

  it('makes the change again on the newer list when another administrator saved meanwhile (CWBA-1283)', async () => {
    // GET answers version v1; the first PUT finds v2 (Finance was allowed meanwhile); the retry saves from v2
    const puts: { body: unknown; ifMatch: string | null }[] = [];
    let approved: { sql: { name: string; label?: string }[]; olap: { name: string }[] } = { sql: [], olap: [] };
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes('/csrf/token')) return new Response(null, { status: 204 });
      if (!url.includes(SOURCES)) return new Response('', { status: 404 });
      const headers = { 'Content-Type': 'application/json' };
      if (init?.method === 'PUT') {
        const ifMatch = new Headers(init.headers).get('If-Match');
        puts.push({ body: JSON.parse(String(init.body)), ifMatch });
        if (puts.length === 1) {
          approved = { sql: [{ name: 'AgileBI', label: 'AgileBI' }], olap: [] };
          return new Response(JSON.stringify({ error: 'changed', code: 'changed', approved }), { status: 409, headers: { ...headers, ETag: '"v2"' } });
        }
        approved = JSON.parse(String(init.body));
        return new Response(JSON.stringify(approved), { status: 200, headers: { ...headers, ETag: '"v3"' } });
      }
      return new Response(JSON.stringify({ approved, admin: true, author: true, candidates: { sql: ['AgileBI', 'SampleData'], olap: [] } }), { status: 200, headers: { ...headers, ETag: '"v1"' } });
    });
    const user = userEvent.setup();
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource());
    await user.click(await screen.findByRole('switch', { name: 'Allow SampleData in reports' }));
    expect(await screen.findByText('"SampleData" is now allowed in reports')).toBeInTheDocument();
    expect(puts).toEqual([
      { body: { sql: [{ name: 'SampleData', label: 'SampleData' }], olap: [] }, ifMatch: '"v1"' },
      { body: { sql: [{ name: 'AgileBI', label: 'AgileBI' }, { name: 'SampleData', label: 'SampleData' }], olap: [] }, ifMatch: '"v2"' },
    ]);
  });

  it('says to try again when the list keeps changing (CWBA-1283)', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes('/csrf/token')) return new Response(null, { status: 204 });
      if (!url.includes(SOURCES)) return new Response('', { status: 404 });
      const headers = { 'Content-Type': 'application/json' };
      if (init?.method === 'PUT') {
        return new Response(JSON.stringify({ error: 'changed', code: 'changed', approved: { sql: [], olap: [] } }), { status: 409, headers: { ...headers, ETag: '"v9"' } });
      }
      return new Response(JSON.stringify({ approved: { sql: [], olap: [] }, admin: true, author: true, candidates: { sql: ['AgileBI', 'SampleData'], olap: [] } }), { status: 200, headers: { ...headers, ETag: '"v1"' } });
    });
    const user = userEvent.setup();
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource());
    const toggle = await screen.findByRole('switch', { name: 'Allow SampleData in reports' });
    await user.click(toggle);
    expect(await screen.findByText('Another administrator is changing the report data sources. Try again in a moment.')).toBeInTheDocument();
    await waitFor(() => expect(toggle).not.toBeChecked());
  });

  it('shows no switch, and asks nothing, for users who are not administrators', async () => {
    const server = reportingServer({ sql: [{ name: 'SampleData' }], olap: [] }, false);
    await renderApp(
      '/datasources',
      createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }),
      createFixtureSchedulerSource(),
      createFixtureDataSourceSource(),
    );
    await screen.findByRole('list', { name: 'Databases and models' });
    expect(screen.queryByRole('switch')).toBeNull();
    expect(screen.queryByText('Allowed in reports')).toBeNull();
    expect(server.fetch.mock.calls.some(([u]) => String(u).includes(SOURCES))).toBe(false);
  });

  it('shows nothing without Studio Reporting', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('', { status: 404 }));
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource());
    await screen.findByRole('list', { name: 'Databases and models' });
    await new Promise((r) => setTimeout(r, 50));
    expect(screen.queryByRole('switch')).toBeNull();
  });
});
