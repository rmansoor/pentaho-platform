/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderPage } from '../test/render-page';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import type { TraySource } from '../api/tray';
import { ApiError } from '../api/http';
import { applyLanguage } from '../i18n';
import { duration } from './format';

afterEach(() => applyLanguage('en'));

const rowFor = (table: HTMLElement, name: string) => within(table).getByRole('rowheader', { name: new RegExp(name) }).closest('tr')!;

describe('Tray queue', () => {
  it('lists the jobs that have not ended, with worker, timing and placement', async () => {
    await renderPage(createFixtureTraySource());
    const table = await screen.findByRole('table', { name: 'Queue' });
    const names = within(table).getAllByRole('rowheader').map((h) => h.querySelector('span')!.textContent);
    expect(names).toEqual(['refresh_marts', 'export_claims', 'nightly_close', 'sync_crm', 'score_risk', 'archive_logs', 'rebuild_cube', 'push_feeds', 'audit_extract']);
    expect(screen.getByText('7 waiting · 2 sent to workers')).toBeInTheDocument();

    const queued = rowFor(table, 'refresh_marts');
    expect(queued).toHaveTextContent('Queued');
    expect(queued).toHaveTextContent('Job · /etl/job_1.kjb');
    expect(queued).toHaveTextContent('Waiting 19 min');
    expect(queued).toHaveTextContent('Placed on the next dispatch pass');
    expect(queued).toHaveTextContent('0 of 1');

    const running = rowFor(table, 'push_feeds');
    expect(running).toHaveTextContent('Running');
    expect(running).toHaveTextContent('worker-01');
    expect(running).toHaveTextContent('Running 5 min');
    expect(running).toHaveTextContent('carte-worker-7f9c: 1 of 4 slots free, load 0.29/core');

    const summary = screen.getByRole('heading', { name: 'Execution environment' }).closest('div')!.parentElement!;
    expect(within(summary).getByText('Queued jobs').nextSibling).toHaveTextContent('7');
  });

  it('shows what Tray expects of a job from its past runs, memory and processor time as an estimate', async () => {
    const source = createFixtureTraySource();
    const list = source.listJobs.bind(source);
    source.listJobs = async (states) =>
      (await list(states)).map((j) =>
        j.name === 'refresh_marts'
          ? { ...j, expected: { durationMs: 150_000, p90DurationMs: 600_000, basedOnRuns: 12, heapBytes: 512 * 1024 * 1024, cpuMs: 42_000, usageBasedOnRuns: 9, basis: 'estimate' } }
          : j.name === 'sync_crm'
            ? { ...j, expected: { durationMs: 8_000, p90DurationMs: 20_000, basedOnRuns: 3, usageBasedOnRuns: 1, basis: 'estimate' } }
            : j,
      );
    await renderPage(source);
    const table = await screen.findByRole('table', { name: 'Queue' });

    const known = rowFor(table, 'refresh_marts');
    const time = within(known).getByText('Usually 2 min 30 s, usually at most 10 min');
    expect(time).toHaveAttribute('title', 'From the last 12 finished runs of this pipeline');
    expect(known).toHaveTextContent('Estimate: 512 MB memory, 42 s processor time');

    const timeOnly = rowFor(table, 'sync_crm');
    expect(timeOnly).toHaveTextContent('Usually 8 s, usually at most 20 s');
    expect(timeOnly).not.toHaveTextContent('Estimate:');

    expect(rowFor(table, 'score_risk')).not.toHaveTextContent('Usually');
  });

  it('shows how long a queued job will probably wait, as a range', async () => {
    const source = createFixtureTraySource();
    const list = source.listJobs.bind(source);
    const waits: Record<string, unknown> = {
      refresh_marts: { minMs: 0, maxMs: 0, unknownAhead: 0, basis: 'estimate' },
      export_claims: { minMs: 120_000, maxMs: 360_000, unknownAhead: 0, basis: 'estimate' },
      nightly_close: { minMs: 300_000, maxMs: null, unknownAhead: 2, basis: 'estimate' },
      sync_crm: { minMs: 0, maxMs: null, unknownAhead: 1, basis: 'estimate' },
      score_risk: { minMs: 60_000, maxMs: 60_000, unknownAhead: 0, basis: 'estimate' },
    };
    source.listJobs = async (states) => (await list(states)).map((j) => (waits[j.name] ? { ...j, expectedWait: waits[j.name] as never } : j));
    await renderPage(source);
    const table = await screen.findByRole('table', { name: 'Queue' });
    expect(rowFor(table, 'refresh_marts')).toHaveTextContent('Probably starts on the next free slot');
    const range = within(rowFor(table, 'export_claims')).getByText('Probably starts in 2 min to 6 min');
    expect(range).toHaveAttribute('title', expect.stringContaining('An estimate'));
    expect(rowFor(table, 'nightly_close')).toHaveTextContent('Probably starts in at least 5 min');
    expect(rowFor(table, 'sync_crm')).not.toHaveTextContent('Probably');
    expect(rowFor(table, 'score_risk')).toHaveTextContent('Probably starts in about 1 min');
  });

  it('says the same in German', async () => {
    await applyLanguage('de');
    const source = createFixtureTraySource();
    const list = source.listJobs.bind(source);
    source.listJobs = async (states) =>
      (await list(states)).map((j) =>
        j.name === 'refresh_marts'
          ? { ...j, expected: { durationMs: 8_000, p90DurationMs: 20_000, basedOnRuns: 3, heapBytes: 1024 * 1024, cpuMs: 2_000, usageBasedOnRuns: 3, basis: 'estimate' } }
          : j,
      );
    await renderPage(source);
    const row = rowFor(await screen.findByRole('table', { name: 'Warteschlange' }), 'refresh_marts');
    expect(row).toHaveTextContent('Meist 8 s, meist höchstens 20 s');
    expect(row).toHaveTextContent('Schätzung: 1 MB Speicher, 2 s Rechenzeit');
  });

  it('shows why a queued job is still waiting', async () => {
    const source = createFixtureTraySource();
    const list = source.listJobs.bind(source);
    source.listJobs = async (states) =>
      (await list(states)).map((j) => (j.name === 'archive_logs' ? { ...j, placement: 'waiting: no eligible worker: worker-01 no free slot' } : j));
    await renderPage(source);
    const row = rowFor(await screen.findByRole('table', { name: 'Queue' }), 'archive_logs');
    const reason = within(row).getByText('no eligible worker: worker-01 no free slot');
    expect(reason.className).toContain('text-warning-fg');
  });

  it('cancels a queued job after confirming, and keeps it when told to', async () => {
    const user = userEvent.setup();
    await renderPage(createFixtureTraySource());
    const table = await screen.findByRole('table', { name: 'Queue' });

    await user.click(screen.getByRole('button', { name: 'Cancel sync_crm' }));
    await user.click(screen.getByRole('button', { name: 'Keep' }));
    expect(rowFor(table, 'sync_crm')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Cancel sync_crm' }));
    expect(screen.getByRole('button', { name: 'Confirm cancelling sync_crm' })).toHaveTextContent('Remove from queue');
    await user.click(screen.getByRole('button', { name: 'Confirm cancelling sync_crm' }));
    expect(await screen.findByText('6 waiting · 2 sent to workers')).toBeInTheDocument();
    expect(within(table).queryByRole('rowheader', { name: /sync_crm/ })).toBeNull();
  });

  it('offers to stop a running job on its worker', async () => {
    const user = userEvent.setup();
    await renderPage(createFixtureTraySource());
    await screen.findByRole('table', { name: 'Queue' });
    await user.click(screen.getByRole('button', { name: 'Cancel push_feeds' }));
    expect(screen.getByRole('button', { name: 'Confirm cancelling push_feeds' })).toHaveTextContent('Stop on worker');
    await user.click(screen.getByRole('button', { name: 'Confirm cancelling push_feeds' }));
    expect(await screen.findByText('7 waiting · 1 sent to workers')).toBeInTheDocument();
  });

  it('says when Tray refuses the cancel', async () => {
    const user = userEvent.setup();
    const source: TraySource = createFixtureTraySource();
    source.cancelJob = async (id) => {
      throw new ApiError(409, `/jobs/${id}/cancel`, `Job ${id} is FINISHED; it has already ended.`, 'invalid_state');
    };
    await renderPage(source);
    await screen.findByRole('table', { name: 'Queue' });
    await user.click(screen.getByRole('button', { name: 'Cancel refresh_marts' }));
    await user.click(screen.getByRole('button', { name: 'Confirm cancelling refresh_marts' }));
    expect(await screen.findByText(/Couldn’t cancel refresh_marts: Job .* is FINISHED; it has already ended\./)).toHaveAttribute('role', 'alert');
    expect(screen.getByRole('button', { name: 'Cancel refresh_marts' })).toBeInTheDocument();
  });

  it('says so when nothing is queued', async () => {
    await renderPage(createFixtureTraySource({ mode: 'empty' }));
    expect(await screen.findByText('Nothing queued or running')).toBeInTheDocument();
  });
});

describe('duration', () => {
  it('reads short', () => {
    expect([duration(45), duration(720), duration(3600), duration(11_100), duration(86_400), duration(187_200)]).toEqual([
      '45 s', '12 min', '1 h', '3 h 5 min', '1 d', '2 d 4 h',
    ]);
  });
});
