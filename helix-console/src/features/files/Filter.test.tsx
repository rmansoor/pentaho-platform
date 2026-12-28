/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { listingConfig } from '../../api/repo-context';
import { filterItems, fold } from './filter';
import type { RepoItem } from '../../api/repo';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';
const grid = () => screen.getByRole('grid', { name: 'Files in Reports' });
const names = () =>
  within(grid())
    .getAllByRole('row')
    .slice(1)
    .map((r) => within(r).getAllByRole('gridcell')[0]!.textContent);

const pageSize = listingConfig.pageSize;
afterEach(() => {
  listingConfig.pageSize = pageSize;
});

describe('Filter this folder', () => {
  it('narrows the table as you type, ignoring case, and says how many match', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });

    await user.type(screen.getByRole('searchbox', { name: 'Filter this folder' }), 'REPORT');
    await waitFor(() => expect(names()).toEqual(['Buyer Report']));
    expect(screen.getByText('1 of 6 items')).toBeInTheDocument();
  });

  it('says when nothing matches, and clears with the button or Escape', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const box = screen.getByRole('searchbox', { name: 'Filter this folder' });

    await user.type(box, 'zzz');
    expect(await screen.findByText('Nothing in this folder matches “zzz”.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear the filter' }));
    await waitFor(() => expect(names()).toHaveLength(6));

    await user.type(box, 'top');
    await waitFor(() => expect(names()).toEqual(['Top Customers']));
    await user.keyboard('{Escape}');
    await waitFor(() => expect(names()).toHaveLength(6));
    expect(box).toHaveValue('');
  });

  it('loads the rest of a paged folder before filtering, so matches on later pages are found', async () => {
    listingConfig.pageSize = 4;
    const user = userEvent.setup();
    await renderApp(REPORTS, createFixtureRepoSource());
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(names()).not.toContain('Top Customers');

    await user.type(screen.getByRole('searchbox', { name: 'Filter this folder' }), 'customers');
    await waitFor(() => expect(names()).toEqual(['Top Customers']));
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
  });

  it('starts empty in another folder', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await user.type(screen.getByRole('searchbox', { name: 'Filter this folder' }), 'buyer');
    await router.navigate({ to: '/files', search: { path: '/public/Steel Wheels' } });
    await waitFor(() => expect(screen.getByRole('searchbox', { name: 'Filter this folder' })).toHaveValue(''));
  });
});

describe('filterItems', () => {
  const item = (title: string, name = `${title}.prpt`) => ({ title, name }) as RepoItem;

  it('matches every word in the title or file name, without accents or case', () => {
    const items = [item('Résumé 2026'), item('Sales by region', 'q3-sales.prpt'), item('Inventory')];
    expect(filterItems(items, 'resume').map((i) => i.title)).toEqual(['Résumé 2026']);
    expect(filterItems(items, 'q3 REGION').map((i) => i.title)).toEqual(['Sales by region']);
    expect(filterItems(items, '   ')).toHaveLength(3);
    expect(fold('ÉCOLE')).toBe('ecole');
  });
});
