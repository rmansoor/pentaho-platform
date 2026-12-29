/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { ApiError } from '../../api/http';
import { pipelineRuns, RunRefused, type PipelineRun } from '../../api/pipeline-runs';
import { applyLanguage } from '../../i18n';

const KTR = '/public/Steel Wheels/Data Integration/Load orders.ktr';
const at = (search = '') => `/view?path=${encodeURIComponent(KTR)}${search}`;
const run = (over: Partial<PipelineRun> = {}): PipelineRun => ({
  id: 'r-1',
  user: 'admin',
  state: 'WAITING',
  ended: false,
  submittedAt: new Date('2026-12-21T10:00:00Z'),
  startedAt: null,
  endedAt: null,
  ...over,
});

describe('Run a transformation on a worker (CWDI-326)', () => {
  const status = vi.spyOn(pipelineRuns, 'status');
  const start = vi.spyOn(pipelineRuns, 'start');
  const get = vi.spyOn(pipelineRuns, 'get');
  const stop = vi.spyOn(pipelineRuns, 'stop');
  const log = vi.spyOn(pipelineRuns, 'log');
  beforeEach(() => {
    vi.resetAllMocks();
    status.mockResolvedValue({ enabled: true, ready: true });
    start.mockResolvedValue(run());
    get.mockResolvedValue(run());
  });
  afterEach(() => applyLanguage('en'));

  it('while it is off, shows the plugin’s page as before', async () => {
    status.mockResolvedValue({ enabled: false, ready: false });
    await renderApp(at());
    expect((await screen.findByTitle('Load orders')).tagName).toBe('IFRAME');
    expect(screen.queryByRole('button', { name: 'Run' })).not.toBeInTheDocument();
  });

  it('asks before it runs, and shows what a link sets', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp(at(`&values=${encodeURIComponent('{"YEAR":["2026"]}')}`));
    const button = await screen.findByRole('button', { name: 'Run' });
    expect(screen.queryByTitle('Load orders')).not.toBeInTheDocument();
    expect(screen.getByText('YEAR')).toBeInTheDocument();
    expect(screen.getByText('2026')).toBeInTheDocument();
    expect(start).not.toHaveBeenCalled();

    await user.click(button);
    await waitFor(() => expect(router.state.location.search).toMatchObject({ run: 'r-1' }));
    expect(start).toHaveBeenCalledTimes(1);
    expect(start).toHaveBeenCalledWith(KTR, { YEAR: '2026' }, expect.stringMatching(/^[0-9a-f-]{36}$/));
    expect(await screen.findByText('Waiting')).toBeInTheDocument();
    expect(log).not.toHaveBeenCalled();
  });

  it('a reload shows the same run and starts nothing', async () => {
    get.mockResolvedValue(run({ state: 'RUNNING', reasonCode: null }));
    await renderApp(at('&run=r-1'));
    expect(await screen.findByText('Running')).toBeInTheDocument();
    expect(start).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: 'Run' })).not.toBeInTheDocument();
  });

  it('a press after a lost answer sends the same request id; one after a refusal a new one', async () => {
    const user = userEvent.setup();
    start.mockRejectedValueOnce(new ApiError(0, '', 'The server can’t be reached.')).mockRejectedValueOnce(new RunRefused('TOO_MANY', 'x'));
    await renderApp(at());
    await user.click(await screen.findByRole('button', { name: 'Run' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('can’t be reached');
    await user.click(screen.getByRole('button', { name: 'Run' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Too many runs are waiting or running'));
    await user.click(screen.getByRole('button', { name: 'Run' }));
    await waitFor(() => expect(start).toHaveBeenCalledTimes(3));
    const ids = start.mock.calls.map((c) => c[2]);
    expect(ids[1]).toBe(ids[0]);
    expect(ids[2]).not.toBe(ids[0]);
  });

  it('says why it waits, stops it, and says how it ended', async () => {
    const user = userEvent.setup();
    get.mockResolvedValue(run({ reasonCode: 'busy' }));
    stop.mockImplementation(async () => {
      get.mockResolvedValue(run({ state: 'STOPPED', ended: true, endedAt: new Date('2026-12-21T10:05:00Z') }));
      return run({ state: 'STOPPING' });
    });
    await renderApp(at('&run=r-1'));
    expect(await screen.findByText(/All workers are busy/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Stop' }));
    expect(await screen.findByText('It was stopped before it was done.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Stop' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run again' })).toBeEnabled();
  });

  it('loads the log only when asked, and shows it as text', async () => {
    const user = userEvent.setup();
    get.mockResolvedValue(run({ state: 'FAILED', ended: true }));
    log.mockResolvedValue('<img src=x onerror=alert(1)>');
    await renderApp(at('&run=r-1'));
    const button = await screen.findByRole('button', { name: 'Show log' });
    expect(log).not.toHaveBeenCalled();
    await user.click(button);
    const region = await screen.findByRole('region', { name: 'Log' });
    expect(region).toHaveTextContent('<img src=x onerror=alert(1)>');
    expect(within(region).queryByRole('img')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Refresh log' }));
    await waitFor(() => expect(log).toHaveBeenCalledTimes(2));
  });

  it('switched off later, an existing run can still be seen and stopped but not started again', async () => {
    status.mockResolvedValue({ enabled: false, ready: false, reasonCode: 'SWITCHED_OFF' });
    get.mockResolvedValue(run({ state: 'RUNNING' }));
    await renderApp(at('&run=r-1'));
    expect(await screen.findByRole('button', { name: 'Stop' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: 'Run again' })).not.toBeInTheDocument();
  });

  it('can’t run without a place to run, and says so', async () => {
    status.mockResolvedValue({ enabled: true, ready: false, reasonCode: 'NOT_CONFIGURED', reason: 'x' });
    await renderApp(at());
    expect(await screen.findByRole('button', { name: 'Run' })).toBeDisabled();
    expect(screen.getByRole('alert')).toHaveTextContent('No place to run transformations and jobs is set up');
  });

  it('when the server doesn’t say where files run, the plugin’s page isn’t opened: it would run the file', async () => {
    status.mockRejectedValue(new ApiError(500, '', '500'));
    await renderApp(at());
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
    expect(screen.queryByTitle('Load orders')).not.toBeInTheDocument();
  });

  it('a run of somebody else isn’t there', async () => {
    get.mockRejectedValue(new ApiError(404, '', '404'));
    await renderApp(at('&run=r-9'));
    expect(await screen.findByRole('alert')).toHaveTextContent('isn’t there any more, or it isn’t yours');
  });

  it('is there in German', async () => {
    await applyLanguage('de');
    get.mockResolvedValue(run({ state: 'EXPIRED', ended: true, reasonCode: 'no_worker' }));
    await renderApp(at('&run=r-1'));
    expect(await screen.findByText('Nicht gestartet')).toBeInTheDocument();
    expect(screen.getByText(/Kein Worker ist verbunden/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Erneut ausführen' })).toBeInTheDocument();
  });
});
