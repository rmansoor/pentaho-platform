/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { applyLanguage } from '../../i18n';

vi.mock('../../i18n/server', () => ({ saveServerLocale: async () => {}, fetchServerLocale: async () => null }));

const REPORTS = '/files?path=/public/Steel Wheels/Reports';
const STEEL_WHEELS = '/files?path=/public/Steel Wheels';

const grid = () => screen.getByRole('grid', { name: /^(Files|Dateien) in/ });
const rowNames = () =>
  within(grid())
    .getAllByRole('row')
    .slice(1)
    .map((r) => within(r).getAllByRole('gridcell')[0]!.textContent);

/** Opens a row's ⋮ menu and waits for its permissions; returns the item labels and where dividers are. */
async function rowMenu(user: ReturnType<typeof userEvent.setup>, name: string, label = 'Actions for') {
  await user.click(await screen.findByRole('button', { name: `${label} ${name}` }));
  const menu = await screen.findByRole('menu');
  await waitFor(() => expect(within(menu).queryByText(/Checking your permissions|Ihre Berechtigungen werden geprüft/)).not.toBeInTheDocument());
  const entries: string[] = [];
  for (const el of Array.from(menu.children)) entries.push(el.getAttribute('role') === 'separator' ? '|' : el.textContent ?? '');
  return { menu, entries };
}

/** The open menu's items and dividers. */
async function rowMenuEntries() {
  const menu = await screen.findByRole('menu');
  await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
  return Array.from(menu.children).map((el) => (el.getAttribute('role') === 'separator' ? '|' : (el.textContent ?? '')));
}

async function withExtraFiles() {
  const source = createFixtureRepoSource();
  const file = (name: string) => new File(['x'], name);
  await source.upload('/public/Steel Wheels/Reports', [file('Margins.pdf'), file('orders.csv'), file('Sales board.xboard')], {
    overwrite: false,
    archivePermissions: false,
    archiveOwner: false,
  });
  return source;
}

