/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';

type Win = Record<string, unknown> & { openFileDialogWithPath: (...a: unknown[]) => void; openFileDialog: (...a: unknown[]) => void };
const win = () => window as unknown as Win;

describe("Plugins' file chooser (TAB-04)", () => {
  it('opens in the folder asked for, lists the types asked for, and hands back the choice as GWT did', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await waitFor(() => expect(win().mantle_initialized).toBe(true));
    expect(win().mantle_repository_loaded).toBe(true);

    const fileSelected = vi.fn();
    act(() => win().openFileDialogWithPath({ fileSelected }, 'public/Steel Wheels/Reports/Inventory List.prpt', 'Select a report', 'Use it', 'prpt'));
    const dialog = await screen.findByRole('dialog', { name: 'Select a report' });
    expect(within(dialog).getByText('Files of type .prpt')).toBeInTheDocument();
    const list = within(dialog).getByRole('listbox', { name: 'Files' });
    await waitFor(() => expect(within(list).getAllByRole('option').length).toBeGreaterThan(0));
    const names = within(list).getAllByRole('option').map((o) => o.textContent);
    expect(names).toContain('Inventory List');
    // Only reports: no .prpti (interactive reports) or other types.
    expect(names).not.toContain('Product Sales');

    expect(within(dialog).getByRole('button', { name: 'Use it' })).toHaveAttribute('aria-disabled', 'true');
    await user.click(within(list).getByRole('option', { name: 'Inventory List' }));
    await user.click(within(dialog).getByRole('button', { name: 'Use it' }));
    await waitFor(() => expect(fileSelected).toHaveBeenCalledTimes(1));
    const [file, path, name, title] = fileSelected.mock.calls[0]!;
    expect(path).toBe('/public/Steel Wheels/Reports/Inventory List.prpt');
    expect(name).toBe('Inventory List.prpt');
    expect(title).toBe('Inventory List');
    expect(file).toMatchObject({ path, name, title, folder: false });
    expect(screen.queryByRole('dialog', { name: 'Select a report' })).not.toBeInTheDocument();
  });

  it("chooses with a double-click; Cancel calls nothing; with no path it starts in the user's home", async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await waitFor(() => expect(win().mantle_initialized).toBe(true));
    const cancelled = vi.fn();
    act(() => win().openFileDialog({ fileSelected: cancelled }, '', '', 'prpt'));
    let dialog = await screen.findByRole('dialog', { name: 'Choose a file' });
    expect(within(dialog).getByText('Home / admin')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(cancelled).not.toHaveBeenCalled();

    const picked = vi.fn();
    act(() => win().openFileDialogWithPath({ fileSelected: picked }, '/public/Steel Wheels/Reports', 'Pick', 'OK', 'prpt'));
    dialog = await screen.findByRole('dialog', { name: 'Pick' });
    await user.dblClick(await within(dialog).findByRole('option', { name: 'Inventory List' }));
    await waitFor(() => expect(picked).toHaveBeenCalled());
  });
});
