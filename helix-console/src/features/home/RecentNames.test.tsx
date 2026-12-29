/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { fileTitle, parsePickList } from '../../api/pick-lists';

// CWBA-1024: Recent showed the title from the page address ("r", "x"), not the file's name.
const settings = {
  recent: JSON.stringify([{ fullPath: '/public/Steel Wheels/Reports/Inventory List.prpt', title: 'r', lastUse: Date.now() - 60_000 }]),
};

describe('Recent names (CWBA-1024)', () => {
  it('names a file by its name without the extension', () => {
    expect(fileTitle('/public/Sales/Q4 Revenue.prpt')).toBe('Q4 Revenue');
    expect(fileTitle('/public/Sales/v1.2 plan.xdash')).toBe('v1.2 plan');
    expect(fileTitle('/public/Sales')).toBe('Sales');
    expect(fileTitle('/home/admin/.hidden')).toBe('.hidden');
  });

  it('shows the file name on Home whatever title was stored', async () => {
    await renderApp('/home', createFixtureRepoSource({ settings }));
    const recent = await screen.findByRole('list', { name: 'Recent' });
    expect(await within(recent).findByText('Inventory List')).toBeInTheDocument();
    expect(within(recent).queryByText('r')).toBeNull();
  });

  it('shows the file name in Go to', async () => {
    const user = userEvent.setup();
    await renderApp('/home', createFixtureRepoSource({ settings }));
    await screen.findByRole('list', { name: 'Recent' });
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    expect(await within(palette).findByRole('option', { name: /Inventory List/ })).toBeInTheDocument();
    expect(within(palette).queryByRole('option', { name: /^r$/ })).toBeNull();
  });

  it('records the file name when the page address gives another title', async () => {
    const source = createFixtureRepoSource();
    await renderApp('/view?path=/public/Steel Wheels/Reports/Product Sales.prpti&title=x', source);
    await waitFor(async () =>
      expect(parsePickList(await source.getUserSetting('recent')).map((r) => r.title)).toEqual(['Product Sales']),
    );
  });
});
