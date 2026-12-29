/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { render } from '@testing-library/react';
import { AppProviders, createQueryClient } from '../../app/providers';
import { createFixturePluginMenuSource, EXTENSION_OVERLAYS } from '../../api/mock/plugin-menu-fixture';
import { AssistantPanel } from './AssistantPanel';

const open = (path: string, datasets: FixtureDatasetSource, administrator = true) =>
  renderApp(path, createFixtureRepoSource({ administrator }), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);

/** A new SQL dataset, on the model step. */
async function toModelStep(datasets: FixtureDatasetSource, administrator = true) {
  const user = userEvent.setup();
  await open('/datasets/new', datasets, administrator);
  await user.type(await screen.findByLabelText('Name'), 'Big orders');
  await user.click(screen.getByRole('radio', { name: 'SQL query' }));
  await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
  await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
  await user.click(screen.getByRole('button', { name: 'Preview data' }));
  await screen.findByRole('region', { name: 'First rows' });
  await user.click(screen.getByRole('button', { name: 'Next' }));
  return user;
}

describe('Modeling assistant (CWBA-79)', () => {
  it('suggests for a new file dataset before its file is loaded, with example values from its first rows (CWBA-812, CWBA-828)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false };
    const user = userEvent.setup();
    await open('/datasets/new', datasets);
    await user.type(await screen.findByLabelText('Name'), 'Regional sales 2026');
    await user.upload(screen.getByLabelText('CSV, Excel, Parquet or JSON file'), new File(['region,units\nEMEA,1\n'], 'Sales 2026.csv', { type: 'text/csv' }));
    await user.selectOptions(screen.getByLabelText('Separator'), 'Comma (,)');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));

    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(await within(panel).findByText("Not saved yet: example values come from the file's first 1,000 rows; save to use all of it.")).toBeInTheDocument();
    expect(datasets.calls).toContain('draft-table regional-sales-2026');
    const suggest = within(panel).getByRole('button', { name: 'Suggest' });
    expect(suggest).toBeEnabled();
    await user.click(suggest);
    await waitFor(() => expect(datasets.calls).toContain('suggestions regional-sales-2026'));
    // what reports will see reads the same first rows, and says so
    const preview = screen.getByRole('region', { name: 'What reports will see' });
    expect(within(preview).getByText('From the file’s first 1,000 rows; save to see all.')).toBeInTheDocument();
    await waitFor(() => expect(datasets.calls.some((c) => c.startsWith('preview regional-sales-2026'))).toBe(true));
  });

  it('drops the first rows when the editor is left without saving (CWBA-828)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false };
    const user = userEvent.setup();
    await open('/datasets/new', datasets);
    await user.type(await screen.findByLabelText('Name'), 'Regional sales 2026');
    await user.upload(screen.getByLabelText('CSV, Excel, Parquet or JSON file'), new File(['region,units\nEMEA,1\n'], 'Sales 2026.csv', { type: 'text/csv' }));
    await user.selectOptions(screen.getByLabelText('Separator'), 'Comma (,)');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await waitFor(() => expect(datasets.draftTables.has('regional-sales-2026')).toBe(true));

    await user.click(screen.getByRole('button', { name: 'Back to datasets' }));
    await waitFor(() => expect(datasets.calls).toContain('drop draft-table regional-sales-2026'));
    expect(datasets.draftTables.size).toBe(0);
  });

  it('without first rows (a token call, another server node), says to save first (CWBA-828)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false };
    datasets.draftTableRefused = 'Save to load the file; then this shows what reports will see.';
    const user = userEvent.setup();
    await open('/datasets/new', datasets);
    await user.type(await screen.findByLabelText('Name'), 'Regional sales 2026');
    await user.upload(screen.getByLabelText('CSV, Excel, Parquet or JSON file'), new File(['region,units\nEMEA,1\n'], 'Sales 2026.csv', { type: 'text/csv' }));
    await user.selectOptions(screen.getByLabelText('Separator'), 'Comma (,)');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));

    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent("The file isn't loaded yet: suggestions come from the uploaded file");
    const preview = screen.getByRole('region', { name: 'What reports will see' });
    expect(await within(preview).findByText('Save to load the file; then this shows what reports will see.')).toBeInTheDocument();
    expect(datasets.calls.some((c) => c.startsWith('preview '))).toBe(false);
  });

  it('says why Suggest is unavailable, as a tooltip and as the button\'s description (CWBA-812)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false };
    const queryClient = createQueryClient();
    render(
      <AppProviders
        queryClient={queryClient}
        // no router here, so no link to Administration (CWBA-1225): rendered for someone who isn't an administrator
        repoSource={createFixtureRepoSource({ administrator: false })}
        schedulerSource={createFixtureSchedulerSource({ jobs: [] })}
        dataSourceSource={createFixtureDataSourceSource()}
        adminSource={createFixtureAdminSource()}
        datasetSource={datasets}
        pluginMenuSource={createFixturePluginMenuSource(EXTENSION_OVERLAYS)}
      >
        <AssistantPanel datasetId="orders" definition={() => ({ name: 'Orders' }) as never} onAccept={() => {}} blocked="Keep at least one column." fileNotLoaded />
      </AppProviders>,
    );
    const suggest = await screen.findByRole('button', { name: 'Suggest' });
    expect(suggest).toBeDisabled();
    expect(suggest).toHaveAccessibleDescription('Keep at least one column.');
    expect(suggest.parentElement).toHaveAttribute('title', 'Keep at least one column.');
    // the reason is said once; the note about the unloaded file waits until Suggest can be used
    expect(screen.queryByText(/The file isn't loaded yet/)).toBeNull();
  });

  it('suggests on demand; accepted suggestions change the dataset, dismissed ones go', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'ON_PREM', model: 'llama3', apiKeySet: true, sendsData: false };
    const user = await toModelStep(datasets);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent("Descriptions come from your organization's OpenAI-compatible endpoint:");
    expect(datasets.calls.some((c) => c.startsWith('suggestions'))).toBe(false);

    await user.click(within(panel).getByRole('button', { name: 'Suggest' }));
    const list = await within(panel).findByRole('list', { name: 'Suggestions' });
    expect(panel).toHaveTextContent('Big orders: what it holds, in plain words.');
    expect(within(list).getAllByRole('listitem').map((i) => i.textContent)).toEqual([
      expect.stringContaining('Describe ORDERNUMBER'),
      expect.stringContaining('Describe ORDERDATE'),
    ]);
    await user.click(within(list).getByRole('button', { name: 'Accept: Describe ORDERNUMBER' }));
    await user.click(within(list).getByRole('button', { name: 'Dismiss: Describe ORDERDATE' }));
    expect(panel).toHaveTextContent('Every suggestion is accepted or dismissed.');

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));
    await waitFor(() => {
      const columns = datasets.stored.get('big-orders')!.definition.columns!;
      expect(columns.find((c) => c.name === 'ORDERNUMBER')!.description).toBe('What ORDERNUMBER holds.');
      expect(columns.find((c) => c.name === 'ORDERDATE')!.description).toBeUndefined();
    });
  });

  it('names the provider that descriptions come from (CWBA-751)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'AZURE_OPENAI', apiKeySet: true, sendsData: true };
    await toModelStep(datasets);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent('Descriptions come from Azure OpenAI:');
    expect(panel).toHaveTextContent('are sent to your Azure OpenAI resource.');
  });

  const nothingFound = (datasets: FixtureDatasetSource, provider: 'NONE' | 'CLAUDE') =>
    vi.spyOn(datasets, 'suggestions').mockResolvedValue({ provider, sentData: provider !== 'NONE', suggestions: [], warnings: [] });

  it('says it uses the built-in rules, what they look for, and offers an administrator AI providers (CWBA-1225)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false };
    nothingFound(datasets, 'NONE');
    const user = await toModelStep(datasets);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent('Using the built-in rules');
    expect(panel).toHaveTextContent('Descriptions from an AI model are off.');
    const link = within(panel).getByRole('link', { name: 'Set up an AI provider' });
    expect(link.getAttribute('href')).toMatch(/\/admin\?tab=ai-providers$/);

    await user.click(within(panel).getByRole('button', { name: 'Suggest' }));
    expect(await within(panel).findByText(/^The built-in rules found nothing to add\./)).toHaveTextContent(
      'measures for numbers that aren’t IDs, time and place dimensions',
    );
    expect(panel).not.toHaveTextContent('the model already covers these columns');
  });

  it('tells someone who is not an administrator who can turn AI descriptions on (CWBA-1225)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false };
    await toModelStep(datasets, false);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent('An administrator can turn them on under Administration › AI providers.');
    expect(within(panel).queryByRole('link')).not.toBeInTheDocument();
  });

  it('keeps the short message when an AI provider found nothing (CWBA-1225)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'CLAUDE', apiKeySet: true, sendsData: true };
    nothingFound(datasets, 'CLAUDE');
    const user = await toModelStep(datasets);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).not.toHaveTextContent('Descriptions from an AI model are off.');
    await user.click(within(panel).getByRole('button', { name: 'Suggest' }));
    expect(await within(panel).findByText('Nothing to suggest: the model already covers these columns.')).toBeInTheDocument();
  });

  it('is not offered when an administrator turned it off', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: false, provider: 'NONE', apiKeySet: false, sendsData: false };
    await toModelStep(datasets);
    await screen.findByRole('region', { name: 'Who sees which rows' });
    expect(screen.queryByRole('region', { name: 'Modeling assistant' })).not.toBeInTheDocument();
  });
});
