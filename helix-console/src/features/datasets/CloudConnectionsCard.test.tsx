import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';

async function openSettings(setup?: (datasets: ReturnType<typeof createFixtureDatasetSource>) => void) {
  const user = userEvent.setup();
  const datasets = createFixtureDatasetSource();
  setup?.(datasets);
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(),
    createFixtureAdminSource(), datasets);
  await user.click(await screen.findByRole('tab', { name: 'Settings' }));
  const card = (await screen.findByRole('heading', { name: 'Cloud connections' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
  return { user, datasets, card };
}

describe('Cloud connections (CWBA-367)', () => {
  it('creates an S3 connection limited to a folder, tests it and shares it with a role', async () => {
    const { user, datasets, card } = await openSettings();
    expect(within(card).getByText('No cloud connections yet.')).toBeInTheDocument();
    await user.click(within(card).getByRole('button', { name: 'Add a cloud connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New cloud connection' });
    await user.type(within(dialog).getByLabelText('Name'), 'Sales bucket');
    await user.type(within(dialog).getByLabelText('Access key ID'), 'AKIAEXAMPLE');
    await user.type(within(dialog).getByLabelText('Secret access key'), 'wJalrXUtn-secret');
    await user.type(within(dialog).getByLabelText('Bucket'), 'sales-data');
    await user.type(within(dialog).getByLabelText('Folder in the bucket'), 'exports');
    await user.type(within(dialog).getByLabelText('Shared with roles'), 'Business Analyst');
    await user.click(within(dialog).getByRole('button', { name: 'Test connection' }));
    expect(await within(dialog).findByText('It works: the root folder can be listed.')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    const row = await within(card).findByRole('listitem', { name: 'Sales bucket' });
    expect(row).toHaveTextContent('sales-data/exports');
    expect(row).toHaveTextContent('Shared with Business Analyst');
    expect(datasets.calls).toContain('cloud create Sales bucket');
    expect(datasets.cloud[0]!.secretValues.secretKey).toBe('wJalrXUtn-secret');
    // The page never shows the secret again.
    expect(document.body.textContent).not.toContain('wJalrXUtn-secret');
  });

  it('keeps a saved secret when editing without retyping it, and reports a failed test', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.cloud.push({
        id: 'cc-1',
        name: 'Sales bucket',
        type: 's3',
        settings: { auth: 'keys', accessKey: 'AKIA1', region: 'us-east-1' },
        secrets: {},
        secretValues: { secretKey: 'kept-secret' },
        bucket: 'sales-data',
        roles: [],
        users: [],
      });
    });
    expect(within(card).getByText('Administrators only')).toBeInTheDocument();
    await user.click(within(card).getByRole('button', { name: 'Edit Sales bucket' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    const secret = within(dialog).getByLabelText('Secret access key');
    expect(secret).toHaveValue('');
    expect(secret).toHaveAttribute('placeholder', 'Saved; type to replace');
    await user.clear(within(dialog).getByLabelText('Region'));
    await user.type(within(dialog).getByLabelText('Region'), 'eu-west-1');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('cloud update cc-1'));
    expect(datasets.cloud[0]!.secretValues.secretKey).toBe('kept-secret');
    expect(datasets.cloud[0]!.settings.region).toBe('eu-west-1');

    await user.click(await within(card).findByRole('button', { name: 'Edit Sales bucket' }));
    const again = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    await user.type(within(again).getByLabelText('Secret access key'), 'wrong');
    await user.click(within(again).getByRole('button', { name: 'Test connection' }));
    expect(await within(again).findByText(/It doesn't work: The request signature/)).toBeInTheDocument();
  });

  it('lists the datasets that use a connection before deleting it', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.cloud.push({ id: 'cc-1', name: 'Sales bucket', type: 's3', settings: { auth: 'iam' }, secrets: {}, secretValues: {}, bucket: 'b', roles: [], users: [] });
      d.cloudUsage.set('Sales bucket', ['Monthly orders (suzy)']);
    });
    await user.click(await within(card).findByRole('button', { name: 'Delete Sales bucket' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete Sales bucket?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await within(dialog).findByRole('list', { name: 'Datasets that use it' })).toHaveTextContent('Monthly orders (suzy)');
    expect(datasets.cloud).toHaveLength(1);
    await user.click(within(dialog).getByRole('button', { name: 'Delete anyway' }));
    await waitFor(() => expect(datasets.calls).toContain('cloud delete Sales bucket confirmed'));
    expect(await within(card).findByText('No cloud connections yet.')).toBeInTheDocument();
  });
});
