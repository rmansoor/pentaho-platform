/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { describeRecurrence, parseJobsResponse } from '../../api/scheduler-http';
import { applyLanguage } from '../../i18n';
import { NOTES_SETTING, parseNotes } from './schedule-notes';

const open = (scheduler = createFixtureSchedulerSource()) => renderApp('/schedules', createFixtureRepoSource(), scheduler);
const table = () => screen.getByRole('table', { name: 'Schedules' });
const rowFor = (name: string) => within(table()).getByRole('rowheader', { name: new RegExp(name) }).closest('tr')!;
const names = () => within(table()).getAllByRole('rowheader').map((h) => h.querySelector('.font-semibold')?.textContent);

describe('Schedules', () => {
  it('lists schedules by next run with file, recurrence, owner and state', async () => {
    await open();
    await screen.findByRole('table', { name: 'Schedules' });

    expect(names()).toEqual(['Orders refresh', 'Inventory daily', 'Top customers weekly']);
    const inventory = rowFor('Inventory daily');
    expect(within(inventory).getByText(/Every day at/)).toBeInTheDocument();
    expect(within(inventory).getByText('Inventory List · Public / Steel Wheels / Reports')).toBeInTheDocument();
    expect(within(inventory).getByText('Active')).toBeInTheDocument();
    expect(within(rowFor('Orders refresh')).getByText('Every 2 hours')).toBeInTheDocument();
    expect(within(rowFor('Top customers weekly')).getByText('At 07:00 on Monday')).toBeInTheDocument();
    expect(within(rowFor('Top customers weekly')).getByText('Paused')).toBeInTheDocument();
  });

  it('pauses and resumes a schedule', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('table', { name: 'Schedules' });

    await user.click(screen.getByRole('button', { name: 'Pause Inventory daily' }));
    expect(await screen.findByText('Paused "Inventory daily"')).toBeInTheDocument();
    await waitFor(() => expect(within(rowFor('Inventory daily')).getByText('Paused')).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: 'Resume Inventory daily' }));
    await waitFor(() => expect(within(rowFor('Inventory daily')).getByText('Active')).toBeInTheDocument());
  });

  it('runs a schedule now', async () => {
    const user = userEvent.setup();
    const scheduler = createFixtureSchedulerSource();
    await open(scheduler);
    await screen.findByRole('table', { name: 'Schedules' });

    await user.click(screen.getByRole('button', { name: 'Run Orders refresh now' }));
    expect(await screen.findByText('Started "Orders refresh"')).toBeInTheDocument();
    expect(scheduler.runs).toEqual(['pat\tOrders refresh\t3']);
  });

  it('deletes a schedule after confirming', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('table', { name: 'Schedules' });

    await user.click(screen.getByRole('button', { name: 'Delete Orders refresh' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete "Orders refresh"?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete schedule' }));

    await waitFor(() => expect(names()).toEqual(['Inventory daily', 'Top customers weekly']));
  });

  it('filters by owner, state and search', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('table', { name: 'Schedules' });

    await user.selectOptions(screen.getByLabelText('Owner'), 'suzy');
    expect(names()).toEqual(['Top customers weekly']);
    await user.selectOptions(screen.getByLabelText('Owner'), '');
    await user.selectOptions(screen.getByLabelText('State'), 'active');
    expect(names()).toEqual(['Orders refresh', 'Inventory daily']);
    await user.type(screen.getByRole('searchbox', { name: 'Search schedules' }), 'ktr');
    expect(names()).toEqual(['Orders refresh']);
    await user.type(screen.getByRole('searchbox', { name: 'Search schedules' }), 'zzz');
    expect(screen.getByText('No schedules match')).toBeInTheDocument();
  });

  it('warns while the scheduler is paused and can start it', async () => {
    const user = userEvent.setup();
    await open(createFixtureSchedulerSource({ status: 'paused' }));

    expect(await screen.findByText(/The scheduler is paused/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Start scheduler' }));
    expect(await screen.findByText('Scheduler started')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText(/The scheduler is paused/)).not.toBeInTheDocument());
  });

  // CWBA-397: pausing or starting the whole scheduler is for administrators; others see its state only
  it.each([
    ['en', 'Scheduler running'],
    ['de', 'Planer läuft'],
  ] as const)('shows a non-administrator the scheduler state without Pause or Start (%s)', async (language, shown) => {
    await applyLanguage(language);
    try {
      await renderApp('/schedules', createFixtureRepoSource({ administrator: false }), createFixtureSchedulerSource());
      expect(await screen.findByText(shown)).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /^(Pause scheduler|Planer anhalten|Start scheduler|Planer starten)$/ })).not.toBeInTheDocument();
    } finally {
      await applyLanguage('en');
    }
  });

  it('gives a non-administrator no Start button while the scheduler is paused (de)', async () => {
    await applyLanguage('de');
    try {
      await renderApp('/schedules', createFixtureRepoSource({ administrator: false }), createFixtureSchedulerSource({ status: 'paused' }));
      expect(await screen.findByText('Planer angehalten')).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Planer starten' })).not.toBeInTheDocument();
    } finally {
      await applyLanguage('en');
    }
  });

  it('shows an administrator the Pause button', async () => {
    await open();
    expect(await screen.findByRole('button', { name: 'Pause scheduler' })).toBeInTheDocument();
  });

  it('shows an empty state when there are no schedules', async () => {
    await open(createFixtureSchedulerSource({ jobs: [] }));
    expect(await screen.findByText('No schedules yet')).toBeInTheDocument();
    // nothing to search or filter yet (CWBA-785): only Refresh
    expect(screen.queryByRole('searchbox')).not.toBeInTheDocument();
    expect(screen.queryByRole('combobox')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Refresh' })).toBeInTheDocument();
  });
});

