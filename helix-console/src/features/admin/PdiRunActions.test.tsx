/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, SAMPLE_OVERLAYS, TRAY_ADMIN_OVERLAY } from '../../api/mock/plugin-menu-fixture';
import { httpAdminSource, type AdminSource } from '../../api/admin';
import { parsePdiStatus, PdiRunRefused, withServerStates } from '../../api/pdi-status';
import { SAMPLE_PDI_STATUS_XML } from '../../api/mock/admin-fixture';

/* CWBA-169: stop, pause, resume and remove a run on this server from Administration > PDI status. */

afterEach(() => vi.restoreAllMocks());

async function openPdiTab(admin: AdminSource = createFixtureAdminSource()) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink('Pipeline runs'));
  const table = await screen.findByRole('table', { name: 'Transformations and jobs' });
  const row = (name: string) => within(table).getByRole('rowheader', { name }).closest('tr') as HTMLElement;
  return { user, table, row };
}

describe('PDI status: changing a run (CWBA-169)', () => {
  it('stops a running transformation after asking, and the list shows it stopped', async () => {
    const { user, row } = await openPdiTab();
    await user.click(within(row('Load sales & returns')).getByRole('button', { name: 'Stop Load sales & returns' }));
    const ask = await screen.findByRole('dialog', { name: 'Stop Load sales & returns?' });
    expect(ask).toHaveTextContent('The transformation stops at once.');
    await user.click(within(ask).getByRole('button', { name: 'Stop' }));
    expect(await screen.findByText('Load sales & returns is stopping.')).toBeInTheDocument();
    await waitFor(() => expect(within(row('Load sales & returns')).getByText('Stopped')).toBeInTheDocument());
  });

  it('a disabled action says why: an ended run can’t be stopped, a running one can’t be removed', async () => {
    const { user, row } = await openPdiTab();
    const stop = within(row('Nightly warehouse')).getByRole('button', { name: 'Stop Nightly warehouse' });
    expect(stop).toHaveAttribute('aria-disabled', 'true');
    expect(stop).toHaveAttribute('title', 'It has already ended');
    await user.click(stop);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    const remove = within(row('Load sales & returns')).getByRole('button', { name: 'Remove Load sales & returns' });
    expect(remove).toHaveAttribute('title', 'Only a run that has ended can be removed: stop it first');
    // jobs have no Pause
    expect(within(row('Nightly warehouse')).queryByRole('button', { name: /^Pause/ })).not.toBeInTheDocument();
  });

  it('pauses and resumes a transformation', async () => {
    const { user, row } = await openPdiTab();
    await user.click(within(row('Load sales & returns')).getByRole('button', { name: 'Pause Load sales & returns' }));
    await waitFor(() => expect(within(row('Load sales & returns')).getByText('Paused')).toBeInTheDocument());
    await user.click(within(row('Load sales & returns')).getByRole('button', { name: 'Resume Load sales & returns' }));
    await waitFor(() => expect(within(row('Load sales & returns')).getByText('Running')).toBeInTheDocument());
  });

  it('removes an ended run after asking', async () => {
    const { user, table, row } = await openPdiTab();
    await user.click(within(row('Customer dimension')).getByRole('button', { name: 'Remove Customer dimension' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Remove Customer dimension from the list?' })).getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(within(table).queryByRole('rowheader', { name: 'Customer dimension' })).not.toBeInTheDocument());
  });

  it('a run that ended after the list was loaded: says so in words, not as an error code', async () => {
    const base = createFixtureAdminSource();
    const admin: AdminSource = {
      ...base,
      getPdiStatus: (s) => base.getPdiStatus(s),
      controlPdiRun: async () => {
        throw new PdiRunRefused(409, '/x', 'run_ended', 'The run has already ended.');
      },
    };
    const { user, row } = await openPdiTab(admin);
    await user.click(within(row('Load sales & returns')).getByRole('button', { name: 'Stop Load sales & returns' }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Stop' }));
    expect(await screen.findByText('Load sales & returns had already ended, so nothing was changed. The list now shows how it ended.')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('HTTP: a POST with the CSRF header to the run’s address; a 409 becomes its reason', async () => {
    const calls: Array<{ url: string; method?: string; requestedWith?: string | null }> = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      calls.push({ url, method: init?.method, requestedWith: new Headers(init?.headers).get('X-Requested-With') });
      if (url.includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': 'tok' } });
      if (url.endsWith('/stop')) return new Response(JSON.stringify({ state: 'stopped' }), { status: 200 });
      return new Response(JSON.stringify({ error: 'run_active', message: 'Stop it first.' }), { status: 409 });
    });
    await httpAdminSource.controlPdiRun({ kind: 'transformation', id: 'a/b' }, 'stop');
    expect(calls.at(-1)).toEqual({ url: '/pentaho/api/helix/pipelines/runs/trans/a%2Fb/stop', method: 'POST', requestedWith: 'helix-console' });
    const refused = await httpAdminSource.controlPdiRun({ kind: 'job', id: 'j1' }, 'remove').catch((e: unknown) => e);
    expect(refused).toBeInstanceOf(PdiRunRefused);
    expect((refused as PdiRunRefused).reason).toBe('run_active');
    expect(calls.at(-1)).toEqual({ url: '/pentaho/api/helix/pipelines/runs/job/j1/remove', method: 'POST', requestedWith: 'helix-console' });
  });

  it('a run that was stopped shows Stopped, though Kettle calls it Finished once it has ended', () => {
    const status = parsePdiStatus(SAMPLE_PDI_STATUS_XML);
    const nightly = status.runs.find((r) => r.name === 'Nightly warehouse')!;
    const states = { runs: [{ kind: 'job', id: nightly.id, state: 'stopped' }, { kind: 'trans', id: nightly.id, state: 'stopped' }] };
    const merged = withServerStates(status, states).runs;
    expect(merged.find((r) => r.name === 'Nightly warehouse')).toMatchObject({ state: 'stopped', status: 'Stopped' });
    expect(merged.filter((r) => r.state === 'stopped')).toHaveLength(1);
    expect(withServerStates(status, null)).toBe(status);
  });

  it('points to the Tray page for runs on Tray workers, when Tray is installed', async () => {
    await openPdiTab();
    expect(screen.queryByText(/Runs on Tray workers are stopped on the Tray page/)).toBeNull();
  });

  it('with Tray installed, Open Tray goes to its page', async () => {
    const user = userEvent.setup();
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(),
      createFixtureDatasetSource(), createFixturePluginMenuSource([...SAMPLE_OVERLAYS, TRAY_ADMIN_OVERLAY]));
    await user.click(await adminPageLink('Pipeline runs'));
    expect(await screen.findByText(/Runs on Tray workers are stopped on the Tray page/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Open Tray' }));
    await waitFor(async () => expect(await adminPageLink('Tray')).toHaveAttribute('aria-current', 'page'));
  });
});
