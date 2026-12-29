/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FileAcl, Permission, RepoItem, RepoSource } from '../../api/repo';
import { PERMISSIONS } from '../../api/repo';
import type { MessageKey } from '../../i18n';
import { applyRefusal } from './apply-refusal';

export { applyRefusal };

/*
 * PRP-05: "Apply to everything inside" a folder. Every item inside it (any depth, as far as the user can see) that
 * has its own permissions goes back to using the folder's, i.e. inheriting. Items already inheriting follow the folder
 * anyway. Nothing is copied, so later changes to the folder keep reaching them. Owners don't change.
 * Plan agreed on CWBA-26 (2026-12-16): preview with who gains and loses access, refusals for system places, a
 * re-check of every item just before it changes, at most 6 requests at a time, and an undo for the session.
 */

/** More than this many items inside: refuse and say why, rather than read thousands of ACLs one by one. */
export const APPLY_LIMIT = 2000;
const PARALLEL = 6;

/** Users' trash keeps deleted items' own permissions so that they can be restored as they were: never touched. */
const inTrash = (path: string) => path.split('/').includes('.trash');

/** Who may do what, from the entries a person can change (the Administrator role the server adds is left out). */
function access(acl: FileAcl): Map<string, Set<Permission>> {
  const out = new Map<string, Set<Permission>>();
  for (const e of acl.entries) if (e.modifiable && e.permissions.size) out.set(`${e.kind}:${e.recipient}`, new Set(e.permissions));
  return out;
}

export interface Who {
  recipient: string;
  kind: 'user' | 'role';
  permissions: Permission[];
}

export interface Change {
  item: RepoItem;
  /** Its own permissions now (what the preview showed, and what undo puts back). */
  before: FileAcl;
  /** Who gets permissions they don't have now, and which. */
  gains: Who[];
  /** Who loses permissions they have now, and which. */
  loses: Who[];
  /** Someone who can't read it now will be able to: it becomes visible to more people. */
  opens: boolean;
  /**
   * For a folder: how many items inside it that the user can see follow it (inherit from it, not from something with
   * its own permissions deeper down). They change with it, so they count too.
   */
  followers: number;
}

function diff(from: Map<string, Set<Permission>>, to: Map<string, Set<Permission>>): Who[] {
  const out: Who[] = [];
  for (const [key, perms] of to) {
    const had = from.get(key) ?? new Set<Permission>();
    const extra = PERMISSIONS.filter((p) => perms.has(p) && !had.has(p));
    if (extra.length) {
      const [kind, ...rest] = key.split(':');
      out.push({ kind: kind === 'role' ? 'role' : 'user', recipient: rest.join(':'), permissions: extra });
    }
  }
  return out;
}

/** What inheriting would change for one item. */
export function changeFor(item: RepoItem, before: FileAcl, folder: FileAcl): Change {
  const now = access(before);
  const after = access(folder);
  const gains = diff(now, after);
  return { item, before, gains, loses: diff(after, now), opens: gains.some((g) => g.permissions.includes('read')), followers: 0 };
}

/** Same permissions, entry for entry (the order doesn't matter). */
export function sameAcl(a: FileAcl, b: FileAcl): boolean {
  if (a.inheriting !== b.inheriting || a.owner !== b.owner) return false;
  const key = (acl: FileAcl) =>
    [...access(acl)].map(([k, p]) => `${k}=${PERMISSIONS.filter((x) => p.has(x)).join(',')}`).sort().join('|');
  return key(a) === key(b);
}

/** Runs `fn` over the items, at most `limit` at a time, in order of starting. */
export async function pool<T, R>(items: T[], limit: number, fn: (item: T, index: number) => Promise<R>): Promise<R[]> {
  const results: R[] = new Array(items.length);
  let next = 0;
  const worker = async () => {
    while (next < items.length) {
      const i = next++;
      results[i] = await fn(items[i]!, i);
    }
  };
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, worker));
  return results;
}

export type Preview =
  | { kind: 'refused'; reason: MessageKey }
  | { kind: 'tooMany'; count: number }
  | {
      kind: 'ready';
      scanned: number;
      changes: Change[];
      unreadable: RepoItem[];
      /** Items that become visible to more people: those that open up and the items that follow them. */
      opening: number;
      /** Items that change at all: those with their own permissions and their followers. */
      affected: number;
    };

