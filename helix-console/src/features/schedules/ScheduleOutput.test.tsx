/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { applyLanguage } from '../../i18n';

vi.mock('../../i18n/server', () => ({ saveServerLocale: async () => {}, fetchServerLocale: async () => null }));

/* CWBA-374: where a schedule's output goes, what it's called, a timestamp, and overwrite. */

const DI = '/public/Steel Wheels/Data Integration';

async function withTeamReports(options: Parameters<typeof createFixtureRepoSource>[0] = {}) {
  const repo = createFixtureRepoSource(options);
  await repo.createFolder('/public/Team Reports');
  return repo;
}

async function openSchedule(repo: Awaited<ReturnType<typeof withTeamReports>>, scheduler = createFixtureSchedulerSource({ jobs: [] }), label = 'Schedule') {
  const user = userEvent.setup();
  const app = await renderApp(`/files?path=${DI}`, repo, scheduler);
  const grid = await screen.findByRole('grid', { name: /in Data Integration/ });
  await user.click(within(grid).getByText('Load orders').closest('[role="row"]')!);
  const button = screen.getByRole('button', { name: label });
  await waitFor(() => expect(button).toHaveAttribute('aria-disabled', 'false'));
  await user.click(button);
  const sheet = await screen.findByRole('dialog', { name: /New schedule|Neuer Zeitplan/ });
  return { user, sheet, scheduler, ...app };
}

