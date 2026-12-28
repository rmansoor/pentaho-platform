/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource, SAMPLE_JOBS, type FixtureJob } from '../../api/mock/scheduler-fixture';
import { applyLanguage } from '../../i18n';

/* CWBA-482: a background run put back because its owner already had their limit of runs going. */

const waiting = (count: string) => [{ name: 'helix.waitingForSlot', value: count }];
const jobs: FixtureJob[] = SAMPLE_JOBS.map((j) =>
  j.name === 'Inventory daily'
    ? { ...j, extra: [...(j.extra ?? []), ...waiting('2')] }
    : j.name === 'Orders refresh'
      ? { ...j, extra: [...(j.extra ?? []), ...waiting('1')] }
      : j,
);

const open = (user: string, administrator: boolean) =>
  renderApp('/schedules', createFixtureRepoSource({ user, administrator }), createFixtureSchedulerSource({ jobs }));
const rowFor = (table: string, name: string) =>
  within(screen.getByRole('table', { name: table }))
    .getByRole('rowheader', { name: new RegExp(name) })
    .closest('tr')!;

describe('runs waiting for a slot (CWBA-482)', () => {
  it("says the run waits, in the owner's words for the owner and with the owner's name for others", async () => {
    await open('admin', true);
    await screen.findByRole('table', { name: 'Schedules' });
    expect(within(rowFor('Schedules', 'Inventory daily')).getByText('Waiting: you already have 2 runs going')).toBeVisible();
    const orders = within(rowFor('Schedules', 'Orders refresh')).getByText('Waiting: pat already has 1 run going');
    expect(orders.closest('[title]')?.getAttribute('title')).toMatch(/one analysis, report or dashboard/);
    expect(within(rowFor('Schedules', 'Top customers weekly')).queryByText(/^Waiting:/)).toBeNull();
  });

  it('is in German too', async () => {
    await applyLanguage('de');
    try {
      await open('admin', true);
      await screen.findByRole('table', { name: 'Zeitpläne' });
      expect(within(rowFor('Zeitpläne', 'Inventory daily')).getByText('Wartet: Sie haben bereits 2 laufende Ausführungen')).toBeVisible();
    } finally {
      await applyLanguage('en');
    }
  });
});
