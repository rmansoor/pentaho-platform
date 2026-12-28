/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderPage } from '../test/render-page';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import type { TrayWorker, TraySource } from '../api/tray';

/** CWDI-459: an admin restarts a worker from the Tray page, so nobody needs its machine. */
describe('Restart worker (CWDI-459)', () => {
  type Change = (w: TrayWorker) => TrayWorker;

  async function openSheet(name: string, change: Change, more: Partial<TraySource> = {}) {
    const source = createFixtureTraySource();
    const mark = <W extends TrayWorker>(w: W): W => (w.name === name ? (change(w) as W) : w);
    await renderPage({
      ...source,
      listWorkers: async (s) => (await source.listWorkers(s)).map(mark),
      getWorker: async (id, s) => mark(await source.getWorker(id, s)),
      ...more,
    });
    const user = userEvent.setup();
    const table = (await screen.findAllByRole('table'))[0]!;
    await user.click(within(table).getByRole('button', { name: `Open details for ${name}` }));
    const sheet = await screen.findByRole('dialog', { name: `Worker ${name}` });
    return { user, sheet };
  }

  const canRestart: Change = (w) => ({
    ...w,
    capabilities: [...(w.capabilities ?? []), 'worker-restart'],
    snapshot: w.snapshot ? { ...w.snapshot, runningCount: 2 } : w.snapshot,
  });

  it('asks first, saying how many runs stop and that they retry only if their job allows it', async () => {
    let restarting = false;
    const restartWorker = vi.fn(async (id: string) => {
      restarting = true;
      return { workerId: id, stopping: 2 };
    });
    const { user, sheet } = await openSheet(
      'worker-01',
      (w) => {
        const c = canRestart(w);
        return restarting ? { ...c, restart: { restarting: true, requestedBy: 'admin', requestedAt: new Date().toISOString() } } : c;
      },
      { restartWorker },
    );
    await user.click(within(sheet).getByRole('button', { name: 'Restart' }));
    expect(
      within(sheet).getByText(
        'Restart worker-01? Its 2 running runs stop; they are lost, and run again only if their job allows another try (maxAttempts).',
      ),
    ).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Keep as is' }));
    expect(restartWorker).not.toHaveBeenCalled();

    await user.click(within(sheet).getByRole('button', { name: 'Restart' }));
    await user.click(within(sheet).getByRole('button', { name: 'Restart worker' }));
    expect(restartWorker).toHaveBeenCalledWith(expect.stringMatching(/./));
    expect(await within(sheet).findByText(/^Restarting, asked by admin at /)).toBeInTheDocument();
    expect(within(sheet).queryByRole('button', { name: 'Restart' })).toBeNull();
  });

  it('is offered but off when the worker’s Tray plugin is too old', async () => {
    const { sheet } = await openSheet('worker-01', (w) => ({ ...w, capabilities: (w.capabilities ?? []).filter((c) => c !== 'worker-restart') }));
    expect(within(sheet).getByRole('button', { name: 'Restart' })).toBeDisabled();
    expect(within(sheet).getByText('Update the Tray plugin on this worker to restart it from here.')).toBeInTheDocument();
  });

  it('offers a restart of an offline worker that still answers on its address', async () => {
    const workerReachable = vi.fn(async () => ({ reachable: true, restarting: false }));
    const { sheet } = await openSheet('worker-04', (w) => ({ ...canRestart(w), state: 'OFFLINE' }), { workerReachable });
    expect(await within(sheet).findByText('Offline in Tray, but it answers on its address: restarting it may bring it back.')).toBeInTheDocument();
    expect(within(sheet).getByRole('button', { name: 'Restart' })).toBeEnabled();
    expect(within(sheet).getByRole('button', { name: 'Remove' })).toBeInTheDocument();
  });

  it('offers nothing new for an offline worker that doesn’t answer', async () => {
    const workerReachable = vi.fn(async () => ({ reachable: false, why: 'Tray couldn’t reach the worker' }));
    const { sheet } = await openSheet('worker-04', (w) => ({ ...canRestart(w), state: 'OFFLINE' }), { workerReachable });
    await vi.waitFor(() => expect(workerReachable).toHaveBeenCalled());
    expect(within(sheet).queryByRole('button', { name: 'Restart' })).toBeNull();
    expect(within(sheet).getByRole('button', { name: 'Remove' })).toBeInTheDocument();
  });

  it('shows what the worker said after its restart, with what to do', async () => {
    const { sheet } = await openSheet('worker-01', (w) => ({
      ...canRestart(w),
      restart: { restarting: false, note: "1 run didn't stop; restart the worker's process", noteAt: new Date().toISOString() },
    }));
    expect(within(sheet).getByText("1 run didn't stop; restart the worker's process")).toBeInTheDocument();
    expect(
      within(sheet).getByText('A restart from here keeps the same process. Restart the worker on its machine to end those runs.'),
    ).toBeInTheDocument();
  });
});