describe('File action menu (CWBA-370/371)', () => {
  afterEach(async () => {
    await applyLanguage('en');
  });

  it('offers each type the actions that apply, grouped, with Send to trash last', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS, await withExtraFiles());
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const common = ['Add to favorites', 'Download', 'Share…', '|', 'Cut', 'Copy', 'Paste', 'Move…', 'Duplicate', 'Rename', '|', 'Info', '|', 'Send to trash'];

    // a Report Designer report: edited in the web Report Designer, runs and schedules
    expect((await rowMenu(user, 'Inventory List')).entries).toEqual(['Open', 'Open in new window', 'Edit', 'Run in background', 'Schedule…', '|', ...common]);
    await user.keyboard('{Escape}');
    // an analysis: no editor registered and not schedulable here
    expect((await rowMenu(user, 'Order Status')).entries).toEqual(['Open', 'Open in new window', '|', ...common]);
    await user.keyboard('{Escape}');
    // a Studio dashboard: its registered editor
    expect((await rowMenu(user, 'Sales board')).entries).toEqual(['Open', 'Open in new window', 'Edit', '|', ...common]);
    await user.keyboard('{Escape}');
    // a PDF and a CSV: open, download and organise
    expect((await rowMenu(user, 'Margins')).entries).toEqual(['Open', '|', ...common]);
    await user.keyboard('{Escape}');
    expect((await rowMenu(user, 'orders')).entries).toEqual(['Open', '|', ...common]);
  });

  it('offers a pipeline and a folder their own actions', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Data Integration');
    await screen.findByRole('grid', { name: 'Files in Data Integration' });
    expect((await rowMenu(user, 'Load orders')).entries).toEqual([
      'Open', 'Open in new window', 'Edit', 'Run in background', 'Schedule…', '|', 'Add to favorites', 'Download', 'Share…', '|',
      'Cut', 'Copy', 'Paste', 'Move…', 'Duplicate', 'Rename', '|', 'Info', '|', 'Send to trash',
    ]);
    await user.keyboard('{Escape}');

    await renderApp(STEEL_WHEELS);
    await screen.findAllByRole('grid', { name: 'Files in Steel Wheels' });
    const reports = screen.getAllByRole('button', { name: 'Actions for Reports' }).at(-1)!;
    await user.click(reports);
    const menu = screen.getAllByRole('menu').at(-1)!;
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual([
      'Open', 'New folder…', 'Upload…', 'Download as .zip', 'Share…', 'Cut', 'Copy', 'Paste', 'Move…', 'Rename', 'Info', 'Send to trash',
    ]);
  });

  it('hides Edit, Share, Cut, Move, Rename and Send to trash from someone who may only read', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS, createFixtureRepoSource({ readOnlyFolders: ['/public/Steel Wheels/Reports'] }));
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect((await rowMenu(user, 'Inventory List')).entries).toEqual([
      'Open', 'Open in new window', 'Run in background', 'Schedule…', '|', 'Add to favorites', 'Download', '|', 'Copy', 'Paste', 'Duplicate', '|', 'Info',
    ]);
  });

  it('duplicates a file as "<name> (copy)", then "(copy 2)"', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await rowMenu(user, 'Inventory List');
    await user.click(screen.getByRole('menuitem', { name: 'Duplicate' }));
    expect(await screen.findByText('Made "Inventory List (copy)"')).toBeInTheDocument();
    await waitFor(() => expect(rowNames()).toContain('Inventory List (copy)'));

    await rowMenu(user, 'Inventory List');
    await user.click(screen.getByRole('menuitem', { name: 'Duplicate' }));
    await waitFor(() => expect(rowNames()).toContain('Inventory List (copy 2)'));
    expect(rowNames()).toContain('Inventory List');
  });

  it('renames in place, refusing a name already in the folder', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await rowMenu(user, 'Inventory List');
    await user.click(screen.getByRole('menuitem', { name: 'Rename' }));
    const field = screen.getByRole('textbox', { name: 'New name for Inventory List' });
    expect(field).toHaveFocus();
    await user.clear(field);
    await user.type(field, 'Buyer Report{Enter}');
    expect(screen.getByRole('alert')).toHaveTextContent('There is already an item called "Buyer Report" here');
    expect(field).toBeInTheDocument();

    await user.clear(field);
    await user.type(field, 'Stock List{Enter}');
    expect(await screen.findByText('Renamed to "Stock List"')).toBeInTheDocument();
    await waitFor(() => expect(rowNames()).toContain('Stock List'));
    expect(rowNames()).not.toContain('Inventory List');
  });

  it('leaves the name as it was on Escape', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await rowMenu(user, 'Inventory List');
    await user.click(screen.getByRole('menuitem', { name: 'Rename' }));
    await user.type(screen.getByRole('textbox', { name: 'New name for Inventory List' }), 'xx{Escape}');
    expect(screen.queryByRole('textbox', { name: /New name/ })).not.toBeInTheDocument();
    expect(rowNames()).toContain('Inventory List');
  });

  it('moves a file to another folder', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await rowMenu(user, 'Inventory List');
    await user.click(screen.getByRole('menuitem', { name: 'Move…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Move "Inventory List"' });
    expect(within(dialog).getByRole('button', { name: 'Move here' })).toHaveAttribute('aria-disabled', 'true');
    await user.click(await within(dialog).findByText('Dashboards'));
    await user.click(within(dialog).getByRole('button', { name: 'Move here' }));
    expect(await screen.findByText('Moved "Inventory List" to Public / Steel Wheels / Dashboards')).toBeInTheDocument();
    await waitFor(() => expect(rowNames()).not.toContain('Inventory List'));
  });

  it("works from the keyboard: the row's ⋮ opens with Enter, Escape closes it; Shift+F10 opens the same list", async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const button = screen.getByRole('button', { name: 'Actions for Inventory List' });
    button.focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Open' })).toHaveFocus());
    const rowList = (await rowMenuEntries()).filter((e) => e !== '|');
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(button).toHaveFocus();

    const row = within(grid()).getAllByRole('row').find((r) => r.textContent?.includes('Inventory List'))!;
    row.focus();
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const context = await screen.findByRole('menu', { name: 'Actions' });
    await waitFor(() => expect(within(context).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(context).getAllByRole('menuitem').map((i) => i.textContent)).toEqual(rowList);
  });

  it('keeps labels short with a 120-character name: no name in them, cut short with the full text as a tooltip', async () => {
    const user = userEvent.setup();
    const long = `Add sequence - specify a common counter ${'x'.repeat(80)}`;
    expect(long.length).toBe(120);
    const source = createFixtureRepoSource();
    await source.upload('/public/Steel Wheels/Reports', [new File(['x'], `${long}.ktr`)], { overwrite: false, archivePermissions: false, archiveOwner: false });
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await user.click(within(grid()).getAllByRole('row').find((r) => r.textContent?.includes(long))!);
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    for (const item of within(menu).getAllByRole('menuitem')) {
      expect(item.textContent).not.toContain(long);
      // the label cuts itself short (no wrapping onto the next item) and the full text is the tooltip
      expect(item.querySelector('span')).toHaveClass('truncate');
      expect(item).toHaveAttribute('title', item.getAttribute('aria-disabled') ? 'Cut or copy items first' : item.textContent);
    }
    expect(menu.className).toMatch(/max-w-/);
    expect(within(menu).getAllByRole('menuitem').at(-1)).toHaveTextContent('Send to trash');
  });

  it('speaks German', async () => {
    await applyLanguage('de_DE');
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Dateien in Reports' });
    expect((await rowMenu(user, 'Inventory List', 'Aktionen für')).entries).toEqual([
      'Öffnen', 'In neuem Fenster öffnen', 'Bearbeiten', 'Im Hintergrund ausführen', 'Planen…', '|', 'Zu Favoriten hinzufügen', 'Herunterladen', 'Freigeben…', '|',
      'Ausschneiden', 'Kopieren', 'Einfügen', 'Verschieben…', 'Duplizieren', 'Umbenennen', '|', 'Info', '|', 'In den Papierkorb',
    ]);
    await user.click(screen.getByRole('menuitem', { name: 'Duplizieren' }));
    await waitFor(() => expect(rowNames()).toContain('Inventory List (Kopie)'));
  });

  it('Edit opens the file in its editor', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp('/files?path=/public/Steel Wheels/Dashboards');
    await screen.findByRole('grid', { name: 'Files in Dashboards' });
    await rowMenu(user, 'Territory Sales');
    await user.click(screen.getByRole('menuitem', { name: 'Edit' }));
    await waitFor(() =>
      expect(document.querySelector('iframe')).toHaveAttribute(
        'src',
        '/pentaho/api/repos/%3Apublic%3ASteel%20Wheels%3ADashboards%3ATerritory%20Sales.wcdf/wcdf.edit',
      ),
    );
    expect(router.state.location.search).toMatchObject({ edit: true });
  });

  it("offers the viewer's More actions the same way, and Rename follows the file to its new name", async () => {
    const user = userEvent.setup();
    const { router } = await renderApp('/view?path=/public/Steel Wheels/Reports/Product Sales.prpti');
    await screen.findByRole('heading', { level: 1, name: 'Product Sales' });
    await user.click(await screen.findByRole('button', { name: 'More actions' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual([
      // the viewer's own Open in new window comes first (CWBA-782)
      'Open in new window', 'Download', 'Move…', 'Duplicate', 'Rename', 'Info', 'Send to trash',
    ]);
    await user.click(within(menu).getByRole('menuitem', { name: 'Rename' }));
    const field = screen.getByRole('textbox', { name: 'New name for Product Sales' });
    await user.clear(field);
    await user.type(field, 'Product Revenue{Enter}');
    await waitFor(() => expect(router.state.location.search).toMatchObject({ path: '/public/Steel Wheels/Reports/Product Revenue.prpti' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Product Revenue' })).toBeInTheDocument();
  });
});
