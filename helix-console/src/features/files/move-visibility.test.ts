/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import type { AclEntry, FileAcl, RepoItem } from '../../api/repo';
import { moveOpens, newReaders } from './move-visibility';

const REPORTS = '/public/Steel Wheels/Reports';
const DASH = '/public/Steel Wheels/Dashboards';
const reader = (recipient: string, kind: 'user' | 'role' = 'role'): AclEntry => ({ recipient, kind, permissions: new Set(['read']), modifiable: true });
const own = (...entries: AclEntry[]): FileAcl => ({ owner: 'admin', ownerKind: 'user', inheriting: false, entries });
const item = (name: string): RepoItem => ({ id: `${REPORTS}/${name}`, path: `${REPORTS}/${name}`, name, title: name, folder: false, hidden: false, kind: 'report', created: null, modified: null });

describe('who gains access by a move (CWBA-23, FIL-03 review)', () => {
  it('nobody gains when Authenticated can already read it, even if the target lists others too', () => {
    expect(newReaders(new Set(['role:Authenticated']), new Set(['role:Authenticated', 'user:suzy', 'role:Power User']))).toEqual([]);
  });
  it('… except Anonymous, which is more than everyone signed in', () => {
    expect(newReaders(new Set(['role:Authenticated']), new Set(['role:Authenticated', 'role:Anonymous']))).toEqual(['role:Anonymous']);
  });
  it('a role that couldn’t read before counts: its members aren’t known', () => {
    expect(newReaders(new Set(['user:suzy']), new Set(['role:Power User']))).toEqual(['role:Power User']);
  });

  it('judges items one by one: one that can’t be read is reported, and the others still warn', async () => {
    const source = createFixtureRepoSource();
    await source.setAcl(REPORTS, own(reader('suzy', 'user')));
    const getAcl = source.getAcl.bind(source);
    source.getAcl = (p, s) => (p.endsWith('Inventory List.prpt') ? Promise.reject(new Error('403')) : getAcl(p, s));
    const result = await moveOpens(source, [item('Buyer Report.prpt'), item('Inventory List.prpt')], DASH);
    expect(result?.items.map((i) => i.name)).toEqual(['Buyer Report.prpt']);
    expect(result?.newReaders).toEqual(['Authenticated']);
    expect(result?.unchecked.map((i) => i.name)).toEqual(['Inventory List.prpt']);
  });

  it('when the target folder can’t be read, every item is unchecked', async () => {
    const source = createFixtureRepoSource();
    const getAcl = source.getAcl.bind(source);
    source.getAcl = (p, s) => (p === DASH ? Promise.reject(new Error('403')) : getAcl(p, s));
    const result = await moveOpens(source, [item('Buyer Report.prpt')], DASH);
    expect(result).toEqual({ items: [], newReaders: [], unchecked: [item('Buyer Report.prpt')] });
  });

  it('says nothing when nothing opens and everything was checked', async () => {
    expect(await moveOpens(createFixtureRepoSource(), [item('Buyer Report.prpt')], DASH)).toBeNull();
  });
});
