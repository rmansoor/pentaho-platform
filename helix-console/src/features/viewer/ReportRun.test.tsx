/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { parseJobStatus } from '../../api/report-jobs';
import { wireLinks } from './ReportViewer';

const REPORT = '/view?path=/public/Steel Wheels/Reports/Inventory List.prpt';

/** A fake reporting plugin: background runs that need `steps` status calls to finish. */
function fakeJobs({ steps = 1, finalStatus = 'FINISHED', rowLimit = false, supportAsync = true, errorMessage = 'Query timed out' } = {}) {
  const log: string[] = [];
  let polls = 0;
  let cancelled = false;
  let started: URLSearchParams | null = null;
  const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } });
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      log.push(`${method} ${url.replace(/\?.*$/, '')}`);
      if (url.endsWith('/jobs/config')) return json({ supportAsync, pollingIntervalMilliseconds: 10, dialogThresholdMilliseconds: 0 });
      if (url.endsWith('/jobs/reserveId')) return json({ reservedId: 'job-1' });
      if (url.includes('/api/csrf/token')) return new Response(null, { status: 204 });
      if (url.endsWith('/reportjob')) {
        started = new URLSearchParams(String(init?.body));
        return new Response('', { status: 200 });
      }
      if (url.endsWith('/jobs/job-1/cancel')) {
        cancelled = true;
        return new Response('', { status: 200 });
      }
      if (url.endsWith('/jobs/job-1/status')) {
        polls++;
        const status = cancelled ? 'CANCELED' : polls >= steps ? finalStatus : 'WORKING';
        return json({ status, progress: Math.min(100, polls * 30), row: polls * 10, totalRows: 40, generatedPage: polls, totalPages: 0, activity: 'AsyncGeneratingContentTitle', errorMessage: status === 'FAILED' ? errorMessage : null, isQueryLimitReached: rowLimit });
      }
      if (url.endsWith('/reporting/api/cache/clear')) return new Response(null, { status: 204 });
      return new Response('', { status: 404 });
    }),
  );
  return { log, started: () => started, wasCancelled: () => cancelled };
}

