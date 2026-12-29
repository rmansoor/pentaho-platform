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
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';

async function openPanel(datasets: FixtureDatasetSource) {
  datasets.apiConnectionsSaved = [{ name: 'Shop', baseUrl: 'https://shop.example/api', headers: { Authorization: 'Bearer s3cr3t' } }];
  const user = userEvent.setup();
  renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);
  await user.click(await adminPageLink('Connections'));
  const card = (await screen.findByRole('heading', { name: 'API connections' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
  await user.click(await within(card).findByRole('button', { name: 'Move to the REST connector' }));
  const panel = await within(card).findByRole('region', { name: 'Move to the REST connector' });
  return { user, panel };
}

describe('Moving API connections to the REST connector (CWBA-1055)', () => {
  it('plans without calling anything, says how many endpoints a check calls, and asks first', async () => {
    const datasets = createFixtureDatasetSource();
    const { user, panel } = await openPanel(datasets);
    expect(await within(panel).findByText('A check calls 9 external endpoints.')).toBeInTheDocument();
    expect(datasets.calls).toContain('api move plan');
    expect(datasets.calls).not.toContain('api move check');

    const connections = within(panel).getByRole('table', { name: 'API connections and the REST connections they would become' });
    expect(connections).toHaveTextContent('Bearer token');
    expect(connections).toHaveTextContent('it sends 2 headers');
    expect(connections).toHaveTextContent('Before: anyone who may make datasets. After: the owners of the datasets that move.');
    const rows = within(panel).getByRole('table', { name: 'Datasets on API connections' });
    expect(rows).toHaveTextContent('Shop /orders (status)');
    expect(rows).toHaveTextContent("Can't move");

    await user.click(within(panel).getByRole('button', { name: 'Check' }));
    const ask = await screen.findByRole('dialog', { name: 'Check the datasets?' });
    expect(ask).toHaveTextContent('This will call 9 external endpoints');
    expect(ask).toHaveTextContent('Nothing changes.');
    await user.click(within(ask).getByRole('button', { name: 'Check' }));
    await waitFor(() => expect(datasets.calls).toContain('api move check'));

    expect(await within(panel).findByText(/2 datasets read the same; 1 differs or fails; none moved\./, {}, { timeout: 4000 })).toBeInTheDocument();
    expect(within(panel).getByText('row 3 differs in column price')).toBeInTheDocument();
    expect(datasets.calls).not.toContain('api move');
  });

  it('moves what read the same, then finishes naming the API connections it removes', async () => {
    const datasets = createFixtureDatasetSource();
    const { user, panel } = await openPanel(datasets);
    await user.click(await within(panel).findByRole('button', { name: 'Check' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Check the datasets?' })).getByRole('button', { name: 'Check' }));

    await user.click(await within(panel).findByRole('button', { name: 'Move 2 datasets' }, { timeout: 4000 }));
    const ask = await screen.findByRole('dialog', { name: 'Move the datasets?' });
    expect(ask).toHaveTextContent('shared for reading with the owners of its datasets only');
    await user.click(within(ask).getByRole('button', { name: 'Move' }));
    await waitFor(() => expect(datasets.calls).toContain('api move'));
    expect(await within(panel).findByText(/2 datasets were moved/, {}, { timeout: 4000 })).toBeInTheDocument();
    expect(within(panel).getByRole('table', { name: 'API connections and the REST connections they would become' })).toHaveTextContent('After: ann.');

    await user.click(within(panel).getByRole('button', { name: 'Finish' }));
    const finish = await screen.findByRole('dialog', { name: 'Finish the move?' });
    expect(finish).toHaveTextContent('This API connection will be removed: Rates.');
    expect(finish).toHaveTextContent("You can't undo the move afterwards.");
    expect(datasets.calls.some((c) => c.startsWith('api move finish'))).toBe(false);
    await user.click(within(finish).getByRole('button', { name: 'Finish' }));
    await waitFor(() => expect(datasets.calls).toContain('api move finish Rates'));
    await waitFor(() => expect(within(panel).queryByText(/were moved/)).not.toBeInTheDocument());
  });

  it('asks the server what Finish removes when Finish is clicked, not what an earlier plan said (CWBA-1066)', async () => {
    const datasets = createFixtureDatasetSource();
    const { user, panel } = await openPanel(datasets);
    await user.click(await within(panel).findByRole('button', { name: 'Check' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Check the datasets?' })).getByRole('button', { name: 'Check' }));
    await user.click(await within(panel).findByRole('button', { name: 'Move 2 datasets' }, { timeout: 4000 }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Move the datasets?' })).getByRole('button', { name: 'Move' }));
    const finishButton = await within(panel).findByRole('button', { name: 'Finish' }, { timeout: 4000 });

    // the server's answer changes after the panel loaded its plan (another move, another administrator)
    datasets.apiMovePlan.finishRemoves = ['Rates', 'Shop'];
    const plansBefore = datasets.calls.filter((c) => c === 'api move plan').length;
    await user.click(finishButton);
    const finish = await screen.findByRole('dialog', { name: 'Finish the move?' });
    expect(datasets.calls.filter((c) => c === 'api move plan').length).toBe(plansBefore + 1);
    expect(finish).toHaveTextContent('These API connections will be removed: Rates, Shop.');
    expect(datasets.calls.some((c) => c.startsWith('api move finish'))).toBe(false);

    // and the other way round: nothing to remove any more
    await user.click(within(finish).getByRole('button', { name: 'Cancel' }));
    datasets.apiMovePlan.finishRemoves = [];
    await user.click(within(panel).getByRole('button', { name: 'Finish' }));
    expect(await screen.findByRole('dialog', { name: 'Finish the move?' })).toHaveTextContent('No API connection will be removed');
  });

  it('undoes a move', async () => {
    const datasets = createFixtureDatasetSource();
    const { user, panel } = await openPanel(datasets);
    await user.click(await within(panel).findByRole('button', { name: 'Check' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Check the datasets?' })).getByRole('button', { name: 'Check' }));
    await user.click(await within(panel).findByRole('button', { name: 'Move 2 datasets' }, { timeout: 4000 }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Move the datasets?' })).getByRole('button', { name: 'Move' }));
    await user.click(await within(panel).findByRole('button', { name: 'Undo the move' }, { timeout: 4000 }));
    await waitFor(() => expect(datasets.calls).toContain('api move undo'));
    expect(await screen.findByText('2 datasets moved back to their API connections')).toBeInTheDocument();
    expect(datasets.calls.some((c) => c.startsWith('api move finish'))).toBe(false);
  });

  it('never shows a saved header value', async () => {
    const datasets = createFixtureDatasetSource();
    const { panel } = await openPanel(datasets);
    await within(panel).findByText('A check calls 9 external endpoints.');
    expect(document.body).not.toHaveTextContent('s3cr3t');
  });
});
