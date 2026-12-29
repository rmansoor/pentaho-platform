/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource, SAMPLE_JOBS, type FixtureJob } from '../../api/mock/scheduler-fixture';
import { parseJobsResponse } from '../../api/scheduler-http';

/** CWBA-1130: schedules the scheduler paused because their owner lacks a plugin permission. */
describe('Schedules paused for a permission (CWBA-1130)', () => {
  const paused: FixtureJob = {
    ...SAMPLE_JOBS[0]!,
    state: 'PAUSED',
    extra: [
      { name: 'helix.pausedForPermission', value: 'pipelines.run' },
      { name: 'helix.pausedForPermissionName', value: 'Run pipelines' },
    ],
  };

  it('show the reason, can\'t be resumed or run by hand, and are counted above the list for the administrator', async () => {
    const scheduler = createFixtureSchedulerSource({ jobs: [paused, SAMPLE_JOBS[1]!] });
    await renderApp('/schedules', createFixtureRepoSource({ administrator: true }), scheduler);
    const table = await screen.findByRole('table', { name: 'Schedules' });
    const row = within(table).getByRole('rowheader', { name: /Inventory daily/ }).closest('tr')!;
    expect(within(row).getByText('Paused: needs the Run pipelines permission')).toBeInTheDocument();
    const resume = within(row).getByRole('button', { name: 'Resume Inventory daily' });
    expect(resume).toHaveAttribute('aria-disabled', 'true');
    expect(resume).toHaveAttribute('title', 'The owner needs the Run pipelines permission to run it');
    expect(within(row).getByRole('button', { name: 'Run Inventory daily now' })).toHaveAttribute('aria-disabled', 'true');
    await userEvent.setup().click(resume);
    expect(scheduler.requests).toEqual([]);
    expect(within(row).getByRole('button', { name: 'Delete Inventory daily' })).not.toHaveAttribute('aria-disabled', 'true');
    expect(
      screen.getByText(
        '1 schedule is paused because the owner lacks the Run pipelines permission. They resume by themselves when it is given back.',
      ),
    ).toBeInTheDocument();
  });

  it('reads the permission from the job parameters, its id when no name came with it', () => {
    const job = (params: Array<{ name: string; value: string }>) => ({
      job: { jobId: 'a\tb\t1', jobName: 'b', userName: 'a', state: 'PAUSED', jobParams: { jobParams: params } },
    });
    expect(parseJobsResponse(job([]))[0]!.pausedForPermission).toBeNull();
    expect(parseJobsResponse(job([{ name: 'helix.pausedForPermission', value: 'p.use' }]))[0]!.pausedForPermission).toEqual({
      id: 'p.use',
      name: 'p.use',
    });
  });
});