describe('Schedule output (CWBA-374)', () => {
  afterEach(async () => {
    await applyLanguage('en');
  });

  it('saves a report into a team folder with a timestamp and no overwrite', async () => {
    const { user, sheet, scheduler } = await openSchedule(await withTeamReports());
    expect(within(sheet).getByLabelText('Output file name')).toHaveValue('Load orders');
    expect(within(sheet).getByRole('checkbox', { name: 'Append a timestamp to the name' })).not.toBeChecked();
    expect(within(sheet).getByRole('checkbox', { name: 'Overwrite files with the same name' })).not.toBeChecked();

    await user.click(within(sheet).getByRole('checkbox', { name: 'Append a timestamp to the name' }));
    await user.selectOptions(within(sheet).getByLabelText('Timestamp format'), 'yyyyMMddHHmmss');

    await user.click(within(sheet).getByRole('button', { name: 'Browse…' }));
    const picker = await screen.findByRole('dialog', { name: 'Choose where to save the output' });
    await user.clear(within(picker).getByLabelText('Go to folder'));
    await user.type(within(picker).getByLabelText('Go to folder'), '/public/Team Reports{Enter}');
    const choose = within(picker).getByRole('button', { name: 'Choose' });
    await waitFor(() => expect(choose).toHaveAttribute('aria-disabled', 'false'));
    await user.click(choose);
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('Public / Team Reports');

    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await screen.findByText(/Scheduled "Load orders"/);
    expect(scheduler.requests.at(-1)).toMatchObject({ jobName: 'Load orders', outputFile: '/public/Team Reports' });
    // as the scheduler reads them: typed job parameters
    expect(scheduler.requests.at(-1)!.jobParameters).toEqual(
      expect.arrayContaining([
        { name: 'appendDateFormat', type: 'string', stringValue: ['yyyyMMddHHmmss'] },
        { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] },
      ]),
    );
  });

  it("doesn't let the picker choose a folder the user can't write to", async () => {
    const { user, sheet } = await openSchedule(await withTeamReports({ readOnlyFolders: ['/public/Steel Wheels'] }));
    await user.click(within(sheet).getByRole('button', { name: 'Browse…' }));
    const picker = await screen.findByRole('dialog', { name: 'Choose where to save the output' });
    await user.clear(within(picker).getByLabelText('Go to folder'));
    await user.type(within(picker).getByLabelText('Go to folder'), '/public/Steel Wheels{Enter}');
    expect(await within(picker).findByRole('alert')).toHaveTextContent("You can't save files in Public / Steel Wheels");
    expect(within(picker).getByRole('button', { name: 'Choose' })).toHaveAttribute('aria-disabled', 'true');

    await user.clear(within(picker).getByLabelText('Go to folder'));
    await user.type(within(picker).getByLabelText('Go to folder'), '/public/Nowhere{Enter}');
    expect(await within(picker).findByRole('alert')).toHaveTextContent("There's no folder Public / Nowhere");
  });

  it('keeps the location and options when the schedule is edited, and they can change', async () => {
    const scheduler = createFixtureSchedulerSource({ jobs: [] });
    const repo = await withTeamReports();
    await scheduler.createJob({
      jobName: 'Orders nightly',
      inputFile: `${DI}/Load orders.ktr`,
      outputFile: '/public/Team Reports',
      simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, startHour: 6, startMin: 0, startYear: 126, startMonth: 11, startDay: 1 },
      // as a saved schedule holds them: typed job parameters
      jobParameters: [
        { name: 'appendDateFormat', type: 'string', stringValue: ['yyyy-MM-dd'] },
        { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['false'] },
      ],
    });
    const user = userEvent.setup();
    await renderApp('/schedules', repo, scheduler);
    await user.click(await screen.findByRole('button', { name: 'Edit Orders nightly' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders nightly"' });
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('Public / Team Reports');
    expect(within(sheet).getByRole('checkbox', { name: 'Append a timestamp to the name' })).toBeChecked();
    expect(within(sheet).getByLabelText('Timestamp format')).toHaveValue('yyyy-MM-dd');
    expect(within(sheet).getByRole('checkbox', { name: 'Overwrite files with the same name' })).toBeChecked();

    await user.click(within(sheet).getByRole('checkbox', { name: 'Overwrite files with the same name' }));
    await user.click(within(sheet).getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(scheduler.requests.at(-1)).toMatchObject({ outputFile: '/public/Team Reports' }));
    // the options once each, as the scheduler reads them (not also carried over as report parameters)
    const params = scheduler.requests.at(-1)!.jobParameters as Array<{ name: string; type: string; stringValue: string[] }>;
    expect(params.filter((p) => p.name === 'appendDateFormat')).toEqual([{ name: 'appendDateFormat', type: 'string', stringValue: ['yyyy-MM-dd'] }]);
    expect(params.filter((p) => p.name === 'autoCreateUniqueFilename')).toEqual([{ name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] }]);
  });

  it("won't save to a folder the user can no longer write to, and says why", async () => {
    const scheduler = createFixtureSchedulerSource({ jobs: [] });
    const repo = await withTeamReports({ readOnlyFolders: ['/public/Team Reports'] });
    await scheduler.createJob({
      jobName: 'Orders nightly',
      inputFile: `${DI}/Load orders.ktr`,
      outputFile: '/public/Team Reports',
      simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, startHour: 6, startMin: 0, startYear: 126, startMonth: 11, startDay: 1 },
      jobParameters: [],
    });
    const user = userEvent.setup();
    await renderApp('/schedules', repo, scheduler);
    await user.click(await screen.findByRole('button', { name: 'Edit Orders nightly' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders nightly"' });
    expect(await within(sheet).findByRole('alert')).toHaveTextContent("You can't save output in Public / Team Reports. Choose another folder.");
    expect(within(sheet).getByRole('button', { name: 'Save changes' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('speaks German', async () => {
    await applyLanguage('de_DE');
    const { sheet } = await openSchedule(await withTeamReports(), undefined, 'Planen');
    expect(within(sheet).getByLabelText('Name der Ausgabedatei')).toHaveValue('Load orders');
    expect(within(sheet).getByLabelText('Ordner')).toBeInTheDocument();
    expect(within(sheet).getByRole('checkbox', { name: 'Zeitstempel an den Namen anhängen' })).toBeInTheDocument();
    expect(within(sheet).getByRole('checkbox', { name: 'Dateien mit gleichem Namen überschreiben' })).toBeInTheDocument();
    expect(within(sheet).getByRole('button', { name: 'Durchsuchen…' })).toBeInTheDocument();
  });
});
