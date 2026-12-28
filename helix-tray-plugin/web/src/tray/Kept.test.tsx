/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppProviders, createQueryClient } from '../App';
import { ApiError } from '../api/http';
import { runDetailsSchema, type KeptLog, type TrayRun, type TraySource, type TrayWorker } from '../api/tray';
import transJson from '../api/mock/tray/run-details-trans.json';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import { applyLanguage } from '../i18n';
import { RunSheet } from './RunSheet';
import { MAX_LINES } from './useRunLog';

const run: TrayRun = { workerId: 'w1', workerName: 'worker-01', carteId: 'c1', kind: 'trans', name: 'load_dw', state: 'finished', status: 'Finished', startedAt: '2026-12-08T10:00:00Z', endedAt: '2026-12-08T10:01:00Z' };
const worker = { workerId: 'w1', name: 'worker-01', advertisedUrl: 'https://w1', state: 'ONLINE', capabilities: ['run-log', 'run-details'] } as unknown as TrayWorker;
const kept = (over: Partial<KeptLog>): KeptLog => ({ state: 'kept', shortened: false, truncated: false, details: false, retentionDays: 14, ...over });
const details = { ...runDetailsSchema.parse(transJson), layout: undefined };
const part = (text: string) => ({ text, nextLine: text.length, truncated: false, more: false, running: false });

const getKeptLog = vi.fn<TraySource['getKeptLog']>();
const getKeptLogText = vi.fn<TraySource['getKeptLogText']>();
const getKeptDetails = vi.fn<TraySource['getKeptDetails']>();
const getRunLog = vi.fn<TraySource['getRunLog']>();
const getRunDetails = vi.fn<TraySource['getRunDetails']>();

beforeEach(() => {
  for (const f of [getKeptLog, getKeptLogText, getKeptDetails, getRunLog, getRunDetails]) f.mockReset();
  getKeptLogText.mockResolvedValue(part('kept line\n'));
  getKeptDetails.mockResolvedValue(details);
  getRunLog.mockResolvedValue(part('worker line\n'));
  getRunDetails.mockResolvedValue(details);
});
afterEach(() => applyLanguage('en'));

function open(workers: TrayWorker[] = [worker], of: TrayRun = run) {
  const source = { ...createFixtureTraySource(), getKeptLog, getKeptLogText, getKeptDetails, getRunLog, getRunDetails, listRuns: async () => ({ runs: [of] }) };
  render(
    <AppProviders queryClient={createQueryClient()} traySource={source}>
      <RunSheet run={run} from={null} workers={workers} now={Date.parse('2026-12-08T10:05:00Z')} />
    </AppProviders>,
  );
}

describe('the kept log of an ended run', () => {
  it('is shown with its figures when the worker is gone, and the worker is not asked', async () => {
    getKeptLog.mockResolvedValue(kept({ details: true, shortened: true, expiresAt: '2026-12-22T10:01:00Z' }));
    open([]);
    expect(await screen.findByText('kept line')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Steps' })).toBeInTheDocument();
    expect(screen.getByText(/^Kept by Tray until .*It was too long to keep whole/)).toBeInTheDocument();
    expect(getRunLog).not.toHaveBeenCalled();
    expect(getRunDetails).not.toHaveBeenCalled();
  });

  it('is shown whole, beyond what is shown of a running one', async () => {
    getKeptLog.mockResolvedValue(kept({}));
    getKeptLogText.mockResolvedValue(part(Array.from({ length: MAX_LINES + 10 }, (_, i) => `line ${i};`).join('\n') + '\n'));
    open();
    await waitFor(() => expect(screen.getByRole('log')).toHaveTextContent('line 0;'));
    expect(screen.queryByText(/Only the newest lines/)).not.toBeInTheDocument();
  });

  it.each<[Partial<KeptLog>, RegExp]>([
    [{ state: 'off', reason: 'no_key' }, /Logs aren’t kept: no key is set/],
    [{ state: 'off', reason: 'bad_key' }, /the key can’t be used/],
    [{ state: 'wanted' }, /Tray is getting this log/],
    [{ state: 'wanted', reason: 'worker_unreachable' }, /tries again for up to 24 hours\. Tray couldn't reach the worker/],
    [{ state: 'unavailable', reason: 'run_gone' }, /couldn’t get this log to keep it\. The worker no longer has this run/],
    [{ state: 'unavailable', reason: 'something_new' }, /^Tray couldn’t get this log to keep it\.$/],
    [{ state: 'expired' }, /kept for 14 days/],
    [{ state: 'dropped' }, /total-size/],
    [{ state: 'locked', reason: 'key 1a2b3c4d' }, /because key 1a2b3c4d isn’t set/],
    [{ state: 'none' }, /ended before logs were kept/],
  ])('%j: says why, and the log comes from the worker', async (over, text) => {
    getKeptLog.mockResolvedValue(kept(over));
    open();
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(await screen.findByText('worker line')).toBeInTheDocument();
    expect(getKeptLogText).not.toHaveBeenCalled();
  });

  it('is not missed with an older Tray', async () => {
    getKeptLog.mockRejectedValue(new ApiError(404, '/x', 'no', 'not_found'));
    open();
    expect(await screen.findByText('worker line')).toBeInTheDocument();
    expect(screen.queryByRole('note')).not.toBeInTheDocument();
  });

  it('is not asked for while the run goes on', async () => {
    getRunLog.mockResolvedValue({ ...part('worker line\n'), running: true });
    open([worker], { ...run, state: 'running', endedAt: undefined });
    expect(await screen.findByText('worker line')).toBeInTheDocument();
    expect(getKeptLog).not.toHaveBeenCalled();
  });

  it('is refused in plain words when the reading could not be recorded', async () => {
    getKeptLog.mockResolvedValue(kept({}));
    getKeptLogText.mockRejectedValue(new ApiError(503, '/x', 'off', 'audit_off'));
    open();
    expect(await screen.findByText(/only shown when each reading is recorded/)).toBeInTheDocument();
  });

  it('is described in German too', async () => {
    await applyLanguage('de');
    getKeptLog.mockResolvedValue(kept({ state: 'off', reason: 'no_key' }));
    open();
    expect(await screen.findByRole('note', { name: 'Aufbewahrte Logs' })).toHaveTextContent('Es ist kein Schlüssel gesetzt');
  });
});
