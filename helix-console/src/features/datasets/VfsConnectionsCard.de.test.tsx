/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { applyLanguage } from '../../i18n';

vi.mock('../../i18n/server', () => ({ saveServerLocale: async () => {}, fetchServerLocale: async () => null }));

describe('VFS connections in German (CWBA-392)', () => {
  afterEach(() => applyLanguage('en'));

  it('is called VFS-Verbindungen, with the three permissions in German', async () => {
    applyLanguage('de_DE');
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.vfs.push({
      id: 'cc-1',
      name: 'Sales bucket',
      type: 's3',
      settings: { auth: 'keys', accessKey: 'AKIA1', region: 'us-east-1' },
      secrets: {},
      secretValues: { secretKey: 'kept-secret' },
      container: 'sales-data',
      shares: [{ kind: 'role', name: 'Business Analyst', access: ['READ', 'SCHEDULED_OUTPUT'] }],
    });
    const types = await datasets.vfsConnectionTypes();
    types.find((x) => x.key === 's3')?.presets?.push({ key: 'ceph', label: 'Ceph', endpoint: 'http://{host}:8080', region: '', pathStyle: true, hint: "The gateway's address" });
    datasets.vfsConnectionTypes = async () => types;
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(),
      createFixtureAdminSource(), datasets);
    await user.click(await adminPageLink('Verbindungen', 'Verwaltungsseiten'));
    const card = (await screen.findByRole('heading', { name: 'VFS-Verbindungen' }, { timeout: 5000 })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    expect(await within(card).findByRole('listitem', { name: 'Sales bucket' })).toHaveTextContent('Business Analyst (Lesen, Geplante Ausgabe)');
    await user.click(within(card).getByRole('button', { name: /Sales bucket bearbeiten/ }));
    const dialog = await screen.findByRole('dialog', { name: /Sales bucket bearbeiten/ });
    expect(within(dialog).getByRole('checkbox', { name: 'Lesen für Rolle Business Analyst' })).toBeChecked();
    expect(within(dialog).getByRole('checkbox', { name: 'Schreiben für Rolle Business Analyst' })).not.toBeChecked();
    expect(within(dialog).getByRole('checkbox', { name: 'Geplante Ausgabe für Rolle Business Analyst' })).toBeChecked();
    expect(document.body.textContent).not.toContain('Cloud-Verbindung');

    // what a preset needs is said in German too; a preset the console doesn't know shows the server's own hint
    const store = within(dialog).getByLabelText(/^Speicher/);
    await user.selectOptions(store, 'minio');
    expect(dialog).toHaveTextContent('Füllen Sie die Platzhalter des Endpunkts aus: die Adresse des MinIO-Servers.');
    expect(dialog).not.toHaveTextContent("The MinIO server's address");
    await user.selectOptions(store, 'ceph');
    expect(dialog).toHaveTextContent("Füllen Sie die Platzhalter des Endpunkts aus: The gateway's address.");
  });
});
