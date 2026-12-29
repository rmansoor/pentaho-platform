/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { ACTION_USER } from './schedule-form';

const FOLDER = '/public/Steel Wheels/Data Integration';
const grid = () => screen.getByRole('grid', { name: 'Files in Data Integration' });
const row = (title: string) => within(grid()).getByText(title).closest('[role="row"]') as HTMLElement;

async function openFromFiles(repo = createFixtureRepoSource()) {
  const user = userEvent.setup();
  const scheduler = createFixtureSchedulerSource({ jobs: [] });
  const { router } = await renderApp(`/files?path=${FOLDER}`, repo, scheduler);
  await screen.findByRole('grid', { name: 'Files in Data Integration' });
  await user.click(row('Load orders'));
  await user.click(screen.getByRole('button', { name: 'More actions' }));
  return { user, scheduler, router };
}

describe('Run in background (CWBA-31)', () => {
  it('runs a file once, now, into the folder chosen, as the classic dialog did', async () => {
    const { user, scheduler, router } = await openFromFiles();
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    const sheet = await screen.findByRole('dialog', { name: 'Run in background' });
    expect(within(sheet).getByLabelText('Output name')).toHaveValue('Load orders');

    await user.clear(within(sheet).getByLabelText('Output name'));
    await user.type(within(sheet).getByLabelText('Output name'), 'Orders today');
    await user.selectOptions(within(sheet).getByLabelText('Add the date to the name'), 'yyyy-MM-dd');
    await user.click(within(sheet).getByText('Public'));
    await user.click(within(sheet).getByRole('checkbox', { name: 'Replace a file with the same name' }));
    await user.click(within(sheet).getByRole('button', { name: 'Run' }));

    await waitFor(() => expect(scheduler.requests).toHaveLength(1));
    const request = scheduler.requests[0]!;
    expect(request).toMatchObject({
      inputFile: `${FOLDER}/Load orders.ktr`,
      jobName: 'Orders today',
      outputFile: '/public',
      runInBackground: true,
    });
    // No trigger: the scheduler runs it now.
    expect(request).not.toHaveProperty('simpleJobTrigger');
    expect(request).not.toHaveProperty('cronJobTrigger');
    // the output's options as the scheduler reads them: typed job parameters (it ignores top-level fields)
    expect(request).not.toHaveProperty('overwriteFile');
    expect(request).not.toHaveProperty('appendDateFormat');
    expect(request.jobParameters).toEqual([
      { name: 'appendDateFormat', type: 'string', stringValue: ['yyyy-MM-dd'] },
      { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['false'] },
      { name: ACTION_USER, type: 'string', stringValue: ['admin'] },
    ]);

    // BG-02: the toast says where the output goes, and opens that folder.
    expect(await screen.findByText(/Running "Orders today" in the background; the output goes to Public/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Open folder' }));
    await waitFor(() => expect(router.state.location.search).toEqual({ path: '/public' }));
  });

  it('defaults to no date, no replacing, and the home folder', async () => {
    const { user, scheduler } = await openFromFiles();
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    const sheet = await screen.findByRole('dialog', { name: 'Run in background' });
    await user.click(within(sheet).getByRole('button', { name: 'Run' }));
    await waitFor(() => expect(scheduler.requests).toHaveLength(1));
    expect(scheduler.requests[0]).toMatchObject({ outputFile: '/home/admin' });
    expect(scheduler.requests[0]!.jobParameters).toEqual([
      { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] },
      { name: ACTION_USER, type: 'string', stringValue: ['admin'] },
    ]);
  });

  it('needs a name', async () => {
    const { user, scheduler } = await openFromFiles();
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    const sheet = await screen.findByRole('dialog', { name: 'Run in background' });
    await user.clear(within(sheet).getByLabelText('Output name'));
    expect(within(sheet).getByRole('button', { name: 'Run' })).toHaveAttribute('aria-disabled', 'true');
    expect(within(sheet).getByText('Enter a name for the output')).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Run' }));
    expect(scheduler.requests).toHaveLength(0);
  });

  it("isn't offered to someone who may not run schedules", async () => {
    await openFromFiles(createFixtureRepoSource({ permissions: { canExecuteSchedules: false } }));
    await screen.findByRole('menuitem', { name: 'Info' });
    expect(screen.queryByRole('menuitem', { name: 'Run in background' })).not.toBeInTheDocument();
  });

  it("is in the viewer's More menu for a schedulable file", async () => {
    const user = userEvent.setup();
    await renderApp(`/view?path=${FOLDER}/Load orders.ktr`);
    await user.click(await screen.findByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    expect(await screen.findByRole('dialog', { name: 'Run in background' })).toBeInTheDocument();
  });
});
