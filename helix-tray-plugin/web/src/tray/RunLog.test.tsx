/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { StrictMode } from 'react';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppProviders, createQueryClient } from '../App';
import { ApiError } from '../api/http';
import { offersRunLog, runDetailsSchema, type RunLogPart, type TrayRun, type TraySource, type TrayWorker } from '../api/tray';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import { applyLanguage } from '../i18n';
import transJson from '../api/mock/tray/run-details-trans.json';
import { RunSheet } from './RunSheet';
import { firstErrorOf, linesOf } from './RunLog';
import { appendLines, LOG_POLL_MS, MAX_CHARS, MAX_LINES } from './useRunLog';

const run: TrayRun = { workerId: 'w1', workerName: 'worker-01', carteId: 'c1', kind: 'job', name: 'load_dw', state: 'running', status: 'Running' };
const worker = { workerId: 'w1', name: 'worker-01', advertisedUrl: 'https://w1:8081', state: 'ONLINE', capabilities: ['signed-dispatch', 'run-log'] } as unknown as TrayWorker;
const part = (text: string, nextLine: number, over: Partial<RunLogPart> = {}): RunLogPart => ({ text, nextLine, truncated: false, more: false, running: true, ...over });

const getRunLog = vi.fn<TraySource['getRunLog']>();
const positions = () => getRunLog.mock.calls.map((c) => c[2]);

let hidden = false;
const setHidden = (value: boolean) => {
  hidden = value;
  fireEvent(document, new Event('visibilitychange'));
};

beforeEach(() => {
  vi.useFakeTimers();
  getRunLog.mockReset();
  hidden = false;
  vi.spyOn(document, 'hidden', 'get').mockImplementation(() => hidden);
});
afterEach(async () => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  await applyLanguage('en');
});

async function open(strict = false, of: TrayRun = run) {
  const queryClient = createQueryClient();
  const sheet = (
    <AppProviders queryClient={queryClient} traySource={{ ...createFixtureTraySource(), getRunLog, listRuns: async () => ({ runs: [of] }) }}>
      <RunSheet run={of} from={null} workers={[worker]} now={Date.now()} />
    </AppProviders>
  );
  const view = render(strict ? <StrictMode>{sheet}</StrictMode> : sheet);
  await tick(0);
  // An ended run asks first whether Tray keeps its log; the answer and then the log take a few turns.
  if (of.state !== 'running') await turns();
  return { ...view, queryClient };
}
const tick = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
/** A timer of 0 ms set while the clock is being moved is due 1 ms later, so the clock has to move. */
const turns = async () => {
  for (let i = 0; i < 4; i++) await tick(1);
};
const logText = () => screen.getByRole('log', { name: 'Log text of load_dw' }).textContent;

