/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { reportValuesFrom } from '../../app/router';

const FILE = '/public/Steel Wheels/Reports/Inventory List.prpt';
const lines = () => within(screen.getByRole('complementary', { name: 'Report parameters' })).getByRole('group', { name: 'Line' });
const checked = () => within(lines()).getAllByRole('checkbox').filter((c) => (c as HTMLInputElement).checked).map((c) => c.getAttribute('aria-label') ?? c.closest('label')?.textContent?.trim());
const frameLines = async () => new URL((await screen.findByTitle('Inventory List')).getAttribute('src')!, 'http://x').searchParams.getAll('line');

afterEach(() => vi.restoreAllMocks());

describe('Report links (RPT-11)', () => {
  it('opens a shared link with its parameter values', async () => {
    await renderApp(`/view?path=${encodeURIComponent(FILE)}&values=${encodeURIComponent(JSON.stringify({ line: ['Ships'] }))}`);
    await screen.findByRole('complementary', { name: 'Report parameters' });
    await waitFor(() => expect(checked()).toEqual(['Ships']));
    await waitFor(async () => expect(await frameLines()).toEqual(['Ships']));
  });

  it('keeps the address in step with the values, and copies it', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp(`/view?path=${encodeURIComponent(FILE)}`);
    await screen.findByRole('complementary', { name: 'Report parameters' });
    await user.click(within(lines()).getByRole('checkbox', { name: 'Ships' }));
    await waitFor(() => expect((router.state.location.search as { values?: Record<string, string[]> }).values?.line).toEqual(['Classic Cars', 'Motorcycles']));

    const write = vi.fn(async () => {});
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: write }, configurable: true });
    await user.click(screen.getByRole('button', { name: 'Copy link' }));
    expect(write).toHaveBeenCalledWith(window.location.href);
    expect(await screen.findByText('Link copied')).toBeInTheDocument();
  });

  it('reads values from the address, and ignores anything else', () => {
    expect(reportValuesFrom('{"line":["Ships"],"year":"2004"}')).toEqual({ line: ['Ships'], year: ['2004'] });
    expect(reportValuesFrom({ line: ['A', 'B'] })).toEqual({ line: ['A', 'B'] });
    expect(reportValuesFrom('not json')).toBeUndefined();
    expect(reportValuesFrom({ line: [1, 2] })).toBeUndefined();
    expect(reportValuesFrom(['x'])).toBeUndefined();
  });
});
