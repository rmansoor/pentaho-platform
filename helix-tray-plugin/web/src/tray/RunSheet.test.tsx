/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/http';
import { TraySourceProvider, httpTraySource, runDetailsSchema, type RunState, type TrayRun, type TraySource, type TrayWorker } from '../api/tray';
import transJson from '../api/mock/tray/run-details-trans.json';
import { RunSheet } from './RunSheet';

const NOW = Date.parse('2026-12-08T10:05:00Z');
const run: TrayRun = { workerId: 'w1', carteId: 'c1', kind: 'trans', name: 'load_dw', state: 'running', status: 'Running', startedAt: '2026-12-08T10:04:50Z' };
const worker = (capabilities: string[]): TrayWorker => ({
  workerId: 'w1', name: 'w1', advertisedUrl: 'https://w1', state: 'ONLINE', legacy: false, slots: 4, labels: {}, registeredAt: '2026-12-08T09:00:00Z', capabilities,
});
const getRunDetails = vi.fn<TraySource['getRunDetails']>();

/** The panel, with Tray's list saying `listed` and the worker itself answering `getRunDetails`. */
async function show(listed: RunState, capabilities = ['run-log', 'run-details', 'run-control']) {
  const source: TraySource = {
    ...httpTraySource,
    getRunDetails,
    listRuns: () => Promise.resolve({ runs: [{ ...run, state: listed }], nextCursor: null }),
    getRunLog: () => Promise.resolve({ text: 'a line\n', nextLine: 2, truncated: false, more: false, running: true }),
  };
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <TraySourceProvider source={source}>
        <RunSheet run={{ workerId: 'w1', carteId: 'c1' }} from={null} workers={[worker(capabilities)]} now={NOW} />
      </TraySourceProvider>
    </QueryClientProvider>,
  );
  await screen.findByText('Started by');
}
const workerSays = (state: RunState) => getRunDetails.mockResolvedValue({ ...runDetailsSchema.parse(transJson), layout: undefined, state, steps: [] });

beforeEach(() => void getRunDetails.mockReset());

describe("the top of a run's panel", () => {
  it('follows the worker, ahead of the list', async () => {
    workerSays('paused');
    await show('running');
    expect(await screen.findByRole('button', { name: 'Resume' })).toBeInTheDocument();
    expect(screen.getByText('Paused')).toBeInTheDocument();
    expect(screen.queryByText('Running')).not.toBeInTheDocument();
  });

  it('offers nothing more once the worker says the run has ended', async () => {
    workerSays('stopped');
    await show('paused');
    expect(await screen.findByText('Stopped')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Resume' })).not.toBeInTheDocument();
  });

  it('keeps what the list says of an ended run', async () => {
    workerSays('finished');
    await show('stopped');
    await screen.findByRole('heading', { name: 'Steps' });
    expect(screen.getByText('Stopped')).toBeInTheDocument();
  });

  it('follows the list when the worker has no answer, or is too old to be asked', async () => {
    getRunDetails.mockRejectedValue(new ApiError(502, '/x', 'no answer', 'worker_unreachable'));
    await show('running');
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();
  });

  it('asks an older worker nothing', async () => {
    await show('running', ['run-log']);
    expect(screen.getByText('Running')).toBeInTheDocument();
    expect(getRunDetails).not.toHaveBeenCalled();
  });
});
