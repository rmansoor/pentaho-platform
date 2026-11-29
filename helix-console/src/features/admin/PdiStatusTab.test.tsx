import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_PDI_STATUS_XML } from '../../api/mock/admin-fixture';
import { httpAdminSource } from '../../api/admin';
import { formatUptime, parsePdiStatus, pdiRunUrl, stateOf } from '../../api/pdi-status';

afterEach(() => vi.restoreAllMocks());

async function openPdiTab(admin = createFixtureAdminSource()) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await screen.findByRole('tab', { name: 'PDI status' }));
  return user;
}

describe('PDI status tab', () => {
  it('shows the server figures and each transformation and job', async () => {
    await openPdiTab();
    const table = await screen.findByRole('table', { name: 'Transformations and jobs' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getAllByRole('cell')[0]!.textContent)).toEqual(['Transformation', 'Transformation', 'Job']);
    expect(within(rows[0]!).getByRole('rowheader')).toHaveTextContent('Load sales & returns');
    expect(within(rows[0]!).getByText('Running')).toBeInTheDocument();
    expect(within(rows[0]!).getByText('2026-11-28 16:02:11')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('Table "dim_customer" not found')).toBeInTheDocument();

    expect(screen.getByText('Online')).toBeInTheDocument();
    expect(screen.getByText('8 cores')).toBeInTheDocument();
    expect(screen.getByText('3 d 4 h')).toBeInTheDocument();
    expect(screen.getByText('Linux 6.8.0 amd64')).toBeInTheDocument();
  });

  it('opens a run’s Carte page (steps and log) in the content frame', async () => {
    const user = await openPdiTab();
    const table = await screen.findByRole('table', { name: 'Transformations and jobs' });
    await user.click(within(table).getByRole('button', { name: 'Nightly warehouse' }));
    expect(await screen.findByTitle('Nightly warehouse')).toHaveAttribute(
      'src',
      '/pentaho/kettle/jobStatus/?name=Nightly%20warehouse&id=c3a9e2b1-2222-4d4d-9999-1a2b3c4d5e6f',
    );
  });

  it('says so when nothing is running', async () => {
    const admin = createFixtureAdminSource();
    admin.getPdiStatus = async () => ({ status: 'Online', runs: [] });
    await openPdiTab(admin);
    expect(await screen.findByText('No transformations or jobs on this server')).toBeInTheDocument();
  });
});

describe('PDI status parsing', () => {
  it('reads Kettle’s serverstatus XML', () => {
    const status = parsePdiStatus(SAMPLE_PDI_STATUS_XML);
    expect(status).toMatchObject({ status: 'Online', memoryFree: 412090368, memoryTotal: 1073741824, cpuCores: 8, threadCount: 164, loadAverage: 1.42 });
    expect(status.runs[1]).toEqual({
      kind: 'transformation',
      name: 'Customer dimension',
      id: '7e2d1f00-1111-4c4c-8888-0a0b0c0d0e0f',
      status: 'Finished (with errors)',
      state: 'failed',
      error: 'Table "dim_customer" not found',
      logDate: '2026/11/28 15:40:02.004',
      paused: false,
    });
    expect(status.runs[2]).not.toHaveProperty('paused');
  });

  it('reads an idle server and refuses anything that is not a server status', () => {
    expect(parsePdiStatus('<serverstatus><statusdesc>Online</statusdesc><transstatuslist/><jobstatuslist/></serverstatus>').runs).toEqual([]);
    expect(() => parsePdiStatus('<html><body>Login</body></html>')).toThrow(/did not answer/);
  });

  it('groups Kettle’s status words', () => {
    expect(['Running', 'Paused', 'Halting', 'Initializing', 'Preparing executing'].map(stateOf)).toEqual(Array(5).fill('running'));
    expect(stateOf('Stopped (with errors)')).toBe('failed');
    expect(stateOf('Stopped')).toBe('stopped');
    expect(stateOf('Waiting')).toBe('waiting');
    expect(stateOf('Finished')).toBe('finished');
  });

  it('builds the run page URL and uptime text', () => {
    expect(pdiRunUrl({ kind: 'transformation', name: 'A & B', id: 'x/1' })).toBe('/pentaho/kettle/transStatus/?name=A%20%26%20B&id=x%2F1');
    expect(formatUptime(12 * 60_000)).toBe('12 min');
    expect(formatUptime((4 * 60 + 12) * 60_000)).toBe('4 h 12 min');
  });

  it('asks the Carte servlet for XML', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(SAMPLE_PDI_STATUS_XML, { status: 200 }));
    expect((await httpAdminSource.getPdiStatus()).runs).toHaveLength(3);
    expect(String(spy.mock.calls[0]![0])).toBe('/pentaho/kettle/status?xml=Y');
  });
});
