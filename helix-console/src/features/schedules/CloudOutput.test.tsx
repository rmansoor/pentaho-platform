import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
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
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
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
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
    await user.selectOptions(await within(sheet).findByLabelText('VFS connection', { selector: 'select' }), 'c1');
    await user.type(within(sheet).getByLabelText('Folder'), '../other');
    expect(within(sheet).getByRole('alert')).toHaveTextContent('A folder can’t start with / or contain ..');
    expect(within(sheet).getByRole('button', { name: 'Create schedule' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('says so when no connection is open for scheduled output', async () => {
    const { user, sheet } = await openSchedule(createFixtureSchedulerSource({ jobs: [], cloudTargets: [] }));
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
    expect(await within(sheet).findByRole('alert')).toHaveTextContent('No VFS connection is open to you for scheduled output');
  });

  it('going back to the repository keeps the folder that was chosen there', async () => {
    const { user, sheet } = await openSchedule();
    const location = within(sheet).getByLabelText('Generated content location');
    const before = (location as HTMLInputElement).value;
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
    await user.click(within(sheet).getByRole('radio', { name: 'Repository' }));
    expect(within(sheet).getByLabelText('Generated content location')).toHaveValue(before);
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
    expect(within(sheet).getByRole('radio', { name: 'VFS connection' })).toBeChecked();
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
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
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
    await user.click(within(sheet).getByRole('radio', { name: 'VFS-Verbindung' }));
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
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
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
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
    await waitFor(() => expect(scheduler.cloudCalls).toEqual(['targets']));
  });

  it('lists a typed folder once typing pauses, and a folder not there yet is created by the first run', async () => {
    const { user, sheet, scheduler } = await openSchedule();
    await user.click(within(sheet).getByRole('radio', { name: 'VFS connection' }));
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
