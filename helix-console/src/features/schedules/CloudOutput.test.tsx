/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { ApiError } from '../../api/http';
import { applyLanguage, loadTexts } from '../../i18n';
import { cloudFolderProblem, cloudOutput, describeCloudOutput, parseCloudOutput } from './CloudOutput';

vi.mock('../../i18n/server', () => ({ saveServerLocale: async () => {}, fetchServerLocale: async () => null }));

/* CWBA-377: a schedule's output saved to a cloud connection instead of the repository. */

const DI = '/public/Steel Wheels/Data Integration';
const TARGETS = [
  { id: 'c1', name: 'Reports bucket', type: 's3', bucket: 'reports', folders: { '': ['daily', 'monthly'], daily: ['europe'] } },
  { id: 'c2', name: 'Finance share', type: 'azure', bucket: 'finance', users: ['tiffany'] },
];

const withCloud = () => createFixtureSchedulerSource({ jobs: [], cloudTargets: TARGETS });

async function openSchedule(scheduler = withCloud()) {
  const user = userEvent.setup();
  await renderApp(`/files?path=${DI}`, createFixtureRepoSource(), scheduler);
  const grid = await screen.findByRole('grid', { name: /in Data Integration/ });
  await user.click(within(grid).getByText('Load orders').closest('[role="row"]')!);
  const button = screen.getByRole('button', { name: /^(Schedule|Planen)$/ });
  await waitFor(() => expect(button).toHaveAttribute('aria-disabled', 'false'));
  await user.click(button);
  const sheet = await screen.findByRole('dialog', { name: /New schedule|Neuer Zeitplan/ });
  return { user, sheet, scheduler };
}

const jobParameters = (request: Record<string, unknown>) => request.jobParameters as Array<{ name: string; type: string; stringValue: string[] }>;

// the helpers below read schedules.* texts directly (they're loaded on demand since #177)
beforeAll(() => loadTexts('schedules'));

