/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderPage } from '../test/render-page';
import { createFixtureTraySource, type TrayFixtureMode } from '../api/mock/tray-fixture';
import type { TrayWorker } from '../api/tray';
import { applyLanguage } from '../i18n';

afterEach(() => applyLanguage('en'));

async function openTrayPage(mode: TrayFixtureMode = 'normal') {
  const user = userEvent.setup();
  await renderPage(createFixtureTraySource({ mode }));
  return user;
}

const rowNames = (table: HTMLElement) =>
  within(table).getAllByRole('row').slice(1).map((r) => within(r).getByRole('rowheader').querySelector('span > span')!.textContent);

describe('Tray page', () => {
  it('summarises the environment and lists every worker', async () => {
    await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    expect(rowNames(table)).toEqual(['etl-box (9.4)', 'worker-01', 'worker-02', 'worker-03', 'worker-04', 'worker-05', 'worker-06']);

    const summary = screen.getByRole('heading', { name: 'Execution environment' }).closest('div')!.parentElement!;
    expect(within(summary).getByText('Slots in use').nextSibling).toHaveTextContent('4 of 10');
    expect(within(summary).getByText('Waiting for approval')).toBeInTheDocument();

    const w1 = within(table).getByRole('rowheader', { name: /worker-01/ }).closest('tr')!;
    expect(w1).toHaveTextContent('Online');
    expect(w1).toHaveTextContent('https://worker-01.internal:8081');
    expect(w1).toHaveTextContent('3 / 4');
    expect(w1).toHaveTextContent('region=eu-west');

    const legacy = within(table).getByRole('rowheader', { name: /etl-box/ }).closest('tr')!;
    expect(within(legacy).getByText('Legacy')).toBeInTheDocument();
    expect(legacy).toHaveTextContent('Never');
  });

  it('warns about stale workers and marks their heartbeat late', async () => {
    await openTrayPage();
    expect(await screen.findByText('1 worker has missed heartbeats. Check it before sending work.')).toBeInTheDocument();
    const table = screen.getByRole('table', { name: 'Workers' });
    const stale = within(table).getByRole('rowheader', { name: /worker-03/ }).closest('tr')!;
    expect(within(stale).getByTitle('Late: missed 3 heartbeats')).toBeInTheDocument();
    const offline = within(table).getByRole('rowheader', { name: /worker-04/ }).closest('tr')!;
    expect(within(offline).queryByTitle('Late: missed 3 heartbeats')).toBeNull();
  });

  it('filters by state, label and text, and clears the filters', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });

    await user.selectOptions(screen.getByLabelText('State'), 'STALE');
    expect(rowNames(table)).toEqual(['worker-03']);
    await user.selectOptions(screen.getByLabelText('State'), '');

    await user.click(within(table).getAllByTitle('Show only workers labelled tier=heavy')[0]!);
    expect(rowNames(table)).toEqual(['worker-01', 'worker-02', 'worker-06']);
    await user.click(screen.getByRole('button', { name: 'Stop filtering on tier=heavy' }));

    await user.type(screen.getByLabelText('Search workers'), 'zzz');
    expect(screen.getByText('No workers match these filters')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(rowNames(screen.getByRole('table', { name: 'Workers' }))).toHaveLength(7);
  });

  it('sorts by state, with workers that need attention first', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'State' }));
    expect(rowNames(table).slice(0, 3)).toEqual(['worker-03', 'worker-04', 'worker-05']);
    expect(within(table).getByRole('columnheader', { name: /State/ })).toHaveAttribute('aria-sort', 'ascending');
  });

  it('opens a worker with its figures and state history', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-02' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-02' });
    expect(within(sheet).getByText('carte-worker-21ab')).toBeInTheDocument();
    expect(within(sheet).getByText('Draining')).toBeInTheDocument();
    const history = await within(sheet).findByRole('list', { name: 'State history' });
    const items = within(history).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('Online → Draining');
    expect(items[0]).toHaveTextContent('drained by admin · admin');
    expect(items[1]).toHaveTextContent('Online');
  });

  it('shows addresses as text: nothing on the page leads to Carte (CWDI-246)', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await screen.findByRole('table', { name: 'Runs' });
    expect(table).toHaveTextContent('https://worker-01.internal:8081');
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-01' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-01' });
    expect(within(sheet).getByText('https://worker-01.internal:8081')).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Copy the address' }));
    expect(await navigator.clipboard.readText()).toBe('https://worker-01.internal:8081');
    expect(document.querySelector('a, [target=_blank]')).toBeNull();
    expect(window.location.href).not.toContain('internal');
  });

  it('shows the legacy worker without figures', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for etl-box (9.4)' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker etl-box (9.4)' });
    expect(within(sheet).getByText(/No figures yet/)).toBeInTheDocument();
  });

  it('explains the setup when Tray is not configured', async () => {
    await openTrayPage('disabled');
    expect(await screen.findByRole('heading', { name: 'Tray isn’t set up on this server' })).toBeInTheDocument();
    expect(await screen.findByLabelText('Tray address')).toBeInTheDocument(); // CWBA-901: a form, not a file to edit
    expect(screen.queryByText(/tray\.adminToken=/)).toBeNull();
    expect(screen.getByText(/<tray>/)).toBeInTheDocument();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('names the missing setting when the configuration is incomplete', async () => {
    await openTrayPage('incomplete');
    expect(await screen.findByRole('heading', { name: 'Tray settings are incomplete' })).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Fix the settings below: tray.adminToken is not set.');
  });

  it('says so when Tray is down, without hiding Try again', async () => {
    await openTrayPage('unreachable');
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Tray can’t be reached');
    expect(alert).toHaveTextContent('https://tray.internal:8443');
    expect(within(alert).getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('points at the admin token when Tray refuses the server', async () => {
    await openTrayPage('auth-failed');
    expect(await screen.findByRole('alert')).toHaveTextContent('Tray refused this server');
  });

  it('tells how to add the first worker', async () => {
    await openTrayPage('empty');
    expect(await screen.findByText('No workers registered yet')).toBeInTheDocument();
    expect(screen.getByText(/TRAY_URL and TRAY_TOKEN/)).toBeInTheDocument();
  });

  it('is translated into German', async () => {
    await applyLanguage('de_DE');
    await renderPage(createFixtureTraySource());
    const table = await screen.findByRole('table', { name: 'Worker' });
    expect(within(table).getByRole('columnheader', { name: /Letztes Lebenszeichen/ })).toBeInTheDocument();
    expect(screen.getByText('Ausführungsumgebung')).toBeInTheDocument();
    expect(screen.getByText(/1 Worker hat Lebenszeichen verpasst/)).toBeInTheDocument();
  });

  it('flags workers whose plugin still needs the shared Carte login (CWDI-217)', async () => {
    await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    const old = within(table).getByRole('rowheader', { name: /worker-04/ }).closest('tr')!;
    expect(within(old).getByText('Shared login')).toHaveAttribute('title', expect.stringContaining('tray.carte.username'));
    const signing = within(table).getByRole('rowheader', { name: /worker-01/ }).closest('tr')!;
    expect(within(signing).queryByText('Shared login')).toBeNull();
    const legacy = within(table).getByRole('rowheader', { name: /etl-box/ }).closest('tr')!;
    expect(within(legacy).queryByText('Shared login')).toBeNull();
  });

  describe('a worker Tray sends no jobs (CWDI-236)', () => {
    const NO_WAY = 'Tray has no way to sign in to this worker: its Tray plugin is older than CWDI-217 and ';
    async function openWith(dispatchProblem: string | undefined) {
      const source = createFixtureTraySource();
      const mark = <W extends TrayWorker>(w: W): W => (w.name === 'worker-04' ? { ...w, dispatchProblem } : w);
      await renderPage({
        ...source,
        listWorkers: async (s) => (await source.listWorkers(s)).map(mark),
        getWorker: async (id, s) => mark(await source.getWorker(id, s)),
      });
      await screen.findAllByRole('table');
      return { user: userEvent.setup(), table: screen.getAllByRole('table')[0]! };
    }

    it.each([
      ['tray.carte.username is empty', /none is set/],
      ["tray.workers.allowed-cidrs is empty, so Tray doesn't send it the shared Carte login", /no ranges are set/],
      ["its address isn't https, so Tray doesn't send it the shared Carte login unless tray.carte.allow-http=true", /not https/],
    ])('explains "%s" and what to do', async (problem, text) => {
      const { user, table } = await openWith(NO_WAY + problem);
      expect(screen.getByText(/^1 worker gets no jobs from Tray/)).toBeInTheDocument();
      const row = within(table).getByRole('rowheader', { name: /worker-04/ }).closest('tr')!;
      expect(within(row).getByText('No jobs')).toHaveAttribute('title', expect.stringMatching(text));
      expect(within(row).queryByText('Shared login')).toBeNull();
      await user.click(within(table).getByRole('button', { name: 'Open details for worker-04' }));
      const notice = within(await screen.findByRole('dialog')).getByRole('region', { name: 'Tray sends this worker no jobs' });
      expect(notice).toHaveTextContent(text);
      expect(notice).toHaveTextContent('upgrade the Tray plugin and Carte');
      expect(notice).not.toHaveTextContent('CWDI');
    });

    it('shows a reason it does not know as Tray wrote it, as text', async () => {
      const { user, table } = await openWith('Something <b>new</b> is wrong');
      await user.click(within(table).getByRole('button', { name: 'Open details for worker-04' }));
      const notice = within(await screen.findByRole('dialog')).getByRole('region', { name: 'Tray sends this worker no jobs' });
      expect(notice).toHaveTextContent('Something <b>new</b> is wrong');
      expect(notice).not.toHaveTextContent('Best fix');
    });

    it('says nothing when Tray reports no problem', async () => {
      await openWith(undefined);
      expect(screen.queryByText('No jobs')).toBeNull();
      expect(screen.queryByText(/no jobs from Tray/)).toBeNull();
    });

    it('is translated into German', async () => {
      await applyLanguage('de');
      const { user, table } = await openWith(`${NO_WAY}tray.carte.username is empty`);
      expect(screen.getByText(/^1 Worker bekommt keine Jobs von Tray/)).toBeInTheDocument();
      await user.click(within(table).getAllByRole('button', { name: /worker-04/ })[0]!);
      expect(within(await screen.findByRole('dialog')).getByRole('region', { name: 'Tray sendet diesem Worker keine Jobs' })).toHaveTextContent('Carte-Konto');
    });
  });

  it("charts a worker's load, heap, slots and threads, with a crosshair, ranges and a table (CWDI-176)", async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-01' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-01' });

    const load = await within(sheet).findByRole('group', { name: /^Load average over time/ });
    for (const name of ['Heap used', 'Slots in use', 'Threads']) {
      expect(within(sheet).getByRole('group', { name: new RegExp(`^${name} over time`) })).toBeInTheDocument();
    }
    expect(within(sheet).getByText(/Averages per 1m step/)).toBeInTheDocument();

    load.focus();
    await user.keyboard('{ArrowLeft}');
    const tip = within(load.closest('figure')!).getByRole('status');
    expect(tip).toHaveTextContent(/average \d+\.\d\d · peak \d+\.\d\d/);
    // The crosshair is shared: the other charts show the same moment.
    expect(within(within(sheet).getByRole('group', { name: /^Threads over time/ }).closest('figure')!).getByRole('status')).toBeInTheDocument();
    await user.keyboard('{Escape}');
    expect(within(load.closest('figure')!).queryByRole('status')).toBeNull();

    await user.click(within(sheet).getByRole('button', { name: 'Week' }));
    expect(await within(sheet).findByText(/Averages per 1h step/)).toBeInTheDocument();
    expect(within(sheet).getByRole('button', { name: 'Week' })).toHaveAttribute('aria-pressed', 'true');

    await user.click(within(sheet).getByText('Show as a table'));
    const rows = within(within(sheet).getByRole('table', { name: 'Over time' })).getAllByRole('row');
    expect(rows.length).toBeGreaterThan(20);
  });

  it('says so when a worker has no heartbeats in the period, and shows no charts for legacy workers', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-02' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-02' });
    expect(await within(sheet).findByText('No heartbeats in this period.')).toBeInTheDocument();
    await user.click(within(sheet).getAllByRole('button', { name: 'Close' })[0]!);

    await user.click(within(table).getByRole('button', { name: 'Open details for etl-box (9.4)' }));
    const legacy = await screen.findByRole('dialog', { name: 'Worker etl-box (9.4)' });
    expect(within(legacy).queryByRole('heading', { name: 'Over time' })).toBeNull();
  });

  it('lists runs newest first, filters them and pages through them (CWDI-177)', async () => {
    const user = await openTrayPage();
    const runs = await screen.findByRole('table', { name: 'Runs' });
    expect(within(runs).getAllByRole('row')).toHaveLength(51);
    expect(screen.getByText('50 runs shown')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Show more' }));
    expect(await screen.findByText('100 runs shown')).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Run state'), 'failed');
    expect(await screen.findByText('27 runs shown')).toBeInTheDocument();
    expect(within(screen.getByRole('table', { name: 'Runs' })).queryByText('Finished')).toBeNull();
  });

  it("leads from the failed runs it counts to exactly those, by Tray's clock (CWDI-246)", async () => {
    const source = createFixtureTraySource();
    const listRuns = vi.fn(source.listRuns);
    const at = new Date(Date.now() - 3 * 60_000).toISOString(); // Tray's clock is three minutes behind
    await renderPage({ ...source, listRuns, getEnvironment: async () => ({ ...(await source.getEnvironment()), at }) });
    const user = userEvent.setup();
    const count = await screen.findByRole('button', { name: '6 failed runs in the last 24 hours: show the list' });
    await user.click(count);
    expect(await screen.findByText(`${count.textContent} runs shown`)).toBeInTheDocument();
    expect(listRuns).toHaveBeenCalledWith({ state: 'failed', from: new Date(Date.parse(at) - 86_400_000).toISOString() }, null, expect.anything());
    expect(screen.getByRole('heading', { name: 'Runs' })).toHaveFocus();
    expect(screen.getByLabelText('Started')).toHaveValue('24h');

    // The second click: the reason, in full.
    await user.click(within(screen.getByRole('table', { name: 'Runs' })).getAllByRole('button', { name: /^Open / })[0]!);
    const reason = within(await screen.findByRole('dialog', { name: /^Run of / })).getByRole('region', { name: 'Why it failed' });
    expect(within(reason).getByRole('button', { name: 'Copy the error' })).toBeInTheDocument();
  });

  describe("a worker's runs (CWDI-246)", () => {
    const openWorker = async (name: string) => {
      const user = await openTrayPage();
      const table = await screen.findByRole('table', { name: 'Workers' });
      await user.click(within(table).getByRole('button', { name: `Open details for ${name}` }));
      return { user, sheet: await screen.findByRole('dialog', { name: `Worker ${name}` }) };
    };

    it('are in its panel, running ones first', async () => {
      const { user, sheet } = await openWorker('worker-01');
      const running = await within(sheet).findByRole('list', { name: 'Running now' });
      expect(within(running).getAllByRole('button').map((b) => b.getAttribute('aria-label'))).toEqual([
        expect.stringMatching(/^Open fact_sales: Running, running \d+ min$/),
        expect.stringMatching(/^Open dim_customer: Running/),
        expect.stringMatching(/^Open score_leads: Running/),
      ]);
      const recent = within(sheet).getByRole('list', { name: 'Recent runs' });
      expect(running.compareDocumentPosition(recent) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      expect(within(recent).getAllByRole('button')).toHaveLength(10);
      expect(within(recent).queryByText('Running')).toBeNull();
      await user.click(within(sheet).getByRole('button', { name: 'Show more' }));
      expect(within(recent).getAllByRole('button')).toHaveLength(20);
    });

    it('include one still going that is older than the latest fifty', async () => {
      const source = createFixtureTraySource();
      const old = { ...(await source.listRuns({ workerId: 'carte-worker-7f9c', state: 'running' }, null)).runs[0]!, carteId: 'old', name: 'nightly', startedAt: '2020-01-01T00:00:00Z' };
      await renderPage({
        ...source,
        listRuns: async (q, c) => {
          const page = await source.listRuns(q, c);
          return q.workerId === 'carte-worker-7f9c' && q.state === 'running' ? { ...page, runs: [...page.runs, old] } : page;
        },
      });
      await userEvent.click(await screen.findByRole('button', { name: 'Open details for worker-01' }));
      expect(await screen.findByRole('button', { name: /^Open nightly: Running/ })).toBeInTheDocument();
    });

    it('open over the panel, and Back returns to it as it was', async () => {
      const { user, sheet } = await openWorker('worker-01');
      const recent = await within(sheet).findByRole('list', { name: 'Recent runs' });
      await user.click(within(sheet).getByRole('button', { name: 'Show more' }));
      const button = within(recent).getAllByRole('button')[12]!;
      await user.click(button);
      const run = await screen.findByRole('dialog', { name: /^Run of / });
      expect(window.location.hash).toMatch(/^#\/workers\/carte-worker-7f9c\/runs\/[0-9a-f-]+$/);
      expect(await within(run).findByRole('log')).toBeInTheDocument();

      await user.click(within(run).getByRole('button', { name: 'Back to worker-01' }));
      await vi.waitFor(() => expect(screen.queryByRole('dialog', { name: /^Run of / })).toBeNull());
      expect(window.location.hash).toBe('#/workers/carte-worker-7f9c');
      // The same panel, not a new one: what was unfolded still is.
      expect(button).toBeInTheDocument();
      expect(within(recent).getAllByRole('button')).toHaveLength(20);
    });

    it.each([
      ['etl-box (9.4)', /Install the Tray plugin/],
      ['worker-03', /Update Carte and its Tray plugin/],
    ])('say what %s needs before it can deliver logs', async (name, text) => {
      const { user, sheet } = await openWorker(name);
      expect(within(sheet).getByRole('note', { name: 'No logs from this worker' })).toHaveTextContent(text);
      await user.click(within(await within(sheet).findByRole('list', { name: 'Recent runs' })).getAllByRole('button')[0]!);
      const run = await screen.findByRole('dialog', { name: /^Run of / });
      expect(await within(run).findByRole('note', { name: 'No logs from this worker' })).toHaveTextContent(text);
      expect(within(run).queryByRole('log')).toBeNull();
    });
  });

  describe('the address (CWDI-246)', () => {
    const go = (hash: string) =>
      act(async () => {
        window.location.hash = hash;
        await new Promise((r) => setTimeout(r, 20));
      });

    it('opens a run from a shared link, over its worker', async () => {
      const { runs } = await createFixtureTraySource().listRuns({ workerId: 'carte-worker-7f9c', limit: 500 }, null);
      const last = runs.at(-1)!;
      window.history.replaceState(null, '', `/#/workers/carte-worker-7f9c/runs/${last.carteId}`);
      await openTrayPage();
      const run = await screen.findByRole('dialog', { name: `Run of ${last.name}` });
      expect(within(run).getByRole('button', { name: 'Back to worker-01' })).toBeInTheDocument();
      expect(screen.getByRole('dialog', { name: 'Worker worker-01' })).toBeInTheDocument();
    });

    it("follows the browser's Back, keeping the page's filters", async () => {
      const user = await openTrayPage();
      await user.selectOptions(await screen.findByLabelText('Run state'), 'failed');
      await screen.findByText('27 runs shown');
      await user.click(within(screen.getByRole('table', { name: 'Runs' })).getAllByRole('button', { name: /^Open / })[0]!);
      const run = await screen.findByRole('dialog', { name: /^Run of / });
      expect(within(run).queryByRole('button', { name: /^Back to/ })).toBeNull();
      await act(async () => {
        window.history.back();
        await new Promise((r) => setTimeout(r, 50));
      });
      expect(screen.queryByRole('dialog')).toBeNull();
      expect(screen.getByLabelText('Run state')).toHaveValue('failed');
      expect(screen.getByText('27 runs shown')).toBeInTheDocument();
    });

    it('says so when the worker or run is gone, and opens nothing for a broken link', async () => {
      await openTrayPage();
      await screen.findByRole('table', { name: 'Workers' });
      await go('#/workers/nobody');
      expect(await screen.findByText(/^Tray doesn’t know this worker/)).toBeInTheDocument();
      await go('#/runs/carte-worker-7f9c/no-such-run');
      expect(await screen.findByText('Run not found')).toBeInTheDocument();
      await go('#/workers/..%2F..%2Fapi');
      expect(screen.queryByRole('dialog')).toBeNull();
    });
  });

  it('drains and resumes a worker, and removes an offline one after asking (CWDI-177)', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-01' }));
    let sheet = await screen.findByRole('dialog', { name: 'Worker worker-01' });

    await user.click(within(sheet).getByRole('button', { name: 'Drain' }));
    expect(within(sheet).getByText(/Drain worker-01\? Tray sends it no new jobs/)).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Drain worker' }));
    expect(await within(sheet).findByRole('button', { name: 'Resume' })).toBeInTheDocument();
    expect(within(sheet).getByText('Draining', { selector: 'span' })).toBeInTheDocument();

    await user.click(within(sheet).getByRole('button', { name: 'Resume' }));
    expect(await within(sheet).findByRole('button', { name: 'Drain' })).toBeInTheDocument();
    await user.click(within(sheet).getAllByRole('button', { name: 'Close' })[0]!);

    await user.click(within(table).getByRole('button', { name: 'Open details for worker-04' }));
    sheet = await screen.findByRole('dialog', { name: 'Worker worker-04' });
    await user.click(within(sheet).getByRole('button', { name: 'Remove' }));
    await user.click(within(sheet).getByRole('button', { name: 'Keep as is' }));
    await user.click(within(sheet).getByRole('button', { name: 'Remove' }));
    await user.click(within(sheet).getByRole('button', { name: 'Remove worker' }));
    await vi.waitFor(() => expect(screen.queryByRole('dialog', { name: 'Worker worker-04' })).toBeNull());
    await vi.waitFor(() => expect(within(table).queryByRole('button', { name: 'Open details for worker-04' })).toBeNull());
  });

  describe('a worker that rests after failed runs (CWDI-335)', () => {
    const until = new Date();
    until.setHours(10, 42, 0, 0);
    const resting = { until: until.toISOString(), failures: 3, lastFailure: 'worker_gone: worker w went OFFLINE while it held the job' };

    async function openRestingSheet() {
      const source = createFixtureTraySource();
      let cleared: string | null = null;
      const mark = <W extends TrayWorker>(w: W): W => (w.name === 'worker-01' && !cleared ? { ...w, resting } : w);
      await renderPage({
        ...source,
        listWorkers: async (s) => (await source.listWorkers(s)).map(mark),
        getWorker: async (id, s) => mark(await source.getWorker(id, s)),
        clearWorkerRest: async (id) => {
          cleared = id;
          return source.clearWorkerRest(id);
        },
      });
      const user = userEvent.setup();
      const table = (await screen.findAllByRole('table'))[0]!;
      return { user, table, cleared: () => cleared };
    }

    it('is marked in the list, says until when in the sheet, and Clear ends it', async () => {
      const { user, table, cleared } = await openRestingSheet();
      const row = within(table).getByRole('button', { name: 'Open details for worker-01' }).closest('tr')!;
      expect(within(row).getByText('Resting')).toHaveAttribute('title', 'Resting until 10:42 AM after 3 failed runs');

      await user.click(within(table).getByRole('button', { name: 'Open details for worker-01' }));
      const sheet = await screen.findByRole('dialog', { name: 'Worker worker-01' });
      expect(within(sheet).getByText('Resting until 10:42 AM after 3 failed runs')).toBeInTheDocument();
      expect(within(sheet).getByText(/^Tray sends it new jobs only when no other worker can take them\./)).toBeInTheDocument();
      expect(within(sheet).getByText('Last: worker_gone: worker w went OFFLINE while it held the job')).toBeInTheDocument();
      expect(within(sheet).getByRole('button', { name: 'Drain' })).toBeInTheDocument();

      await user.click(within(sheet).getByRole('button', { name: 'Clear' }));
      await vi.waitFor(() => expect(within(sheet).queryByText(/^Resting until/)).toBeNull());
      expect(cleared()).toBe('carte-worker-7f9c');
      await vi.waitFor(() => expect(within(row).queryByText('Resting')).toBeNull());
    });

    it('is explained in German', async () => {
      await applyLanguage('de');
      const { user, table } = await openRestingSheet();
      await user.click(within(table).getAllByRole('button', { name: /worker-01/ })[0]!);
      const sheet = await screen.findByRole('dialog');
      expect(within(sheet).getByText('Pausiert bis 10:42 nach 3 fehlgeschlagenen Ausführungen')).toBeInTheDocument();
      expect(within(sheet).getByRole('button', { name: 'Pause beenden' })).toBeInTheDocument();
    });
  });

  describe('a worker that is shutting down (CWDI-181)', () => {
    async function openSheet(name: string) {
      const source = createFixtureTraySource();
      const mark = <W extends TrayWorker>(w: W): W => (w.name === name ? { ...w, shuttingDown: true } : w);
      await renderPage({
        ...source,
        listWorkers: async (s) => (await source.listWorkers(s)).map(mark),
        getWorker: async (id, s) => mark(await source.getWorker(id, s)),
      });
      const user = userEvent.setup();
      const table = (await screen.findAllByRole('table'))[0]!;
      await user.click(within(table).getAllByRole('button', { name: new RegExp(name) })[0]!);
      return screen.findByRole('dialog');
    }

    it.each(['worker-02', 'worker-03'])('offers neither Resume nor Drain on %s and says why', async (name) => {
      const sheet = await openSheet(name);
      expect(within(sheet).getByText(/^This worker is shutting down\./)).toHaveTextContent('can’t be resumed');
      expect(within(sheet).queryByRole('button', { name: 'Resume' })).toBeNull();
      expect(within(sheet).queryByRole('button', { name: 'Drain' })).toBeNull();
    });

    it('can still be approved', async () => {
      const sheet = await openSheet('worker-05');
      expect(within(sheet).getByText(/^This worker is shutting down\./)).toBeInTheDocument();
      expect(within(sheet).getByRole('button', { name: 'Approve' })).toBeInTheDocument();
    });

    it('is explained in German', async () => {
      await applyLanguage('de');
      const sheet = await openSheet('worker-02');
      expect(within(sheet).getByText(/^Dieser Worker wird heruntergefahren\./)).toBeInTheDocument();
      expect(within(sheet).queryByRole('button', { name: 'Fortsetzen' })).toBeNull();
    });

    it('is not claimed for a worker an admin drained', async () => {
      const user = await openTrayPage();
      const table = await screen.findByRole('table', { name: 'Workers' });
      await user.click(within(table).getByRole('button', { name: 'Open details for worker-02' }));
      const sheet = await screen.findByRole('dialog');
      expect(within(sheet).getByRole('button', { name: 'Resume' })).toBeInTheDocument();
      expect(within(sheet).queryByText(/shutting down/)).toBeNull();
    });
  });

  it('approves a pending worker after asking (CWDI-179)', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-05' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-05' });
    for (const name of ['Drain', 'Resume', 'Remove']) expect(within(sheet).queryByRole('button', { name })).toBeNull();
    await user.click(within(sheet).getByRole('button', { name: 'Approve' }));
    expect(within(sheet).getByText(/Approve worker-05\? Tray starts sending it jobs/)).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Approve worker' }));
    expect(await within(sheet).findByRole('button', { name: 'Drain' })).toBeInTheDocument();
    expect(within(sheet).queryByRole('button', { name: 'Approve' })).toBeNull();
  });

  it('rejects a pending worker, which closes its sheet and drops it from the list (CWDI-179)', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-05' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-05' });
    await user.click(within(sheet).getByRole('button', { name: 'Reject' }));
    await user.click(within(sheet).getByRole('button', { name: 'Reject worker' }));
    await vi.waitFor(() => expect(screen.queryByRole('dialog', { name: 'Worker worker-05' })).toBeNull());
    await vi.waitFor(() => expect(within(table).queryByRole('button', { name: 'Open details for worker-05' })).toBeNull());
  });

  it('offers no action for legacy workers', async () => {
    const user = await openTrayPage();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for etl-box (9.4)' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker etl-box (9.4)' });
    for (const name of ['Drain', 'Resume', 'Remove', 'Approve', 'Reject']) expect(within(sheet).queryByRole('button', { name })).toBeNull();
  });
});
