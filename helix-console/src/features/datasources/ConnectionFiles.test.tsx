/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Toaster } from '@helix/ui';
import ConnectionFiles, { formatBytes } from './ConnectionFiles';
import { FilesRefused, httpConnectionFilesApi, type ConnectionFilesApi, type ConnectionFilesList } from '../../api/connection-files';
import { loadTexts } from '../../i18n';
import { resetCsrfCache } from '../../api/http';

beforeAll(async () => {
  await loadTexts('datasources');
});

/** A fake server holding files by name; an upload over 100 bytes is refused there too. */
function fakeApi(start: Record<string, number> = {}, refuseList?: FilesRefused) {
  const files = { ...start };
  const calls: string[] = [];
  const api: ConnectionFilesApi = {
    async list(connection): Promise<ConnectionFilesList> {
      calls.push(`list ${connection}`);
      if (refuseList) throw refuseList;
      return {
        files: Object.entries(files).sort().map(([path, size]) => ({ path, size, modified: null })),
        truncated: false,
        maxUploadBytes: 100,
        types: ['csv', 'json', 'jsonl', 'ndjson', 'parquet'],
      };
    },
    async upload(connection, file, replace) {
      calls.push(`upload ${connection} ${file.name} ${replace}`);
      if (files[file.name] != null && !replace) throw new FilesRefused(409, 'EXISTS', `${file.name} is already there`);
      if (file.name.endsWith('.sh')) throw new FilesRefused(415, 'FILE_TYPE', 'only .csv, .parquet, .json, .jsonl and .ndjson files can be uploaded');
      files[file.name] = file.size;
    },
    async remove(connection, path) {
      calls.push(`remove ${connection} ${path}`);
      delete files[path];
    },
  };
  return { api, calls, files };
}

function show(api: ConnectionFilesApi, hasFolder = true) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <ConnectionFiles connection="sales" hasFolder={hasFolder} api={api} />
      <Toaster />
    </QueryClientProvider>,
  );
}

const csv = (name: string, size = 5) => new File(['x'.repeat(size)], name, { type: 'text/csv' });

