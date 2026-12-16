import type { FileAcl, RepoItem, RepoSource } from '../../api/repo';

/*
 * FIL-03 (review): an item that inherits its permissions takes the new folder's when it moves. If that lets more
 * people read it, the move says so first. Items with their own permissions keep them and aren't checked.
 */

/** Who can read, from the entries a person can change (the Administrator role the server adds is left out). */
const readers = (acl: FileAcl) =>
  new Set(acl.entries.filter((e) => e.modifiable && e.permissions.has('read')).map((e) => `${e.kind}:${e.recipient}`));

export interface Opening {
  /** The items that become visible to more people. */
  items: RepoItem[];
  /** Who could read none of them before and can read them after ("Authenticated", "suzy"). */
  newReaders: string[];
}

/** What moving these items into `dest` would open up, or null when it opens nothing (or can't be told). */
export async function moveOpens(source: RepoSource, items: RepoItem[], dest: string): Promise<Opening | null> {
  try {
    const after = readers(await source.getAcl(dest));
    const opened: RepoItem[] = [];
    const who = new Set<string>();
    for (let i = 0; i < items.length; i += 6) {
      const acls = await Promise.all(items.slice(i, i + 6).map((item) => source.getAcl(item.path)));
      acls.forEach((acl, k) => {
        if (!acl.inheriting) return;
        const before = readers(acl);
        const gained = [...after].filter((r) => !before.has(r));
        if (gained.length) {
          opened.push(items[i + k]!);
          gained.forEach((g) => who.add(g));
        }
      });
    }
    return opened.length ? { items: opened, newReaders: [...who].map((r) => r.slice(r.indexOf(':') + 1)).sort() } : null;
  } catch {
    // The move itself still goes through the server's checks; not knowing isn't a reason to refuse it.
    return null;
  }
}
