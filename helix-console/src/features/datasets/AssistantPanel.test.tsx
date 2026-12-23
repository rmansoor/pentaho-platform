import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { render } from '@testing-library/react';
import { AppProviders, createQueryClient } from '../../app/providers';
import { createFixturePluginMenuSource, EXTENSION_OVERLAYS } from '../../api/mock/plugin-menu-fixture';
import { AssistantPanel } from './AssistantPanel';

const open = (path: string, datasets: FixtureDatasetSource) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);

/** A new SQL dataset, on the model step. */
async function toModelStep(datasets: FixtureDatasetSource) {
  const user = userEvent.setup();
  await open('/datasets/new', datasets);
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
        repoSource={createFixtureRepoSource()}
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
    datasets.assistantSettings = { enabled: true, provider: 'ON_PREM', endpoint: 'http://llm.internal/v1', apiKeySet: false, sendsData: false };
    const user = await toModelStep(datasets);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent('Descriptions come from the language model at llm.internal:');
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
    await user.click(screen.getByRole('button', { name: 'Save without publishing' }));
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

  it('is not offered when an administrator turned it off', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: false, provider: 'NONE', apiKeySet: false, sendsData: false };
    await toModelStep(datasets);
    await screen.findByRole('region', { name: 'Who sees which rows' });
    expect(screen.queryByRole('region', { name: 'Modeling assistant' })).not.toBeInTheDocument();
  });
});

