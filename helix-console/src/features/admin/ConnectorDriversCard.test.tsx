/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Toaster } from '@helix/ui';
import ConnectorDriversCard from './ConnectorDriversCard';
import { httpDriversApi, type DriverConnector, type DriversApi } from '../../api/connector-drivers';
import { loadTexts } from '../../i18n';
import { resetCsrfCache } from '../../api/http';

beforeAll(async () => {
  await loadTexts('admin');
});

const waiting = (over: Partial<DriverConnector> = {}): DriverConnector => ({
  id: 'vendor',
  name: 'Vendor DB',
  status: 'waiting',
  files: ['vendordb-*.jar'],
  acceptedVersions: '>=2.1.0 <3.0.0',
  acceptedChecksums: 0,
  downloadUrl: 'https://vendor.example.com/jdbc',
  found: [{ file: 'vendordb-1.9.jar', accepted: false, reason: 'version 1.9 is not one the connector accepts (>=2.1.0 <3.0.0)' }],
  missing: ['vendordb-*.jar'],
  restartToLoad: false,
  ...over,
});

/** A fake server: an upload named vendordb-2*.jar is accepted, anything else refused. */
function fakeApi(list: DriverConnector[]): DriversApi & { uploads: string[]; removed: string[]; replaced: string[]; rolledBack: string[] } {
  const uploads: string[] = [];
  const removed: string[] = [];
  const replaced: string[] = [];
  const rolledBack: string[] = [];
  return {
    uploads,
    removed,
    replaced,
    rolledBack,
    async replace(id, file) {
      replaced.push(`${id}/${file.name}`);
      const i = list.findIndex((c) => c.id === id);
      list[i] = { ...list[i]!, staged: [file.name] };
      return { accepted: true };
    },
    async rollback(id) {
      rolledBack.push(id);
    },
    async list() {
      return structuredClone(list);
    },
    async upload(id, file) {
      uploads.push(`${id}/${file.name}`);
      if (!file.name.startsWith('vendordb-2')) return { accepted: false, reason: 'the connector expects vendordb-*.jar' };
      list[0] = { ...list[0]!, found: [{ file: file.name, accepted: true, version: '2.4.1' }], missing: [], restartToLoad: true };
      return { accepted: true };
    },
    async remove(id, file) {
      removed.push(`${id}/${file}`);
      list[0] = { ...list[0]!, found: list[0]!.found.filter((f) => f.file !== file) };
    },
  };
}

function show(api: DriversApi, onOpenPlugins?: () => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <ConnectorDriversCard api={api} onOpenPlugins={onOpenPlugins} />
      <Toaster />
    </QueryClientProvider>,
  );
}

const jar = (name: string) => new File(['PK'], name, { type: 'application/java-archive' });

