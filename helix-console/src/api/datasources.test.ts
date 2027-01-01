/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { describeTest, httpDataSourceSource } from './datasources';
import { resetCsrfCache } from './http';
import { loadTexts } from '../i18n';

// the texts load with the data source pages (CWBA-1058)
beforeAll(() => loadTexts('datasources'));

/** Answers by URL: the connection list as given, the other lists with one item each. */
function serve(connections: Response) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string) => {
      const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
      if (url.endsWith('/jdbc/connection')) return connections;
      if (url.endsWith('/analysis/catalog')) return json({ Item: ['SteelWheels'] });
      if (url.endsWith('/metadata/domain')) return json({ Item: ['steel-wheels.xmi', 'Sample_CSV.xmi'] });
      if (url.endsWith('/dsw/domain')) return json({ Item: ['Sample_CSV.xmi'] });
      return new Response(null, { status: 404 });
    }),
  );
}

describe('the data sources API client', () => {
  afterEach(() => vi.unstubAllGlobals());

  it("still lists the models when data-access refuses this user the connections (CWBA-360)", async () => {
    serve(new Response('<html>Permission is denied</html>', { status: 500 }));
    const list = await httpDataSourceSource.list();
    expect(list.map((s) => `${s.kind}:${s.id}`)).toEqual(['analysis:SteelWheels', 'metadata:steel-wheels.xmi', 'dsw:Sample_CSV.xmi']);
  });
});

describe('testing a connection (CWBA-438)', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    resetCsrfCache();
  });

  const connection = { name: 'Sales', hostname: 'db.example.com', databasePort: '5432', databaseName: 'sales', password: 'typed' };
  const answer = async (status: number, body: unknown) => {
    const calls: Array<[string, RequestInit]> = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init: RequestInit) => {
        if (url.includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF', 'X-CSRF-TOKEN': 'abc' } });
        calls.push([url, init]);
        return new Response(typeof body === 'string' ? body : JSON.stringify(body), { status });
      }),
    );
    return { result: await httpDataSourceSource.testConnection(JSON.stringify(connection)), calls };
  };

  it('asks the v2 endpoint, with the CSRF token', async () => {
    const { result, calls } = await answer(200, { connected: true });
    expect(result).toEqual({ ok: true, message: 'Connected to "sales".' });
    expect(calls).toHaveLength(1);
    expect(calls[0]![0]).toBe('/pentaho/plugin/data-access/api/v2/connections/test');
    expect(calls[0]![1]).toMatchObject({ method: 'POST', headers: { 'X-CSRF': 'abc', 'Content-Type': 'application/json' } });
  });

  it.each([
    [200, { connected: false, reason: 'sign-in' }, "Couldn't connect: the database refused the user name or password."],
    [200, { connected: false, reason: 'database' }, 'Couldn\'t connect: the server has no database named "sales".'],
    [200, { connected: false, reason: 'unreachable' }, "Couldn't connect: no database answers at db.example.com:5432. Check the server and port."],
    [200, { connected: false, reason: 'timeout' }, "Couldn't connect: the database at db.example.com:5432 didn't answer in time. Check the server and port."],
    [200, { connected: false, reason: 'driver' }, "Couldn't connect: the Helix server has no driver for this type of database."],
    // CWBA-1407: named causes, never the host or a path
    [200, { connected: false, reason: 'tls' }, "Couldn't connect: the database refused the connection's TLS. Change TLS under Advanced settings, or ask the database's administrator whether it accepts TLS."],
    [200, { connected: false, reason: 'refused' }, "Couldn't connect: the database refused the connection. Check its TLS setting and the server's access rules."],
    [200, { connected: false, reason: 'path' }, "Couldn't connect: the database file must be inside this server's folder for this connector. Use a path such as sales/sales.db."],
    [200, { connected: false, reason: 'something-new' }, "Couldn't connect. Check the server, port, database name and sign-in details."],
    [422, { code: 'validation-failed', path: 'password', message: 'x' }, 'Type the password to test this. The saved password is only used for the saved address and options.'],
    [422, { code: 'validation-failed', path: 'databaseType', message: 'x' }, "The test couldn't run. Try again, or save the connection without testing it."],
    [429, { code: 'busy', message: 'x' }, 'Other connection tests are still running. Try again in a moment.'],
    [403, '<html>no</html>', "You don't have permission to test database connections."],
    [404, '<html>Unavailable</html>', "The test couldn't run. Try again, or save the connection without testing it."],
    [200, '<html>odd</html>', "Couldn't connect. Check the server, port, database name and sign-in details."],
  ])('says what %i %j means', async (status, body, message) => {
    expect((await answer(status, body)).result).toEqual({ ok: false, message });
  });

  it.each(['tls', 'refused', 'path'])('names no host or port for %s (CWBA-1407)', async (reason) => {
    const { result } = await answer(200, { connected: false, reason });
    expect(result.message).not.toMatch(/db\.example\.com|5432/);
  });
});

// CWBA-1452: a file database (SQLite, DuckDB) has no database name; the test names the file as typed
describe('what a successful test names (CWBA-1452)', () => {
  it.each([
    [{ databaseName: 'sales' }, 'Connected to "sales".'],
    [{ databaseName: '', attributes: { file: 'sales/s.db' } }, 'Connected to "sales/s.db".'],
    [{ attributes: { file: '  sales/s.duckdb ' } }, 'Connected to "sales/s.duckdb".'],
    [{ databaseName: '', attributes: {} }, 'Connected.'],
    [{}, 'Connected.'],
  ])('%j says %s', (connection, message) => {
    expect(describeTest(connection, 200, { connected: true })).toEqual({ ok: true, message });
  });
});

describe('the installed connectors (CWBA-622)', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('reads the list, falling back for fields it does not know as given', async () => {
    const body = {
      connectors: [
        {
          id: 'h2',
          name: 'H2',
          description: null,
          category: 'database',
          kind: 'jdbc',
          type: 'CONNECTOR_H2',
          plugin: 'connector-h2',
          icon: null,
          properties: [
            { name: 'database', label: 'Database', type: 'string', required: true, secret: false, default: null, values: null, group: 'basic', showWhen: null, help: null },
            { name: 'x', label: 'X', type: 'colour', secret: true, group: 'elsewhere' },
          ],
          auth: [],
          capabilities: ['read', 'test'],
        },
      ],
    };
    const fetch = vi.fn(async () => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetch);
    const [h2] = await httpDataSourceSource.connectors!();
    expect(String((fetch.mock.calls[0] as unknown[])[0])).toMatch(/\/api\/connectors\/v1\/installed$/);
    expect(h2).toMatchObject({ id: 'h2', type: 'CONNECTOR_H2', icon: null, capabilities: ['read', 'test'] });
    expect(h2!.properties[1]).toEqual({ name: 'x', label: 'X', type: 'string', required: false, secret: true, default: null, values: null, group: 'basic', showWhen: null, help: null });
  });
});
