/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { createEvent, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';

const REPORTS = '/public/Steel Wheels/Reports';
const DASH = '/public/Steel Wheels/Dashboards';

/** jsdom has no DataTransfer: a stand-in that keeps what's set. */
function transfer() {
  const data = new Map<string, string>();
  return {
    types: [] as string[],
    effectAllowed: 'all',
    dropEffect: 'none',
    setData(type: string, value: string) {
      data.set(type, value);
      this.types = [...data.keys()];
    },
    getData: (type: string) => data.get(type) ?? '',
    files: [],
  };
}

async function setup() {
  const source = createFixtureRepoSource();
  await renderApp(`/files?path=${REPORTS}`, source);
  const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
  const tree = screen.getByRole('tree', { name: 'Folders' });
  const target = await waitFor(() => {
    const node = tree.querySelector<HTMLElement>(`[data-path="${DASH}"] > div`);
    if (!node) throw new Error('Dashboards not in the tree yet');
    return node;
  });
  const row = (name: string) => within(grid).getByText(name).closest<HTMLElement>('[role="row"]')!;
  return { source, row, target };
}

function drag(from: HTMLElement, to: HTMLElement, keys: { ctrlKey?: boolean } = {}) {
  const dataTransfer = transfer();
  // jsdom's drag events don't take modifier keys from the init: set them on the event.
  const withKeys = (event: Event) => (Object.defineProperty(event, 'ctrlKey', { value: !!keys.ctrlKey }), event);
  fireEvent.dragStart(from, { dataTransfer });
  fireEvent(to, withKeys(createEvent.dragOver(to, { dataTransfer })));
  fireEvent(to, withKeys(createEvent.drop(to, { dataTransfer })));
  fireEvent.dragEnd(from, { dataTransfer });
}

describe('Files: drag onto a folder in the tree (CWBA-23, FIL-03)', () => {
  it('moves the dragged row there', async () => {
    const { source, row, target } = await setup();
    drag(row('Buyer Report'), target);
    await waitFor(() => expect(source.moves).toEqual([{ folder: DASH, ids: [expect.stringContaining('Buyer Report')] }]));
    expect(await screen.findByText(/1 item moved to/)).toBeInTheDocument();
  });

  it('copies with Ctrl (or Alt), and carries the whole selection when a selected row is dragged', async () => {
    const { source, row, target } = await setup();
    fireEvent.click(row('Buyer Report'));
    fireEvent.click(row('Inventory List'), { ctrlKey: true });
    drag(row('Inventory List'), target, { ctrlKey: true });
    await waitFor(() => expect(source.copies).toHaveLength(1));
    expect(source.copies[0]).toMatchObject({ folder: DASH });
    expect(source.copies[0]!.ids).toHaveLength(2);
    expect(source.moves).toEqual([]);
  });

  it('ignores files dragged in from the desktop (that is upload) and anything else', async () => {
    const { source, target } = await setup();
    const dataTransfer = { types: ['Files'], files: [], getData: () => '', dropEffect: 'none' };
    fireEvent.dragOver(target, { dataTransfer });
    fireEvent.drop(target, { dataTransfer });
    await new Promise((r) => setTimeout(r, 50));
    expect(source.moves).toEqual([]);
    expect(source.copies).toEqual([]);
  });

  it('asks first when the move lets more people see what moves; Cancel moves nothing', async () => {
    const { source, row, target } = await setup();
    // Reports is restricted to suzy; Buyer Report follows it. Dashboards is open to everyone signed in.
    await source.setAcl(REPORTS, { owner: 'admin', ownerKind: 'user', inheriting: false, entries: [{ recipient: 'suzy', kind: 'user', permissions: new Set(['read']), modifiable: true }] });
    drag(row('Buyer Report'), target);
    const ask = await screen.findByRole('dialog', { name: 'Moving makes 1 item visible to more people' });
    expect(ask).toHaveTextContent('can also be seen by: Authenticated');
    fireEvent.click(within(ask).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: /visible to more people/ })).not.toBeInTheDocument());
    expect(source.moves).toEqual([]);

    drag(row('Buyer Report'), target);
    fireEvent.click(within(await screen.findByRole('dialog', { name: /visible to more people/ })).getByRole('button', { name: 'Move anyway' }));
    await waitFor(() => expect(source.moves).toHaveLength(1));
  });

  it('doesn’t ask for an item with its own permissions: they go with it', async () => {
    const { source, row, target } = await setup();
    await source.setAcl(`${REPORTS}/Buyer Report.prpt`, { owner: 'admin', ownerKind: 'user', inheriting: false, entries: [{ recipient: 'suzy', kind: 'user', permissions: new Set(['read']), modifiable: true }] });
    drag(row('Buyer Report'), target);
    await waitFor(() => expect(source.moves).toHaveLength(1));
    expect(screen.queryByRole('dialog', { name: /visible to more people/ })).not.toBeInTheDocument();
  });

  it('asks for a copy too: copies use their new folder’s permissions', async () => {
    const { source, row, target } = await setup();
    await source.setAcl(REPORTS, { owner: 'admin', ownerKind: 'user', inheriting: false, entries: [{ recipient: 'suzy', kind: 'user', permissions: new Set(['read']), modifiable: true }] });
    drag(row('Buyer Report'), target, { ctrlKey: true });
    const ask = await screen.findByRole('dialog', { name: 'The copy will be visible to more people' });
    fireEvent.click(within(ask).getByRole('button', { name: 'Copy anyway' }));
    await waitFor(() => expect(source.copies).toHaveLength(1));
  });

  it('Escape counts as Cancel, and the next drag still works', async () => {
    const { source, row, target } = await setup();
    await source.setAcl(REPORTS, { owner: 'admin', ownerKind: 'user', inheriting: false, entries: [{ recipient: 'suzy', kind: 'user', permissions: new Set(['read']), modifiable: true }] });
    drag(row('Buyer Report'), target);
    const ask = await screen.findByRole('dialog', { name: /visible to more people/ });
    fireEvent.keyDown(ask, { key: 'Escape' });
    fireEvent(ask, new Event('cancel'));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: /visible to more people/ })).not.toBeInTheDocument());
    expect(source.moves).toEqual([]);
    drag(row('Buyer Report'), target);
    fireEvent.click(within(await screen.findByRole('dialog', { name: /visible to more people/ })).getByRole('button', { name: 'Move anyway' }));
    await waitFor(() => expect(source.moves).toHaveLength(1));
  });
});
