/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_PDI_STATUS_XML } from '../../api/mock/admin-fixture';
import { httpAdminSource } from '../../api/admin';
import { ApiError } from '../../api/http';
import { admin as de } from '../../i18n/de/admin';
import { admin as en } from '../../i18n/en/admin';
import stoppedJob from '../../../../pipelines-runtime/src/test/resources/PdiJobEntriesResourceTest/stopped-job.json';
import { formatUptime, parsePdiRun, parsePdiStatus, pdiRunPath, stateOf, type PdiEntry, type PdiRunDetails } from '../../api/pdi-status';

afterEach(() => vi.restoreAllMocks());

async function openPdiTab(admin = createFixtureAdminSource()) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink('Pipeline runs'));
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

  it('opens a run in a panel of its own, with its steps and log, and no Carte page', async () => {
    const opened = vi.spyOn(window, 'open');
    const user = await openPdiTab();
    await user.click(await screen.findByRole('button', { name: 'Customer dimension' }));
    const panel = await screen.findByRole('dialog', { name: 'Customer dimension' });
    expect(within(panel).getByText('Table "dim_customer" not found')).toBeInTheDocument();
    const steps = await within(panel).findByRole('table', { name: 'Steps' });
    const row = (name: RegExp) => within(steps).getByRole('row', { name });
    expect(within(row(/^Read customers/)).getAllByRole('cell').map((c) => c.textContent)).toEqual(['Finished', '0', '48,210', '48,210', '0', '0', '0', '0', '9.1', '5298']);
    expect(row(/^Sort rows/)).toHaveTextContent('Slowest');
    expect(row(/^Update dimension/)).toHaveClass('bg-danger-bg');
    expect(within(panel).getByRole('log', { name: 'Log of Customer dimension' })).toHaveTextContent('ERROR (version 11.1)');
    expect(document.querySelector('iframe')).toBeNull();
    expect(opened).not.toHaveBeenCalled();
    await user.click(within(panel).getAllByRole('button', { name: 'Close' }).at(-1)!);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Customer dimension' })).toHaveFocus());
  });

  it('marks no step as the slowest while the run is active', async () => {
    const user = await openPdiTab();
    await user.click(await screen.findByRole('button', { name: 'Load sales & returns' }));
    expect(await screen.findByRole('table', { name: 'Steps' })).not.toHaveTextContent('Slowest');
  });

  it('shows a job’s entries in order, with the slowest and repeated ones marked', async () => {
    const user = await openPdiTab();
    await user.click(await screen.findByRole('button', { name: 'Nightly warehouse' }));
    const table = await screen.findByRole('table', { name: 'Job entries' });
    expect(within(table).getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell').map((c) => c.textContent))).toEqual([
      ['Finished', 'True', '0', '0'],
      ['Finished', 'True', '0', '3.4'],
      ['Finished', 'False', '0', '1.1'],
    ]);
    expect(within(table).getByRole('row', { name: /^Load orders/ })).toHaveTextContent('Slowest');
    expect(within(table).getByRole('row', { name: /^Check rows/ })).toHaveTextContent('Ran 3 times; this is the latest');
  });

  // The server's tests and a Tray worker's use the same example (see stopped-job.json).
  it.each(stoppedJob.cases)('calls the entries of a job what is known about them: $name', async ({ stopped, entries }) => {
    const fixture = createFixtureAdminSource();
    const rows = entries.map((line) => /^(?<name>.+) (?<state>\S+) (?<result>\S+)$/.exec(line)!.groups as { name: string; state: PdiEntry['state']; result: string });
    const admin = {
      ...fixture,
      getPdiRun: async (...args: Parameters<typeof fixture.getPdiRun>) => ({
        ...(await fixture.getPdiRun(...args)),
        state: stopped ? ('stopped' as const) : ('finished' as const),
        entries: rows.map((r): PdiEntry => ({ name: r.name, copy: 0, execution: 1, state: r.state, started: '2026-12-17T02:00:00Z', ms: 1000, errors: 0, ...(r.result !== '-' && { result: r.result === 'true' }) })),
      }),
    };
    const user = await openPdiTab(admin);
    await user.click(await screen.findByRole('button', { name: 'Nightly warehouse' }));
    const table = await screen.findByRole('table', { name: 'Job entries' });
    const words = { finished: 'Finished', failed: 'Failed', stopped: stoppedJob.words.en, running: 'Running' };
    expect(within(table).getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell').slice(0, 2).map((c) => c.textContent))).toEqual(
      rows.map((r) => [words[r.state], { true: 'True', false: 'False', '-': '—' }[r.result]]),
    );
    if (!stopped) expect(table).not.toHaveTextContent(stoppedJob.words.en);
  });

  it('has the shared words for such an entry in both languages', () => {
    expect(en.pdi.run.state.stopped).toBe(stoppedJob.words.en);
    expect(de.pdi.run.state.stopped).toBe(stoppedJob.words.de);
  });

  it('shows a job’s state and log when the server can’t tell its entries, and says so', async () => {
    const fixture = createFixtureAdminSource();
    const admin = { ...fixture, getPdiRun: async (...args: Parameters<typeof fixture.getPdiRun>) => ({ ...(await fixture.getPdiRun(...args)), entries: undefined }) };
    const user = await openPdiTab(admin);
    await user.click(await screen.findByRole('button', { name: 'Nightly warehouse' }));
    const panel = await screen.findByRole('dialog', { name: 'Nightly warehouse' });
    expect(await within(panel).findByRole('log')).toHaveTextContent('Job execution finished');
    expect(within(panel).getByRole('region', { name: 'Job entries' })).toHaveTextContent('The server couldn’t tell the job’s entries');
    expect(within(panel).queryByRole('table')).not.toBeInTheDocument();
  });

  it('follows a run until it ends, asking only for the new lines', async () => {
    const admin = createFixtureAdminSource();
    const base: PdiRunDetails = { kind: 'job', name: 'Nightly warehouse', id: 'x', status: 'Running', state: 'running', steps: [], log: 'one\n', nextLine: 7 };
    const getPdiRun = vi
      .fn<typeof admin.getPdiRun>()
      .mockResolvedValueOnce(base)
      .mockResolvedValue({ ...base, status: 'Finished', state: 'finished', log: 'two\n', nextLine: 9 });
    admin.getPdiRun = getPdiRun;
    const user = await openPdiTab(admin);
    await user.click(await screen.findByRole('button', { name: 'Nightly warehouse' }));
    const log = await screen.findByRole('log');
    await waitFor(() => expect(log).toHaveTextContent('one two'), { timeout: 8_000 });
    expect(getPdiRun.mock.calls.map((c) => c[1])).toEqual([0, 7]);
  }, 12_000);

  it('tries a failed read twice more by itself before it says so', async () => {
    const admin = createFixtureAdminSource();
    const base: PdiRunDetails = { kind: 'job', name: 'Nightly warehouse', id: 'x', status: 'Finished', state: 'finished', steps: [], log: 'one\n', nextLine: 7 };
    const getPdiRun = vi.fn<typeof admin.getPdiRun>().mockRejectedValue(new ApiError(502, 'x', 'Bad gateway'));
    admin.getPdiRun = getPdiRun;
    const user = await openPdiTab(admin);
    await user.click(await screen.findByRole('button', { name: 'Nightly warehouse' }));
    await waitFor(() => expect(getPdiRun).toHaveBeenCalledTimes(2), { timeout: 4_000 });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    const alert = await screen.findByRole('alert', {}, { timeout: 4_000 });
    expect(getPdiRun).toHaveBeenCalledTimes(3);
    getPdiRun.mockRejectedValueOnce(new ApiError(502, 'x', 'Bad gateway')).mockResolvedValue(base);
    await user.click(within(alert).getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('log', {}, { timeout: 4_000 })).toHaveTextContent('one');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  }, 15_000);

  it('says so when the server has forgotten the run', async () => {
    const admin = createFixtureAdminSource();
    admin.getPdiRun = async () => {
      throw new ApiError(404, 'x', 'gone');
    };
    const user = await openPdiTab(admin);
    await user.click(await screen.findByRole('button', { name: 'Nightly warehouse' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('This server no longer has this run.');
  });

  it('says so when nothing is running', async () => {
    const admin = createFixtureAdminSource();
    admin.getPdiStatus = async () => ({ status: 'Online', runs: [] });
    await openPdiTab(admin);
    expect(await screen.findByText('No transformations or jobs on this server')).toBeInTheDocument();
  });
});

/** Taken from a Pentaho Server with sample runs, unchanged. */
const real = (file: string) => readFileSync(`src/test/pdi/${file}`, 'utf8');

describe('PDI status parsing', () => {
  it('reads one run with its steps and unpacks its log', async () => {
    const log = '2026/11/28 16:02:11 - Größe.0 - <b>row</b>\n';
    const packed = gzipSync(log).toString('base64');
    const xml = `<?xml version="1.0" encoding="UTF-8"?>
<transstatus><transname>Load</transname><id>a1</id><status_desc>Running</status_desc><error_desc/><log_date>2026/11/28 16:02:11.318</log_date><paused>N</paused>
<stepstatuslist><stepstatus><stepname>A &lt;b&gt;</stepname><copy>1</copy><linesRead>5</linesRead><linesWritten>4</linesWritten><linesInput>3</linesInput><linesOutput>2</linesOutput><linesUpdated>1</linesUpdated><linesRejected>6</linesRejected><errors>7</errors><statusDescription>Running</statusDescription><seconds>1.5</seconds><speed> 3</speed><priority>0/1</priority><stopped>N</stopped><paused>N</paused></stepstatus></stepstatuslist>
<first_log_line_nr>0</first_log_line_nr><last_log_line_nr>88</last_log_line_nr><result/><logging_string>&lt;![CDATA[${packed}]]&gt;</logging_string></transstatus>`;
    expect(await parsePdiRun(xml, 'transformation')).toEqual({
      kind: 'transformation', name: 'Load', id: 'a1', status: 'Running', state: 'running', paused: false, logDate: '2026/11/28 16:02:11.318', log, nextLine: 89,
      steps: [{ name: 'A <b>', copy: 1, status: 'Running', read: 5, written: 4, input: 3, output: 2, updated: 1, rejected: 6, errors: 7, seconds: 1.5, speed: '3' }],
    });
    await expect(parsePdiRun('<webresult><result>ERROR</result><message>no job</message><id/></webresult>', 'job')).rejects.toMatchObject({ status: 404 });
    await expect(parsePdiRun('<html><body>Login</body></html>', 'job')).rejects.toThrow('did not answer with a run');
  });

  it('reads what a real server answered for a transformation that failed', async () => {
    const run = await parsePdiRun(real('trans-failed.xml'), 'transformation');
    expect(run).toMatchObject({ name: 'Fehler & Ende', status: 'Finished (with errors)', state: 'failed', nextLine: 3169 });
    expect(run.steps.map((s) => [s.name, s.status, s.read, s.written, s.errors])).toEqual([
      ['gen', 'Stopped', 0, 301, 0],
      ['Rechnen <x>', 'Stopped', 250, 249, 1],
      ['Ziel', 'Stopped', 249, 249, 0],
    ]);
    const lines = run.log.trimEnd().split(/\r?\n/);
    expect(lines).toHaveLength(14);
    expect(lines[3]).toBe('2026-12-16 22:08:39.544 - Rechnen <x>.0 - Ungültig: Größe < 5 & <b>fett</b>');
  });

  it('reads what a real server answered for a job', async () => {
    const run = await parsePdiRun(real('job-finished.xml'), 'job');
    expect(run).toMatchObject({ name: 'Nachtlauf & Prüfung', status: 'Finished', state: 'finished', steps: [] });
    expect(run.log).toContain('Starting entry [Laden: Größe < 5 & mehr]');
    expect(run.log.trimEnd()).toMatch(/Job execution finished$/);
  });

  it('knows a run the server has dropped, though Carte fails with a 500', async () => {
    const run = { kind: 'transformation' as const, name: 'Load', id: 'gone' };
    const answers = (status: Response) =>
      vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => (String(url).includes('transStatus') ? new Response(real('trans-dropped.html'), { status: 500 }) : status));
    answers(new Response(SAMPLE_PDI_STATUS_XML, { status: 200 }));
    await expect(httpAdminSource.getPdiRun(run, 0)).rejects.toMatchObject({ status: 404 });
    // Anything else that goes wrong stays what it is.
    answers(new Response('', { status: 500 }));
    await expect(httpAdminSource.getPdiRun(run, 0)).rejects.toMatchObject({ status: 500 });
    const listed = parsePdiStatus(SAMPLE_PDI_STATUS_XML).runs[0]!;
    answers(new Response(SAMPLE_PDI_STATUS_XML, { status: 200 }));
    await expect(httpAdminSource.getPdiRun(listed, 0)).rejects.toMatchObject({ status: 500 });
  });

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
    expect(pdiRunPath({ kind: 'transformation', name: 'A & B', id: 'x/1' }, 12)).toBe('/pentaho/kettle/transStatus/?name=A%20%26%20B&id=x%2F1&xml=Y&from=12');
    expect(formatUptime(12 * 60_000)).toBe('12 min');
    expect(formatUptime((4 * 60 + 12) * 60_000)).toBe('4 h 12 min');
  });

  it('asks the Carte servlet for XML', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(SAMPLE_PDI_STATUS_XML, { status: 200 }));
    expect((await httpAdminSource.getPdiStatus()).runs).toHaveLength(3);
    expect(String(spy.mock.calls[0]![0])).toBe('/pentaho/kettle/status?xml=Y');
  });
});
