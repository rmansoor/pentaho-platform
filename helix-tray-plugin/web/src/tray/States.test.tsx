/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import { jobSchema, runPageSchema, workerSchema, type TrayRun, type TraySource } from '../api/tray';
import { applyLanguage } from '../i18n';
import { renderPage } from '../test/render-page';

afterEach(() => applyLanguage('en'));

const REASON = 'The worker restarted (its new process started at 2026-12-08T10:00:18Z) before it reported how this run ended.';

/** The mock's data with changes, read the way Tray's answers are. */
async function page(change: { run?: Partial<TrayRun>; worker?: string; job?: object; over?: Partial<TraySource> }) {
  const source = createFixtureTraySource();
  const { runs } = await source.listRuns({ workerId: 'carte-worker-7f9c', state: 'running' }, null);
  const run = { ...runs[0]!, name: 'the_run', ...change.run };
  await renderPage({
    ...source,
    listRuns: async (q) => runPageSchema.parse({ runs: q.state && q.state !== run.state ? [] : [run, ...(q.state ? [] : [{ ...runs[1]!, name: 'another_run' }])] }),
    listWorkers: async () => workerSchema.array().parse((await source.listWorkers()).map((w) => (w.workerId === run.workerId && change.worker ? { ...w, state: change.worker } : w))),
    getWorker: async (id) => {
      const w = await source.getWorker(id);
      return id === run.workerId && change.worker ? { ...w, state: change.worker } : w;
    },
    listJobs: async (states) => jobSchema.array().parse((await source.listJobs(states)).map((j, i) => (i === 0 ? { ...j, ...change.job } : j))),
    ...change.over,
  });
  return userEvent.setup();
}
const rowOf = async (table: string, name: RegExp) => within(await screen.findByRole('table', { name: table })).getByRole('rowheader', { name }).closest('tr')!;

describe('states of runs, jobs and workers (CWDI-340)', () => {
  it('this page does not know show as text, and the rest of the list with them', async () => {
    await page({ run: { state: 'archived' }, worker: 'HIBERNATING', job: { state: 'HELD' } });
    expect(await rowOf('Runs', /the_run/)).toHaveTextContent('archived');
    expect(await rowOf('Runs', /another_run/)).toHaveTextContent('Running');
    expect(await rowOf('Workers', /worker-01/)).toHaveTextContent('HIBERNATING');
    expect(await rowOf('Workers', /worker-02/)).toHaveTextContent('Draining');
    expect(await rowOf('Queue', /refresh_marts/)).toHaveTextContent('HELD');
    expect(await rowOf('Queue', /push_feeds/)).toHaveTextContent('Running');
  });

  it('a state named like something every object has shows as text too', async () => {
    await page({ run: { state: 'constructor' } });
    expect(within(await rowOf('Runs', /the_run/)).getByText('constructor')).toBeInTheDocument();
  });

  it('a lost run says why, and its worker is not asked about it', async () => {
    const getRunLog = vi.fn<TraySource['getRunLog']>();
    const getRunDetails = vi.fn<TraySource['getRunDetails']>();
    const user = await page({
      run: { state: 'lost', error: REASON, endedAt: null, durationMs: null },
      over: { getRunLog, getRunDetails, getKeptLog: async () => ({ state: 'unavailable', reason: 'run_gone', shortened: false, truncated: false, details: false, retentionDays: 14 }) },
    });
    const row = await rowOf('Runs', /the_run/);
    expect(row).toHaveTextContent('Lost');
    expect(row).not.toHaveTextContent('Running');
    await user.click(within(row).getByRole('button'));
    const sheet = await screen.findByRole('dialog', { name: /the_run/ });
    expect(within(sheet).getByRole('region', { name: 'How this run ended isn’t known' })).toHaveTextContent(REASON);
    expect(await within(sheet).findByText(/^Tray couldn’t get this log to keep it\./)).toBeInTheDocument();
    expect(within(sheet).queryByRole('button', { name: 'Stop' })).toBeNull();
    expect(getRunLog).not.toHaveBeenCalled();
    expect(getRunDetails).not.toHaveBeenCalled();
  });

  it.each(['OFFLINE', 'DEREGISTERED'])('a run going on a worker that is %s says that it is not reachable', async (state) => {
    const user = await page({ worker: state });
    const row = await rowOf('Runs', /the_run/);
    expect(row).toHaveTextContent('Running');
    expect(row).toHaveTextContent('Worker not reachable');
    await user.click(within(row).getByRole('button'));
    expect(within(await screen.findByRole('dialog', { name: /the_run/ })).getByText('Worker not reachable')).toBeInTheDocument();
  });

  it("says so in the worker's panel, also to a screen reader, and not about runs that ended", async () => {
    const user = await page({ worker: 'OFFLINE' });
    await user.click(await screen.findByRole('button', { name: 'Open details for worker-01' }));
    expect(await screen.findByRole('button', { name: /^Open the_run: Running, Worker not reachable/ })).toBeInTheDocument();
  });

  it('an ended run of an offline worker has no such note', async () => {
    await page({ worker: 'OFFLINE', run: { state: 'finished' } });
    expect(await rowOf('Runs', /the_run/)).not.toHaveTextContent('Worker not reachable');
  });

  it.each([
    ['worker_restarted', 'The worker restarted before it reported how this run ended.'],
    ['worker_gone', 'The worker stopped answering before it reported how this run ended.'],
    ['not_reported', 'The worker never reported that it started this run.'],
    ['some_new_code', 'What Tray says.'],
    ['constructor', 'What Tray says.'],
  ])('the code %s is put into words, or Tray’s sentence shows', async (errorCode, text) => {
    const user = await page({ run: { state: 'lost', error: 'What Tray says.', errorCode }, job: { error: 'What Tray says.', errorCode } });
    const row = await rowOf('Runs', /the_run/);
    expect(row).toHaveTextContent(text);
    expect(await rowOf('Queue', /refresh_marts/)).toHaveTextContent(`Before: ${text}`);
    await user.click(within(row).getByRole('button'));
    expect(within(await screen.findByRole('dialog', { name: /the_run/ })).getByRole('region', { name: /^How this run ended/ })).toHaveTextContent(text);
  });

  it('a job that is tried again shows how the attempt before it ended', async () => {
    await page({ job: { attempts: 1, maxAttempts: 2, error: `attempt 1 of 2 lost: ${REASON}` } });
    const row = await rowOf('Queue', /refresh_marts/);
    expect(row).toHaveTextContent('1 of 2');
    expect(row).toHaveTextContent(`Before: attempt 1 of 2 lost: ${REASON}`);
  });

  it('is in German too', async () => {
    await applyLanguage('de');
    await page({ worker: 'OFFLINE' });
    expect(await rowOf('Ausführungen', /the_run/)).toHaveTextContent('Worker nicht erreichbar');
  });
});