beforeEach(() => localStorage.clear());
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('Report runs in the background (CWBA-365)', () => {
  it('runs as a background job and shows its output when it finishes', async () => {
    const jobs = fakeJobs({ steps: 2 });
    await renderApp(REPORT);
    const frame = await screen.findByTitle('Inventory List');
    expect(frame.getAttribute('src')).toMatch(/^\/pentaho\/plugin\/reporting\/api\/jobs\/job-1\/content\?_=\d+$/);
    expect(jobs.started()!.get('reservedId')).toBe('job-1');
    expect(jobs.started()!.get('output-target')).toBe('table/html;page-mode=page');
    expect(jobs.started()!.getAll('line')).toEqual(['Classic Cars', 'Motorcycles', 'Ships']);
  });

  it('shows progress and cancels the run on the server', async () => {
    const user = userEvent.setup();
    const jobs = fakeJobs({ steps: 1000 });
    await renderApp(REPORT);
    const progress = await screen.findByText('Generating the output…');
    const box = progress.closest('[role="status"]') as HTMLElement;
    await waitFor(() => expect(within(box).getByText(/Row \d+ of 40/)).toBeInTheDocument());
    await user.click(within(box).getByRole('button', { name: 'Cancel' }));
    expect(await screen.findByText('You cancelled the report.')).toBeInTheDocument();
    expect(jobs.wasCancelled()).toBe(true);
    expect(screen.queryByTitle('Inventory List')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Run again' }));
    expect(jobs.log.filter((l) => l.endsWith('/reserveId'))).toHaveLength(2);
  });

  it('says why a run failed, in plain words', async () => {
    fakeJobs({ finalStatus: 'FAILED' });
    await renderApp(REPORT);
    expect(await screen.findByRole('alert')).toHaveTextContent('This report took too long to run.');
  });

  // CWBA-904: the engine's own text names the model's internal ids; a reader gets a plain sentence
  it.each([
    ['Failed to parse query'],
    ['SqlOpenFormula.ERROR_0001 - Formula [BC_ORDERS].[BC_ORDERS_STATUS] references a column that is not visible'],
  ])('a reader whose report fails getting its data gets a plain message: %s', async (engine) => {
    fakeJobs({ finalStatus: 'FAILED', errorMessage: engine });
    await renderApp(REPORT, createFixtureRepoSource({ user: 'pat', administrator: false }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("This report couldn't get its data. It may use fields you aren't allowed to see.");
    expect(alert.textContent).not.toMatch(/parse query|SqlOpenFormula|BC_ORDERS|ERROR_/);
    expect(within(alert).queryByText('Technical details')).not.toBeInTheDocument();
  });

  it("an administrator can still read the engine's text", async () => {
    const user = userEvent.setup();
    fakeJobs({ finalStatus: 'FAILED', errorMessage: 'Failed to parse query' });
    await renderApp(REPORT);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("This report couldn't get its data.");
    await user.click(within(alert).getByText('Technical details'));
    expect(within(alert).getByText('Failed to parse query')).toBeVisible();
  });

  it('any other failure is "couldn\'t be run"', async () => {
    fakeJobs({ finalStatus: 'FAILED', errorMessage: 'java.lang.IllegalStateException: layout' });
    await renderApp(REPORT, createFixtureRepoSource({ user: 'pat', administrator: false }));
    expect(await screen.findByRole('alert')).toHaveTextContent("This report couldn't be run.");
  });

  it('notes a row limit', async () => {
    fakeJobs({ rowLimit: true });
    await renderApp(REPORT);
    expect(await screen.findByRole('note')).toHaveTextContent('This report reached its row limit');
  });

  it('Refresh drops the cached data and runs again', async () => {
    const user = userEvent.setup();
    const jobs = fakeJobs();
    await renderApp(REPORT);
    await screen.findByTitle('Inventory List');
    await user.click(within(screen.getByRole('toolbar', { name: 'Report' })).getByRole('button', { name: 'Refresh' }));
    await waitFor(() => expect(jobs.log.filter((l) => l.endsWith('/reserveId'))).toHaveLength(2));
    expect(jobs.log.indexOf('POST /pentaho/plugin/reporting/api/cache/clear')).toBeGreaterThan(-1);
  });

  it('loads the report directly where the server has no background runs', async () => {
    fakeJobs({ supportAsync: false });
    await renderApp(REPORT);
    expect((await screen.findByTitle('Inventory List')).getAttribute('src')).toMatch(/^\/pentaho\/api\/repos\/.+\/report\?/);
  });
});

describe('Links in the report (RPT-12)', () => {
  function frameWith(html: string) {
    const frame = document.createElement('iframe');
    document.body.append(frame);
    frame.contentDocument!.body.innerHTML = html;
    return frame;
  }

  it('opens links to this server in a console tab, other sites in a new tab, and leaves drill-down calls alone', () => {
    const frame = frameWith(
      `<a id="same" href="${window.location.origin}/pentaho/api/repos/:public:x.prpt/viewer?a=1">Product</a>` +
        '<a id="other" href="http://images.google.com/images?q=train">Images</a>' +
        "<a id=\"drill\" href=\"javascript:void 0\">Drill</a><a id=\"anchor\" href=\"#top\">Top</a>",
    );
    const inConsole = vi.fn();
    const open = vi.spyOn(window, 'open').mockReturnValue(null);
    wireLinks(frame, inConsole);
    wireLinks(frame, inConsole); // once only

    const click = (id: string) => frame.contentDocument!.getElementById(id)!.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
    expect(click('same')).toBe(false);
    expect(inConsole).toHaveBeenCalledTimes(1);
    expect(inConsole).toHaveBeenCalledWith('/pentaho/api/repos/:public:x.prpt/viewer?a=1', 'Product');
    expect(click('other')).toBe(false);
    expect(open).toHaveBeenCalledWith('http://images.google.com/images?q=train', '_blank', 'noopener');
    expect(click('drill')).toBe(true);
    expect(click('anchor')).toBe(true);
    frame.remove();
  });
});

describe('parseJobStatus', () => {
  it('reads what the reporting plugin reports', () => {
    expect(
      parseJobStatus({ status: 'WORKING', progress: 140, row: 3, totalRows: 9, generatedPage: 2, totalPages: 5, activity: null, errorMessage: null, isQueryLimitReached: true, extra: 1 }),
    ).toEqual({ state: 'WORKING', progress: 100, row: 3, totalRows: 9, pages: 5, activity: null, error: null, rowLimitReached: true });
  });
});