describe('Connector drivers card (CWBA-623)', () => {
  it('shows what a waiting connector expects and accepts, the vendor page, and why a file is not used', async () => {
    show(fakeApi([waiting()]));
    const card = await screen.findByRole('group', { name: 'Vendor DB' });
    expect(within(card).getByText('Driver needed')).toBeInTheDocument();
    expect(card).toHaveTextContent('Expects: vendordb-*.jar · Accepts versions >=2.1.0 <3.0.0');
    const link = within(card).getByRole('link', { name: /Vendor download page/ });
    expect(link).toHaveAttribute('href', 'https://vendor.example.com/jdbc');
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
    expect(card).toHaveTextContent('Not used: version 1.9 is not one the connector accepts (>=2.1.0 <3.0.0)');
    expect(card).toHaveTextContent('Still needed: vendordb-*.jar');
  });

  it('uploads an accepted driver and says it loads at the next start', async () => {
    const user = userEvent.setup();
    const api = fakeApi([waiting()]);
    show(api);
    await user.upload(await screen.findByLabelText('Upload a driver for Vendor DB', { selector: 'input' }), jar('vendordb-2.4.jar'));
    expect(await screen.findByText('Added vendordb-2.4.jar. It is used from the next start of the server.')).toBeInTheDocument();
    expect(api.uploads).toEqual(['vendor/vendordb-2.4.jar']);
    expect(await screen.findByText('The driver is complete. The connector loads at the next start of the server.')).toBeInTheDocument();
    expect(screen.getByRole('group', { name: 'Vendor DB' })).toHaveTextContent('Accepted, version 2.4.1');
  });

  it('says why an upload was refused', async () => {
    const user = userEvent.setup();
    show(fakeApi([waiting()]));
    await user.upload(await screen.findByLabelText('Upload a driver for Vendor DB', { selector: 'input' }), jar('other.jar'));
    expect(await screen.findByText("other.jar wasn't kept: the connector expects vendordb-*.jar")).toBeInTheDocument();
  });

  it('removes a file the waiting connector does not use, and a loaded connector\'s driver too', async () => {
    const user = userEvent.setup();
    const api = fakeApi([waiting(), waiting({ id: 'used', name: 'Used DB', status: 'loaded', found: [{ file: 'u.jar', accepted: true }], missing: [] })]);
    show(api);
    await user.click(await within(await screen.findByRole('group', { name: 'Vendor DB' })).findByRole('button', { name: 'Remove vendordb-1.9.jar' }));
    expect(await screen.findByText('Removed vendordb-1.9.jar')).toBeInTheDocument();
    expect(api.removed).toEqual(['vendor/vendordb-1.9.jar']);
    const used = screen.getByRole('group', { name: 'Used DB' });
    expect(within(used).getByText('In use')).toBeInTheDocument();
    expect(within(used).getByRole('button', { name: 'Remove u.jar' })).toBeInTheDocument();
  });

  it('shows the driver, its licence and who installed it; replaces a driver in use and rolls back (CWBA-772)', async () => {
    const user = userEvent.setup();
    const api = fakeApi([
      waiting({
        id: 'mysql',
        name: 'MySQL',
        status: 'loaded',
        driver: 'MySQL Connector/J',
        className: 'com.mysql.cj.jdbc.Driver',
        licence: 'GPL-2.0-only WITH Universal-FOSS-exception-1.0',
        licenceUrl: 'https://oss.oracle.com/licenses/universal-foss-exception/',
        found: [{ file: 'mysql-connector-j-9.1.0.jar', accepted: true, version: '9.1.0', installedBy: 'admin', installedAt: '2026-12-22T21:04:11Z', source: 'upload' }],
        missing: [],
        previous: ['mysql-connector-j-8.4.0.jar'],
      }),
    ]);
    show(api);
    const card = await screen.findByRole('group', { name: 'MySQL' });
    expect(card).toHaveTextContent('MySQL Connector/J (com.mysql.cj.jdbc.Driver)');
    expect(within(card).getByRole('link', { name: 'Licence: GPL-2.0-only WITH Universal-FOSS-exception-1.0' })).toHaveAttribute(
      'href',
      'https://oss.oracle.com/licenses/universal-foss-exception/',
    );
    expect(card).toHaveTextContent(/installed by admin on .* \(upload\)/);
    expect(within(card).queryByRole('button', { name: /Upload a driver/ })).not.toBeInTheDocument();

    await user.click(within(card).getByRole('button', { name: 'Roll back to mysql-connector-j-8.4.0.jar' }));
    expect(await screen.findByText('The earlier driver comes back at the next start of the server.')).toBeInTheDocument();
    expect(api.rolledBack).toEqual(['mysql']);

    await user.upload(within(card).getByLabelText('Replace the driver of MySQL', { selector: 'input' }), jar('mysql-connector-j-9.2.0.jar'));
    expect(await screen.findByText('Staged mysql-connector-j-9.2.0.jar. It replaces the current driver at the next start of the server.')).toBeInTheDocument();
    expect(api.replaced).toEqual(['mysql/mysql-connector-j-9.2.0.jar']);
    expect(await within(card).findByText('Waiting for the next start: mysql-connector-j-9.2.0.jar')).toBeInTheDocument();
  });

  it('lists the connectors under the title and intro', async () => {
    show(fakeApi([waiting(), waiting({ id: 'used', name: 'Used DB', status: 'loaded', found: [{ file: 'u.jar', accepted: true }], missing: [] })]));
    const page = screen.getByRole('region', { name: 'Connector drivers' });
    expect(page).toHaveTextContent('These connectors use a driver you supply.');
    expect(await within(page).findAllByRole('group')).toHaveLength(2);
    expect(within(page).queryByText('No installed connector needs a driver you supply.')).not.toBeInTheDocument();
  });

  it('with no connector needing a driver, says so under the title and points to Installed plugins (CWBA-944)', async () => {
    const user = userEvent.setup();
    const onOpenPlugins = vi.fn();
    show(fakeApi([]), onOpenPlugins);
    const page = screen.getByRole('region', { name: 'Connector drivers' });
    expect(within(page).getByRole('heading', { name: 'Connector drivers' })).toBeInTheDocument();
    expect(page).toHaveTextContent('These connectors use a driver you supply.');
    expect(await within(page).findByText('No installed connector needs a driver you supply.')).toBeInTheDocument();
    expect(page).toHaveTextContent('A connector that needs one is listed here once its plugin is installed.');
    expect(within(page).queryByRole('group')).not.toBeInTheDocument();
    await user.click(within(page).getByRole('button', { name: 'Installed plugins' }));
    expect(onOpenPlugins).toHaveBeenCalledTimes(1);
  });

  it('without a way to open Installed plugins, still says why the list is empty', async () => {
    show(fakeApi([]));
    expect(await screen.findByText('No installed connector needs a driver you supply.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Installed plugins' })).not.toBeInTheDocument();
  });

  it('when the list cannot be read, shows the error under the title and tries again (CWBA-944)', async () => {
    const user = userEvent.setup();
    let fail = true;
    const api = fakeApi([waiting()]);
    const list = api.list;
    const failing: DriversApi = { ...api, list: (signal) => (fail ? Promise.reject(new Error('The server answered 500')) : list(signal)) };
    show(failing);
    const page = screen.getByRole('region', { name: 'Connector drivers' });
    const alert = await within(page).findByRole('alert');
    expect(alert).toHaveTextContent('The server answered 500');
    expect(within(page).getByRole('heading', { name: 'Connector drivers' })).toBeInTheDocument();
    fail = false;
    await user.click(within(alert).getByRole('button', { name: 'Try again' }));
    expect(await within(page).findByRole('group', { name: 'Vendor DB' })).toBeInTheDocument();
    expect(within(page).queryByRole('alert')).not.toBeInTheDocument();
  });
});

describe('the drivers API client', () => {
  it('sends the jar as octet-stream to the connector and file, and reads a refusal', async () => {
    resetCsrfCache();
    const calls: Array<[string, RequestInit]> = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init: RequestInit) => {
        if (String(url).includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF', 'X-CSRF-TOKEN': 'abc' } });
        calls.push([String(url), init]);
        return new Response(JSON.stringify({ file: 'x', accepted: false, reason: 'too old' }), { status: 422, headers: { 'Content-Type': 'application/json' } });
      }),
    );
    try {
      const r = await httpDriversApi.upload('vendor db', jar('vendordb-1.jar'));
      expect(r).toEqual({ accepted: false, reason: 'too old' });
      const [url, init] = calls.at(-1)!;
      expect(url).toMatch(/\/api\/connectors\/v1\/drivers\/vendor%20db\/vendordb-1\.jar$/);
      expect(init.method).toBe('PUT');
      expect((init.headers as Record<string, string>)['Content-Type']).toBe('application/octet-stream');
    } finally {
      vi.unstubAllGlobals();
      resetCsrfCache();
    }
  });
});