/**
 * Lists what's inside and reads each item's permissions (6 at a time), keeping those with their own. Items that open
 * up come first. `progress(done, total)` is called as the reading goes.
 */
export async function previewApply(
  source: RepoSource,
  folder: string,
  folderAcl: FileAcl,
  progress: (done: number, total: number) => void,
  signal?: AbortSignal,
): Promise<Preview> {
  const refused = applyRefusal(folder);
  if (refused) return { kind: 'refused', reason: refused };
  const items = (await source.listDescendants(folder, signal)).filter((i) => !inTrash(i.path));
  if (items.length > APPLY_LIMIT) return { kind: 'tooMany', count: items.length };
  let done = 0;
  progress(0, items.length);
  const unreadable: RepoItem[] = [];
  const acls = await pool(items, PARALLEL, async (item) => {
    try {
      return await source.getAcl(item.path, signal);
    } catch {
      unreadable.push(item);
      return null;
    } finally {
      progress(++done, items.length);
    }
  });
  const changes = items
    .flatMap((item, i) => {
      const acl = acls[i];
      return acl && !acl.inheriting ? [changeFor(item, acl, folderAcl)] : [];
    })
    .sort((a, b) => Number(b.opens) - Number(a.opens) || a.item.path.localeCompare(b.item.path));
  // An inheriting item follows its nearest folder with its own permissions inside this one, if there is one:
  // that folder's change reaches it too. (One with its own permissions deeper down is counted on its own.)
  const own = new Map(changes.map((c) => [c.item.path, c]));
  items.forEach((item, i) => {
    if (!acls[i]?.inheriting) return;
    for (let p = item.path.slice(0, item.path.lastIndexOf('/')); p.length > folder.length; p = p.slice(0, p.lastIndexOf('/'))) {
      const owner = own.get(p);
      if (owner) {
        owner.followers++;
        return;
      }
    }
  });
  const opening = changes.filter((c) => c.opens).reduce((n, c) => n + 1 + c.followers, 0);
  const affected = changes.reduce((n, c) => n + 1 + c.followers, 0);
  return { kind: 'ready', scanned: items.length, changes, unreadable, opening, affected };
}

export interface Outcome {
  /** The folder's own permissions changed since the preview: nothing was done; preview again. */
  folderChanged?: boolean;
  done: Change[];
  /** Changed by someone else since the preview: left alone. */
  changed: Change[];
  failed: { change: Change; reason: string }[];
}

/**
 * Switches each previewed item to inheriting, 6 at a time. Each item's permissions are read again first: if they no
 * longer match the preview, it is left alone and listed.
 */
export async function applyChanges(
  source: RepoSource,
  folder: { path: string; acl: FileAcl },
  changes: Change[],
  progress: (done: number, total: number) => void,
): Promise<Outcome> {
  const out: Outcome = { done: [], changed: [], failed: [] };
  // Gains and losses were worked out from the folder's permissions (its effective ones when it inherits): if they
  // changed since, the preview no longer tells the truth. Change nothing.
  if (!sameAcl(await source.getAcl(folder.path), folder.acl)) return { ...out, folderChanged: true };
  let n = 0;
  await pool(changes, PARALLEL, async (change) => {
    try {
      const now = await source.getAcl(change.item.path);
      if (!sameAcl(now, change.before)) out.changed.push(change);
      else {
        await source.setAcl(change.item.path, { ...now, inheriting: true });
        out.done.push(change);
      }
    } catch (e) {
      out.failed.push({ change, reason: e instanceof Error ? e.message : String(e) });
    } finally {
      progress(++n, changes.length);
    }
  });
  return out;
}

/** Puts back each item's own permissions, but only where they are still as this action left them (inheriting). */
export async function undoChanges(source: RepoSource, done: Change[], progress: (done: number, total: number) => void): Promise<Outcome> {
  const out: Outcome = { done: [], changed: [], failed: [] };
  let n = 0;
  await pool(done, PARALLEL, async (change) => {
    try {
      const now = await source.getAcl(change.item.path);
      if (!now.inheriting) out.changed.push(change);
      else {
        await source.setAcl(change.item.path, change.before);
        out.done.push(change);
      }
    } catch (e) {
      out.failed.push({ change, reason: e instanceof Error ? e.message : String(e) });
    } finally {
      progress(++n, done.length);
    }
  });
  return out;
}
