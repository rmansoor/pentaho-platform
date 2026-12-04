import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';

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
  it('suggests on demand; accepted suggestions change the dataset, dismissed ones go', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.assistantSettings = { enabled: true, provider: 'ON_PREM', endpoint: 'http://llm.internal/v1', apiKeySet: false, sendsData: false };
    const user = await toModelStep(datasets);
    const panel = await screen.findByRole('region', { name: 'Modeling assistant' });
    expect(panel).toHaveTextContent("your organization's own language model");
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
    await user.click(await screen.findByRole('tab', { name: 'Settings' }));
    const card = (await screen.findByRole('heading', { name: 'Modeling assistant' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    return { user, datasets, card };
  }

  it('chooses Claude with a key it never shows again, and says data leaves the server', async () => {
    const { user, datasets, card } = await openSettings();
    await user.selectOptions(await within(card).findByLabelText('Language model'), 'CLAUDE');
    expect(card).toHaveTextContent("sent to Anthropic's API");
    expect(card).toHaveTextContent('Claude needs an API key');
    await user.type(within(card).getByLabelText('API key'), 'sk-ant-secret');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('assistant on CLAUDE'));
    expect(datasets.apiKey).toBe('sk-ant-secret');
    await waitFor(() => expect(within(card).getByLabelText('API key')).toHaveValue(''));
    expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', 'Saved; type to replace');
    expect(within(card).getByLabelText('Model')).toHaveValue('claude-opus-5-5');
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
