/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FileAcl, RepoItem, RepoSource } from '../../api/repo';

/*
 * FIL-03 (review): an item that inherits its permissions takes the target folder's when it moves or is copied
 * (checked on a real server). If that lets more people read it, the move says so first. Items with their own
 * permissions keep them and aren't checked. Each item is judged on its own; one that can't be read is reported as
 * unchecked, without hiding what is known about the others.
 */

const AUTHENTICATED = 'role:Authenticated';
const ANONYMOUS = 'role:Anonymous';

/** Who can read, from the entries a person can change (the Administrator role the server adds is left out). */
const readers = (acl: FileAcl) =>
  new Set(acl.entries.filter((e) => e.modifiable && e.permissions.has('read')).map((e) => `${e.kind}:${e.recipient}`));

/**
 * Who could read it in the target folder but can't now. When everyone signed in (Authenticated) can already read
 * it, nobody else can gain except Anonymous. Other roles' members aren't known here, so a role that's new counts.
 */
export function newReaders(before: Set<string>, after: Set<string>): string[] {
  const gained = [...after].filter((r) => !before.has(r));
  return before.has(AUTHENTICATED) ? gained.filter((r) => r === ANONYMOUS) : gained;
}

export interface Opening {
  /** The items that become visible to more people. */
  items: RepoItem[];
  /** Who could read none of them before and can read them after ("Authenticated", "suzy"). */
  newReaders: string[];
  /** Items whose permissions (or the target folder's) couldn't be read: who will see them can't be told. */
  unchecked: RepoItem[];
}

/** What moving or copying these items into `dest` would open up; null when nothing opens and everything was checked. */
export async function moveOpens(source: RepoSource, items: RepoItem[], dest: string): Promise<Opening | null> {
  let after: Set<string>;
  try {
    after = readers(await source.getAcl(dest));
  } catch {
    return items.length ? { items: [], newReaders: [], unchecked: items } : null;
  }
  const opened: RepoItem[] = [];
  const unchecked: RepoItem[] = [];
  const who = new Set<string>();
  for (let i = 0; i < items.length; i += 6) {
    const batch = items.slice(i, i + 6);
    const acls = await Promise.all(batch.map((item) => source.getAcl(item.path).catch(() => null)));
    acls.forEach((acl, k) => {
      const item = batch[k]!;
      if (!acl) return void unchecked.push(item);
      if (!acl.inheriting) return;
      const gained = newReaders(readers(acl), after);
      if (gained.length) {
        opened.push(item);
        gained.forEach((g) => who.add(g));
      }
    });
  }
  if (!opened.length && !unchecked.length) return null;
  return { items: opened, newReaders: [...who].map((r) => r.slice(r.indexOf(':') + 1)).sort(), unchecked };
}
