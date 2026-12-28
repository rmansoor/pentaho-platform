/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { httpRepoSource, parseFolderResponse, toPathId } from './repo';

describe('toPathId', () => {
  it('encodes slashes as colons and escapes colons in names', () => {
    expect(toPathId('/public/Steel Wheels')).toBe(encodeURIComponent(':public:Steel Wheels'));
    expect(toPathId('/public/a:b')).toBe(encodeURIComponent(':public:a\tb'));
    expect(toPathId('/')).toBe(encodeURIComponent(':'));
  });
});

describe('parseFolderResponse', () => {
  it('accepts the JAXB shape: string booleans, epoch strings, single child as an object', () => {
    const folder = parseFolderResponse({
      file: { name: 'Reports', path: '/public/Reports', folder: 'true', lastModifiedDate: '1787821200000' },
      children: {
        file: {
          name: 'Buyer Report.prpt',
          path: '/public/Reports/Buyer Report.prpt',
          folder: 'false',
          fileSize: '61442',
          lastModifiedDate: '1787821200000',
          owner: 'admin',
        },
      },
    });

    expect(folder.folder).toMatchObject({ folder: true, kind: 'folder', title: 'Reports' });
    expect(folder.children).toHaveLength(1);
    expect(folder.children[0]).toMatchObject({
      title: 'Buyer Report',
      kind: 'report',
      folder: false,
      size: 61442,
      owner: 'admin',
    });
    expect(folder.children[0]?.modified?.getTime()).toBe(1787821200000);
  });

  it('handles a live 11.1 folder entry: native types, fileSize -1, empty modified date, null owner', () => {
    const folder = parseFolderResponse({
      file: { name: 'public', path: '/public', title: 'Public', folder: true, fileSize: -1, createdDate: '1795643461373', lastModifiedDate: '' },
      children: [
        {
          file: { name: 'Steel Wheels', path: '/public/Steel Wheels', folder: true, fileSize: -1, createdDate: '1795643462385', lastModifiedDate: '', owner: null },
        },
      ],
    });
    expect(folder.folder.title).toBe('Public');
    expect(folder.children[0]).toMatchObject({ folder: true, size: undefined, owner: undefined });
    // Falls back to the creation date when the modified date is empty.
    expect(folder.children[0]?.modified?.getTime()).toBe(1795643462385);
  });

  it('accepts native JSON types and a missing children list', () => {
    const folder = parseFolderResponse({
      file: { name: 'Empty', path: '/public/Empty', folder: true, lastModifiedDate: 1787821200000 },
    });
    expect(folder.folder.folder).toBe(true);
    expect(folder.children).toEqual([]);
  });

  it('prefers the localized title over the file name', () => {
    const folder = parseFolderResponse({
      file: { name: 'x', path: '/x', folder: 'true' },
      children: [{ file: { name: 'sales.prpt', path: '/x/sales.prpt', title: 'Ventes', folder: 'false' } }],
    });
    expect(folder.children[0]?.title).toBe('Ventes');
  });

  it('lists a file whose title is only its file name by the name without the extension (CWBA-785 F3)', () => {
    const folder = parseFolderResponse({
      file: { name: 'x', path: '/x', folder: 'true' },
      children: [
        { file: { name: 'UX review inventory.prpt', path: '/x/UX review inventory.prpt', title: 'UX review inventory.prpt', folder: 'false' } },
        { file: { name: 'notes.v2', path: '/x/notes.v2', title: 'Notes', folder: 'false' } },
      ],
    });
    expect(folder.children.map((c) => c.title)).toEqual(['UX review inventory', 'Notes']);
  });
});

describe('getItem', () => {
  afterEach(() => vi.unstubAllGlobals());

  it("is a 404 for a path that doesn't exist, which the server answers with 204 and no body (CWBA-434)", async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(null, { status: 204 })));
    await expect(httpRepoSource.getItem('/public/no-such-folder')).rejects.toMatchObject({ name: 'ApiError', status: 404 });
  });

  it('keeps any other error as it is', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(null, { status: 403 })));
    await expect(httpRepoSource.getItem('/public/secret')).rejects.toMatchObject({ name: 'ApiError', status: 403 });
  });
});

describe('deleting while a schedule writes into the folder (CWBA-484)', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('says so, for the trash and for good', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('busy', { status: 409 })));
    await expect(httpRepoSource.moveToTrash(['f1'])).rejects.toMatchObject({ name: 'ApiError', status: 409, message: expect.stringContaining('Try again in a moment') });
    await expect(httpRepoSource.deletePermanently(['f1'])).rejects.toMatchObject({ status: 409, message: expect.stringContaining('pause the schedule') });
  });

  it('keeps other failures as they are', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(null, { status: 500 })));
    await expect(httpRepoSource.moveToTrash(['f1'])).rejects.toMatchObject({ name: 'ApiError', status: 500 });
  });
});

describe('a report refused for its data (CWBA-816)', () => {
  afterEach(() => vi.unstubAllGlobals());

  it("gives the server's words, as text", async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('You don&#39;t have access to the data this content uses. Ask an administrator for access.\n', { status: 403, headers: { 'Content-Type': 'text/html' } })));
    await expect(httpRepoSource.reportPrompt('/public/r.prpt', 'renderMode=PARAMETER')).rejects.toMatchObject({
      name: 'ApiError',
      status: 403,
      message: "You don't have access to the data this content uses. Ask an administrator for access.",
    });
  });

  it('keeps the status when the server says nothing, and for other failures', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 403, statusText: 'Forbidden' })));
    await expect(httpRepoSource.reportPrompt('/public/r.prpt', '')).rejects.toMatchObject({ status: 403, message: '403 Forbidden' });
    vi.stubGlobal('fetch', vi.fn(async () => new Response('<html>stack trace</html>', { status: 500, statusText: 'Server Error' })));
    await expect(httpRepoSource.reportPrompt('/public/r.prpt', '')).rejects.toMatchObject({ status: 500, message: '500 Server Error' });
  });
});

describe('Go to search (CWBA-1021)', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('asks the server once, with the text and the limit', async () => {
    const fetch = vi.fn(async () => Response.json({ files: [{ id: '1', name: 'Q3 sales.prpt', path: '/public/Q3 sales.prpt', folder: false, hidden: false }], more: true }));
    vi.stubGlobal('fetch', fetch);
    const found = await httpRepoSource.searchNames('q3 sales', 20);
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(String((fetch.mock.calls[0] as unknown[])[0])).toMatch(/\/api\/repo\/files\/search\?q=q3%20sales&limit=20$/);
    expect(found.items.map((i) => i.path)).toEqual(['/public/Q3 sales.prpt']);
    expect(found.more).toBe(true);
  });
});