describe('a note from the last run (CWBA-446)', () => {
  const job = (name: string, owner: string, lineage: string) => ({
    id: `${owner}\t${name}\t1`,
    name,
    owner,
    state: 'NORMAL' as const,
    input: `/public/${name}.xview`,
    trigger: { '@type': 'simpleJobTrigger', repeatInterval: '86400', repeatCount: '-1' },
    extra: [{ name: 'lineage-id', value: lineage }],
  });

  it('shows on the owner’s own schedule only', async () => {
    const repo = createFixtureRepoSource();
    const me = (await repo.getSession()).userName;
    await repo.setUserSetting(NOTES_SETTING, JSON.stringify({ L1: { kind: 'rows-may-differ', at: '2026-12-16T12:00:00Z' }, L3: { kind: 'rows-may-differ' } }));
    const scheduler = createFixtureSchedulerSource({ jobs: [job('Noted', me, 'L1'), job('Fine', me, 'L2'), job('Other', `${me}-2`, 'L3')] });
    await renderApp('/schedules', repo, scheduler);
    await screen.findByRole('table', { name: 'Schedules' });
    expect(await within(rowFor('Noted')).findByText(/may not match the screen/)).toBeInTheDocument();
    expect(screen.getAllByText(/may not match the screen/)).toHaveLength(1);
  });

  it('shows the last scheduled summary as plain text, next to a rows warning too (CWBA-1028)', async () => {
    const repo = createFixtureRepoSource();
    const me = (await repo.getSession()).userName;
    await repo.setUserSetting(
      NOTES_SETTING,
      JSON.stringify({
        L1: { kind: 'summary', label: 'Summary written by the AI assistant (Dec 25, 2026)', text: 'Sales <b>rose</b> by $5.', at: '2026-12-25T12:00:00Z' },
        L2: { kind: 'rows-may-differ', summary: { text: 'Summary skipped: the report shows no totals' } },
        L3: { kind: 'summary', label: 'Summary written by the AI assistant', text: 'Not mine.' },
      }),
    );
    const scheduler = createFixtureSchedulerSource({ jobs: [job('Weekly', me, 'L1'), job('Daily', me, 'L2'), job('Theirs', `${me}-2`, 'L3')] });
    await renderApp('/schedules', repo, scheduler);
    await screen.findByRole('table', { name: 'Schedules' });
    const weekly = rowFor('Weekly');
    expect(await within(weekly).findByText('Sales <b>rose</b> by $5.')).toBeInTheDocument();
    expect(within(weekly).getByText(/Summary written by the AI assistant \(Dec 25, 2026\)/)).toBeInTheDocument();
    expect(within(weekly).queryByText(/may not match the screen/)).toBeNull();
    expect(weekly.querySelector('b')).toBeNull();
    const daily = rowFor('Daily');
    expect(within(daily).getByText(/may not match the screen/)).toBeInTheDocument();
    expect(within(daily).getByText('Summary skipped: the report shows no totals')).toBeInTheDocument();
    expect(screen.queryByText('Not mine.')).toBeNull();
  });

  it('reads a summary note and drops an empty one', () => {
    expect(parseNotes('{"a":{"kind":"summary","label":"L","text":"T","at":"2026-12-25T12:00:00Z"},"b":{"kind":"summary"},"c":{"kind":"rows-may-differ","summary":{"text":" "}}}')).toEqual({
      a: { kind: 'summary', summary: { label: 'L', text: 'T' } },
      c: { kind: 'rows-may-differ' },
    });
    expect(parseNotes(JSON.stringify({ a: { kind: 'summary', text: 'x'.repeat(5000) } })).a?.summary?.text).toHaveLength(2000);
  });

  it('leaves out what it can’t read', () => {
    expect(parseNotes(null)).toEqual({});
    expect(parseNotes('{oops')).toEqual({});
    expect(parseNotes('null')).toEqual({});
    expect(parseNotes('{"a":{"kind":"new-kind"},"b":null,"c":{"kind":"rows-may-differ"}}')).toEqual({ c: { kind: 'rows-may-differ' } });
    // a reason from a newer server, no time, no run
    expect(parseNotes('{"a":{"kind":"run-failed","reason":"NEW","at":"soon"}}')).toEqual({ a: { kind: 'run-failed', reason: 'other' } });
  });

  it.each([
    ['en', { kind: 'run-failed', reason: 'EXPIRED', run: 'r-7' }, /no worker was free in time.*Time: .*2026.*Run id, for your administrator: r-7/],
    ['en', { kind: 'run-failed', reason: 'NOT_ALLOWED' }, /you need the right to run transformations and jobs/],
    ['en', { kind: 'run-skipped', run: 'r-6' }, /A run was skipped.*r-6/],
    ['de', { kind: 'run-failed', reason: 'FAILED', run: 'r-7' }, /endete mit Fehlern.*Zeit: .*2026.*Lauf-ID für Ihren Administrator: r-7/],
    ['de', { kind: 'run-skipped', run: 'r-6' }, /übersprungen, weil der vorherige noch nicht beendet war/],
  ] as const)('puts a pipeline’s failed or skipped run in words (%s, %o)', async (language, note, words) => {
    const repo = createFixtureRepoSource();
    const me = (await repo.getSession()).userName;
    await repo.setUserSetting(NOTES_SETTING, JSON.stringify({ L1: { ...note, at: '2026-12-16T12:00:00Z' } }));
    await applyLanguage(language);
    try {
      await renderApp('/schedules', repo, createFixtureSchedulerSource({ jobs: [job('Load', me, 'L1')] }));
      expect(await screen.findByText(words)).toBeInTheDocument();
    } finally {
      await applyLanguage('en');
    }
  });
});