describe('Modeling assistant setting', () => {
  async function openSettings(datasets = createFixtureDatasetSource()) {
    const user = userEvent.setup();
    await open('/admin', datasets);
    await user.click(await adminPageLink('Modeling assistant'));
    const card = (await screen.findByRole('heading', { name: 'Modeling assistant' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    return { user, datasets, card };
  }

  it('chooses Claude with a key it never shows again, and says data leaves the server', async () => {
    const { user, datasets, card } = await openSettings();
    await user.selectOptions(await within(card).findByLabelText('Language model'), 'CLAUDE');
    expect(card).toHaveTextContent("sent to Anthropic's API");
    expect(card).toHaveTextContent('Enter the API key');
    await user.type(within(card).getByLabelText('API key'), 'sk-ant-secret');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('assistant on CLAUDE'));
    expect(datasets.apiKey).toBe('sk-ant-secret');
    await waitFor(() => expect(within(card).getByLabelText('API key')).toHaveValue(''));
    expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', 'Saved; type to replace');
    expect(within(card).getByLabelText('Model')).toHaveValue('claude-opus-5-5');
  });

  it('offers OpenAI, Azure OpenAI, Google Gemini and other OpenAI-compatible endpoints (CWBA-751)', async () => {
    const { user, card } = await openSettings();
    const select = await within(card).findByLabelText('Language model');
    expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual([
      'None (rules on this server only)',
      'Claude (Anthropic API)',
      'OpenAI',
      'Azure OpenAI',
      'Google Gemini',
      'Other OpenAI-compatible endpoint',
    ]);
    // Each provider that sends data shows the same note, naming where it goes.
    for (const [p, who] of [['CLAUDE', "Anthropic's API"], ['OPENAI', "OpenAI's API"], ['AZURE_OPENAI', 'your Azure OpenAI resource'], ['GEMINI', "Google's Gemini API"], ['ON_PREM', 'the endpoint you name']]) {
      await user.selectOptions(select, p!);
      expect(card).toHaveTextContent(`Column names, types, simple statistics and up to three values the author may see are sent to ${who} for descriptions. Row security applies.`);
    }
    expect(within(select).getByRole('option', { name: 'Other OpenAI-compatible endpoint' })).toBeInTheDocument();
    expect(select).toHaveAccessibleDescription(/Mistral, Groq, OpenRouter, Ollama or vLLM/);
    expect(card).toHaveTextContent('If the endpoint is a hosted service, these facts leave your network.');
  });

  it('saves OpenAI with a key and model, and the key is not handed to the next provider', async () => {
    const { user, datasets, card } = await openSettings();
    await user.selectOptions(await within(card).findByLabelText('Language model'), 'OPENAI');
    await user.type(within(card).getByLabelText('API key'), 'sk-test-openai');
    expect(card).toHaveTextContent('Enter the model');
    await user.type(within(card).getByLabelText('Model'), 'gpt-test');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('assistant on OPENAI'));
    expect(datasets.apiKey).toBe('sk-test-openai');
    expect(datasets.assistantSettings).toMatchObject({ provider: 'OPENAI', model: 'gpt-test', apiKeySet: true, sendsData: true });
    await waitFor(() => expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', 'Saved; type to replace'));
    // Gemini doesn't show OpenAI's key as saved, and needs its own.
    await user.selectOptions(within(card).getByLabelText('Language model'), 'GEMINI');
    expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', '');
    expect(within(card).queryByRole('button', { name: 'Remove the saved key' })).not.toBeInTheDocument();
    expect(card).toHaveTextContent('Enter the API key');
  });

  it('saves Azure OpenAI with its endpoint, deployment and API version', async () => {
    const { user, datasets, card } = await openSettings();
    await user.selectOptions(await within(card).findByLabelText('Language model'), 'AZURE_OPENAI');
    expect(within(card).queryByLabelText('Model')).not.toBeInTheDocument();
    await user.type(within(card).getByLabelText('Resource endpoint'), 'https://sales.openai.azure.com');
    expect(card).toHaveTextContent('Enter the deployment name');
    await user.type(within(card).getByLabelText('Deployment'), 'sales-gpt');
    await user.type(within(card).getByLabelText('API version'), '2024-10-21');
    await user.type(within(card).getByLabelText('API key'), 'azure-test-key');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('assistant on AZURE_OPENAI'));
    expect(datasets.assistantSettings).toMatchObject({
      provider: 'AZURE_OPENAI',
      endpoint: 'https://sales.openai.azure.com',
      deployment: 'sales-gpt',
      apiVersion: '2024-10-21',
      apiKeySet: true,
      sendsData: true,
    });
  });

  it('tests the form as it stands and shows the provider\'s error', async () => {
    const { user, datasets, card } = await openSettings();
    await user.selectOptions(await within(card).findByLabelText('Language model'), 'GEMINI');
    expect(within(card).getByRole('button', { name: 'Test' })).toHaveAttribute('aria-disabled', 'true');
    await user.type(within(card).getByLabelText('API key'), 'gemini-test-key');
    await user.type(within(card).getByLabelText('Model'), 'gemini-test');
    expect(card).toHaveTextContent('The test sends one made-up column, not your data, and saves nothing.');
    datasets.assistantTestError = 'Gemini answered 400: API key not valid. Please pass a valid API key.';
    await user.click(within(card).getByRole('button', { name: 'Test' }));
    expect(await within(card).findByRole('status')).toHaveTextContent("It doesn't work: Gemini answered 400: API key not valid. Please pass a valid API key.");
    datasets.assistantTestError = undefined;
    await user.click(within(card).getByRole('button', { name: 'Test' }));
    await waitFor(() => expect(within(card).getByRole('status')).toHaveTextContent('It works: the language model answered.'));
    expect(datasets.calls.filter((c) => c === 'assistant test GEMINI')).toHaveLength(2);
    expect(datasets.assistantSettings.provider).toBe('NONE');
  });

  it('turns the assistant off', async () => {
    const { user, datasets, card } = await openSettings();
    await user.click(await within(card).findByRole('checkbox', { name: 'Offer the modeling assistant' }));
    expect(card).toHaveTextContent('its API answers 404');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.assistantSettings.enabled).toBe(false));
    expect(await screen.findByText('The modeling assistant is turned off')).toBeInTheDocument();
  });
});