describe('A connection\'s files (CWBA-1370)', () => {
  it('lists the files with their sizes and says how to read them in SQL', async () => {
    show(fakeApi({ 'orders.csv': 2048, '2026/items.parquet': 12 }).api);
    const list = await screen.findByRole('list', { name: 'Files' });
    expect(within(list).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['2026/items.parquet12 B', 'orders.csv2.0 KB']);
    expect(screen.getByText(/read_parquet\('orders\.parquet'\)/)).toBeInTheDocument();
    expect(screen.getByText('CSV, Parquet, JSON or JSON Lines; up to 100 B each.')).toBeInTheDocument();
  });

  it('uploads new files', async () => {
    const user = userEvent.setup();
    const { api, calls } = fakeApi();
    show(api);
    expect(await screen.findByText('No files yet.')).toBeInTheDocument();
    await user.upload(screen.getByLabelText('Upload files', { selector: 'input' }), [csv('a.csv'), csv('b.csv')]);
    expect(await screen.findByText('a.csv uploaded.')).toBeInTheDocument();
    expect(calls).toContain('upload sales a.csv false');
    expect(calls).toContain('upload sales b.csv false');
    expect(await screen.findByText('b.csv')).toBeInTheDocument();
  });

  it('asks before replacing a file of the same name, and keeps it when told not to', async () => {
    const user = userEvent.setup();
    const { api, calls, files } = fakeApi({ 'orders.csv': 3 });
    show(api);
    await screen.findByText('orders.csv');
    await user.upload(screen.getByLabelText('Upload files', { selector: 'input' }), csv('orders.csv', 9));
    const ask = await screen.findByRole('dialog', { name: 'Replace orders.csv?' });
    await user.click(within(ask).getByRole('button', { name: 'Cancel' }));
    expect(files['orders.csv']).toBe(3);
    await user.upload(screen.getByLabelText('Upload files', { selector: 'input' }), csv('orders.csv', 9));
    const again = await screen.findByRole('dialog', { name: 'Replace orders.csv?' });
    await user.click(within(again).getByRole('button', { name: 'Replace' }));
    expect(await screen.findByText('orders.csv replaced.')).toBeInTheDocument();
    expect(calls).toContain('upload sales orders.csv true');
    expect(files['orders.csv']).toBe(9);
  });

  it('says why a file was refused, and refuses one over the limit without sending it', async () => {
    const user = userEvent.setup();
    const { api, calls } = fakeApi();
    show(api);
    await screen.findByText('No files yet.');
    const input = screen.getByLabelText('Upload files', { selector: 'input' });
    expect(input).toHaveAttribute('accept', '.csv,.parquet,.json,.jsonl,.ndjson');
    await user.upload(input, csv('big.csv', 101));
    expect(await screen.findByText("big.csv wasn't uploaded: larger than 100 B, the most this server accepts")).toBeInTheDocument();
    expect(calls.filter((c) => c.startsWith('upload'))).toEqual([]);
  });

  it('deletes a file after asking', async () => {
    const user = userEvent.setup();
    const { api, calls } = fakeApi({ 'orders.csv': 3 });
    show(api);
    await user.click(await screen.findByRole('button', { name: 'Delete orders.csv' }));
    const ask = await screen.findByRole('dialog', { name: 'Delete orders.csv?' });
    await user.click(within(ask).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText('orders.csv deleted.')).toBeInTheDocument();
    expect(calls).toContain('remove sales orders.csv');
    expect(await screen.findByText('No files yet.')).toBeInTheDocument();
  });

  it('without a saved files folder, says to set one and asks the server nothing', async () => {
    const { api, calls } = fakeApi();
    show(api, false);
    expect(screen.getByText(/Set a files folder in the settings above/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Upload files' })).not.toBeInTheDocument();
    expect(calls).toEqual([]);
  });

  it('when the server says the connection has no files folder, says the same', async () => {
    show(fakeApi({}, new FilesRefused(409, 'NO_FILES_FOLDER', 'this connection has no files folder')).api);
    expect(await screen.findByText(/Set a files folder in the settings above/)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('formats sizes', () => {
    expect([0, 1023, 1024, 15 * 1024, 5 * 1024 * 1024, 3 * 1024 ** 3].map(formatBytes)).toEqual(['0 B', '1023 B', '1.0 KB', '15 KB', '5.0 MB', '3.0 GB']);
  });
});

describe('the connection files API client', () => {
  it('sends a file as octet-stream, keeps sub-folders in a path, and reads a refusal', async () => {
    resetCsrfCache();
    const calls: Array<[string, RequestInit]> = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init: RequestInit = {}) => {
        if (String(url).includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF', 'X-CSRF-TOKEN': 'abc' } });
        calls.push([String(url), init]);
        return new Response(JSON.stringify({ code: 'EXISTS', message: 'orders.csv is already there' }), { status: 409, headers: { 'Content-Type': 'application/json' } });
      }),
    );
    try {
      await expect(httpConnectionFilesApi.upload('my sales', csv('orders.csv'), false)).rejects.toMatchObject({ code: 'EXISTS', status: 409 });
      const [url, init] = calls.at(-1)!;
      expect(url).toMatch(/\/api\/connectors\/v1\/connections\/my%20sales\/files\/orders\.csv$/);
      expect(init.method).toBe('PUT');
      expect((init.headers as Record<string, string>)['Content-Type']).toBe('application/octet-stream');
      await httpConnectionFilesApi.upload('my sales', csv('orders.csv'), true).catch(() => undefined);
      expect(calls.at(-1)![0]).toMatch(/\/files\/orders\.csv\?replace=true$/);
      await httpConnectionFilesApi.remove('my sales', '2026/q4 items.parquet').catch(() => undefined);
      expect(calls.at(-1)![0]).toMatch(/\/files\/2026\/q4%20items\.parquet$/);
      expect(calls.at(-1)![1].method).toBe('DELETE');
      await expect(httpConnectionFilesApi.list('my sales')).rejects.toMatchObject({ code: 'EXISTS', status: 409 });
    } finally {
      vi.unstubAllGlobals();
      resetCsrfCache();
    }
  });
});
