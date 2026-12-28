/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { fireEvent, screen, within } from '@testing-library/react';
import { ApiError } from '../api/http';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import type { TraySource } from '../api/tray';
import { renderPage } from '../test/render-page';

async function section() {
  const heading = await screen.findByRole('heading', { name: 'Plugins on workers' });
  return heading.closest('div')!;
}

describe('Plugins on workers (CWDI-366)', () => {
  it('shows each worker against its wanted plugins, the wanted sets and the packages, and how to change them', async () => {
    await renderPage(createFixtureTraySource());
    const s = within(await section());
    expect(await s.findByText(/^1 of 5 workers in step\./)).toBeTruthy();
    expect(s.getByText('1 needs you.')).toBeTruthy();

    const workers = s.getByRole('table', { name: 'Each worker against its wanted plugins' });
    const row = (name: string) => within(within(workers).getByText(name).closest('tr')!);
    expect(row('worker-01').getByText('Waiting for 2 runs')).toBeTruthy();
    expect(row('worker-01').getByText('cdc-plugin 1.2.0 → 1.3.0')).toBeTruthy();
    expect(row('worker-02').getByText('Waiting its turn')).toBeTruthy();
    expect(row('worker-03').getByText('In step')).toBeTruthy();
    expect(row('worker-04').getByText('Failed')).toBeTruthy();
    expect(row('worker-04').getByText('Install helix-connectors 2.0.1')).toBeTruthy();
    expect(row('worker-04').getByText(/no trusted key signed it/)).toBeTruthy();
    expect(row('etl-box (9.4)').getByText('Can’t update its plugins')).toBeTruthy();

    const wanted = s.getByRole('table', { name: 'Wanted plugins' });
    expect(within(wanted).getByText('Every worker (*)')).toBeTruthy();
    expect(within(wanted).getByText('region=eu-west')).toBeTruthy();
    expect(within(wanted).getByText('cdc-plugin 1.3.0')).toBeTruthy();

    fireEvent.click(s.getByText('3 uploaded packages'));
    const packages = s.getByText('3 uploaded packages').closest('details')!;
    expect(within(packages).getAllByText('cdc-plugin')).toHaveLength(2);
    expect(within(packages).getByText('2.0.1')).toBeTruthy();
    expect(within(packages).getByTitle('c3'.repeat(32))).toBeTruthy();
    expect(s.getByText(/tray-server\.jar plugins status/)).toBeTruthy();
    // read only: nothing here changes plugins
    expect(s.queryAllByRole('button')).toHaveLength(0);
  });

  it('says so when this Tray has no plugin API', async () => {
    const base = createFixtureTraySource();
    const old: TraySource = {
      ...base,
      getPluginPackages: async () => {
        throw new ApiError(404, '/plugin/helix-tray/api/plugins/packages', 'Not Found');
      },
    };
    await renderPage(old);
    const s = within(await section());
    expect(await s.findByText('This Tray doesn’t keep worker plugins in step. That needs Tray 1.1 or later.')).toBeTruthy();
  });

  it('says when nothing is wanted yet', async () => {
    const base = createFixtureTraySource();
    await renderPage({ ...base, getWantedPlugins: async () => [], getPluginStatus: async () => [] });
    const s = within(await section());
    expect(await s.findByText('No wanted plugins yet. 3 packages are uploaded.')).toBeTruthy();
  });
});
