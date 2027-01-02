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

async function openSettings(setup?: (datasets: ReturnType<typeof createFixtureDatasetSource>) => void) {
  const user = userEvent.setup();
  const datasets = createFixtureDatasetSource();
  setup?.(datasets);
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(),
    createFixtureAdminSource(), datasets);
  await user.click(await adminPageLink('Connections'));
  const card = (await screen.findByRole('heading', { name: 'VFS connections' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
  return { user, datasets, card };
}

describe('VFS connections (CWBA-367, CWBA-392)', () => {
  it('creates an S3 connection limited to a folder, tests it and shares it with a role', async () => {
    const { user, datasets, card } = await openSettings();
    expect(within(card).getByText('No VFS connections yet.')).toBeInTheDocument();
    await user.click(within(card).getByRole('button', { name: 'Add a VFS connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New VFS connection' });
    await user.type(within(dialog).getByLabelText('Name'), 'Sales bucket');
    await user.type(within(dialog).getByLabelText('Access key ID'), 'AKIAEXAMPLE');
    await user.type(within(dialog).getByLabelText('Secret access key'), 'wJalrXUtn-secret');
    await user.type(within(dialog).getByLabelText('Bucket'), 'sales-data');
    await user.type(within(dialog).getByLabelText('Folder in the bucket'), 'exports');
    await user.type(within(dialog).getByLabelText('Shared with roles'), 'Business Analyst{Enter}');
    await user.click(within(dialog).getByRole('button', { name: 'Test connection' }));
    expect(await within(dialog).findByText('It works: the root folder can be listed.')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    const row = await within(card).findByRole('listitem', { name: 'Sales bucket' });
    expect(row).toHaveTextContent('sales-data/exports');
    expect(row).toHaveTextContent('Shared with Business Analyst (Read)');
    expect(datasets.calls).toContain('vfs create Sales bucket');
    expect(datasets.vfs[0]!.secretValues.secretKey).toBe('wJalrXUtn-secret');
    // The page never shows the secret again.
    expect(document.body.textContent).not.toContain('wJalrXUtn-secret');
  });

  it('grants read, write and scheduled output to each share separately (CWBA-392)', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.vfs.push({
        id: 'cc-1',
        name: 'Sales bucket',
        type: 's3',
        settings: { auth: 'keys', accessKey: 'AKIA1', region: 'us-east-1' },
        secrets: {},
        secretValues: { secretKey: 'kept-secret' },
        container: 'sales-data',
        shares: [{ kind: 'role', name: 'Business Analyst', access: ['READ'] }],
      });
    });
    await user.click(within(card).getByRole('button', { name: 'Edit Sales bucket' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    const read = within(dialog).getByRole('checkbox', { name: 'Read for Role Business Analyst' });
    expect(read).toBeChecked();
    expect(within(dialog).getByRole('checkbox', { name: 'Write for Role Business Analyst' })).not.toBeChecked();
    expect(within(dialog).getByRole('checkbox', { name: 'Scheduled output for Role Business Analyst' })).not.toBeChecked();
    // the only permission can't be unchecked: a share that grants nothing isn't saved
    await user.click(read);
    expect(read).toBeChecked();
    await user.click(within(dialog).getByRole('checkbox', { name: 'Scheduled output for Role Business Analyst' }));
    await user.click(within(dialog).getByRole('checkbox', { name: 'Write for Role Business Analyst' }));
    await user.click(read);
    expect(read).not.toBeChecked();
    // a user added in the same dialog starts with read only
    await user.type(within(dialog).getByLabelText('Shared with users'), 'user7');
    await user.click(await within(dialog).findByRole('option', { name: 'user7' }));
    expect(within(dialog).getByRole('checkbox', { name: 'Read for User user7' })).toBeChecked();
    expect(within(dialog).getByRole('checkbox', { name: 'Write for User user7' })).not.toBeChecked();
    // CWBA-753: one row per share, its three permissions in the columns under their headers.
    const table = within(dialog).getByRole('table');
    expect(within(table).getAllByRole('columnheader').map((h) => h.textContent)).toEqual(['Role or user', 'Read', 'Write', 'Scheduled output']);
    for (const who of ['Role Business Analyst', 'User user7']) {
      const row = within(table).getByRole('row', { name: new RegExp(who.split(' ').pop()!) });
      expect(within(row).getAllByRole('checkbox').map((c) => c.getAttribute('aria-label'))).toEqual(
        ['Read', 'Write', 'Scheduled output'].map((a) => `${a} for ${who}`),
      );
    }
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('vfs update cc-1'));
    expect(datasets.vfs[0]!.shares).toEqual([
      { kind: 'role', name: 'Business Analyst', access: ['WRITE', 'SCHEDULED_OUTPUT'] },
      { kind: 'user', name: 'user7', access: ['READ'] },
    ]);
    expect(await within(card).findByRole('listitem', { name: 'Sales bucket' })).toHaveTextContent('Business Analyst (Write, Scheduled output); user7 (Read)');
  });

  it('keeps a saved secret when editing without retyping it, and reports a failed test', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.vfs.push({
        id: 'cc-1',
        name: 'Sales bucket',
        type: 's3',
        settings: { auth: 'keys', accessKey: 'AKIA1', region: 'us-east-1' },
        secrets: {},
        secretValues: { secretKey: 'kept-secret' },
        container: 'sales-data',
        shares: [],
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
    await waitFor(() => expect(datasets.calls).toContain('vfs update cc-1'));
    expect(datasets.vfs[0]!.secretValues.secretKey).toBe('kept-secret');
    expect(datasets.vfs[0]!.settings.region).toBe('eu-west-1');

    await user.click(await within(card).findByRole('button', { name: 'Edit Sales bucket' }));
    const again = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    await user.type(within(again).getByLabelText('Secret access key'), 'wrong');
    await user.click(within(again).getByRole('button', { name: 'Test connection' }));
    expect(await within(again).findByText(/It doesn't work: The request signature/)).toBeInTheDocument();
  });

  it('fills an S3-compatible preset and shares with listed and typed names (CWBA-376)', async () => {
    const { user, datasets, card } = await openSettings();
    await user.click(within(card).getByRole('button', { name: 'Add a VFS connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New VFS connection' });
    await user.type(within(dialog).getByLabelText('Name'), 'R2 exports');
    await user.selectOptions(within(dialog).getByLabelText('Store'), 'Cloudflare R2');
    expect(within(dialog).getByLabelText('Endpoint (S3-compatible stores)')).toHaveValue('https://{account}.r2.cloudflarestorage.com');
    expect(within(dialog).getByLabelText('Region')).toHaveValue('auto');
    expect(dialog).toHaveTextContent('Your Cloudflare account ID');
    await user.type(within(dialog).getByLabelText('Access key ID'), 'AK');
    await user.type(within(dialog).getByLabelText('Secret access key'), 'r2-secret');
    await user.type(within(dialog).getByLabelText('Bucket'), 'exports');
    // the template's placeholder must be filled in
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent("Fill in the endpoint's placeholders");
    const endpoint = within(dialog).getByLabelText('Endpoint (S3-compatible stores)');
    await user.clear(endpoint);
    await user.type(endpoint, 'https://abc123.r2.cloudflarestorage.com');

    // a role picked from the server's list; a user searched on the server; an SSO name typed in
    await user.click(within(dialog).getByLabelText('Shared with roles'));
    await user.type(within(dialog).getByLabelText('Shared with roles'), 'analyst');
    await user.click(await within(dialog).findByRole('option', { name: 'Business Analyst' }));
    await user.type(within(dialog).getByLabelText('Shared with users'), 'user7');
    await user.click(await within(dialog).findByRole('option', { name: 'user7' }));
    await user.type(within(dialog).getByLabelText('Shared with users'), 'alice@example.com');
    await user.click(await within(dialog).findByRole('option', { name: /Add "alice@example.com"/ }));
    const users = within(dialog).getByRole('list', { name: 'Shared with users: chosen' });
    expect(users).toHaveTextContent('user7');
    expect(users).toHaveTextContent('alice@example.comnot found on this server');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(datasets.calls).toContain('vfs create R2 exports'));
    const saved = datasets.vfs.find((c) => c.name === 'R2 exports')!;
    expect(saved.settings).toMatchObject({ preset: 'r2', endpoint: 'https://abc123.r2.cloudflarestorage.com', pathStyleAccess: 'true' });
    expect(saved.shares).toEqual([
      { kind: 'role', name: 'Business Analyst', access: ['READ'] },
      { kind: 'user', name: 'user7', access: ['READ'] },
      { kind: 'user', name: 'alice@example.com', access: ['READ'] },
    ]);
    // the server keeps the unknown name and says so
    expect(await screen.findByText(/The user "alice@example.com" isn't known on this server/)).toBeInTheDocument();
  });

  it('the "Usable by workers" switch is on by default and keeps a connection on the server when off (CWBA-741)', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.vfs.push({
        id: 'cc-1',
        name: 'Sales bucket',
        type: 's3',
        settings: { auth: 'keys', accessKey: 'AKIA1', region: 'us-east-1' },
        secrets: {},
        secretValues: { secretKey: 'kept-secret' },
        container: 'sales-data',
        shares: [],
      });
    });
    const sent: Array<Record<string, string | null> | undefined> = [];
    const update = datasets.updateVfsConnection.bind(datasets);
    datasets.updateVfsConnection = (id, change) => {
      sent.push(change.settings);
      return update(id, change);
    };
    await user.click(within(card).getByRole('button', { name: 'Edit Sales bucket' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    const toggle = within(dialog).getByRole('switch', { name: /Usable by workers/ });
    expect(toggle).toBeChecked();
    await user.click(toggle);
    expect(toggle).not.toBeChecked();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('vfs update cc-1'));
    expect(sent[0]).toMatchObject({ HELIX_USABLE_BY_WORKERS: 'N' });

    await user.click(await within(card).findByRole('button', { name: 'Edit Sales bucket' }));
    const again = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    expect(within(again).getByRole('switch', { name: /Usable by workers/ })).not.toBeChecked();
  });

  it('warns that the IAM method reads as the server itself', async () => {
    const { user, card } = await openSettings();
    await user.click(within(card).getByRole('button', { name: 'Add a VFS connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New VFS connection' });
    await user.selectOptions(within(dialog).getByLabelText('Sign in with'), 'iam');
    expect(dialog).toHaveTextContent("Uses this server's own AWS identity");
  });

  it('lists the datasets that use a connection before deleting it', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.vfs.push({ id: 'cc-1', name: 'Sales bucket', type: 's3', settings: { auth: 'iam' }, secrets: {}, secretValues: {}, container: 'b', shares: [] });
      d.vfsUsage.set('Sales bucket', ['Monthly orders (suzy)']);
    });
    await user.click(await within(card).findByRole('button', { name: 'Delete Sales bucket' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete Sales bucket?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await within(dialog).findByRole('list', { name: 'Datasets that use it' })).toHaveTextContent('Monthly orders (suzy)');
    expect(datasets.vfs).toHaveLength(1);
    await user.click(within(dialog).getByRole('button', { name: 'Delete anyway' }));
    await waitFor(() => expect(datasets.calls).toContain('vfs delete Sales bucket confirmed'));
    expect(await within(card).findByText('No VFS connections yet.')).toBeInTheDocument();
  });

  it('clearing "Folder in the bucket" sends an empty folder, so the server removes it instead of keeping it (review of #114)', async () => {
    const { user, datasets, card } = await openSettings((d) => {
      d.vfs.push({
        id: 'cc-1',
        name: 'Sales bucket',
        type: 's3',
        settings: { auth: 'keys', accessKey: 'AKIA1', region: 'us-east-1' },
        secrets: {},
        secretValues: { secretKey: 'kept-secret' },
        container: 'sales-data',
        prefix: 'exports',
        shares: [{ kind: 'role', name: 'Business Analyst', access: ['READ'] }],
      });
    });
    const sent: unknown[] = [];
    const update = datasets.updateVfsConnection.bind(datasets);
    datasets.updateVfsConnection = (id, change) => {
      sent.push(change.prefix);
      return update(id, change);
    };
    await user.click(within(card).getByRole('button', { name: 'Edit Sales bucket' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit Sales bucket' });
    expect(within(dialog).getByLabelText('Folder in the bucket')).toHaveValue('exports');
    await user.clear(within(dialog).getByLabelText('Folder in the bucket'));
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('vfs update cc-1'));
    expect(sent).toEqual(['']);                       // not null: the server reads null as "keep what is saved"
    expect(datasets.vfs[0]!.prefix).toBeUndefined();
    expect(await within(card).findByRole('listitem', { name: 'Sales bucket' })).not.toHaveTextContent('exports');
  });

  it('a problem with a secret is shown next to that field, once (review of #114)', async () => {
    const { user, card } = await openSettings();
    await user.click(within(card).getByRole('button', { name: 'Add a VFS connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New VFS connection' });
    await user.type(within(dialog).getByLabelText('Name'), 'Sales bucket');
    await user.type(within(dialog).getByLabelText('Access key ID'), 'AKIAEXAMPLE');
    await user.type(within(dialog).getByLabelText('Bucket'), 'sales-data');
    // no secret key: the server answers 422 for secrets.secretKey
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    const field = within(dialog).getByLabelText('Secret access key');
    await waitFor(() => expect(field).toHaveAttribute('aria-invalid', 'true'));
    const message = document.getElementById(field.getAttribute('aria-describedby') ?? 'none');
    expect(message).not.toBeNull();
    expect(message).toHaveTextContent('secrets.secretKey is required');
    expect(field.parentElement).toContainElement(message as HTMLElement);       // next to the field
    expect(within(dialog).getAllByRole('alert')).toHaveLength(1);                // and not repeated below the form

    // typing in the field and saving again clears it
    await user.type(field, 'wJalrXUtn-secret');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'New VFS connection' })).not.toBeInTheDocument());
  });

  it('a problem with something other than a secret is still shown below the form', async () => {
    const { user, card } = await openSettings();
    await user.click(within(card).getByRole('button', { name: 'Add a VFS connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New VFS connection' });
    await user.type(within(dialog).getByLabelText('Name'), 'Sales bucket');
    await user.type(within(dialog).getByLabelText('Access key ID'), 'AKIAEXAMPLE');
    await user.type(within(dialog).getByLabelText('Secret access key'), 'wJalrXUtn-secret');
    // no bucket
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent('container is required');
    expect(within(dialog).getByLabelText('Secret access key')).not.toHaveAttribute('aria-invalid');
  });

  it('creates an SMB connection to a share, with the Samba settings the share needs (CWBA-1046)', async () => {
    const { user, datasets, card } = await openSettings();
    await user.click(within(card).getByRole('button', { name: 'Add a VFS connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'New VFS connection' });
    expect(within(dialog).queryByText(/follow symlinks = no/)).not.toBeInTheDocument();
    await user.selectOptions(within(dialog).getByLabelText('Type'), 'smb');

    // the help text names both share settings and says why
    const note = within(dialog).getByRole('note');
    expect(note).toHaveTextContent('follow symlinks = no');
    expect(note).toHaveTextContent('wide links = no');
    expect(note).toHaveTextContent('a link in the share can lead outside this connection\'s folder');
    expect(note).toHaveTextContent('Windows shares need no setting');

    await user.type(within(dialog).getByLabelText('Name'), 'Finance share');
    await user.type(within(dialog).getByLabelText('User name'), 'svc-reports');
    await user.type(within(dialog).getByLabelText('Domain'), 'SALES');
    await user.type(within(dialog).getByLabelText('Password'), 'example-smb-password');
    const encryption = within(dialog).getByLabelText('Encryption');
    expect(within(encryption).getByRole('option', { name: 'When the server offers it' })).toHaveValue('when available');
    await user.selectOptions(encryption, 'required');
    expect(within(dialog).getByText('The account name alone, without DOMAIN\\ or @domain.')).toBeInTheDocument();

    // a share is an address, not a bucket name
    const share = within(dialog).getByLabelText('Share');
    await user.type(share, 'reports');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(share).toHaveAttribute('aria-invalid', 'true'));
    await user.clear(share);
    await user.type(share, '//files.example.com/reports');
    await user.type(within(dialog).getByLabelText('Folder in the share'), 'finance/monthly');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    const row = await within(card).findByRole('listitem', { name: 'Finance share' });
    expect(row).toHaveTextContent('SMB (Windows and Samba shares)');
    const saved = datasets.vfs.find((c) => c.name === 'Finance share')!;
    expect(saved).toMatchObject({ type: 'smb', container: '//files.example.com/reports', prefix: 'finance/monthly' });
    expect(saved.settings).toMatchObject({ username: 'svc-reports', domain: 'SALES', encryption: 'required' });
    expect(saved.secretValues.password).toBe('example-smb-password');
    expect(document.body.textContent).not.toContain('example-smb-password');
  });
});