describe('Scheduled output to a cloud connection (CWBA-377)', () => {
  afterEach(async () => {
    await applyLanguage('en');
  });

  it('saves to a folder under a connection, browsed, with the output options as the scheduler reads them', async () => {
    const { user, sheet, scheduler } = await openSchedule();
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    // only the connections open to the owner (admin here; c2 is shared with tiffany only)
    const connection = within(sheet).getByLabelText('VFS connection', { selector: 'select' });
    await waitFor(() => expect(within(connection).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a VFS connection', 'Reports bucket']));
    expect(within(sheet).getByRole('button', { name: 'Create schedule' })).toHaveAttribute('aria-disabled', 'true');

    await user.selectOptions(connection, 'c1');
    await user.click(await within(sheet).findByRole('button', { name: 'Open daily' }));
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('daily');
    expect(await within(sheet).findByRole('button', { name: 'Open europe' })).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Up one folder' }));
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('');
    // typing works too
    await user.type(within(sheet).getByLabelText('Folder'), 'daily/europe');
    expect(sheet).toHaveTextContent('isn’t attached to emails');

    await user.click(within(sheet).getByRole('checkbox', { name: 'Overwrite files with the same name' }));
    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await screen.findByText(/Scheduled "Load orders"/);
    const request = scheduler.requests.at(-1)!;
    expect(request.outputFile).toBe('cloud:c1/daily/europe');
    expect(jobParameters(request)).toContainEqual({ name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['false'] });
  });

  it("refuses a folder that would leave the connection's root, before asking the server", async () => {
    const { user, sheet } = await openSchedule();
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    await user.selectOptions(await within(sheet).findByLabelText('VFS connection', { selector: 'select' }), 'c1');
    await user.type(within(sheet).getByLabelText('Folder'), '../other');
    expect(within(sheet).getByRole('alert')).toHaveTextContent('A folder can’t start with / or contain ..');
    expect(within(sheet).getByRole('button', { name: 'Create schedule' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('says so when no connection is open for scheduled output', async () => {
    const { user, sheet } = await openSchedule(createFixtureSchedulerSource({ jobs: [], cloudTargets: [] }));
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    expect(await within(sheet).findByRole('alert')).toHaveTextContent('No VFS connection is open to you for scheduled output');
  });

  it('going back to the repository keeps the folder that was chosen there', async () => {
    const { user, sheet } = await openSchedule();
    const location = within(sheet).getByLabelText('Folder');
    const before = (location as HTMLInputElement).value;
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    await user.click(within(sheet).getByRole('radio', { name: 'Helix folder' }));
    expect(within(sheet).getByLabelText('Folder')).toHaveValue(before);
  });

  it('an edit keeps the cloud target', async () => {
    const scheduler = withCloud();
    await scheduler.createJob({
      jobName: 'Orders nightly',
      inputFile: `${DI}/Load orders.ktr`,
      outputFile: 'cloud:c1/daily',
      simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, startHour: 6, startMin: 0, startYear: 126, startMonth: 11, startDay: 1 },
      jobParameters: [],
    });
    const user = userEvent.setup();
    await renderApp('/schedules', createFixtureRepoSource(), scheduler);
    await user.click(await screen.findByRole('button', { name: 'Edit Orders nightly' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders nightly"' });
    expect(within(sheet).getByRole('radio', { name: 'Cloud storage' })).toBeChecked();
    await waitFor(() => expect(within(sheet).getByLabelText('VFS connection', { selector: 'select' })).toHaveValue('c1'));
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('daily');
    await user.click(within(sheet).getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(scheduler.requests.at(-1)!.outputFile).toBe('cloud:c1/daily'));
  });

  it('Run in background can save to a cloud connection, and says where', async () => {
    const scheduler = withCloud();
    const user = userEvent.setup();
    await renderApp(`/files?path=${DI}`, createFixtureRepoSource(), scheduler);
    const grid = await screen.findByRole('grid', { name: 'Files in Data Integration' });
    await user.click(within(grid).getByText('Load orders').closest('[role="row"]')!);
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    const sheet = await screen.findByRole('dialog', { name: 'Run in background' });
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    await user.selectOptions(await within(sheet).findByLabelText('VFS connection', { selector: 'select' }), 'c1');
    await user.click(await within(sheet).findByRole('button', { name: 'Open monthly' }));
    await user.click(within(sheet).getByRole('button', { name: 'Run' }));
    await waitFor(() => expect(scheduler.requests).toHaveLength(1));
    expect(scheduler.requests[0]!.outputFile).toBe('cloud:c1/monthly');
    expect(await screen.findByText(/the output goes to Reports bucket \/ monthly/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Open folder' })).not.toBeInTheDocument();
  });

  it('speaks German', async () => {
    await applyLanguage('de_DE');
    const { user, sheet } = await openSchedule();
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud-Speicher' }));
    expect(await within(sheet).findByLabelText('VFS-Verbindung', { selector: 'select' })).toBeInTheDocument();
    expect(sheet).toHaveTextContent('werden nicht an E-Mails angehängt');
  });
});

describe('VFS connection targets, as they change (CWBA-377 review)', () => {
  afterEach(async () => {
    await applyLanguage('en');
  });

  it("says why when the connections can't be listed", async () => {
    const { user, sheet } = await openSchedule(createFixtureSchedulerSource({ jobs: [], cloudTargetsFail: true }));
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    expect(await within(sheet).findByRole('alert')).toHaveTextContent("Couldn't list the VFS connections");
  });

  it('a stored target the owner may no longer use stays, is said, and blocks saving until another is chosen', async () => {
    const scheduler = withCloud();
    await scheduler.createJob({
      jobName: 'Orders nightly',
      inputFile: `${DI}/Load orders.ktr`,
      outputFile: 'cloud:revoked/daily',
      simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, startHour: 6, startMin: 0, startYear: 126, startMonth: 11, startDay: 1 },
      jobParameters: [],
    });
    const user = userEvent.setup();
    await renderApp('/schedules', createFixtureRepoSource(), scheduler);
    await user.click(await screen.findByRole('button', { name: 'Edit Orders nightly' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders nightly"' });
    const select = await within(sheet).findByLabelText('VFS connection', { selector: 'select' });
    await waitFor(() => expect(select).toHaveValue('revoked'));
    expect(within(sheet).getByRole('alert')).toHaveTextContent('isn’t open to the schedule’s owner for scheduled output any more');
    expect(within(sheet).getByRole('button', { name: 'Save changes' })).toHaveAttribute('aria-disabled', 'true');

    await user.selectOptions(select, 'c1');
    await waitFor(() => expect(within(sheet).getByRole('button', { name: 'Save changes' })).toHaveAttribute('aria-disabled', 'false'));
  });

  it('Run in background asks for the connections only once a VFS connection is chosen', async () => {
    const scheduler = withCloud();
    const user = userEvent.setup();
    await renderApp(`/files?path=${DI}`, createFixtureRepoSource(), scheduler);
    const grid = await screen.findByRole('grid', { name: 'Files in Data Integration' });
    await user.click(within(grid).getByText('Load orders').closest('[role="row"]')!);
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Run in background' }));
    const sheet = await screen.findByRole('dialog', { name: 'Run in background' });
    expect(scheduler.cloudCalls).toEqual([]);
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    await waitFor(() => expect(scheduler.cloudCalls).toEqual(['targets']));
  });

  it('lists a typed folder once typing pauses, and a folder not there yet is created by the first run', async () => {
    const { user, sheet, scheduler } = await openSchedule();
    await user.click(within(sheet).getByRole('radio', { name: 'Cloud storage' }));
    await user.selectOptions(await within(sheet).findByLabelText('VFS connection', { selector: 'select' }), 'c1');
    await within(sheet).findByRole('button', { name: 'Open daily' });
    const before = scheduler.cloudCalls.filter((c) => c.startsWith('folders')).length;
    await user.type(within(sheet).getByLabelText('Folder'), 'archive2027');
    expect(await within(sheet).findByText('This folder isn’t there yet: the first run creates it.')).toBeInTheDocument();
    // one listing for the whole name, not one per keystroke
    expect(scheduler.cloudCalls.filter((c) => c.startsWith('folders')).length - before).toBe(1);
    expect(within(sheet).queryByRole('alert')).not.toBeInTheDocument();
    expect(within(sheet).getByRole('button', { name: 'Create schedule' })).toHaveAttribute('aria-disabled', 'false');
  });
});

describe('VFS connections in the output folder browser (CWBA-519)', () => {
  afterEach(async () => {
    await applyLanguage('en');
  });

  const browse = async (user: ReturnType<typeof userEvent.setup>, sheet: HTMLElement) => {
    await user.click(within(sheet).getByRole('button', { name: 'Browse…' }));
    return screen.findByRole('dialog', { name: 'Choose where to save the output' });
  };
  const item = (picker: HTMLElement, path: string) => picker.querySelector<HTMLElement>(`[data-path="${path}"]`)!;
  const label = (picker: HTMLElement, name: string) => within(within(picker).getByRole('tree')).getByText(name);
  const open = async (user: ReturnType<typeof userEvent.setup>, picker: HTMLElement, path: string) => {
    await waitFor(() => expect(item(picker, path)).toBeInTheDocument());
    item(picker, path).focus();
    await user.keyboard('{ArrowRight}');
  };

  it('shows the connections shared with the owner next to the repository; a folder chosen there sets connection and folder', async () => {
    const { user, sheet, scheduler } = await openSchedule();
    const picker = await browse(user, sheet);
    await open(user, picker, 'cloud:');
    expect(label(picker, 'Reports bucket')).toBeInTheDocument();
    expect(picker).not.toHaveTextContent('Finance share');
    // folders are asked for only when their connection is opened
    expect(scheduler.cloudCalls).toEqual(['targets']);
    await open(user, picker, 'cloud:c1');
    await waitFor(() => expect(item(picker, 'cloud:c1/daily')).toBeInTheDocument());
    expect(scheduler.cloudCalls).toEqual(['targets', 'folders c1 ']);
    await open(user, picker, 'cloud:c1/daily');
    await waitFor(() => expect(item(picker, 'cloud:c1/daily/europe')).toBeInTheDocument());
    await user.click(label(picker, 'europe'));
    expect(picker).toHaveTextContent('Reports bucket / daily / europe');
    await user.click(within(picker).getByRole('button', { name: 'Choose' }));

    expect(within(sheet).getByRole('radio', { name: 'Cloud storage' })).toBeChecked();
    await waitFor(() => expect(within(sheet).getByLabelText('VFS connection', { selector: 'select' })).toHaveValue('c1'));
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('daily/europe');
    // with the name, timestamp and overwrite options (CWBA-374)
    await user.click(within(sheet).getByRole('checkbox', { name: 'Append a timestamp to the name' }));
    await user.click(within(sheet).getByRole('checkbox', { name: 'Overwrite files with the same name' }));
    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await screen.findByText(/Scheduled "Load orders"/);
    const request = scheduler.requests.at(-1)!;
    expect(request.outputFile).toBe('cloud:c1/daily/europe');
    expect(jobParameters(request)).toContainEqual({ name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['false'] });
    expect(jobParameters(request).some((p) => p.name === 'appendDateFormat')).toBe(true);
  });

  it("the connection's root can be chosen; the heading can't", async () => {
    const { user, sheet, scheduler } = await openSchedule();
    const picker = await browse(user, sheet);
    await waitFor(() => expect(item(picker, 'cloud:')).toBeInTheDocument());
    await user.click(label(picker, 'VFS connections'));
    expect(item(picker, 'cloud:')).not.toHaveAttribute('aria-selected');
    await user.click(label(picker, 'Reports bucket'));
    expect(item(picker, 'cloud:c1')).toHaveAttribute('aria-selected', 'true');
    await user.click(within(picker).getByRole('button', { name: 'Choose' }));
    await waitFor(() => expect(within(sheet).getByRole('button', { name: 'Create schedule' })).toHaveAttribute('aria-disabled', 'false'));
    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await waitFor(() => expect(scheduler.requests.at(-1)?.outputFile).toBe('cloud:c1'));
  });

  it.each([
    ['nothing is shared with the owner', { cloudTargets: [TARGETS[1]!] }],
    ['the server has no VFS connections', { cloudTargetsFail: true }],
  ])('shows only the repository when %s', async (_, options) => {
    const { user, sheet, scheduler } = await openSchedule(createFixtureSchedulerSource({ jobs: [], ...options }));
    const picker = await browse(user, sheet);
    await waitFor(() => expect(scheduler.cloudCalls).toContain('targets'));
    await waitFor(() => expect(within(picker).getByRole('button', { name: 'Choose' })).toHaveAttribute('aria-disabled', 'false'));
    expect(item(picker, 'cloud:')).toBeNull();
    expect(picker).not.toHaveTextContent('Finance share');
  });

  it("says why a connection's folders can't be listed", async () => {
    const scheduler = withCloud();
    scheduler.cloudOutputFolders = async () => {
      throw new ApiError(422, '/cloud-output/folders', "The folder couldn't be read: there is no bucket reports");
    };
    const { user, sheet } = await openSchedule(scheduler);
    const picker = await browse(user, sheet);
    await open(user, picker, 'cloud:');
    await open(user, picker, 'cloud:c1');
    expect(await within(picker).findByText(/Couldn't list the folders: .*there is no bucket reports/)).toBeInTheDocument();
  });

  it('opens at the folder of the schedule being edited, and a repository folder can be chosen instead', async () => {
    const scheduler = withCloud();
    await scheduler.createJob({
      jobName: 'Orders nightly',
      inputFile: `${DI}/Load orders.ktr`,
      outputFile: 'cloud:c1/daily/europe',
      simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, startHour: 6, startMin: 0, startYear: 126, startMonth: 11, startDay: 1 },
      jobParameters: [],
    });
    const user = userEvent.setup();
    await renderApp('/schedules', createFixtureRepoSource(), scheduler);
    await user.click(await screen.findByRole('button', { name: 'Edit Orders nightly' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders nightly"' });
    await within(sheet).findByLabelText('Folder');
    const picker = await browse(user, sheet);
    await waitFor(() => expect(item(picker, 'cloud:c1/daily/europe')).toHaveAttribute('aria-selected', 'true'));
    expect(within(picker).getByLabelText('Go to folder')).toHaveValue('');
    await user.click(label(picker, 'Public'));
    await waitFor(() => expect(within(picker).getByRole('button', { name: 'Choose' })).toHaveAttribute('aria-disabled', 'false'));
    await user.click(within(picker).getByRole('button', { name: 'Choose' }));
    expect(within(sheet).getByRole('radio', { name: 'Helix folder' })).toBeChecked();
    await user.click(within(sheet).getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(scheduler.requests.at(-1)!.outputFile).toBe('/public'));
  });
});

describe('cloud output paths', () => {
  it('are read and written as the server names them', () => {
    expect(parseCloudOutput('cloud:c1/daily/europe')).toEqual({ connectionId: 'c1', folder: 'daily/europe' });
    expect(parseCloudOutput('cloud:c1')).toEqual({ connectionId: 'c1', folder: '' });
    expect(parseCloudOutput('/home/admin')).toBeNull();
    expect(cloudOutput('c1', '/daily/')).toBe('cloud:c1/daily');
    expect(cloudOutput('c1', '')).toBe('cloud:c1');
    expect(describeCloudOutput('cloud:c1/daily/europe', [{ id: 'c1', name: 'Reports bucket', type: 's3', bucket: 'r' }])).toBe('Reports bucket / daily / europe');
    for (const bad of ['../x', 'a/../b', '/abs', 'a\\b', '%2e%2e']) expect(cloudFolderProblem(bad), bad).not.toBeNull();
    expect(cloudFolderProblem('daily/europe')).toBeNull();
  });
});
