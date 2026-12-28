/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { useDetailsPanel } from './details-panel';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';

afterEach(() => {
  useDetailsPanel.setState({ open: false });
  localStorage.removeItem('helix.console.detailsPanel');
});

async function openPanel() {
  const user = userEvent.setup();
  await renderApp(REPORTS);
  const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
  await user.click(screen.getByRole('button', { name: 'View' }));
  await user.click(screen.getByRole('menuitemcheckbox', { name: 'Details panel' }));
  await user.keyboard('{Escape}');
  const panel = await screen.findByRole('complementary', { name: 'Details' });
  return { user, grid, panel };
}

describe('Files: details panel (CWBA-23, FIL-10)', () => {
  it('shows the folder when nothing is selected, then the selected file, with Open and Properties', async () => {
    const { user, grid, panel } = await openPanel();
    expect(within(panel).getByText('Reports')).toBeInTheDocument();
    expect(within(panel).getByText('Items')).toBeInTheDocument();

    await user.click(within(grid).getByText('Buyer Report').closest('[role="row"]')!);
    await waitFor(() => expect(within(panel).getByText('Buyer Report')).toBeInTheDocument());
    expect(panel).toHaveTextContent('Orders by buyer and quarter');
    expect(panel).toHaveTextContent('Public / Steel Wheels / Reports');
    expect(await within(panel).findByText('admin')).toBeInTheDocument();
    await user.click(within(panel).getByRole('button', { name: 'Properties…' }));
    expect(await screen.findByRole('dialog', { name: 'Buyer Report' })).toBeInTheDocument();
  });

  it('sums up several selected items', async () => {
    const { user, grid, panel } = await openPanel();
    await user.click(within(grid).getByText('Buyer Report').closest('[role="row"]')!);
    await user.keyboard('{Control>}');
    await user.click(within(grid).getByText('Inventory List').closest('[role="row"]')!);
    await user.keyboard('{/Control}');
    await waitFor(() => expect(panel).toHaveTextContent('2 selected'));
    expect(panel).toHaveTextContent(/Total size of the files: /);
  });

  it('closes, and remembers the choice in this browser', async () => {
    const { user, panel } = await openPanel();
    expect(JSON.parse(localStorage.getItem('helix.console.detailsPanel')!).state.open).toBe(true);
    await user.click(within(panel).getByRole('button', { name: 'Close the details panel' }));
    await waitFor(() => expect(screen.queryByRole('complementary', { name: 'Details' })).not.toBeInTheDocument());
    expect(useDetailsPanel.getState().open).toBe(false);
  });

  it('draws no card at all while it is closed, also on a first visit', async () => {
    localStorage.removeItem('helix.console.detailsPanel');
    useDetailsPanel.setState({ open: false });
    await renderApp(REPORTS);
    const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(screen.queryByRole('complementary', { name: 'Details' })).not.toBeInTheDocument();
    // The cards beside each other: the tree and the table only.
    const row = grid.closest('.flex.flex-wrap')!;
    expect(row.children).toHaveLength(2);
  });

  it('leaves the size out when only folders are selected', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels');
    const grid = await screen.findByRole('grid', { name: 'Files in Steel Wheels' });
    await user.click(screen.getByRole('button', { name: 'View' }));
    await user.click(screen.getByRole('menuitemcheckbox', { name: 'Details panel' }));
    await user.keyboard('{Escape}');
    const panel = await screen.findByRole('complementary', { name: 'Details' });
    await user.click(within(grid).getByText('Reports').closest('[role="row"]')!);
    await user.keyboard('{Control>}');
    await user.click(within(grid).getByText('Dashboards').closest('[role="row"]')!);
    await user.keyboard('{/Control}');
    await waitFor(() => expect(panel).toHaveTextContent('2 selected'));
    expect(panel).not.toHaveTextContent(/Total size/);
  });
});