describe('Run log', () => {
  it('follows a running run and stops when it ends', async () => {
    getRunLog
      .mockResolvedValueOnce(part('one\n', 10))
      .mockResolvedValueOnce(part('', 12))
      .mockResolvedValueOnce(part('two\nthree\n', 15, { running: false }));
    await open();
    expect(logText()).toBe('one');
    expect(screen.getByRole('status')).toHaveTextContent('Running: new lines appear');
    await tick(LOG_POLL_MS);
    expect(logText()).toBe('one');
    await tick(LOG_POLL_MS);
    expect(logText()).toBe('one\ntwo\nthree');
    expect(screen.getByRole('status')).toHaveTextContent('The run has ended');
    await tick(LOG_POLL_MS * 5);
    expect(positions()).toEqual([0, 10, 12]);
  });

  it('reads on at once while there is more', async () => {
    getRunLog
      .mockResolvedValueOnce(part('one\n', 10, { more: true }))
      .mockResolvedValueOnce(part('two\n', 20, { more: true }))
      .mockResolvedValueOnce(part('three\n', 30, { running: false }));
    await open();
    expect(logText()).toBe('one\ntwo\nthree');
  });

  it("doesn't spin when the position doesn't move", async () => {
    getRunLog.mockResolvedValue(part('', 0, { more: true }));
    await open();
    expect(getRunLog).toHaveBeenCalledTimes(1);
    await tick(LOG_POLL_MS);
    expect(getRunLog).toHaveBeenCalledTimes(2);
  });

  it('stops when the panel closes, cancels the request under way, and keeps the text nowhere', async () => {
    getRunLog.mockResolvedValueOnce(part('password=hunter2\n', 10)).mockReturnValueOnce(new Promise(() => {}));
    const { unmount, queryClient } = await open();
    await tick(LOG_POLL_MS);
    const signal = getRunLog.mock.calls[1]![3]!;
    expect(signal.aborted).toBe(false);
    unmount();
    expect(signal.aborted).toBe(true);
    await tick(LOG_POLL_MS * 5);
    expect(getRunLog).toHaveBeenCalledTimes(2);

    expect(document.body.textContent).not.toContain('hunter2');
    expect(JSON.stringify(queryClient.getQueryCache().getAll().map((q) => q.state.data ?? null))).not.toContain('hunter2');
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('hunter2');
  });

  it('waits while the tab is hidden and goes on when it shows again', async () => {
    getRunLog.mockResolvedValue(part('', 10));
    await open();
    setHidden(true);
    await tick(LOG_POLL_MS * 10);
    expect(getRunLog).toHaveBeenCalledTimes(1);
    setHidden(false);
    await tick(0);
    expect(getRunLog).toHaveBeenCalledTimes(2);
    await tick(LOG_POLL_MS);
    expect(getRunLog).toHaveBeenCalledTimes(3);
  });

  it('shows markup in a log as text', async () => {
    const evil = '<img src=x onerror="alert(1)"><script>alert(2)</script>';
    getRunLog.mockResolvedValueOnce(part(`${evil}\n`, 10, { running: false }));
    await open();
    expect(logText()).toBe(evil);
    expect(document.querySelector('img, script')).toBeNull();
  });

  it('says when lines are missing, and keeps saying so', async () => {
    getRunLog.mockResolvedValueOnce(part('one\n', 10, { truncated: true })).mockResolvedValue(part('two\n', 20));
    await open();
    expect(screen.getByText(/^Lines are missing here, or may be/)).toBeInTheDocument();
    await tick(LOG_POLL_MS);
    expect(logText()).toBe('one\ntwo');
    expect(screen.getByText(/^Lines are missing here, or may be/)).toBeInTheDocument();
  });

  it('keeps the newest lines within its limits and says so', async () => {
    const many = Array.from({ length: MAX_LINES + 5 }, (_, i) => `line ${i}`).join('\n');
    getRunLog.mockResolvedValueOnce(part(`${many}\n`, 10, { running: false }));
    await open();
    expect(logText()!.split('\n')).toHaveLength(MAX_LINES);
    expect(logText()!.endsWith(`line ${MAX_LINES + 4}`)).toBe(true);
    expect(screen.getByText('Only the newest lines are shown here, at most 5,000.')).toBeInTheDocument();

    const long = 'x'.repeat(MAX_CHARS / 2);
    expect(appendLines([long, long], 'last\n')).toEqual({ lines: [long, 'last'], dropped: true });
    expect(appendLines([], `${'y'.repeat(MAX_CHARS + 1)}\n`).lines).toHaveLength(1);
  });

  it('stays at the end unless the reader scrolled up', async () => {
    getRunLog.mockImplementation(async (_w, _c, from) => part('line\n', from + 1));
    await open();
    const box = screen.getByRole('log');
    Object.defineProperties(box, { scrollHeight: { value: 1000, configurable: true }, clientHeight: { value: 200 } });
    await tick(LOG_POLL_MS);
    expect(box.scrollTop).toBe(1000);
    box.scrollTop = 100;
    fireEvent.scroll(box);
    await tick(LOG_POLL_MS);
    expect(box.scrollTop).toBe(100);
    box.scrollTop = 800;
    fireEvent.scroll(box);
    await tick(LOG_POLL_MS);
    expect(box.scrollTop).toBe(1000);
  });

  it.each([
    [404, 'unknown_run', /doesn't know this run/],
    [404, 'run_gone', /no longer has this run/],
    [404, 'not_found', /too old to show logs/],
    [409, 'run_log_unsupported', /doesn't offer its logs/],
    [409, 'run_log_http_refused', /plain http/],
    [409, 'run_log_unavailable', /didn't give Tray the log/],
    [409, 'worker_unreachable', /couldn't reach the worker/],
    [409, 'invalid_state', /isn't approved or has deregistered/],
  ])('explains %i %s, without sending people to Carte', async (status, code, text) => {
    getRunLog.mockRejectedValueOnce(new ApiError(status, '/x', 'raw message', code));
    await open();
    expect(screen.getByRole('alert')).toHaveTextContent(text);
    expect(screen.queryByText('raw message')).toBeNull();
    expect(screen.queryByRole('link')).toBeNull();
    expect(screen.getByRole('alert')).not.toHaveTextContent(/on Carte/);
    await tick(LOG_POLL_MS * 5);
    expect(getRunLog).toHaveBeenCalledTimes(1);
  });

  it('keeps the text after an error and goes on from the same place on Try again', async () => {
    getRunLog
      .mockResolvedValueOnce(part('one\n', 10))
      .mockRejectedValueOnce(new ApiError(409, '/x', 'm', 'worker_unreachable'))
      .mockResolvedValueOnce(part('two\n', 20, { running: false }));
    await open();
    await tick(LOG_POLL_MS);
    expect(logText()).toBe('one');
    fireEvent.click(within(screen.getByRole('alert')).getByRole('button', { name: 'Try again' }));
    await tick(0);
    expect(logText()).toBe('one\ntwo');
    expect(screen.queryByRole('alert')).toBeNull();
    expect(positions()).toEqual([0, 10, 10]);
  });

  it('shows each line once in StrictMode', async () => {
    getRunLog.mockImplementation(async (_w, _c, from) => part(from === 0 ? 'one\n' : '', 10, { running: false }));
    await open(true);
    expect(logText()).toBe('one');
  });

  it('never shows lines of the run that was open before, however late they arrive', async () => {
    const other: TrayRun = { ...run, carteId: 'other-run', name: 'other', state: 'failed' };
    const pending = new Map<string, (p: RunLogPart) => void>();
    // A source that doesn't stop when it is told to: its answer still comes.
    getRunLog.mockImplementation((_w, carteId) => new Promise((resolve) => pending.set(carteId, resolve)));
    const queryClient = createQueryClient();
    const source: TraySource = { ...createFixtureTraySource(), getRunLog, listRuns: async () => ({ runs: [run, other] }) };
    const sheet = (of: TrayRun) => (
      <AppProviders queryClient={queryClient} traySource={source}>
        <RunSheet run={of} from={null} workers={[worker]} now={Date.now()} />
      </AppProviders>
    );
    const { rerender } = render(sheet(run));
    await tick(0);
    rerender(sheet(other));
    await tick(0);
    await turns();
    expect([...pending.keys()]).toEqual(['c1', 'other-run']);
    await act(async () => pending.get('other-run')!(part('mine - ERROR: my own\n', 1, { running: false })));
    await act(async () => pending.get('c1')!(part('theirs - ERROR: not mine\n', 1, { running: false })));
    expect(screen.getByRole('log', { name: 'Log text of other' }).textContent).toBe('mine - ERROR: my own');
    expect(screen.getByRole('region', { name: 'Why it failed' })).toHaveTextContent('my own');
    expect(document.body).not.toHaveTextContent('not mine');
  });

  describe('error lines', () => {
    const failed: TrayRun = { ...run, state: 'failed', status: 'Finished (with errors)' };
    const text = 'a - Start\n2026/12/08 10:03:40 - Table input.0 - ERROR (version 10.1.0.2-301, build 1) : No such table\nb - ERROR: second\nc - No ERRORS here\n';

    it('are marked, can be jumped to, and give the reason when the worker reported none', async () => {
      getRunLog.mockResolvedValueOnce(part(text, 10, { running: false }));
      await open(false, failed);
      expect(logText()).toBe(text.trimEnd());
      const marks = [...document.querySelectorAll('mark')].map((m) => m.textContent);
      expect(marks).toHaveLength(1);
      expect(marks[0]).toContain('No such table');
      expect(marks[0]).toContain('second');
      expect(screen.getByRole('region', { name: 'Why it failed' })).toHaveTextContent('No such table');

      const box = screen.getByRole('log');
      Object.defineProperty(document.querySelector('mark')!, 'offsetTop', { value: 500 });
      fireEvent.click(screen.getByRole('button', { name: 'Go to the first error' }));
      expect(box.scrollTop).toBe(488);
      expect(box).toHaveFocus();
    });

    it("don't replace the reason the worker reported", async () => {
      getRunLog.mockResolvedValueOnce(part(text, 10, { running: false }));
      await open(false, { ...failed, error: 'Out of memory' });
      expect(screen.getByRole('region', { name: 'Why it failed' })).toHaveTextContent('Out of memory');
      expect(screen.getByRole('region', { name: 'Why it failed' })).not.toHaveTextContent('No such table');
    });

    it('are told from lines that only mention errors', () => {
      expect(firstErrorOf(['x - Finished processing (I=1, E=0)', 'x - 3 ERRORS'])).toBeNull();
      expect(firstErrorOf(['x - ERROR: ', 'y'])).toBe('x - ERROR: ');
    });
  });

  describe('of one step or entry (CWDI-249)', () => {
    const LOG = [
      '2026/12/08 10:03:12 - load_dw - Start of job execution',
      '2026/12/08 10:03:12 - load_dw - Starting entry [stg_orders]',
      '2026/12/08 10:03:40 - Read orders.0 - Finished processing (I=48210, O=0, R=0, W=48210, U=0, E=0)',
      '2026/12/08 10:03:41 - Write fact_sales.0 - ERROR (version 10.2) : Duplicate key',
      'java.sql.SQLException: Duplicate key',
      '\tat org.h2.Driver',
      '2026/12/08 10:03:41 - Write fact_sales.1 - Finished processing',
      '2026/12/08 10:03:42 - Read orders 2.0 - Finished processing',
      '2026/12/08 10:03:43 - stg_orders - Finished job entry [stg_orders] (result=[true])',
    ];

    it('are the lines it logged, with the lines that carry on from them', () => {
      expect(linesOf(LOG, { name: 'Write fact_sales', copy: 0, kind: 'step' })).toEqual(LOG.slice(3, 7));
      expect(linesOf(LOG, { name: 'Read orders', copy: 0, kind: 'step' })).toEqual([LOG[2]]);
      expect(linesOf(LOG, { name: 'stg_orders', copy: 0, kind: 'entry' })).toEqual([LOG[1], LOG[8]]);
      // A name is text, not a pattern.
      expect(linesOf(LOG, { name: 'Read.orders', copy: 0, kind: 'step' })).toEqual([]);
    });

    it('show when a step is chosen, failed first, until the whole log is asked for', async () => {
      const trans: TrayRun = { ...run, kind: 'trans', state: 'running' };
      const details = runDetailsSchema.parse(transJson);
      const getRunDetails = vi.fn<TraySource['getRunDetails']>().mockResolvedValue({
        ...details,
        steps: details.steps!.map((s) => (s.name === 'Write fact_sales' ? { ...s, state: 'failed', errors: 1 } : s)),
      });
      getRunLog.mockResolvedValue(part(`${LOG.join('\n')}\n`, 9, { running: false }));
      const queryClient = createQueryClient();
      render(
        <AppProviders queryClient={queryClient} traySource={{ ...createFixtureTraySource(), getRunLog, getRunDetails, listRuns: async () => ({ runs: [trans] }) }}>
          <RunSheet run={trans} from={null} workers={[{ ...worker, capabilities: ['signed-dispatch', 'run-log', 'run-details'] } as TrayWorker]} now={Date.now()} />
        </AppProviders>,
      );
      await turns();
      const only = () => screen.getByRole('log', { name: /^Log lines of / }).textContent;
      expect(only()).toBe(LOG.slice(3, 7).join('\n'));
      expect(screen.getByText('Only the lines of Write fact_sales: 4 lines.')).toBeInTheDocument();

      vi.useRealTimers();
      fireEvent.click(within(screen.getByRole('table', { name: 'Steps' })).getByRole('button', { name: 'Read orders' }));
      expect(only()).toBe(LOG[2]);

      fireEvent.click(screen.getByRole('button', { name: 'Show the whole log' }));
      expect(logText()).toBe(LOG.join('\n'));
      expect(screen.getByText('The whole log. Read orders is still chosen above.')).toBeInTheDocument();
      fireEvent.click(screen.getByRole('button', { name: 'Only Read orders' }));
      expect(only()).toBe(LOG[2]);

      // Chosen again: nothing is, and the log is whole.
      fireEvent.click(within(screen.getByRole('table', { name: 'Steps' })).getByRole('button', { name: 'Read orders' }));
      expect(logText()).toBe(LOG.join('\n'));
      expect(screen.queryByRole('button', { name: 'Show the whole log' })).not.toBeInTheDocument();
    });
  });

  it('is translated into German', async () => {
    await applyLanguage('de');
    getRunLog.mockRejectedValueOnce(new ApiError(404, '/x', 'm', 'run_gone'));
    await open();
    expect(screen.getByRole('dialog', { name: 'Ausführung von load_dw' })).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Der Worker hat diese Ausführung nicht mehr.');
  });

  it('is offered only by workers that advertise it and that Tray may ask', () => {
    expect(offersRunLog(worker)).toBe(true);
    expect(offersRunLog({ ...worker, state: 'OFFLINE' })).toBe(true);
    expect(offersRunLog({ ...worker, state: 'PENDING' })).toBe(false);
    expect(offersRunLog({ ...worker, state: 'DEREGISTERED' })).toBe(false);
    expect(offersRunLog({ ...worker, capabilities: ['signed-dispatch'] })).toBe(false);
    expect(offersRunLog({ ...worker, capabilities: undefined })).toBe(false);
    expect(offersRunLog(undefined)).toBe(false);
  });
});
