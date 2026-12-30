/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it } from 'vitest';
import { TABS_STORAGE_KEY, useTabsStore } from './tabs-store';

const REPORT = { kind: 'view', path: '/home/suzy/Q4.prpt', title: 'Q4' } as const;

describe('Open documents belong to the signed-in user', () => {
  beforeEach(() => {
    sessionStorage.clear();
    useTabsStore.setState({ tabs: [], used: [], reloads: {}, owner: null });
  });

  it('keeps tabs opened before the session was known for the user who signs in', () => {
    useTabsStore.getState().open(REPORT);
    useTabsStore.getState().claim('suzy');
    expect(useTabsStore.getState().tabs.map((t) => t.title)).toEqual(['Q4']);
    expect(useTabsStore.getState().owner).toBe('suzy');
  });

  it('keeps the same user\'s tabs across a reload', () => {
    useTabsStore.getState().claim('suzy');
    useTabsStore.getState().open(REPORT);
    useTabsStore.getState().claim('suzy');
    expect(useTabsStore.getState().tabs).toHaveLength(1);
  });

  it('closes the previous user\'s tabs when someone else signs in', () => {
    useTabsStore.getState().claim('suzy');
    useTabsStore.getState().open(REPORT);
    useTabsStore.getState().claim('tiffany');
    expect(useTabsStore.getState().tabs).toEqual([]);
    expect(useTabsStore.getState().used).toEqual([]);
    expect(useTabsStore.getState().owner).toBe('tiffany');
    expect(JSON.parse(sessionStorage.getItem(TABS_STORAGE_KEY)!).state).toMatchObject({ tabs: [], owner: 'tiffany' });
  });

  it('saves the owner with the tabs', () => {
    useTabsStore.getState().claim('suzy');
    useTabsStore.getState().open(REPORT);
    const saved = JSON.parse(sessionStorage.getItem(TABS_STORAGE_KEY)!);
    expect(saved.version).toBe(2);
    expect(saved.state.owner).toBe('suzy');
  });

  it('drops tabs saved without an owner by the earlier version', async () => {
    sessionStorage.setItem(
      TABS_STORAGE_KEY,
      JSON.stringify({ state: { tabs: [{ id: 'view:/x.prpt', kind: 'view', path: '/x.prpt', title: 'X' }], used: ['view:/x.prpt'] }, version: 1 }),
    );
    await useTabsStore.persist.rehydrate();
    expect(useTabsStore.getState().tabs).toEqual([]);
    expect(useTabsStore.getState().owner).toBeNull();
  });
});
