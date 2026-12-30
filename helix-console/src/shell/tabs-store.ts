/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';
import { createJSONStorage, persist } from 'zustand/middleware';

/**
 * Opened documents (SHL-02). A tab is a report, dashboard or plugin page the user opened from Files,
 * Home, search or the New menu. Tabs are kept for the browser tab's session (sessionStorage), so they
 * survive a reload but a new window starts clean, as the GWT console did. They belong to the user who opened
 * them: when someone else signs in in the same browser tab, the shell clears them (claim), and Sign out clears
 * them too, so the next person never sees what the last one had open.
 */
export type DocumentTab =
  | { id: string; kind: 'view'; path: string; title: string }
  | { id: string; kind: 'content'; url: string; title: string };

export type TabInput = { kind: 'view'; path: string; title?: string } | { kind: 'content'; url: string; title?: string };

/** The most tabs open at once; opening one more closes the one used longest ago. */
export const MAX_TABS = 20;

export const TABS_STORAGE_KEY = 'helix.console.tabs';

export function tabId(input: TabInput): string {
  return input.kind === 'view' ? `view:${input.path}` : `content:${input.url}`;
}

function fallbackTitle(input: TabInput): string {
  const source = input.kind === 'view' ? input.path : (input.url.split('?')[0] ?? '');
  const name = source.slice(source.lastIndexOf('/') + 1);
  return name.replace(/\.[^.]+$/, '') || source;
}

export interface TabsState {
  tabs: DocumentTab[];
  /** Tab ids, most recently used last; decides which tab goes when the limit is reached. */
  used: string[];
  /** Bumped by Reload; the page is keyed on it so it mounts again. */
  reloads: Record<string, number>;
  /** The user the tabs belong to; null until the shell knows who is signed in. */
  owner: string | null;
  /** Records the signed-in user; tabs opened by anyone else are closed first. */
  claim: (user: string) => void;
  /** Adds the tab (or updates its title) and marks it used. Returns its id. */
  open: (input: TabInput) => string;
  close: (id: string) => void;
  closeOthers: (id: string) => void;
  closeAll: () => void;
  /** Moves the tab with `id` to position `index`. */
  move: (id: string, index: number) => void;
  reload: (id: string) => void;
}

export const useTabsStore = create<TabsState>()(
  persist(
    (set, get) => ({
      tabs: [],
      used: [],
      reloads: {},
      owner: null,
      claim: (user) => {
        const { owner } = get();
        if (owner === user) return;
        // owner null: tabs opened in this page before the session was known (a deep link) are this user's.
        set(owner === null ? { owner: user } : { owner: user, tabs: [], used: [], reloads: {} });
      },
      open: (input) => {
        const id = tabId(input);
        const { tabs, used } = get();
        const existing = tabs.find((t) => t.id === id);
        const title = input.title?.trim() || existing?.title || fallbackTitle(input);
        const tab: DocumentTab =
          input.kind === 'view' ? { id, kind: 'view', path: input.path, title } : { id, kind: 'content', url: input.url, title };
        let next = existing ? tabs.map((t) => (t.id === id ? tab : t)) : [...tabs, tab];
        let nextUsed = [...used.filter((u) => u !== id), id];
        while (next.length > MAX_TABS) {
          const oldest = nextUsed.find((u) => u !== id && next.some((t) => t.id === u)) ?? next.find((t) => t.id !== id)!.id;
          next = next.filter((t) => t.id !== oldest);
          nextUsed = nextUsed.filter((u) => u !== oldest);
        }
        if (existing && existing.title === tab.title && used.at(-1) === id) return id;
        set({ tabs: next, used: nextUsed });
        return id;
      },
      close: (id) =>
        set((s) => ({ tabs: s.tabs.filter((t) => t.id !== id), used: s.used.filter((u) => u !== id), reloads: without(s.reloads, [id]) })),
      closeOthers: (id) =>
        set((s) => ({
          tabs: s.tabs.filter((t) => t.id === id),
          used: s.used.filter((u) => u === id),
          reloads: without(s.reloads, s.tabs.filter((t) => t.id !== id).map((t) => t.id)),
        })),
      closeAll: () => set({ tabs: [], used: [], reloads: {} }),
      move: (id, index) =>
        set((s) => {
          const from = s.tabs.findIndex((t) => t.id === id);
          if (from < 0) return s;
          const tabs = [...s.tabs];
          const [tab] = tabs.splice(from, 1);
          tabs.splice(Math.max(0, Math.min(index, tabs.length)), 0, tab!);
          return { tabs };
        }),
      reload: (id) => set((s) => ({ reloads: { ...s.reloads, [id]: (s.reloads[id] ?? 0) + 1 } })),
    }),
    {
      name: TABS_STORAGE_KEY,
      // Version 2 records the owner. Tabs saved by version 1 have no owner, so nobody can tell whose they
      // are: they are dropped once, at the upgrade.
      version: 2,
      migrate: () => ({ tabs: [], used: [], owner: null }),
      storage: createJSONStorage(() => sessionStorage),
      partialize: (s) => ({ tabs: s.tabs, used: s.used, owner: s.owner }),
    },
  ),
);

function without(map: Record<string, number>, ids: string[]): Record<string, number> {
  const out = { ...map };
  for (const id of ids) delete out[id];
  return out;
}
