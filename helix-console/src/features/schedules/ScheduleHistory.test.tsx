/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource, SAMPLE_JOBS, type FixtureJob } from '../../api/mock/scheduler-fixture';
import { parseJobsResponse } from '../../api/scheduler-http';
import { parseJobEvents } from '../../api/scheduler-cluster';
import { applyLanguage } from '../../i18n';
import { historyRows, lastSkipOf } from './schedule-events';

/* CWBA-608: skipped and missed runs with the scheduler cluster. */

const INVENTORY = SAMPLE_JOBS.find((j) => j.name === 'Inventory daily')!;
const at = (iso: string) => new Date(iso).getTime();
const open = (scheduler = createFixtureSchedulerSource()) => renderApp('/schedules', createFixtureRepoSource(), scheduler);
const rowFor = (name: string) =>
  within(screen.getByRole('table', { name: 'Schedules' }))
    .getByRole('rowheader', { name: new RegExp(name) })
    .closest('tr')!;

describe('skipped and missed runs (CWBA-608)', () => {
  it('shows a skip after the last run under "Last run", and not one the last run came after', async () => {
    const jobs: FixtureJob[] = SAMPLE_JOBS.map((j) =>
      j.name === 'Inventory daily'
        ? { ...j, lastRun: '2026-11-25T06:00:00.000-05:00', lastSkipped: { kind: 'SKIPPED_OVERLAP', at: at('2026-11-25T07:00:00.000-05:00') } }
        : j.name === 'Orders refresh'
          ? { ...j, lastSkipped: { kind: 'MISSED', at: at('2026-11-25T16:00:00.000-05:00') } } // ran at 18:00 since
          : j,
    );
    await open(createFixtureSchedulerSource({ jobs }));
    await screen.findByRole('table', { name: 'Schedules' });
    expect(within(rowFor('Inventory daily')).getByText(/^Skipped: previous run still going, /)).toBeInTheDocument();
    expect(within(rowFor('Orders refresh')).queryByText(/Missed/)).toBeNull();
  });

  it("opens a schedule's history, missed due times grouped", async () => {
    const user = userEvent.setup();
    const events = {
      events: [
        { at: at('2026-11-25T09:00:00Z'), kind: 'SKIPPED_OVERLAP', server: 'node-b', detail: null },
        { at: at('2026-11-25T03:00:00Z'), kind: 'MISSED', server: null, detail: null },
        { at: at('2026-11-25T02:00:00Z'), kind: 'MISSED', server: null, detail: null },
        { at: at('2026-11-25T01:00:00Z'), kind: 'MISSED', server: null, detail: null },
        { at: at('2026-11-24T09:00:00Z'), kind: 'SKIPPED_PAUSED', server: null, detail: 'Paused by admin' },
      ],
    };
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    const list = await screen.findByRole('list', { name: 'History of Inventory daily' });
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(3);
    expect(items[0]).toHaveTextContent('Skipped: the previous run was still going');
    expect(items[0]).toHaveTextContent('Server: node-b');
    expect(items[1]).toHaveTextContent(/^Missed 3 times, from .+ to /);
    expect(items[2]).toHaveTextContent('Skipped: the scheduler was paused for all servers');
    expect(items[2]).toHaveTextContent('Paused by admin');
  });

  it('shows runs from the run journal: ran, run again after an interruption, interrupted (CWBA-606)', async () => {
    const user = userEvent.setup();
    const events = {
      events: [
        { at: at('2026-11-25T09:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'FAILED' },
        { at: at('2026-11-25T08:00:00Z'), kind: 'RECOVERED', server: 'node-b', detail: 'node-a' },
        { at: at('2026-11-25T07:00:00Z'), kind: 'INTERRUPTED', server: 'node-c', detail: null },
        { at: at('2026-11-25T06:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'SOMETHING' },
        { at: at('2026-11-25T05:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'WAITING' },
      ],
    };
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    const items = within(await screen.findByRole('list', { name: 'History of Inventory daily' })).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('Ran · Failed');
    expect(items[0]).toHaveTextContent('Server: node-a');
    expect(items[1]).toHaveTextContent('Interrupted, then run again on another server');
    expect(items[1]).toHaveTextContent('Server: node-b');
    expect(items[1]).toHaveTextContent('Cut off on node-a');
    expect(items[2]).toHaveTextContent('Interrupted: its server stopped, and it wasn’t run again');
    expect(items[2]).toHaveTextContent('Server: node-c');
    expect(items[3]).toHaveTextContent(/^Ran(?! ·)/);
    expect(items[3]).not.toHaveTextContent('SOMETHING');
    // CWBA-713: put back because its owner already had their limit of background runs going
    expect(items[4]).toHaveTextContent('Ran · Put back: its owner already had their limit of runs going');
  });

  it('says why each failed run failed, from the action or the server’s code (CWBA-1023)', async () => {
    const user = userEvent.setup();
    const events = {
      events: [
        { at: at('2026-11-25T09:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'FAILED', reason: 'The output folder is full.', reasonCode: 'ACTION' },
        { at: at('2026-11-25T08:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'FAILED', reasonCode: 'NOT_ALLOWED' },
        { at: at('2026-11-25T07:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'FAILED', reasonCode: 'OTHER' },
        // someone else's schedule, or an older server: that it failed, never why
        { at: at('2026-11-25T06:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'FAILED' },
        { at: at('2026-11-25T05:00:00Z'), kind: 'RAN', server: 'node-a', detail: 'DONE' },
      ],
    };
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    const items = within(await screen.findByRole('list', { name: 'History of Inventory daily' })).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('Ran · Failed');
    expect(items[0]).toHaveTextContent('The output folder is full.');
    expect(items[1]).toHaveTextContent('may no longer open or run its file');
    expect(items[2]).toHaveTextContent(/without a reason in plain words.*server log at .*2026/);
    expect(items[3]).toHaveTextContent('Ran · Failed');
    expect(items[3]).not.toHaveTextContent(/reason|log|file/);
    expect(items[4]).not.toHaveTextContent(/reason|log/);
  });

  it('shows runs waiting in the run queue, and why (CWBA-612)', async () => {
    const user = userEvent.setup();
    const events = {
      events: [
        { at: at('2026-11-25T10:00:00Z'), kind: 'QUEUED', server: null, detail: 'owner:2' },
        { at: at('2026-11-25T09:00:00Z'), kind: 'QUEUED', server: 'node-a', detail: 'server' },
        { at: at('2026-11-25T08:00:00Z'), kind: 'RAN', server: 'node-b', detail: 'DONE' },
      ],
    };
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    const items = within(await screen.findByRole('list', { name: 'History of Inventory daily' })).getAllByRole('listitem');
    expect(items).toHaveLength(3);
    expect(items[0]).toHaveTextContent('Queued');
    expect(items[0]).toHaveTextContent('Waiting: its owner already has 2 runs going');
    expect(items[0]).not.toHaveTextContent('owner:2');
    expect(items[1]).toHaveTextContent('Waiting for a free server');
    expect(items[1]).toHaveTextContent('Cut off on node-a');
    expect(items[2]).toHaveTextContent('Ran');
  });

  it('says when nothing was skipped', async () => {
    const user = userEvent.setup();
    await open(createFixtureSchedulerSource({ jobEvents: {} }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    expect(await screen.findByText('Nothing was recorded for this schedule in the last 30 days.')).toBeInTheDocument();
  });

  it('on a single server lists the runs and says skipped runs are not recorded (CWBA-1012)', async () => {
    const user = userEvent.setup();
    const events = {
      events: [{ at: at('2026-11-25T09:00:00Z'), kind: 'RAN', server: 'NON_CLUSTERED', detail: 'DONE' }],
      skippedRecorded: false,
    };
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    const items = within(await screen.findByRole('list', { name: 'History of Inventory daily' })).getAllByRole('listitem');
    expect(items).toHaveLength(1);
    expect(items[0]).toHaveTextContent('Ran · Finished');
    expect(screen.getByText(/This server doesn't record skipped runs/)).toBeInTheDocument();
  });

  it('on a single server with no runs yet says so, and that skipped runs are not recorded', async () => {
    const user = userEvent.setup();
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: { events: [], skippedRecorded: false } } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    expect(await screen.findByText('Nothing was recorded for this schedule in the last 30 days.')).toBeInTheDocument();
    expect(screen.getByText(/This server doesn't record skipped runs/)).toBeInTheDocument();
  });

  it('a cluster that records skipped runs shows no note', async () => {
    const user = userEvent.setup();
    const events = { events: [{ at: at('2026-11-25T09:00:00Z'), kind: 'RAN', server: 'a', detail: 'DONE' }], skippedRecorded: true };
    await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    await screen.findByRole('list', { name: 'History of Inventory daily' });
    expect(screen.queryByText(/This server doesn't record skipped runs/)).toBeNull();
  });

  it('says the server keeps no history without the cluster API (404)', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('table', { name: 'Schedules' });
    await user.click(screen.getByRole('button', { name: 'History of Inventory daily' }));
    expect(await screen.findByText(/This server doesn't record skipped runs/)).toBeInTheDocument();
  });

  it('in German', async () => {
    await applyLanguage('de');
    try {
      const user = userEvent.setup();
      const events = { events: [{ at: at('2026-11-25T09:00:00Z'), kind: 'SKIPPED_OVERLAP', server: null, detail: null }] };
      await open(createFixtureSchedulerSource({ jobEvents: { [INVENTORY.id]: events } }));
      await screen.findByRole('table', { name: 'Zeitpläne' });
      await user.click(screen.getByRole('button', { name: 'Verlauf von Inventory daily' }));
      expect(await screen.findByText('Übersprungen: Der vorige Lauf lief noch')).toBeInTheDocument();
    } finally {
      await applyLanguage('en');
    }
  });
});

describe('cluster event parsing (CWBA-608)', () => {
  it('reads events; unknown kinds stay visible as "other"', () => {
    const events = parseJobEvents({ events: [{ at: 1, kind: 'SOMETHING_NEW', server: null, detail: null }, { at: 2, kind: 'MISSED' }] });
    expect(events.map((e) => e.kind)).toEqual(['OTHER', 'MISSED']);
    expect(parseJobEvents({ events: [{ at: 3, kind: 'INTERRUPTED', server: 'a', detail: null }] })[0]!.kind).toBe('INTERRUPTED');
    expect(events[1]!.server).toBeNull();
    expect(parseJobEvents({ events: null })).toEqual([]);
  });

  it('groups only neighbouring missed due times', () => {
    const e = (kind: 'MISSED' | 'SKIPPED_OVERLAP', t: number) => ({ at: new Date(t), kind, server: null, detail: null });
    const rows = historyRows([e('MISSED', 5), e('MISSED', 4), e('SKIPPED_OVERLAP', 3), e('MISSED', 2)]);
    expect(rows.map((r) => [r.kind, r.count])).toEqual([
      ['MISSED', 2],
      ['SKIPPED_OVERLAP', 1],
      ['MISSED', 1],
    ]);
    expect(rows[0]!.from?.getTime()).toBe(4);
  });

  it('a getJobs without lastSkipped, or with a broken one, still lists', () => {
    const base = { jobId: 'a\tb\t1', jobName: 'b', state: 'NORMAL' };
    const [plain, broken, skipped] = parseJobsResponse({
      job: [base, { ...base, lastSkipped: 'nonsense' }, { ...base, lastRun: 1000, lastSkipped: { kind: 'MISSED', at: 2000 } }],
    });
    expect(plain!.lastSkipped).toBeNull();
    expect(broken!.lastSkipped).toBeNull();
    expect(lastSkipOf(skipped!)).toEqual({ kind: 'MISSED', at: new Date(2000) });
  });
});
