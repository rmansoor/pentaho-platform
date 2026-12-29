/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';

async function openSheet() {
  const user = userEvent.setup();
  const scheduler = createFixtureSchedulerSource({ jobs: [] });
  await renderApp('/files?path=/public/Steel Wheels/Data Integration', createFixtureRepoSource(), scheduler);
  const grid = await screen.findByRole('grid', { name: 'Files in Data Integration' });
  await user.click(within(grid).getByText('Load orders').closest('[role="row"]')!);
  const schedule = screen.getByRole('button', { name: 'Schedule' });
  await waitFor(() => expect(schedule).toHaveAttribute('aria-disabled', 'false'));
  await user.click(schedule);
  return { user, scheduler, sheet: await screen.findByRole('dialog', { name: 'New schedule' }) };
}

const nextRuns = (sheet: HTMLElement) => within(within(sheet).getByRole('region', { name: 'Next runs' })).getAllByRole('listitem').map((li) => li.textContent ?? '');

describe('Schedule sheet: more recurrences and the next runs (CWBA-33)', () => {
  it('monthly on the second Tuesday, with the next 5 runs, saved as 3#2', async () => {
    const { user, scheduler, sheet } = await openSheet();
    await user.click(within(sheet).getByRole('radio', { name: 'Monthly' }));
    await user.selectOptions(within(sheet).getByLabelText('Which week'), 'second');
    await user.selectOptions(within(sheet).getByLabelText('Which day'), 'Tuesday');
    await waitFor(() => expect(nextRuns(sheet)).toHaveLength(5));
    for (const run of nextRuns(sheet)) {
      expect(run).toMatch(/^Tuesday, /);
      const day = Number(/(\d{1,2}),? \d{4}/.exec(run)?.[1]);
      expect(day).toBeGreaterThanOrEqual(8);
      expect(day).toBeLessThanOrEqual(14);
    }
    expect(within(sheet).getByText(/Monthly on the second Tuesday at/)).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await waitFor(() => expect(scheduler.requests).toHaveLength(1));
    expect(scheduler.requests[0]!.cronJobTrigger).toMatchObject({ cronString: expect.stringMatching(/ \? \* 3#2 \*$/) });
  });

  it('yearly, every N seconds, and the Weekdays shortcut', async () => {
    const { user, sheet } = await openSheet();
    // the rarer repeats wait behind More (CWBA-785, S3)
    for (const r of ['Once', 'Daily', 'Weekly', 'Monthly']) expect(within(sheet).getByRole('radio', { name: r })).toBeInTheDocument();
    expect(within(sheet).queryByRole('radio', { name: 'Yearly' })).not.toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'More' }));
    await user.click(within(sheet).getByRole('radio', { name: 'Yearly' }));
    expect(within(sheet).queryByRole('button', { name: 'Fewer' })).not.toBeInTheDocument(); // a rare repeat is chosen: they stay
    await user.selectOptions(within(sheet).getByLabelText('Month'), 'March');
    const day = within(sheet).getByLabelText('Day of the month');
    await user.clear(day);
    await user.type(day, '14');
    await waitFor(() => expect(nextRuns(sheet).every((r) => r.includes('March 14'))).toBe(true));

    await user.click(within(sheet).getByRole('radio', { name: 'Every few seconds' }));
    const every = within(sheet).getByLabelText('Every how many seconds');
    await user.clear(every);
    await user.type(every, '30');
    expect(within(sheet).getByText(/Every 30 seconds/)).toBeInTheDocument();

    await user.click(within(sheet).getByRole('radio', { name: 'Weekly' }));
    await user.click(within(sheet).getByRole('button', { name: 'Weekdays' }));
    for (const d of ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday']) expect(within(sheet).getByRole('checkbox', { name: d })).toBeChecked();
    expect(within(sheet).getByRole('checkbox', { name: 'Saturday' })).not.toBeChecked();
  });
});