describe('scheduler API parsing', () => {
  it('reads a live 11.1 job: string numbers, jobParams pairs, tab-separated id', () => {
    const [job] = parseJobsResponse({
      job: {
        jobTrigger: {
          '@type': 'simpleJobTrigger',
          startTime: '2026-11-26T06:00:00.000-05:00',
          uiPassParam: 'DAILY',
          repeatCount: '-1',
          repeatInterval: '86400',
          timeZone: 'America/New_York',
        },
        nextRun: '2026-11-26T06:00:00.000-05:00',
        jobId: 'admin\tHelix probe - Inventory\t4151a0a6',
        userName: 'admin',
        jobName: 'Helix probe - Inventory',
        state: 'NORMAL',
        jobParams: {
          jobParams: [
            { name: 'ActionAdapterQuartzJob-StreamProvider-InputFile', value: '/public/Steel Wheels/Reports/Inventory List (report).prpt' },
          ],
        },
      },
    });
    expect(job).toMatchObject({
      id: 'admin\tHelix probe - Inventory\t4151a0a6',
      name: 'Helix probe - Inventory',
      owner: 'admin',
      state: 'active',
      inputFile: '/public/Steel Wheels/Reports/Inventory List (report).prpt',
      trigger: { type: 'simpleJobTrigger', uiPassParam: 'DAILY', timeZone: 'America/New_York' },
    });
    expect(job?.nextRun?.toISOString()).toBe('2026-11-26T11:00:00.000Z');
    expect(job?.recurrence).toMatch(/^Every day at /);
  });

  it('describes run-once, minute and weekly intervals, and falls back to the cron description', () => {
    expect(describeRecurrence({ '@type': 'simpleJobTrigger', uiPassParam: 'RUN_ONCE', repeatCount: '0', startTime: '2026-11-26T06:00:00Z' })).toMatch(/^Once, /);
    expect(describeRecurrence({ '@type': 'simpleJobTrigger', repeatInterval: '900', repeatCount: '-1' })).toBe('Every 15 minutes');
    expect(describeRecurrence({ '@type': 'simpleJobTrigger', repeatInterval: '604800', repeatCount: '-1' })).toBe('Every week');
    expect(describeRecurrence({ '@type': 'complexJobTrigger', cronDescription: 'at 07:00 on Monday' })).toBe('At 07:00 on Monday');
    // Weekly and monthly expressions the console writes are described in words; others shown as cron.
    expect(describeRecurrence({ '@type': 'cronJobTrigger', cronString: '0 0 7 ? * 2-6' })).toBe('Weekdays at 07:00');
    expect(describeRecurrence({ '@type': 'cronJobTrigger', cronString: '0 30 18 ? * 2,4,1 *' })).toBe('Mon, Wed, Sun at 18:30');
    expect(describeRecurrence({ '@type': 'cronJobTrigger', cronString: '0 0 6 15 * ?' })).toBe('Monthly on day 15 at 06:00');
    expect(describeRecurrence({ '@type': 'cronJobTrigger', cronString: '0 0 7 L * ?' })).toBe('Cron: 0 0 7 L * ?');
  });
});
