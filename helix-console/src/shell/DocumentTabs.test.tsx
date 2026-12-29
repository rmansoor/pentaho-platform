/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { MAX_TABS, TABS_STORAGE_KEY, useTabsStore } from './tabs-store';

const BUYER = '/public/Steel Wheels/Reports/Buyer Report.prpt';
const SALES = '/public/Steel Wheels/Reports/Product Sales.prpti';

function strip() {
  return within(screen.getByRole('tablist', { name: 'Open documents' }));
}
const tabNames = () => strip().getAllByRole('tab').map((t) => t.textContent);

async function openTwo() {
  const user = userEvent.setup();
  const app = await renderApp(`/view?path=${SALES}`);
  await screen.findByRole('tab', { name: 'Product Sales' });
  await app.router.navigate({ to: '/view', search: { path: BUYER, title: 'Buyer Report' } });
  await screen.findByRole('tab', { name: 'Buyer Report' });
  return { user, ...app };
}

describe('Opened documents (SHL-02)', () => {
  it('shows no strip until a document is open', async () => {
    await renderApp('/home');
    await screen.findByRole('heading', { name: 'Home' });
    expect(screen.queryByRole('tablist', { name: 'Open documents' })).not.toBeInTheDocument();
  });

  it('adds a tab per document, selects the current one and switches on click', async () => {
    const { user, router } = await openTwo();
    expect(tabNames()).toEqual(['Product Sales', 'Buyer Report']);
    expect(strip().getByRole('tab', { name: 'Buyer Report' })).toHaveAttribute('aria-selected', 'true');

    await user.click(strip().getByRole('tab', { name: 'Product Sales' }));
    await waitFor(() => expect(router.state.location.search).toMatchObject({ path: SALES }));
    expect(strip().getByRole('tab', { name: 'Product Sales' })).toHaveAttribute('aria-selected', 'true');
    // Going back to a document doesn't add a second tab.
    expect(tabNames()).toHaveLength(2);
  });

  it('closing the current tab opens its neighbour; closing the last returns to the area', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp('/files?path=/public');
    await router.navigate({ to: '/view', search: { path: SALES } });
    await router.navigate({ to: '/view', search: { path: BUYER } });
    await screen.findByRole('tab', { name: 'Buyer Report' });

    await user.click(screen.getByTitle('Close Buyer Report'));
    await waitFor(() => expect(router.state.location.search).toMatchObject({ path: SALES }));
    await user.click(screen.getByTitle('Close Product Sales'));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/files$/));
    expect(router.state.location.search).toEqual({ path: '/public' });
    expect(screen.queryByRole('tablist', { name: 'Open documents' })).not.toBeInTheDocument();
  });

  it('closes a tab on middle-click without leaving the current one', async () => {
    const { router } = await openTwo();
    fireEvent(strip().getByRole('tab', { name: 'Product Sales' }), new MouseEvent('auxclick', { bubbles: true, button: 1 }));
    await waitFor(() => expect(tabNames()).toEqual(['Buyer Report']));
    expect(router.state.location.search).toMatchObject({ path: BUYER });
  });

  it('has Close others, Close all, Reload and Open in new window on right-click', async () => {
    const { user, router } = await openTwo();
    const opened = vi.spyOn(window, 'open').mockReturnValue(null);

    fireEvent.contextMenu(strip().getByRole('tab', { name: 'Product Sales' }));
    const menu = screen.getByRole('menu', { name: 'Document tab' });
    expect(within(menu).getAllByRole('menuitem').map((m) => m.textContent)).toEqual([
      'Close',
      'Close others',
      'Close all',
      'Reload',
      'Open in new window',
    ]);
    await user.click(within(menu).getByRole('menuitem', { name: 'Open in new window' }));
    expect(opened).toHaveBeenCalledWith(expect.stringContaining('/view?path='), '_blank', 'noopener');
    expect(opened.mock.calls[0]![0]).toContain('Product');

    fireEvent.contextMenu(strip().getByRole('tab', { name: 'Product Sales' }));
    await user.click(screen.getByRole('menuitem', { name: 'Reload' }));
    expect(useTabsStore.getState().reloads['view:' + SALES]).toBe(1);
    await waitFor(() => expect(router.state.location.search).toMatchObject({ path: SALES }));

    fireEvent.contextMenu(strip().getByRole('tab', { name: 'Product Sales' }));
    await user.click(screen.getByRole('menuitem', { name: 'Close others' }));
    expect(tabNames()).toEqual(['Product Sales']);

    fireEvent.contextMenu(strip().getByRole('tab', { name: 'Product Sales' }));
    await user.click(screen.getByRole('menuitem', { name: 'Close all' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/home$/));
    opened.mockRestore();
  });

  it('opens the tab menu from the keyboard and closes it with Escape', async () => {
    const { user } = await openTwo();
    strip().getByRole('tab', { name: 'Buyer Report' }).focus();
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = screen.getByRole('menu', { name: 'Document tab' });
    expect(within(menu).getByRole('menuitem', { name: 'Close' })).toHaveFocus();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu', { name: 'Document tab' })).not.toBeInTheDocument();
    expect(strip().getByRole('tab', { name: 'Buyer Report' })).toHaveFocus();
  });

  it('reorders with Alt+Shift+Arrow and by dragging', async () => {
    const { user } = await openTwo();
    strip().getByRole('tab', { name: 'Buyer Report' }).focus();
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    expect(tabNames()).toEqual(['Buyer Report', 'Product Sales']);

    const [first, second] = strip().getAllByRole('tab').map((t) => t.parentElement!);
    fireEvent.dragStart(first!, { dataTransfer: { effectAllowed: '' } });
    fireEvent.dragOver(second!);
    fireEvent.drop(second!);
    expect(tabNames()).toEqual(['Product Sales', 'Buyer Report']);
  });

  it('keeps tabs for the session, so they survive a reload', async () => {
    await openTwo();
    const saved = JSON.parse(sessionStorage.getItem(TABS_STORAGE_KEY)!);
    expect(saved.state.tabs.map((t: { title: string }) => t.title)).toEqual(['Product Sales', 'Buyer Report']);
  });

  it(`keeps at most ${MAX_TABS} tabs, dropping the one used longest ago`, () => {
    const { open } = useTabsStore.getState();
    for (let i = 0; i < MAX_TABS; i++) open({ kind: 'view', path: `/public/r${i}.prpt` });
    open({ kind: 'view', path: '/public/r0.prpt' }); // r0 used again, so r1 is now the oldest
    open({ kind: 'content', url: '/pentaho/plugin/x/api/new', title: 'New thing' });
    const ids = useTabsStore.getState().tabs.map((t) => t.id);
    expect(ids).toHaveLength(MAX_TABS);
    expect(ids).toContain('view:/public/r0.prpt');
    expect(ids).not.toContain('view:/public/r1.prpt');
    expect(ids.at(-1)).toBe('content:/pentaho/plugin/x/api/new');
  });
});
