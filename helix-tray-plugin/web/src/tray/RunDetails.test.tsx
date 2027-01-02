/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/http';
import { DETAILS_POLL_MS, TraySourceProvider, httpTraySource, runDetailsSchema, type RunDetails as Details, type RunPart, type TrayRun, type TraySource } from '../api/tray';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import jobJson from '../api/mock/tray/run-details-job.json';
import transJson from '../api/mock/tray/run-details-trans.json';
import { applyLanguage } from '../i18n';
import { de } from '../i18n/de';
import { en } from '../i18n/en';
import { renderPage } from '../test/render-page';
import stoppedJob from '../../../../pipelines-runtime/src/test/resources/PdiJobEntriesResourceTest/stopped-job.json';
import { RunDetails, boxHeight, slowestOf } from './RunDetails';

const JOB: Details = runDetailsSchema.parse(jobJson);
const TRANS: Details = runDetailsSchema.parse(transJson);
const run: TrayRun = { workerId: 'w1', carteId: 'c1', kind: 'job', name: 'load_dw', state: 'running', status: 'Running' };
const NOW = Date.parse('2026-12-08T10:05:00Z');

const getRunDetails = vi.fn<TraySource['getRunDetails']>();

function show(of: TrayRun = run) {
  const queryClient = new QueryClient();
  const ui = (r: TrayRun) => (
    <QueryClientProvider client={queryClient}>
      <TraySourceProvider source={{ ...httpTraySource, getRunDetails }}>
        <RunDetails run={r} now={NOW} />
      </TraySourceProvider>
    </QueryClientProvider>
  );
  const view = render(ui(of));
  return { ...view, queryClient, update: (r: TrayRun) => view.rerender(ui(r)) };
}

const row = (table: string, name: string) => within(screen.getByRole('table', { name: table })).getByRole('row', { name: new RegExp(`^(Look inside )?${name}`) });

beforeEach(() => void getRunDetails.mockReset());
afterEach(async () => {
  vi.useRealTimers();
  await applyLanguage('en');
});

