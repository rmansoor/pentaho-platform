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

/** CWBA-969: Administration, AI providers: one provider and model for every assistant. Every key here is made up. */
const open = (path: string, datasets: FixtureDatasetSource) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);

async function openPage(datasets = createFixtureDatasetSource(), path = '/admin') {
  const user = userEvent.setup();
  await open(path, datasets);
  if (path === '/admin') await user.click(await adminPageLink('AI providers'));
  const card = (await screen.findByRole('heading', { name: 'AI provider' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
  return { user, datasets, card };
}

describe('AI providers page (CWBA-969)', () => {
  it('offers the six providers, each with its own fields', async () => {
    const { user, card } = await openPage();
    const select = await within(card).findByLabelText('Provider');
    expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual([
      'None (no assistant uses an AI provider)',
      'Claude (Anthropic API)',
      'OpenAI',
      'Azure OpenAI',
      'Google Gemini',
      'AWS Bedrock',
      'Other OpenAI-compatible endpoint',
    ]);
    expect(card).toHaveTextContent('No assistant calls an AI provider');

    await user.selectOptions(select, 'claude');
    expect(within(card).getByLabelText('Model')).toHaveValue('claude-opus-5-5');
    expect(within(card).getByLabelText('API key')).toHaveAttribute('type', 'password');
    expect(card).toHaveTextContent("is sent to Anthropic's API");

    await user.selectOptions(select, 'azure-openai');
    expect(within(card).queryByLabelText('Model')).not.toBeInTheDocument();
    for (const f of ['Resource endpoint', 'Deployment', 'API version', 'API key']) expect(within(card).getByLabelText(f)).toBeInTheDocument();

    await user.selectOptions(select, 'bedrock');
    for (const f of ['Model or inference profile ID', 'Region', 'Access key ID', 'Secret access key', 'Session token (optional)']) {
      expect(within(card).getByLabelText(f)).toBeInTheDocument();
    }
    expect(within(card).queryByLabelText('API key')).not.toBeInTheDocument();
    expect(select).toHaveAccessibleDescription(/Bedrock Converse API/);

    await user.selectOptions(select, 'openai-compatible');
    expect(within(card).getByLabelText('Endpoint')).toBeInTheDocument();
    expect(within(card).getByLabelText('API key (optional)')).toBeInTheDocument();
    expect(select).toHaveAccessibleDescription(/Mistral, Groq, OpenRouter, Ollama or vLLM/);
    expect(card).toHaveTextContent('If the endpoint is a hosted service, this leaves your network.');
  });

  it('saves Bedrock with write-only secrets the page never shows again', async () => {
    const { user, datasets, card } = await openPage();
    await user.selectOptions(await within(card).findByLabelText('Provider'), 'bedrock');
    await user.type(within(card).getByLabelText('Model or inference profile ID'), 'us.anthropic.claude-test');
    await user.type(within(card).getByLabelText('Region'), 'us-east-1');
    expect(card).toHaveTextContent('Enter the access key ID');
    expect(within(card).getByRole('button', { name: 'Save' })).toHaveAttribute('aria-disabled', 'true');
    await user.type(within(card).getByLabelText('Access key ID'), 'AKIAEXAMPLEEXAMPLE12');
    await user.type(within(card).getByLabelText('Secret access key'), 'test-secret-access-key');
    await user.type(within(card).getByLabelText('Session token (optional)'), 'test-session-token');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('ai save bedrock'));
    expect(datasets.ai).toMatchObject({ provider: 'bedrock', region: 'us-east-1', apiKey: 'test-secret-access-key', sessionToken: 'test-session-token' });
    await waitFor(() => expect(within(card).getByLabelText('Secret access key')).toHaveValue(''));
    expect(within(card).getByLabelText('Secret access key')).toHaveAttribute('placeholder', 'Saved; type to replace');
    expect(within(card).getByLabelText('Session token (optional)')).toHaveAttribute('placeholder', 'Saved; type to replace');
    expect(card.textContent).not.toContain('test-secret-access-key');
    // Datasets' assistant now names the shared provider.
    expect(datasets.assistantSettings).toMatchObject({ provider: 'BEDROCK', model: 'us.anthropic.claude-test', apiKeySet: true, sendsData: true });

    // Saved again without retyping: the secrets stay; the token alone can go.
    await user.click(within(card).getByRole('button', { name: 'Remove the saved session token' }));
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.ai.sessionToken).toBe(''));
    expect(datasets.ai.apiKey).toBe('test-secret-access-key');
  });

  it('does not hand a saved key to another provider', async () => {
    const { user, datasets, card } = await openPage();
    const select = await within(card).findByLabelText('Provider');
    await user.selectOptions(select, 'openai');
    await user.type(within(card).getByLabelText('Model'), 'gpt-test');
    await user.type(within(card).getByLabelText('API key'), 'test-openai-key');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.ai.apiKey).toBe('test-openai-key'));
    await waitFor(() => expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', 'Saved; type to replace'));
    await user.selectOptions(select, 'gemini');
    expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', '');
    expect(within(card).queryByRole('button', { name: 'Remove the saved key' })).not.toBeInTheDocument();
    expect(card).toHaveTextContent('Enter the model');
    // Back to OpenAI: its saved key and model come back.
    await user.selectOptions(select, 'openai');
    expect(within(card).getByLabelText('Model')).toHaveValue('gpt-test');
    expect(within(card).getByLabelText('API key')).toHaveAttribute('placeholder', 'Saved; type to replace');
  });

  it('tests the form as it stands, saves nothing and shows the provider\'s words', async () => {
    const { user, datasets, card } = await openPage();
    await user.selectOptions(await within(card).findByLabelText('Provider'), 'gemini');
    expect(within(card).getByRole('button', { name: 'Test' })).toHaveAttribute('aria-disabled', 'true');
    await user.type(within(card).getByLabelText('Model'), 'gemini-test');
    await user.type(within(card).getByLabelText('API key'), 'test-gemini-key');
    expect(card).toHaveTextContent('The test sends one short message, none of your data, and saves nothing.');
    datasets.aiTestError = 'Gemini answered 400: API key not valid.';
    await user.click(within(card).getByRole('button', { name: 'Test' }));
    expect(await within(card).findByRole('status')).toHaveTextContent("It doesn't work: Gemini answered 400: API key not valid.");
    datasets.aiTestError = undefined;
    await user.click(within(card).getByRole('button', { name: 'Test' }));
    await waitFor(() => expect(within(card).getByRole('status')).toHaveTextContent('It works: the provider answered.'));
    expect(datasets.calls.filter((c) => c === 'ai test gemini')).toHaveLength(2);
    expect(datasets.ai.provider).toBeNull();
  });

  it('opens from the old Modeling assistant address, and turns Datasets\' assistant off', async () => {
    const { user, datasets } = await openPage(createFixtureDatasetSource(), '/admin?tab=assistant');
    const own = (await screen.findByRole('heading', { name: 'Modeling assistant' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    expect(own).toHaveTextContent('Until an AI provider is set up under AI providers');
    await user.click(within(own).getByRole('checkbox', { name: 'Offer the modeling assistant' }));
    expect(own).toHaveTextContent('its API answers 404');
    await user.click(within(own).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.assistantSettings.enabled).toBe(false));
    expect(datasets.calls).toContain('assistant off');
    expect(datasets.ai.provider).toBeNull();
  });

  it('is found by Find a setting, by the provider card or the Datasets one', async () => {
    const user = userEvent.setup();
    await open('/admin', createFixtureDatasetSource());
    const nav = await screen.findByRole('navigation', { name: 'Administration pages' });
    const box = within(nav).getByRole('combobox', { name: 'Find a setting' });
    await user.type(box, 'AI provider');
    expect(within(within(nav).getByRole('listbox', { name: 'Settings found' })).getAllByRole('option')[0]).toHaveTextContent('AI providers');
    await user.clear(box);
    await user.type(box, 'modeling');
    expect(within(nav).getByRole('listbox', { name: 'Settings found' })).toHaveTextContent('Modeling assistantData & pipelines › AI providers');
  });

  it('shows an error, and no form, when the caller isn\'t an administrator', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.aiAdmin = false;
    const user = userEvent.setup();
    await open('/admin', datasets);
    await user.click(await adminPageLink('AI providers'));
    const card = (await screen.findByRole('heading', { name: 'AI provider' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    await waitFor(() => expect(within(card).queryByLabelText('Provider')).not.toBeInTheDocument());
    expect(await within(card).findByText(/Only administrators may see the AI provider setting/)).toBeInTheDocument();
  });
});
