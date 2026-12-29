/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { listingConfig } from '../../api/repo-context';
import { httpRepoSource, parseChildrenPage } from '../../api/repo';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';
const grid = () => screen.getByRole('grid', { name: 'Files in Reports' });
const rowCount = () => within(grid()).getAllByRole('row').length - 1;

const pageSize = listingConfig.pageSize;
beforeEach(() => {
  listingConfig.pageSize = 4;
});
afterEach(() => {
  listingConfig.pageSize = pageSize;
  vi.restoreAllMocks();
});

describe('Paged folder listing', () => {
  it('shows the first page by name, and the next one on Show more', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });

    expect(rowCount()).toBe(4);
    expect(screen.getByText('4+ items')).toBeInTheDocument();
    expect(screen.getByText('Showing the first 4 items, by name.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Show more' }));
    await waitFor(() => expect(rowCount()).toBe(6));
    expect(screen.getByText('6 items')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
    expect(source.pageRequests.filter((r) => r.path === '/public/Steel Wheels/Reports').map((r) => r.offset)).toEqual([0, 4]);
  });

  it('loads the rest of the folder before sorting by another column', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(rowCount()).toBe(4);

    await user.click(within(within(grid()).getByRole('columnheader', { name: /Size/ })).getByRole('button'));
    await waitFor(() => expect(rowCount()).toBe(6));
    // Largest first, across both pages.
    const first = within(within(grid()).getAllByRole('row')[1]!).getAllByRole('gridcell')[0]!;
    expect(first).toHaveTextContent('Buyer Report');
  });

  it('asks for folders first, so a subfolder named late is on the first page', async () => {
    const source = createFixtureRepoSource();
    const page = await source.listChildrenPage('/home/admin', { offset: 0, limit: 1 });
    expect(page.items.map((i) => i.name)).toEqual(['Drafts']);
    const steelWheels = await source.listChildrenPage('/public', { offset: 0, limit: 1 });
    expect(steelWheels.items[0]?.folder).toBe(true);
  });

  it('works with a server that does not page: everything arrives at once', async () => {
    await renderApp(REPORTS, createFixtureRepoSource({ noPaging: true }));
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(rowCount()).toBe(6);
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
  });
});

describe('Paging requests', () => {
  const dto = (name: string) => ({ id: name, name, path: `/public/${name}`, folder: false });

  it('tells a last page and a server without paging from a full page', () => {
    expect(parseChildrenPage({ repositoryFileDto: [dto('a'), dto('b')] }, 2).done).toBe(false);
    expect(parseChildrenPage({ repositoryFileDto: dto('a') }, 2)).toMatchObject({ done: true, items: [{ name: 'a' }] });
    expect(parseChildrenPage({ repositoryFileDto: [dto('a'), dto('b'), dto('c')] }, 2).done).toBe(true);
    expect(parseChildrenPage({}, 2)).toEqual({ items: [], done: true });
  });

  it('asks /children for a page, /tree for folders only, and /properties for the folder', async () => {
    const urls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      urls.push(url);
      const body = url.includes('/children')
        ? { repositoryFileDto: [] }
        : url.includes('/properties')
          ? { id: 'r', name: 'Reports', path: '/public/Reports', folder: true }
          : { file: { id: 'r', name: 'Reports', path: '/public/Reports', folder: true } };
      return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
    });
    await httpRepoSource.listChildrenPage('/public/Reports', { offset: 200, limit: 200, showHidden: true });
    await httpRepoSource.listSubfolders('/public/Reports');
    expect((await httpRepoSource.getItem('/public/Reports')).title).toBe('Reports');

    expect(urls[0]).toContain('/repo/files/%3Apublic%3AReports/children?filter=*&showHidden=true&offset=200&limit=200&foldersFirst=true');
    expect(urls[1]).toContain('/tree?depth=1&showHidden=false&filter=*%7CFOLDERS');
    expect(urls[2]).toContain('/repo/files/%3Apublic%3AReports/properties');
  });
});