describe("a run's details", () => {
  it('list every step of a transformation with its figures, and mark none as the slowest while it runs', async () => {
    getRunDetails.mockResolvedValue({
      ...TRANS,
      steps: [
        { ...TRANS.steps![0]!, state: 'finished', ms: 160_000 },
        { ...TRANS.steps![1]!, state: 'running', ms: 900_000 },
        { ...TRANS.steps![2]!, state: 'failed', errors: 3, ms: 5_000 },
        { ...TRANS.steps![3]!, state: 'waiting', ms: 0, rowsPerSecond: undefined },
      ],
    });
    show({ ...run, kind: 'trans' });
    const headers = within(await screen.findByRole('table', { name: 'Steps' })).getAllByRole('columnheader');
    expect(headers.map((h) => h.textContent)).toEqual(['Step', 'State', 'Read', 'Written', 'Input', 'Output', 'Rejected', 'Errors', 'Time', 'Rows/s']);
    const cells = (name: string) => within(row('Steps', name)).getAllByRole('cell').map((c) => c.textContent);
    expect(cells('Read orders')).toEqual(['Finished', '0', '48,210', '48,210', '0', '0', '0', '2 min 40 s', '5,286']);
    expect(screen.queryByText('Slowest')).not.toBeInTheDocument();
    expect(cells('Check customer')[5]).toBe('12');
    expect(row('Steps', 'Write fact_sales')).toHaveClass('bg-danger-bg');
    expect(cells('Rejected rows').slice(-2)).toEqual(['—', '—']);
  });

  it('mark the slowest step once the run has ended', async () => {
    getRunDetails.mockResolvedValue({ ...TRANS, state: 'finished', steps: TRANS.steps!.map((s, i) => ({ ...s, state: 'finished', ms: i === 1 ? 9000 : 100 })) });
    show({ ...run, kind: 'trans', state: 'finished' });
    await screen.findByRole('table', { name: 'Steps' });
    expect(row('Steps', TRANS.steps![1]!.name)).toHaveTextContent('Slowest');
    expect(screen.getAllByText('Slowest')).toHaveLength(1);
  });

  it('list the entries of a job in order, and those that have not started', async () => {
    getRunDetails.mockResolvedValue({ ...JOB, entries: [JOB.entries![0]!, { ...JOB.entries![1]!, execution: 3 }, JOB.entries![2]!] });
    show();
    const table = await screen.findByRole('table', { name: 'Job entries' });
    expect(within(table).getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell').map((c) => c.textContent))).toEqual([
      ['Finished', '0', 'under 1 s'],
      ['Finished', '0', '28 s'],
      ['Running', '—', '1 min 19 s'],
      ['Waiting', '—', '—'],
    ]);
    expect(row('Job entries', 'stg_orders')).toHaveTextContent('Ran 3 times; this is the latest');
    expect(screen.queryByText('Slowest')).not.toBeInTheDocument();
    expect(row('Job entries', 'Mail on error')).toBeInTheDocument();
  });

  it("say no more about an entry than is known when its job was stopped", async () => {
    const entries = [JOB.entries![0]!, { ...JOB.entries![1]!, state: 'stopped' as const, ms: 2000 }];
    getRunDetails.mockResolvedValue({ ...JOB, state: 'stopped', entries });
    const { unmount } = show({ ...run, state: 'stopped' });
    expect(await screen.findByRole('row', { name: /stg_orders.*Ended when the job was stopped/ })).toBeInTheDocument();
    expect(row('Job entries', JOB.entries![0]!.name)).toHaveTextContent('Finished');
    unmount();
    // Somebody stopped only what this entry ran, and the job went on: that is known.
    getRunDetails.mockResolvedValue({ ...JOB, state: 'finished', entries });
    show({ ...run, state: 'finished' });
    expect(await screen.findByRole('row', { name: /stg_orders.*Stopped/ })).toBeInTheDocument();
  });

  // The worker's tests and the platform's use the same example (see stopped-job.json).
  it.each(stoppedJob.cases)('call the entries of a job what is known about them: $name', async ({ stopped, entries }) => {
    const rows = entries.map((line) => /^(?<name>.+) (?<state>\S+) (?<result>\S+)$/.exec(line)!.groups as { name: string; state: 'finished' | 'failed' | 'stopped'; result: string });
    const of = stopped ? ('stopped' as const) : ('finished' as const);
    getRunDetails.mockResolvedValue({
      ...JOB,
      state: of,
      layout: undefined,
      entries: rows.map((r) => ({ ...JOB.entries![0]!, name: r.name, state: r.state, result: r.result === '-' ? undefined : r.result === 'true' })),
    });
    show({ ...run, state: of });
    const table = await screen.findByRole('table', { name: 'Job entries' });
    const words = { finished: 'Finished', failed: 'Failed', stopped: stoppedJob.words.en };
    expect(within(table).getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell')[0]!.textContent)).toEqual(rows.map((r) => words[r.state]));
    expect(en.tray.details.endedByStop).toBe(stoppedJob.words.en);
    expect(de.tray.details.endedByStop).toBe(stoppedJob.words.de);
  });

  it('say "Not run" for entries a job that has ended left out', async () => {
    getRunDetails.mockResolvedValue({ ...JOB, state: 'finished' });
    show({ ...run, state: 'finished' });
    expect(await screen.findByRole('row', { name: /^Mail on error Not run/ })).toBeInTheDocument();
    expect(row('Job entries', 'stg_orders')).toHaveTextContent('Slowest');
    expect(screen.getAllByText('Slowest')).toHaveLength(1);
  });

  it('say that figures are still to come while the worker loads what an entry runs', async () => {
    getRunDetails.mockResolvedValue({ kind: 'trans', state: 'running', steps: [] });
    show();
    expect(await screen.findByText('Waiting for figures. The worker is still loading this.')).toBeInTheDocument();
  });

  it('open a sub-transformation from the table and from the diagram, with the way back', async () => {
    getRunDetails.mockImplementation(async (_w, _c, path) => (path.length ? { ...TRANS, execution: { number: 2, started: '2026-12-08T10:03:41Z' } } : JOB));
    show();
    await userEvent.click(await screen.findByRole('button', { name: 'Look inside stg_orders' }));
    expect(await screen.findByRole('table', { name: 'Steps' })).toBeInTheDocument();
    expect(getRunDetails.mock.lastCall!.slice(0, 4)).toEqual(['w1', 'c1', [{ name: 'stg_orders', copy: 0 }], undefined]);
    expect(screen.getByRole('heading', { name: 'Diagram: stg_orders' })).toHaveFocus();
    expect(screen.getByText(/^This ran 2 times. You see the latest one, started/)).toBeInTheDocument();
    // Names are people's own text: they stay out of the address.
    expect(window.location.href).not.toContain('stg_orders');

    const path = screen.getByRole('navigation', { name: 'Where you are in this job' });
    expect(within(path).getByText('stg_orders')).toHaveAttribute('aria-current', 'location');
    await userEvent.click(within(path).getByRole('button', { name: 'load_dw' }));
    expect(await screen.findByRole('table', { name: 'Job entries' })).toBeInTheDocument();
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument();

    const diagram = await screen.findByRole('group', { name: 'Diagram of load_dw. The table below says the same.' });
    // What doesn't open can be chosen, to see its lines in the log.
    expect(within(diagram).getByRole('button', { name: 'Choose Start: Start, General, Finished, under 1 s' })).toBeInTheDocument();
    expect(within(diagram).getByRole('button', { name: 'Choose Mail on error: Mail on error, Mail' })).toBeInTheDocument();
    // The mouse works through the diagram's stylesheet, which tests don't load.
    within(diagram).getByRole('button', { name: /^Open fact_sales: fact_sales, General, Running, 1 min 19 s/ }).focus();
    await userEvent.keyboard('{Enter}');
    await waitFor(() => expect(getRunDetails.mock.lastCall![2]).toEqual([{ name: 'fact_sales', copy: 0 }]));
    const inside = await screen.findByRole('group', { name: /^Diagram of fact_sales/ });
    expect(within(inside).getByRole('button', { name: 'Choose Check customer: Check customer, Lookup, 2 copies run in parallel, Running, 41,188 rows written' })).toBeInTheDocument();
    expect(within(inside).queryByRole('button', { name: /^Open/ })).not.toBeInTheDocument();
  });

  it('choose the failed step when they open, and bring it into view', async () => {
    const onChoose = vi.fn();
    getRunDetails.mockResolvedValue({ ...TRANS, state: 'failed', steps: TRANS.steps!.map((s, i) => (i === 2 ? { ...s, state: 'failed', errors: 1 } : { ...s, state: 'finished' })) });
    const queryClient = new QueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <TraySourceProvider source={{ ...httpTraySource, getRunDetails }}>
          <RunDetails run={{ ...run, kind: 'trans', state: 'failed' }} now={NOW} onChoose={onChoose} />
        </TraySourceProvider>
      </QueryClientProvider>,
    );
    const failed = TRANS.steps![2]!.name;
    const table = await screen.findByRole('table', { name: 'Steps' });
    await waitFor(() => expect(within(table).getByRole('button', { name: failed })).toHaveAttribute('aria-pressed', 'true'));
    expect(onChoose).toHaveBeenLastCalledWith(expect.objectContaining({ name: failed, kind: 'step' }));
    const diagram = await screen.findByRole('group', { name: /^Diagram of load_dw/ });
    const node = within(diagram).getByRole('button', { name: new RegExp(`^Choose ${failed}:`) });
    expect(node).toHaveAttribute('aria-pressed', 'true');
    expect(node).toHaveAttribute('data-focus', 'true');
    expect(within(diagram).getAllByRole('button', { pressed: true })).toHaveLength(1);
  });

  it('choose the same step in the diagram and the table, either way, and none when chosen again', async () => {
    const onChoose = vi.fn();
    getRunDetails.mockResolvedValue(TRANS);
    const queryClient = new QueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <TraySourceProvider source={{ ...httpTraySource, getRunDetails }}>
          <RunDetails run={{ ...run, kind: 'trans' }} now={NOW} onChoose={onChoose} />
        </TraySourceProvider>
      </QueryClientProvider>,
    );
    const table = await screen.findByRole('table', { name: 'Steps' });
    const diagram = await screen.findByRole('group', { name: /^Diagram of load_dw/ });
    // Nothing failed: nothing is chosen for them.
    expect(within(table).queryAllByRole('button', { pressed: true })).toHaveLength(0);
    expect(onChoose).not.toHaveBeenCalled();

    // The diagram's stylesheet isn't loaded in tests: keys, not the mouse.
    within(diagram).getByRole('button', { name: /^Choose Read orders:/ }).focus();
    await userEvent.keyboard('{Enter}');
    expect(within(table).getByRole('button', { name: 'Read orders' })).toHaveAttribute('aria-pressed', 'true');
    expect(onChoose).toHaveBeenLastCalledWith({ name: 'Read orders', copy: 0, kind: 'step' });

    await userEvent.click(within(table).getByRole('button', { name: 'Write fact_sales' }));
    expect(within(diagram).getByRole('button', { name: /^Choose Write fact_sales:/ })).toHaveAttribute('aria-pressed', 'true');
    expect(within(diagram).getByRole('button', { name: /^Choose Read orders:/ })).toHaveAttribute('aria-pressed', 'false');
    expect(within(table).getByRole('button', { name: 'Read orders' })).toHaveAttribute('aria-pressed', 'false');

    await userEvent.click(within(table).getByRole('button', { name: 'Write fact_sales' }));
    expect(within(table).queryAllByRole('button', { pressed: true })).toHaveLength(0);
    expect(onChoose).toHaveBeenLastCalledWith(null);
  });

  it('tell two entries of the same name apart', async () => {
    const twice: RunPart[] = [0, 1].map((copy) => ({ name: 'Load', copy }));
    getRunDetails.mockImplementation(async (_w, _c, path) =>
      path.length
        ? TRANS
        : {
            ...JOB,
            layout: { ...JOB.layout!, nodes: twice.map((p) => ({ ...JOB.layout!.nodes[1]!, ...p })), hops: [] },
            entries: [{ ...JOB.entries![1]!, ...twice[1]!, state: 'running' }],
          },
    );
    show();
    const rows = within(await screen.findByRole('table', { name: 'Job entries' })).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getAllByRole('cell')[0]!.textContent)).toEqual(['Running', 'Waiting']);
    await userEvent.click(screen.getByRole('button', { name: 'Look inside Load' }));
    expect(getRunDetails.mock.lastCall![2]).toEqual([{ name: 'Load', copy: 1 }]);
  });

  it('follow a running run, ask for the layout once, wait while the tab is hidden, and stop when it ends', async () => {
    vi.useFakeTimers();
    const { layout: _, ...without } = TRANS;
    getRunDetails.mockResolvedValueOnce(TRANS).mockResolvedValueOnce({ ...without, steps: [{ ...TRANS.steps![0]!, written: 50_000 }] });
    const { update } = show({ ...run, kind: 'trans' });
    // One more: React Query tells the page of an answer in a timer of its own.
    const tick = async (ms: number) => {
      await act(async () => void (await vi.advanceTimersByTimeAsync(ms)));
      await act(async () => void (await vi.advanceTimersByTimeAsync(1)));
    };
    await tick(0);
    expect(getRunDetails.mock.calls[0]![3]).toBeUndefined();
    await tick(DETAILS_POLL_MS);
    expect(getRunDetails.mock.calls[1]![3]).toBe(TRANS.layoutId);
    expect(row('Steps', 'Read orders')).toHaveTextContent('50,000');
    expect(screen.getByText('Diagram')).toBeInTheDocument();

    const hidden = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    document.dispatchEvent(new Event('visibilitychange'));
    await tick(DETAILS_POLL_MS * 5);
    expect(getRunDetails).toHaveBeenCalledTimes(2);
    hidden.mockRestore();
    document.dispatchEvent(new Event('visibilitychange'));

    getRunDetails.mockResolvedValue({ ...without, state: 'finished' });
    await tick(DETAILS_POLL_MS * 2);
    update({ ...run, kind: 'trans', state: 'finished' });
    await tick(0);
    const calls = getRunDetails.mock.calls.length;
    await tick(DETAILS_POLL_MS * 5);
    expect(getRunDetails).toHaveBeenCalledTimes(calls);
  });

  it('are forgotten when the panel closes', async () => {
    getRunDetails.mockResolvedValue(JOB);
    const { unmount, queryClient } = show();
    await screen.findByRole('table', { name: 'Job entries' });
    unmount();
    await waitFor(() => expect(queryClient.getQueryCache().getAll()).toHaveLength(0));
  });

  it('say why there are none, and keep the last figures when they stop coming', async () => {
    getRunDetails.mockRejectedValueOnce(new ApiError(404, '/x', 'why', 'run_gone')).mockResolvedValueOnce(JOB).mockRejectedValue(new ApiError(409, '/x', 'why', 'worker_unreachable'));
    const { queryClient } = show();
    expect(await screen.findByRole('alert')).toHaveTextContent('The worker no longer has this run, so its steps can’t be shown.');
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('table', { name: 'Job entries' })).toBeInTheDocument();
    await act(() => queryClient.refetchQueries());
    expect(await screen.findByRole('status')).toHaveTextContent('These figures are no longer being updated. Tray couldn’t reach the worker');
    expect(screen.getByRole('table', { name: 'Job entries' })).toBeInTheDocument();
  });

  it('show names and notes as text', async () => {
    const nasty = '<img src=x onerror=alert(1)>';
    getRunDetails.mockResolvedValue({ ...TRANS, layout: { ...TRANS.layout!, nodes: [{ ...TRANS.layout!.nodes[0]!, name: nasty }], notes: [{ text: nasty, x: 0, y: 0, width: 10, height: 10 }] }, steps: [{ ...TRANS.steps![0]!, name: nasty }] });
    show();
    expect(await screen.findByRole('rowheader', { name: nasty })).toBeInTheDocument();
    await screen.findByRole('group', { name: /^Diagram of/ });
    expect(document.querySelector('img')).toBeNull();
  });

  it('are in German too', async () => {
    await applyLanguage('de');
    getRunDetails.mockResolvedValue({ ...JOB, state: 'finished' });
    show({ ...run, state: 'finished' });
    expect(await screen.findByRole('table', { name: 'Job-Einträge' })).toHaveTextContent('Am langsamsten');
    expect(await screen.findByRole('button', { name: /^stg_orders öffnen: stg_orders, General, Beendet, 28 s/ })).toBeInTheDocument();
  });
});

