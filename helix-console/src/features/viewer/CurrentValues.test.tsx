/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';

const REPORT = '/view?path=/public/Steel Wheels/Reports/Inventory List.prpt';

/** The parameter values the sheet's prompt frame starts from (its URL). */
const promptValues = (sheet: HTMLElement) => {
  const frame = within(sheet).getByTitle('Report parameters');
  return new URL(frame.getAttribute('src')!, 'http://x').searchParams.getAll('line');
};

describe('Schedule and Run in background start from the values on screen (RPT-10)', () => {
  it('Schedule', async () => {
    const user = userEvent.setup();
    await renderApp(REPORT);
    const panel = await screen.findByRole('complementary', { name: 'Report parameters' });
    await user.click(within(within(panel).getByRole('group', { name: 'Line' })).getByRole('checkbox', { name: 'Ships' }));
    await waitFor(() => expect(within(within(panel).getByRole('group', { name: 'Line' })).getByRole('checkbox', { name: 'Ships' })).not.toBeChecked());

    await user.click(screen.getByRole('button', { name: 'Schedule' }));
    const sheet = await screen.findByRole('dialog', { name: 'New schedule' });
    await waitFor(() => expect(promptValues(sheet)).toEqual(['Classic Cars', 'Motorcycles']));
  });

  it('Run in background', async () => {
    const user = userEvent.setup();
    await renderApp(REPORT);
    const panel = await screen.findByRole('complementary', { name: 'Report parameters' });
    await user.click(within(within(panel).getByRole('group', { name: 'Line' })).getByRole('checkbox', { name: 'Motorcycles' }));
    await waitFor(() => expect(within(within(panel).getByRole('group', { name: 'Line' })).getByRole('checkbox', { name: 'Motorcycles' })).not.toBeChecked());

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    const sheet = await screen.findByRole('dialog', { name: 'Run in background' });
    await waitFor(() => expect(promptValues(sheet)).toEqual(['Classic Cars', 'Ships']));
  });
});
