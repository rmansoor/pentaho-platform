/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { parseNameSearch, pickMatches, type RepoItem } from './repo';

const file = (path: string) => ({ path, name: path.slice(path.lastIndexOf('/') + 1), folder: false }) as RepoItem;

/** CWBA-1021: the name search behind Go to. */
describe('name search', () => {
  it('reads the server search answer, files only, and whether there are more', () => {
    const dto = (path: string, folder = false) => ({ id: path, name: path.slice(path.lastIndexOf('/') + 1), path, folder, hidden: false });
    expect(parseNameSearch({ files: [dto('/public/Sales.prpt'), dto('/public/x', true)], more: true })).toMatchObject({
      items: [{ path: '/public/Sales.prpt', name: 'Sales.prpt', folder: false }],
      more: true,
    });
    expect(parseNameSearch({ files: [] }).more).toBe(false);
    expect(parseNameSearch({ files: [], more: true, partial: true })).toMatchObject({ more: true, partial: true });
    expect(parseNameSearch({ files: [] }).partial).toBe(false);
  });

  it('keeps names holding the text whatever the case, by name, and caps them', () => {
    const [monthly, lower, , capital] = ['/x/Monthly SALES.prpt', '/y/sales.ktr', '/z/Other.prpt', '/a/Sales.xboard'].map(file);
    const items = [monthly!, lower!, file('/z/Other.prpt'), capital!];
    expect(pickMatches(items, 'sales', 10).items.map((i) => i.name)).toEqual(['Monthly SALES.prpt', 'sales.ktr', 'Sales.xboard']);
    expect(pickMatches(items, 'sales', 10).more).toBe(false);
    const capped = pickMatches(items, 'sales', 2);
    expect(capped.items).toHaveLength(2);
    expect(capped.more).toBe(true);
  });
});