describe('slowestOf', () => {
  it('needs a run that has ended, two with a time, and no tie', () => {
    const at = (ms: number | undefined, state: 'finished' | 'running' = 'finished') => ({ ms, state });
    expect(slowestOf([at(5), at(9), at(20, 'running')], true)).toBeNull();
    expect(slowestOf([at(5), at(5)], false)).toBeNull();
    const slow = at(9);
    expect(slowestOf([at(5), slow, at(undefined)], false)).toBe(slow);
  });
});

describe('boxHeight', () => {
  const layout = (...at: [number, number][]) => ({ ...JOB.layout!, notes: [], nodes: at.map(([x, y]) => ({ ...JOB.layout!.nodes[0]!, x, y })) });
  it('grows with a tall layout, within limits', () => {
    expect(boxHeight(layout())).toBe(300);
    expect(boxHeight(layout([0, 0], [300, 0]))).toBe(300);
    expect(boxHeight(layout([0, 0], [300, 200]))).toBe(399);
    expect(boxHeight(layout([0, 0], [300, 2000]))).toBe(420);
    expect(boxHeight(layout([0, 0], [3000, 400]))).toBe(300);
  });
});

describe('the run panel', () => {
  const open = async (hash: string, source = createFixtureTraySource()) => {
    window.location.hash = hash;
    await renderPage(source);
    return screen.findByRole('dialog');
  };

  it('shows steps and log of a run', async () => {
    const source = createFixtureTraySource();
    const details = vi.spyOn(source, 'getRunDetails');
    const { runs } = await source.listRuns({ workerId: 'carte-worker-7f9c' }, null);
    await open(`#/runs/carte-worker-7f9c/${runs[0]!.carteId}`, source);
    expect(await screen.findByRole('heading', { name: 'Diagram' })).toBeInTheDocument();
    expect(await screen.findByRole('log')).toBeInTheDocument();
    expect(details).toHaveBeenCalled();
  });

  it('keeps the log of a worker whose plugin has no steps, and does not ask it', async () => {
    const source = createFixtureTraySource();
    const details = vi.spyOn(source, 'getRunDetails');
    const workers = await source.listWorkers();
    source.listWorkers = async () => workers.map((w) => ({ ...w, capabilities: ['signed-dispatch', 'run-log'] }));
    const { runs } = await source.listRuns({ workerId: 'carte-worker-7f9c' }, null);
    await open(`#/runs/carte-worker-7f9c/${runs[0]!.carteId}`, source);
    expect(await screen.findByText(/^To see steps and the diagram here, update Tray/)).toBeInTheDocument();
    expect(await screen.findByRole('log')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Diagram' })).not.toBeInTheDocument();
    expect(details).not.toHaveBeenCalled();
  });
});
