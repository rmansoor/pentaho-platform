/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';

async function openSettings() {
  const user = userEvent.setup();
  const datasets = createFixtureDatasetSource();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(),
    createFixtureAdminSource(), datasets);
  await user.click(await adminPageLink('Data storage'));
  const card = (await screen.findByRole('heading', { name: 'Uploaded files' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
  return { user, datasets, card };
}

/** A second dataset loaded from a file, whose file is gone (CWBA-413). */
function addLoadedDataset(datasets: ReturnType<typeof createFixtureDatasetSource>) {
  datasets.stored.set('stock', {
    definition: {
      id: 'stock',
      schemaVersion: 1,
      name: 'Stock',
      source: { type: 'FILE', connection: 'Hibernate', file: { format: 'CSV', path: 'inventory.csv', headerRow: true, stagingTable: 'DS_STOCK_MOKX3K2P' } },
      columns: [],
    },
    version: '1',
    updated: '2026-12-01T09:00:00.000Z',
  });
}

describe('Uploaded files setting', () => {
  it('shows the server default and warns that it is the repository database', async () => {
    const { card } = await openSettings();
    const select = await within(card).findByLabelText('Load into connection');
    expect(select).toHaveValue('');
    expect(within(select).getByRole('option', { name: 'Server default (Hibernate)' })).toBeInTheDocument();
    expect(card).toHaveTextContent("This is one of the server's own databases");
  });

  it('saves another connection and schema, and shows what the server refused', async () => {
    const { user, datasets, card } = await openSettings();
    await user.selectOptions(await within(card).findByLabelText('Load into connection'), 'AgileBI');
    await user.type(within(card).getByLabelText('Schema'), 'STAGE');
    expect(card).toHaveTextContent('keep their tables until they are next loaded');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('staging AgileBI STAGE'));
    expect(await screen.findByText('Uploaded files will be loaded into AgileBI')).toBeInTheDocument();

    await user.selectOptions(within(card).getByLabelText('Load into connection'), '');
    await user.clear(within(card).getByLabelText('Schema'));
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('staging - -'));
  });

  it('checks a move, runs it, then finishes it (CWBA-413)', async () => {
    const { user, datasets, card } = await openSettings();
    addLoadedDataset(datasets);
    const move = within(card).getByRole('region', { name: 'Move loaded data' });
    await user.selectOptions(await within(move).findByLabelText('Move to'), 'AgileBI');
    await user.click(within(move).getByRole('button', { name: 'Check' }));
    await waitFor(() => expect(datasets.calls).toContain('plan move AgileBI'));
    const rows = await within(move).findAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(move).toHaveTextContent('Regional sales');
    expect(move).toHaveTextContent("Its file is gone: its data moves, but it can't be loaded again.");
    expect(datasets.calls).not.toContain('start move AgileBI');

    await user.click(within(move).getByRole('button', { name: 'Move 2 datasets' }));
    const dialog = await screen.findByRole('dialog', { name: 'Move 2 datasets to AgileBI?' });
    await user.click(within(dialog).getByRole('button', { name: 'Move' }));
    await waitFor(() => expect(datasets.calls).toContain('start move AgileBI'));
    expect(await within(move).findByText(/2 datasets moved to AgileBI/, {}, { timeout: 4000 })).toBeInTheDocument();
    expect(await within(move).findByText(/2 datasets were moved/, {}, { timeout: 4000 })).toBeInTheDocument();

    await user.click(within(move).getByRole('button', { name: 'Finish' }));
    const finish = await screen.findByRole('dialog', { name: 'Finish the move?' });
    expect(finish).toHaveTextContent("You can't undo the move afterwards.");
    await user.click(within(finish).getByRole('button', { name: 'Finish' }));
    await waitFor(() => expect(datasets.calls).toContain('finish move'));
    expect(await screen.findByText('2 old tables dropped')).toBeInTheDocument();
    await waitFor(() => expect(within(move).queryByText(/were moved/)).not.toBeInTheDocument());
  }, 15_000);

  it('undoes a move', async () => {
    const { user, datasets, card } = await openSettings();
    addLoadedDataset(datasets);
    const move = within(card).getByRole('region', { name: 'Move loaded data' });
    await user.click(await within(move).findByRole('button', { name: 'Check' }));
    await user.click(await within(move).findByRole('button', { name: 'Move 2 datasets' }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Move' }));
    await user.click(await within(move).findByRole('button', { name: 'Undo' }, { timeout: 4000 }));
    await waitFor(() => expect(datasets.calls).toContain('undo move'));
    expect(await screen.findByText('2 datasets moved back')).toBeInTheDocument();
    expect(datasets.stored.get('regional-sales')!.definition.source!.connection).toBe('Hibernate');
  }, 15_000);
});
