/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/http';
import { TraySourceProvider, httpTraySource, workerSchema, type TrayJob, type TraySource, type TrayWorker } from '../api/tray';
import { WorkerServerRuns } from './WorkerServerRuns';

const base = {
  workerId: 'w1', name: 'w1', advertisedUrl: 'https://w1', state: 'ONLINE', legacy: false, slots: 4, labels: {},
  registeredAt: '2026-12-08T09:00:00Z',
};
const worker = (extra: Record<string, unknown>): TrayWorker => workerSchema.parse({ ...base, ...extra });
const FP = '43dc 98f0 7d96 aed3 dd38 6a32 efc8 7ccb';
const approved = worker({ serverRuns: { state: 'approved', fingerprint: FP, approvedBy: 'admin', approvedAt: '2026-12-08T09:00:00Z' } });
const needs = worker({ serverRuns: { state: 'needs_approval', reason: 'An administrator approves runs…', fingerprint: FP } });

const endServerRuns = vi.fn<TraySource['endServerRuns']>();
const approveServerRuns = vi.fn<TraySource['approveServerRuns']>();
const cancelJob = vi.fn<TraySource['cancelJob']>();

function show(w: TrayWorker) {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <TraySourceProvider source={{ ...httpTraySource, endServerRuns, approveServerRuns, cancelJob }}>
        <WorkerServerRuns worker={w} />
      </TraySourceProvider>
    </QueryClientProvider>,
  );
}

const press = (name: string) => userEvent.click(screen.getByRole('button', { name }));
const going = [
  { jobId: 'j1', runId: 'r1', name: 'load_dw', ownerName: 'suzy', state: 'running', since: '2026-12-22T10:00:00Z' },
  { jobId: 'j2', runId: 'r2', name: 'refresh_sales', ownerName: 'pat', state: 'dispatched', since: '2026-12-22T10:01:00Z' },
];

beforeEach(() => {
  endServerRuns.mockReset();
  approveServerRuns.mockReset();
  cancelJob.mockReset();
});

describe('runs of the Pentaho Server on a worker (CWDI-384)', () => {
  it('shows nothing for a Tray too old to say', () => {
    show(worker({}));
    expect(screen.queryByRole('heading', { name: 'Runs of the Pentaho Server' })).toBeNull();
  });

  it('ending the approval lists the runs still going, and Stop and Stop all stop them', async () => {
    endServerRuns.mockResolvedValue(worker({ serverRuns: { state: 'needs_approval', fingerprint: FP, stillGoing: going } }));
    cancelJob.mockResolvedValue({} as TrayJob);
    show(approved);
    expect(screen.getByText('Approved')).toBeInTheDocument();
    await press('End approval');
    // It asks first, and says the runs go on.
    expect(screen.getByText(/Runs it holds now go on/)).toBeInTheDocument();
    expect(endServerRuns).not.toHaveBeenCalled();
    await press('End approval');
    expect(endServerRuns).toHaveBeenCalledWith('w1');

    const table = await screen.findByRole('table', { name: /Approval ended/ });
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(rows[1]).toHaveTextContent('load_dw');
    expect(rows[1]).toHaveTextContent('suzy');
    expect(rows[1]).toHaveTextContent('Running');
    expect(rows[2]).toHaveTextContent('pat');
    expect(rows[2]).toHaveTextContent('Sent to the worker');

    await userEvent.click(within(rows[1]!).getByRole('button', { name: 'Stop' }));
    expect(cancelJob).toHaveBeenCalledWith('j1');
    expect(await within(rows[1]!).findByText('Stopped')).toBeInTheDocument();

    await press('Stop all');
    expect(cancelJob).toHaveBeenCalledTimes(2);
    expect(cancelJob).toHaveBeenLastCalledWith('j2');
    expect(await within(rows[2]!).findByText('Stopped')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Stop all' })).toBeDisabled();
  });

  it('says when no run was going, and when more were going than listed', async () => {
    endServerRuns.mockResolvedValueOnce(worker({ serverRuns: { state: 'needs_approval', fingerprint: FP } }));
    show(approved);
    await press('End approval');
    await press('End approval');
    expect(await screen.findByText(/No server runs were going/)).toBeInTheDocument();
  });

  it('notes a list cut short', async () => {
    endServerRuns.mockResolvedValueOnce(worker({ serverRuns: { state: 'needs_approval', fingerprint: FP, stillGoing: going, more: true } }));
    show(approved);
    await press('End approval');
    await press('End approval');
    expect(await screen.findByText(/The queue lists them all/)).toBeInTheDocument();
  });

  it('a run that cannot be stopped says why, and the others are still stopped', async () => {
    endServerRuns.mockResolvedValue(worker({ serverRuns: { state: 'needs_approval', fingerprint: FP, stillGoing: going } }));
    cancelJob.mockRejectedValueOnce(new ApiError(409, '/x', 'Job j1 is FINISHED; it has already ended.', 'invalid_state'));
    cancelJob.mockResolvedValueOnce({} as TrayJob);
    show(approved);
    await press('End approval');
    await press('End approval');
    await screen.findByRole('table', { name: /Approval ended/ });
    await press('Stop all');
    expect(await screen.findByRole('alert')).toHaveTextContent('load_dw');
    expect(cancelJob).toHaveBeenCalledTimes(2);
  });

  it('approves with the fingerprint the administrator typed', async () => {
    approveServerRuns.mockResolvedValue(approved);
    show(needs);
    expect(screen.getByText('Needs approval')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve server runs' })).toBeDisabled();
    await userEvent.type(screen.getByRole('textbox', { name: /Fingerprint from the worker/ }), ` ${FP} `);
    await press('Approve server runs');
    expect(approveServerRuns).toHaveBeenCalledWith('w1', FP);
  });

  it('shows a refused fingerprint', async () => {
    approveServerRuns.mockRejectedValue(new ApiError(409, '/x', "The fingerprint doesn't match the worker's keys.", 'fingerprint_mismatch'));
    show(needs);
    await userEvent.type(screen.getByRole('textbox', { name: /Fingerprint from the worker/ }), '0000');
    await press('Approve server runs');
    expect(await screen.findByRole('alert')).toHaveTextContent("doesn't match");
  });
});
