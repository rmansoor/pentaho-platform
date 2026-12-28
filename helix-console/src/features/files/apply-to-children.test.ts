/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import type { AclEntry, FileAcl, Permission, RepoItem } from '../../api/repo';
import { applyChanges, applyRefusal, pool, previewApply, undoChanges, APPLY_LIMIT } from './apply-to-children';

const FOLDER = '/public/Steel Wheels';
const BUYER = '/public/Steel Wheels/Reports/Buyer Report.prpt';
const TOP = '/public/Steel Wheels/Reports/Top Customers.prpt';
const entry = (recipient: string, kind: 'user' | 'role', ...perms: Permission[]): AclEntry => ({ recipient, kind, permissions: new Set(perms), modifiable: true });
const own = (...entries: AclEntry[]): FileAcl => ({ owner: 'admin', ownerKind: 'user', inheriting: false, entries });

async function setup() {
  const source = createFixtureRepoSource();
  // The folder: Authenticated may read. Buyer Report is restricted to suzy; Top Customers gives Power User more.
  await source.setAcl(FOLDER, own(entry('Authenticated', 'role', 'read')));
  await source.setAcl(BUYER, own(entry('suzy', 'user', 'read', 'write')));
  await source.setAcl(TOP, own(entry('Authenticated', 'role', 'read'), entry('Power User', 'role', 'read', 'write')));
  const folderAcl = await source.getAcl(FOLDER);
  return { source, folderAcl };
}

