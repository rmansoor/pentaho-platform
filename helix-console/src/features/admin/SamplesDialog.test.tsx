/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { businessName } from './SamplesDialog';
import { createFixtureAdminSource, SAMPLE_INSTALLED_PLUGINS } from '../../api/mock/admin-fixture';
import { httpPluginActions, type InstalledPlugins, type SamplesState } from '../../api/plugin-manager';
import * as http from '../../api/http';
import { applyLanguage } from '../../i18n';

afterEach(async () => {
  vi.restoreAllMocks();
  await applyLanguage('en');
});

const RETAIL: SamplesState = {
  id: 'samples-retail',
  version: '1.0.0',
  lastStart: '2026-12-29T16:08:00Z',
  lastChange: { at: '2026-12-29T16:08:00Z', imported: 12, adopted: 0, kept: 1, replaced: 0, removed: 0 },
  stopped: false,
  failedStarts: 0,
  lastFailure: null,
  groups: [
    { id: 'shared', state: 'imported', waitingFor: [] },
    { id: 'reports', state: 'imported', waitingFor: [] },
    { id: 'pipelines', state: 'waiting', waitingFor: ['ktr'] },
  ],
  datasets: { waitingFor: null },
  kept: [
    { piece: 'file:/public/Retail/Reports/Stock.prpt', kind: 'file', group: 'reports', why: 'edited' },
    { piece: 'file:/public/Retail/Reports/Margins.prpt', kind: 'file', group: 'reports', why: 'kept user version' },
  ],
  missing: [
    { piece: 'role:Regional Analyst', kind: 'role', group: 'roles', restorable: true },
    { piece: 'connection:Retail', kind: 'connection', group: 'shared', restorable: true },
    { piece: 'file:/public/Retail/Reports/Sales.prpt', kind: 'file', group: 'reports', restorable: true },
    { piece: 'file:/public/Retail/Pipelines/Monthly.ktr', kind: 'file', group: 'pipelines', restorable: false, notNow: 'ktr' },
  ],
  restore: null,
  canClear: true,
  recordState: 'ok',
};

/** The fixture's plugins with a samples package, and another plugin that isn't one. */
function withSamples(samples: Partial<InstalledPlugins['plugins'][number]> = {}): InstalledPlugins {
  const plugins = structuredClone(SAMPLE_INSTALLED_PLUGINS);
  plugins.plugins.push({ id: 'samples-retail', name: 'Samples: Retail', version: '1.0.0', vendor: 'Helix', kind: 'server', builtIn: false, status: 'running', samples: true, ...samples });
  return plugins;
}

async function open(admin = createFixtureAdminSource({ plugins: withSamples(), samplesStates: { 'samples-retail': structuredClone(RETAIL) } }), tab = 'Installed plugins', list?: string) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink(tab, list));
  return { user, admin };
}

async function openSamples(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'More actions for Samples: Retail' }));
  await user.click(await screen.findByRole('menuitem', { name: 'Samples…' }));
  return screen.findByRole('dialog', { name: 'Samples of Retail' });
}

