/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/http';
import { TraySourceProvider, httpTraySource, offersRunControl, type RunControl, type TrayRun, type TraySource, type TrayWorker } from '../api/tray';
import { applyLanguage } from '../i18n';
import { RunControls } from './RunControls';

const run: TrayRun = { workerId: 'w1', carteId: 'c1', kind: 'trans', name: 'load_dw', state: 'running', status: 'Running' };
const controlRun = vi.fn<TraySource['controlRun']>();
const said = (state: RunControl['state'], applied = true, jobCancelled = false): RunControl => ({ applied, state, jobCancelled });

function show(of: Partial<TrayRun> = {}) {
  const queryClient = new QueryClient();
  const ui = (r: Partial<TrayRun>, from: { heartbeat?: string; askedAt?: number } = {}) => (
    <QueryClientProvider client={queryClient}>
      <TraySourceProvider source={{ ...httpTraySource, controlRun }}>
        <RunControls run={{ ...run, ...r }} heartbeat="h0" {...from} />
      </TraySourceProvider>
    </QueryClientProvider>
  );
  const view = render(ui(of));
  return { ...view, update: (r: Partial<TrayRun>, from?: { heartbeat?: string; askedAt?: number }) => view.rerender(ui(r, from)) };
}

const buttons = () => screen.queryAllByRole('button').map((b) => b.textContent);
const press = (name: string) => userEvent.click(screen.getByRole('button', { name }));

beforeEach(() => void controlRun.mockReset());
afterEach(() => applyLanguage('en'));

describe('stop, pause and resume', () => {
  it('offer what fits the run', () => {
    const { update } = show();
    expect(buttons()).toEqual(['Pause', 'Stop']);
    update({ state: 'paused' });
    expect(buttons()).toEqual(['Resume', 'Stop']);
    update({ kind: 'job' });
    expect(buttons()).toEqual(['Stop']);
    for (const state of ['waiting', 'finished', 'failed', 'stopped'] as const) {
      update({ state });
      expect(buttons()).toEqual([]);
    }
  });

  it('are only there for a worker that can do it', () => {
    const worker = (capabilities: string[], state: TrayWorker['state'] = 'ONLINE') => ({ capabilities, state }) as TrayWorker;
    expect(offersRunControl(worker(['run-control']))).toBe(true);
    expect(offersRunControl(worker(['run-log', 'run-details']))).toBe(false);
    expect(offersRunControl(worker(['run-control'], 'PENDING'))).toBe(false);
    expect(offersRunControl(undefined)).toBe(false);
  });

  it('ask first, and do nothing when the answer is no', async () => {
    show({ trayJobId: 'j1' });
    await press('Stop');
    expect(screen.getByRole('group')).toHaveAccessibleName(/^Stop load_dw\?.*Tray’s job for it is cancelled too/);
    expect(screen.getByRole('button', { name: 'Leave it as it is' })).toHaveFocus();
    await userEvent.keyboard('{Enter}');
    expect(screen.getByRole('button', { name: 'Stop' })).toHaveFocus();
    expect(controlRun).not.toHaveBeenCalled();
  });

  it('say that the run is stopping, not that it has stopped, and offer nothing more', async () => {
    controlRun.mockResolvedValue(said('stopping', true, true));
    const { update } = show({ trayJobId: 'j1' });
    await press('Stop');
    await press('Stop the run');
    expect(controlRun).toHaveBeenCalledWith('w1', 'c1', 'stop');
    const status = screen.getByRole('status');
    expect(status).toHaveTextContent('The worker is stopping the run.');
    expect(status).toHaveTextContent('Tray’s job is cancelled.');
    expect(status).toHaveFocus();
    for (const heartbeat of ['h1', 'h2', 'h3']) update({}, { heartbeat, askedAt: Date.now() + 1000 });
    expect(buttons()).toEqual([]);
    expect(screen.getByRole('status')).toHaveTextContent('is stopping');
    update({ state: 'stopped' });
    expect(screen.getByRole('status')).toHaveTextContent('The run has ended. Its state: Stopped. Tray’s job is cancelled.');
    expect(screen.getByRole('status')).toHaveFocus();
  });

  it('are gone without a word when the run ends and nobody asked for anything', () => {
    const { update, container } = show();
    update({ state: 'finished' });
    expect(container).toBeEmptyDOMElement();
  });

  it('say so when the run had just ended by itself', async () => {
    controlRun.mockResolvedValue(said('finished', false));
    show();
    await press('Stop');
    await press('Stop the run');
    expect(screen.getByRole('status')).toHaveTextContent('The run has ended. Its state: Finished.');
    expect(buttons()).toEqual([]);
  });

  it('go from pause to resume at once, until a newer heartbeat says otherwise', async () => {
    controlRun.mockResolvedValue(said('paused'));
    const { update } = show();
    await press('Pause');
    await press('Pause the run');
    expect(screen.getByRole('status')).toHaveTextContent('The worker has paused the run.');
    expect(buttons()).toEqual(['Resume', 'Stop']);
    // The first new heartbeat may be from before the pause.
    update({}, { heartbeat: 'h1' });
    expect(buttons()).toEqual(['Resume', 'Stop']);
    // The next isn't: somebody else resumed it meanwhile.
    update({}, { heartbeat: 'h2' });
    expect(buttons()).toEqual(['Pause', 'Stop']);
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
  });

  it('keep the answer while no heartbeat comes or the worker agrees, and drop it when the worker itself says otherwise', async () => {
    controlRun.mockResolvedValue(said('paused'));
    const { update } = show();
    await press('Pause');
    await press('Pause the run');
    update({}, { askedAt: 1 }); // read before the answer
    expect(screen.getByRole('status')).toHaveTextContent('has paused the run');
    update({ state: 'paused' }, { askedAt: Date.now() + 1000 });
    expect(screen.getByRole('status')).toHaveTextContent('has paused the run');
    update({}, { askedAt: Date.now() + 2000 });
    expect(buttons()).toEqual(['Pause', 'Stop']);
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
  });

  it('say that nothing changed when it did not', async () => {
    controlRun.mockResolvedValue(said('paused', false));
    show();
    await press('Pause');
    await press('Pause the run');
    expect(screen.getByRole('status')).toHaveTextContent('The worker changed nothing. The run’s state: Paused.');
  });

  it.each([
    ['run_control_unknown', 409, /it isn’t known whether this happened/],
    ['tray_unreachable', 502, /it isn’t known whether this happened/],
    [undefined, 0, /it isn’t known whether this happened/],
    ['worker_unreachable', 409, /can’t be reached, so nothing has changed/],
    ['run_gone', 404, /no longer has this run/],
    ['forbidden', 403, /^Not allowed\.$/],
  ])('for %s (HTTP %i) say what is known, and can be tried again', async (code, status, text) => {
    controlRun.mockRejectedValue(new ApiError(status, '/x', 'Not allowed.', code));
    show();
    await press('Stop');
    await press('Stop the run');
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    expect(screen.getByRole('button', { name: 'Stop' })).toHaveFocus();
    expect(buttons()).toEqual(['Pause', 'Stop']);
  });

  it('speak German', async () => {
    await applyLanguage('de');
    show();
    await press('Stoppen');
    expect(screen.getByRole('group')).toHaveAccessibleName(/^load_dw stoppen\?/);
  });
});