describe('apply to everything inside: the rules (CWBA-26, PRP-05)', () => {
  it('refuses the top folder, /etc and below, and /home itself', () => {
    for (const p of ['/', '/etc', '/etc/pdi', '/etc/olap-servers/x', '/home']) expect(applyRefusal(p)).not.toBeNull();
    for (const p of ['/home/suzy', '/public', '/public/etcetera', '/homework']) expect(applyRefusal(p)).toBeNull();
  });

  it('previews only items with their own permissions, those that open up first, with who gains and loses', async () => {
    const { source, folderAcl } = await setup();
    const p = await previewApply(source, FOLDER, folderAcl, () => {});
    if (p.kind !== 'ready') throw new Error(p.kind);
    expect(p.changes.map((c) => c.item.path)).toEqual([BUYER, TOP]);
    const [buyer, top] = p.changes;
    expect(buyer).toMatchObject({ opens: true, gains: [{ recipient: 'Authenticated', permissions: ['read'] }], loses: [{ recipient: 'suzy', permissions: ['read', 'write'] }] });
    expect(top).toMatchObject({ opens: false, gains: [], loses: [{ recipient: 'Power User', permissions: ['read', 'write'] }] });
    expect(p.scanned).toBeGreaterThan(2);
  });

  it('changes only what was previewed: an item changed since is left alone; undo puts back only what it left', async () => {
    const { source, folderAcl } = await setup();
    const p = await previewApply(source, FOLDER, folderAcl, () => {});
    if (p.kind !== 'ready') throw new Error(p.kind);
    // Someone changes Top Customers after the preview.
    await source.setAcl(TOP, own(entry('pat', 'user', 'read')));
    const progress: number[] = [];
    const out = await applyChanges(source, { path: FOLDER, acl: folderAcl }, p.changes, (d) => progress.push(d));
    expect(out.done.map((c) => c.item.path)).toEqual([BUYER]);
    expect(out.changed.map((c) => c.item.path)).toEqual([TOP]);
    expect(progress.at(-1)).toBe(2);
    expect((await source.getAcl(BUYER)).inheriting).toBe(true);
    expect((await source.getAcl(TOP)).entries.some((e) => e.recipient === 'pat')).toBe(true);

    const undone = await undoChanges(source, out.done, () => {});
    expect(undone.done.map((c) => c.item.path)).toEqual([BUYER]);
    const back = await source.getAcl(BUYER);
    expect(back.inheriting).toBe(false);
    expect(back.entries.find((e) => e.recipient === 'suzy')?.permissions).toEqual(new Set(['read', 'write']));
  });

  it('undo leaves alone an item someone changed again afterwards', async () => {
    const { source, folderAcl } = await setup();
    const p = await previewApply(source, FOLDER, folderAcl, () => {});
    if (p.kind !== 'ready') throw new Error(p.kind);
    const out = await applyChanges(source, { path: FOLDER, acl: folderAcl }, p.changes, () => {});
    await source.setAcl(BUYER, own(entry('bob', 'user', 'read')));
    const undone = await undoChanges(source, out.done, () => {});
    expect(undone.changed.map((c) => c.item.path)).toEqual([BUYER]);
    expect((await source.getAcl(BUYER)).entries.some((e) => e.recipient === 'bob')).toBe(true);
  });

  it('counts the items that follow a changed folder, three levels down, without counting one twice', async () => {
    const source = createFixtureRepoSource();
    const REPORTS = '/public/Steel Wheels/Reports';
    // Steel Wheels: everyone authenticated reads. Reports is restricted to suzy; its files follow it, except Top
    // Customers, which has its own permissions (counted on its own, not as a follower).
    await source.setAcl(FOLDER, own(entry('Authenticated', 'role', 'read')));
    await source.setAcl(REPORTS, own(entry('suzy', 'user', 'read')));
    await source.setAcl(TOP, own(entry('pat', 'user', 'read')));
    const inReports = (await source.listDescendants(REPORTS)).length;
    const p = await previewApply(source, FOLDER, await source.getAcl(FOLDER), () => {});
    if (p.kind !== 'ready') throw new Error(p.kind);
    const reports = p.changes.find((c) => c.item.path === REPORTS)!;
    expect(reports.opens).toBe(true);
    expect(reports.followers).toBe(inReports - 1);
    expect(p.changes.find((c) => c.item.path === TOP)!.followers).toBe(0);
    // Reports, everything that follows it, and Top Customers all open up to Authenticated.
    expect(p.opening).toBe(1 + (inReports - 1) + 1);
    expect(p.affected).toBe(p.opening);
  });

  it('changes nothing when the folder’s own permissions changed since the preview', async () => {
    const { source, folderAcl } = await setup();
    const p = await previewApply(source, FOLDER, folderAcl, () => {});
    if (p.kind !== 'ready') throw new Error(p.kind);
    await source.setAcl(FOLDER, own(entry('Authenticated', 'role', 'read', 'write')));
    const out = await applyChanges(source, { path: FOLDER, acl: folderAcl }, p.changes, () => {});
    expect(out).toMatchObject({ folderChanged: true, done: [], changed: [], failed: [] });
    expect((await source.getAcl(BUYER)).inheriting).toBe(false);
  });

  it('compares what an inheriting folder effectively has', async () => {
    const source = createFixtureRepoSource();
    await source.setAcl(BUYER, own(entry('suzy', 'user', 'read')));
    // Steel Wheels inherits from Public: its effective permissions are what count.
    const folderAcl = await source.getAcl(FOLDER);
    expect(folderAcl.inheriting).toBe(true);
    const p = await previewApply(source, FOLDER, folderAcl, () => {});
    if (p.kind !== 'ready') throw new Error(p.kind);
    // Public changes, so what Steel Wheels inherits changes too.
    await source.setAcl('/public', own(entry('Authenticated', 'role', 'read', 'write')));
    expect((await applyChanges(source, { path: FOLDER, acl: folderAcl }, p.changes, () => {})).folderChanged).toBe(true);
  });

  it('refuses more than the limit, and never touches anything in a trash folder', async () => {
    const source = createFixtureRepoSource();
    const item = (path: string): RepoItem => ({ id: path, path, name: path, title: path, folder: false, hidden: false, kind: 'report', created: null, modified: null });
    source.listDescendants = async () => Array.from({ length: APPLY_LIMIT + 1 }, (_, i) => item(`/home/admin/f${i}.prpt`));
    expect(await previewApply(source, '/home/admin', await source.getAcl('/home/admin'), () => {})).toEqual({ kind: 'tooMany', count: APPLY_LIMIT + 1 });

    const read: string[] = [];
    source.listDescendants = async () => [item('/home/admin/.trash/pho:x/old.prpt'), item(BUYER)];
    const getAcl = source.getAcl.bind(source);
    source.getAcl = (p, s) => (read.push(p), getAcl(p, s));
    await previewApply(source, '/home/admin', await getAcl('/home/admin'), () => {});
    expect(read).toEqual([BUYER]);
  });

  it('runs at most 6 requests at a time', async () => {
    let now = 0;
    let most = 0;
    await pool(Array.from({ length: 20 }, (_, i) => i), 6, async () => {
      most = Math.max(most, ++now);
      await new Promise((r) => setTimeout(r, 1));
      now--;
    });
    expect(most).toBe(6);
  });
});
