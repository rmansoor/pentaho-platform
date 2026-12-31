/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Toaster } from '@helix/ui';
import { ConnectorDataFoldersCard } from './ConnectorDataFoldersCard';
import { DataFolderRefused, type DataFolderEntry, type DataFoldersApi } from '../../api/data-folders';
import { loadTexts } from '../../i18n';

beforeAll(async () => {
  await loadTexts('datasets');
});

const duck = (over: Partial<DataFolderEntry> = {}): DataFolderEntry => ({
  id: 'duckdb',
  name: 'DuckDB',
  folder: '/opt/pentaho-server/pentaho-solutions/system/connector-duckdb-data',
  source: 'default',
  chosen: null,
  property: 'helix.duckdb.root',
  environment: 'HELIX_DUCKDB_ROOT',
  error: null,
  ...over,
});

/** A fake server: folders under /srv are taken, anything else refused. */
function fakeApi(start: DataFolderEntry[] | null): DataFoldersApi & { calls: string[] } {
  let list = start;
  const calls: string[] = [];
  return {
    calls,
    async list() {
      calls.push('list');
      return list;
    },
    async choose(id, folder) {
      calls.push(`choose ${id} ${folder}`);
      if (!folder.startsWith('/srv/')) throw new DataFolderRefused(400, 'SERVER_FOLDER', "this folder is one of the server's own folders");
      list = list!.map((e) => (e.id === id ? { ...e, folder, chosen: folder, source: e.source === 'property' || e.source === 'environment' ? e.source : 'administration' } : e));
      return list.find((e) => e.id === id)!;
    },
    async clear(id) {
      calls.push(`clear ${id}`);
      list = list!.map((e) => (e.id === id ? duck({ id: e.id, name: e.name }) : e));
      return list.find((e) => e.id === id)!;
    },
  };
}

function show(api: DataFoldersApi) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <ConnectorDataFoldersCard api={api} />
      <Toaster />
    </QueryClientProvider>,
  );
}

describe('ConnectorDataFoldersCard', () => {
  it('shows the folder in use, where it comes from and the order', async () => {
    show(fakeApi([duck()]));
    const section = await screen.findByRole('region', { name: 'DuckDB' });
    expect(within(section).getByText('/opt/pentaho-server/pentaho-solutions/system/connector-duckdb-data')).toBeTruthy();
    expect(within(section).getByText(/the default/)).toBeTruthy();
    expect(screen.getByText(/its system property, its environment variable, the folder chosen here, then its default/)).toBeTruthy();
    expect(within(section).queryByRole('button', { name: 'Use the default' })).toBeNull();
  });

  it('asks before changing, says files are not moved, then shows the choice', async () => {
    const api = fakeApi([duck()]);
    show(api);
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText('Another folder for DuckDB'), '/srv/big-disk');
    await user.click(screen.getByRole('button', { name: 'Change' }));
    const ask = await screen.findByRole('dialog');
    expect(within(ask).getByText(/Files aren't moved/)).toBeTruthy();
    expect(within(ask).getByText(/\/srv\/big-disk/)).toBeTruthy();
    expect(api.calls).toEqual(['list']);
    await user.click(within(ask).getByRole('button', { name: 'Change' }));
    expect(await screen.findByText('DuckDB now uses /srv/big-disk for new connections.')).toBeTruthy();
    expect(api.calls).toContain('choose duckdb /srv/big-disk');
    expect(await screen.findByText('Chosen here:')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Use the default' })).toBeTruthy();
  });

  it('cancelling the question changes nothing', async () => {
    const api = fakeApi([duck()]);
    show(api);
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText('Another folder for DuckDB'), '/srv/x');
    await user.click(screen.getByRole('button', { name: 'Change' }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    expect(api.calls).toEqual(['list']);
  });

  it("shows the server's reason when a folder is refused", async () => {
    const api = fakeApi([duck()]);
    show(api);
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText('Another folder for DuckDB'), '/opt/pentaho-server');
    await user.click(screen.getByRole('button', { name: 'Change' }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Change' }));
    expect(await screen.findByText("The folder wasn't changed: this folder is one of the server's own folders")).toBeTruthy();
  });

  it('says when the environment variable wins over the folder chosen here', async () => {
    show(fakeApi([duck({ source: 'environment', folder: '/env/duck', chosen: '/srv/chosen' })]));
    expect(await screen.findByText(/HELIX_DUCKDB_ROOT is set on the server, so it wins over the folder chosen here/)).toBeTruthy();
    expect(screen.getByText('/srv/chosen')).toBeTruthy();
  });

  it('goes back to the default after asking', async () => {
    const api = fakeApi([duck({ source: 'administration', folder: '/srv/a', chosen: '/srv/a' })]);
    show(api);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Use the default' }));
    const ask = await screen.findByRole('dialog');
    expect(within(ask).getByText(/New connections open in the default folder/)).toBeTruthy();
    await user.click(within(ask).getByRole('button', { name: 'Use the default' }));
    expect(await screen.findByText('DuckDB uses its default folder for new connections.')).toBeTruthy();
    expect(api.calls).toContain('clear duckdb');
  });

  it('is hidden for anyone who is not an administrator, and when no connector has a data folder', async () => {
    for (const answer of [null, []]) {
      const api = fakeApi(answer);
      const { container, unmount } = show(api);
      await waitFor(() => expect(api.calls).toEqual(['list']));
      await new Promise((r) => setTimeout(r, 0));
      expect(container.querySelector('h2')).toBeNull();
      unmount();
    }
  });

  it("shows a connector's error when its folder can't be used", async () => {
    show(fakeApi([duck({ folder: null, source: null, error: 'the folder set by HELIX_DUCKDB_ROOT must be an existing folder' })]));
    expect(await screen.findByRole('alert')).toBeTruthy();
  });
});