describe('Samples dialog (CWBA-1127)', () => {
  it('is offered for a samples package only, and not while it is turned off', async () => {
    const { user } = await open();
    await user.click(await screen.findByRole('button', { name: 'More actions for Studio Reporting' }));
    expect(screen.queryByRole('menuitem', { name: 'Samples…' })).not.toBeInTheDocument();
    await user.keyboard('{Escape}');
    await openSamples(user);
  });

  it('a turned-off samples package has no Samples item', async () => {
    const { user } = await open(createFixtureAdminSource({ plugins: withSamples({ status: 'disabled' }), samplesStates: { 'samples-retail': RETAIL } }));
    await user.click(await screen.findByRole('button', { name: 'More actions for Samples: Retail' }));
    expect(screen.queryByRole('menuitem', { name: 'Samples…' })).not.toBeInTheDocument();
  });

  it('shows the groups, what is kept and why, and what is missing', async () => {
    const { user } = await open();
    const dialog = await openSamples(user);
    expect(await within(dialog).findByText(/Last change .*: 12 imported, 0 adopted, 1 kept, 0 replaced, 0 removed\./)).toBeInTheDocument();
    expect(dialog).toHaveTextContent('pipelines waiting for ktr');
    expect(dialog).toHaveTextContent('2 pieces kept');
    expect(dialog).toHaveTextContent('File: /public/Retail/Reports/Stock.prpt (edited)');
    expect(dialog).toHaveTextContent("File: /public/Retail/Reports/Margins.prpt (someone's own version: kept)");
    expect(dialog).toHaveTextContent('4 pieces missing');
    expect(dialog).toHaveTextContent('Role: Regional Analyst');
    expect(dialog).toHaveTextContent('/public/Retail/Pipelines/Monthly.ktr (comes back with Restore samples once ktr is served)');
  });

  it('asks before restoring, listing what comes back by kind, roles and connections first', async () => {
    const { user, admin } = await open();
    const dialog = await openSamples(user);
    await user.click(await within(dialog).findByRole('button', { name: 'Restore samples…' }));
    const confirm = await screen.findByRole('dialog', { name: 'Restore the samples of Retail?' });
    const headings = within(confirm).getAllByRole('heading', { level: 3 }).map((h) => h.textContent);
    expect(headings).toEqual(['Role', 'Connection', 'File']);
    expect(confirm).toHaveTextContent('/public/Retail/Reports/Sales.prpt');
    expect(confirm).not.toHaveTextContent('Monthly.ktr');
    expect(confirm).toHaveTextContent('it comes back as a second copy');
    expect(confirm).toHaveTextContent("A role comes back with the package's permissions and no members.");
    expect(confirm).toHaveTextContent('1 missing piece waits for an engine or data-access');
    expect(admin.pluginActions.calls).toEqual(['samples samples-retail']);
    await user.click(within(confirm).getByRole('button', { name: 'Restore at the next start' }));
    expect(await screen.findByText('The missing samples of Retail come back at the next start.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['samples samples-retail', 'restore-samples samples-retail']);
    const after = await screen.findByRole('dialog', { name: 'Samples of Retail' });
    expect(after).toHaveTextContent('Restore samples asked for by admin');
    expect(within(after).getByRole('button', { name: 'Restore samples…' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('cancels a pending restore', async () => {
    const { user, admin } = await open(
      createFixtureAdminSource({ plugins: withSamples(), samplesStates: { 'samples-retail': { ...RETAIL, restore: { requestedAt: '2026-12-29T17:00:00Z', by: 'suzy' } } } }),
    );
    const dialog = await openSamples(user);
    expect(await within(dialog).findByText(/Restore samples asked for by suzy/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel restore' }));
    expect(await screen.findByText('Restore samples for Retail cancelled.')).toBeInTheDocument();
    expect(admin.pluginActions.calls.at(-1)).toBe('cancel-restore-samples samples-retail');
    expect(within(dialog).queryByText(/asked for by/)).not.toBeInTheDocument();
  });

  it('a stopped package says why, and Restore samples tries it again even with nothing missing', async () => {
    const { user } = await open(
      createFixtureAdminSource({
        plugins: withSamples(),
        samplesStates: { 'samples-retail': { ...RETAIL, missing: [], stopped: true, failedStarts: 3, lastFailure: 'reports: the import failed' } },
      }),
    );
    const dialog = await openSamples(user);
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('The samples stopped after 3 failed starts: reports: the import failed.');
    await user.click(within(dialog).getByRole('button', { name: 'Restore samples…' }));
    const confirm = await screen.findByRole('dialog', { name: 'Restore the samples of Retail?' });
    expect(confirm).toHaveTextContent('Nothing is missing.');
    expect(confirm).toHaveTextContent('The package is also tried again after its failed starts.');
  });

  it('nothing missing and not stopped: Restore samples is not offered', async () => {
    const { user } = await open(createFixtureAdminSource({ plugins: withSamples(), samplesStates: { 'samples-retail': { ...RETAIL, missing: [] } } }));
    const dialog = await openSamples(user);
    expect(await within(dialog).findByText('Nothing missing')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Restore samples…' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('reads German', async () => {
    await applyLanguage('de_DE');
    const { user } = await open(undefined, 'Installierte Plugins', 'Verwaltungsseiten');
    await user.click(await screen.findByRole('button', { name: 'Weitere Aktionen für Samples: Retail' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Beispiele…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Beispiele von Retail' });
    expect(await within(dialog).findByText('4 Teile fehlen')).toBeInTheDocument();
  });
});

describe('httpPluginActions samples', () => {
  it('reads the state and asks for and cancels a restore at the package’s address', async () => {
    const get = vi.spyOn(http, 'getJson').mockResolvedValue(RETAIL);
    const send = vi.spyOn(http, 'send').mockImplementation(async () => new Response(JSON.stringify(RETAIL), { status: 200 }));
    expect((await httpPluginActions.samplesState('samples-retail')).missing).toHaveLength(4);
    expect(get.mock.calls[0]![0]).toBe('/plugin-manager/v1/plugins/samples-retail/samples');
    await httpPluginActions.restoreSamples('samples-retail');
    await httpPluginActions.cancelRestoreSamples('samples-retail');
    await httpPluginActions.clearSamplesRecord('samples-retail');
    expect(send.mock.calls.map((c) => `${c[0]} ${c[1]}`)).toEqual([
      'POST /plugin-manager/v1/plugins/samples-retail/samples/restore',
      'DELETE /plugin-manager/v1/plugins/samples-retail/samples/restore',
      'DELETE /plugin-manager/v1/plugins/samples-retail/samples/record',
    ]);
  });
});

describe('Clear record (CWBA-1193)', () => {
  it('is offered to administrators only, and only when there is a record', async () => {
    const { user } = await open(createFixtureAdminSource({ plugins: withSamples(), samplesStates: { 'samples-retail': { ...RETAIL, canClear: false } } }));
    const dialog = await openSamples(user);
    await within(dialog).findByText(/Last change/);
    expect(within(dialog).queryByRole('button', { name: 'Clear record…' })).not.toBeInTheDocument();
  });

  it('is not offered when nothing was imported yet', async () => {
    const { user } = await open(createFixtureAdminSource({ plugins: withSamples(), samplesStates: { 'samples-retail': { ...RETAIL, recordState: 'none', lastStart: null, lastChange: null, missing: [], kept: [] } } }));
    const dialog = await openSamples(user);
    await within(dialog).findByText(/No samples imported yet/);
    expect(within(dialog).queryByRole('button', { name: 'Clear record…' })).not.toBeInTheDocument();
  });

  it('asks first, says what the next start does and that datasets and pipelines stay the package’s, then clears', async () => {
    const { user, admin } = await open();
    const dialog = await openSamples(user);
    await user.click(await within(dialog).findByRole('button', { name: 'Clear record…' }));
    const confirm = await screen.findByRole('dialog', { name: 'Clear the record of Retail?' });
    expect(confirm).toHaveTextContent('Use Restore samples first');
    expect(confirm).toHaveTextContent('A sample you deleted comes back.');
    expect(confirm).toHaveTextContent('A sample you changed is kept as yours; nothing is overwritten.');
    expect(confirm).toHaveTextContent("The package's datasets and pipelines stay the package's");
    expect(confirm).not.toHaveTextContent("can't be read, so none of it can be kept");
    expect(admin.pluginActions.calls).toEqual(['samples samples-retail']);
    await user.click(within(confirm).getByRole('button', { name: 'Back' }));
    expect(admin.pluginActions.calls).toEqual(['samples samples-retail']);
    await user.click(within(await screen.findByRole('dialog', { name: 'Samples of Retail' })).getByRole('button', { name: 'Clear record…' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Clear the record of Retail?' })).getByRole('button', { name: 'Clear the record' }));
    expect(await screen.findByText('The record of Retail is cleared. Its samples are imported again at the next start.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['samples samples-retail', 'clear-samples-record samples-retail']);
    const after = await screen.findByRole('dialog', { name: 'Samples of Retail' });
    await within(after).findByText(/No samples imported yet/);
    expect(within(after).queryByRole('button', { name: 'Clear record…' })).not.toBeInTheDocument();
  });

  it('for a record that can’t be read says so, says nothing of it can be kept, and Restore samples is off', async () => {
    const { user } = await open(
      createFixtureAdminSource({
        plugins: withSamples(),
        samplesStates: { 'samples-retail': { ...RETAIL, recordState: 'unreadable', lastStart: null, lastChange: null, missing: [], kept: [] } },
      }),
    );
    const dialog = await openSamples(user);
    expect(await within(dialog).findByRole('alert')).toHaveTextContent("This package's record can't be read, so Restore samples can't work. Clear the record to start the package again from nothing.");
    expect(within(dialog).getByRole('button', { name: 'Restore samples…' })).toHaveAttribute('aria-disabled', 'true');
    await user.click(within(dialog).getByRole('button', { name: 'Clear record…' }));
    const confirm = await screen.findByRole('dialog', { name: 'Clear the record of Retail?' });
    expect(confirm).toHaveTextContent("can't be read, so none of it can be kept");
    expect(confirm).not.toHaveTextContent("The package's datasets and pipelines stay the package's");
  });

  it('tells a user who can’t clear that an administrator can', async () => {
    const { user } = await open(
      createFixtureAdminSource({
        plugins: withSamples(),
        samplesStates: { 'samples-retail': { ...RETAIL, recordState: 'unreadable', canClear: false, lastStart: null, lastChange: null, missing: [], kept: [] } },
      }),
    );
    const dialog = await openSamples(user);
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('An administrator can clear the record.');
    expect(within(dialog).queryByRole('button', { name: 'Clear record…' })).not.toBeInTheDocument();
  });

  it('reads German', async () => {
    await applyLanguage('de_DE');
    const { user } = await open(undefined, 'Installierte Plugins', 'Verwaltungsseiten');
    await user.click(await screen.findByRole('button', { name: 'Weitere Aktionen für Samples: Retail' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Beispiele…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Beispiele von Retail' });
    await user.click(await within(dialog).findByRole('button', { name: 'Protokoll löschen…' }));
    expect(await screen.findByRole('dialog', { name: 'Protokoll von Retail löschen?' })).toBeInTheDocument();
  });
});

describe('businessName (CWBA-1469)', () => {
  it('drops the package name prefix, in any case, and keeps other names whole', () => {
    expect(businessName('Samples: Retail')).toBe('Retail');
    expect(businessName('samples:Meridian Health')).toBe('Meridian Health');
    expect(businessName('  SAMPLES :  Flowboard SaaS ')).toBe('Flowboard SaaS');
    expect(businessName('Retail samples')).toBe('Retail samples');
    expect(businessName('Samples:')).toBe('Samples:');
  });
});
