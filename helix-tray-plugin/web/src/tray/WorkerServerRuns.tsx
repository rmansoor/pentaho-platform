/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { Button } from '@helix/ui';
import { useCancelJob, useServerRunsAction, type StillGoing, type TrayWorker } from '../api/tray';
import { Figures } from '../ui/Figures';
import { formatDateTime } from '../ui/format';
import { t, type MessageKey } from '../i18n';

const STATE: Record<string, MessageKey> = {
  not_offered: 'tray.sheet.serverRunsNotOffered',
  not_secure: 'tray.sheet.serverRunsNotSecure',
  needs_approval: 'tray.sheet.serverRunsNeedsApproval',
  approved: 'tray.sheet.serverRunsApproved',
};

const message = (e: unknown) => (e instanceof Error ? e.message : String(e));

/**
 * Runs of the Pentaho Server on a worker: whether Tray may send it them, approving them for the keys whose fingerprint
 * the administrator compared, and ending that. Ending stops no run, so the runs still going are listed then, each with
 * Stop, and Stop all (CWDI-384). Nothing shows for a Tray too old to say.
 */
export function WorkerServerRuns({ worker }: { worker: TrayWorker }) {
  const sr = worker.serverRuns;
  const action = useServerRunsAction();
  const cancel = useCancelJob();
  const [fingerprint, setFingerprint] = useState('');
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  /** What ending the approval answered; kept until the sheet closes. */
  const [ended, setEnded] = useState<{ going: StillGoing[]; more: boolean } | null>(null);
  const [stopped, setStopped] = useState<Set<string>>(new Set());
  const [stopErrors, setStopErrors] = useState<string[]>([]);
  if (!sr) return null;

  const approve = () => {
    setError(null);
    action.mutate(
      { id: worker.workerId, fingerprint: fingerprint.trim() },
      { onSuccess: () => { setFingerprint(''); setEnded(null); }, onError: (e) => setError(t('tray.actions.failed', { message: message(e) })) },
    );
  };
  const end = () => {
    setError(null);
    action.mutate(
      { id: worker.workerId },
      {
        onSuccess: (w) => {
          setStopped(new Set());
          setStopErrors([]);
          setEnded({ going: w.serverRuns?.stillGoing ?? [], more: !!w.serverRuns?.more });
        },
        onError: (e) => setError(t('tray.actions.failed', { message: message(e) })),
        onSettled: () => setConfirming(false),
      },
    );
  };
  const stop = async (runs: StillGoing[]) => {
    const failures: string[] = [];
    for (const r of runs) {
      try {
        await cancel.mutateAsync(r.jobId);
        setStopped((s) => new Set(s).add(r.jobId));
      } catch (e) {
        failures.push(t('tray.sheet.stopFailed', { name: r.name ?? r.jobId, message: message(e) }));
      }
    }
    setStopErrors(failures);
  };
  const left = ended ? ended.going.filter((r) => !stopped.has(r.jobId)) : [];

  return (
    <section aria-labelledby="tray-sheet-server-runs" className="flex flex-col gap-3">
      <h3 id="tray-sheet-server-runs" className="m-0 text-[14px] font-bold">{t('tray.sheet.serverRuns')}</h3>
      <Figures
        items={[
          [t('tray.sheet.serverRunsState'), STATE[sr.state] ? t(STATE[sr.state]!) : sr.state],
          [t('tray.sheet.serverRunsFingerprint'), sr.fingerprint ? <span className="font-mono">{sr.fingerprint}</span> : undefined],
          [t('tray.sheet.serverRunsApprovedBy'), sr.approvedBy ? `${sr.approvedBy}${sr.approvedAt ? ` · ${formatDateTime(new Date(sr.approvedAt))}` : ''}` : undefined],
        ]}
      />
      {sr.reason && sr.state !== 'approved' && <p className="m-0 text-[12.5px] text-fg-muted">{sr.reason}</p>}

      {sr.state === 'needs_approval' && (
        <form
          className="flex flex-col gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            if (fingerprint.trim()) approve();
          }}
        >
          <p className="m-0 text-[12.5px]">{t('tray.sheet.serverRunsCompare')}</p>
          <div className="flex flex-wrap items-center gap-2">
            <input
              aria-label={t('tray.sheet.serverRunsFingerprintInput')}
              placeholder={t('tray.sheet.serverRunsFingerprintInput')}
              value={fingerprint}
              maxLength={64}
              autoComplete="off"
              spellCheck={false}
              onChange={(e) => setFingerprint(e.target.value)}
              className="h-8 min-w-[18rem] flex-1 rounded-control border border-divider bg-bg px-2 font-mono text-[13px]"
            />
            <Button size="sm" type="submit" disabled={action.isPending || !fingerprint.trim()}>
              {t('tray.sheet.serverRunsApprove')}
            </Button>
          </div>
        </form>
      )}

      {sr.state === 'approved' &&
        (confirming ? (
          <div className="flex flex-col gap-2 rounded-card bg-bg p-3">
            <p className="m-0 text-[13px]">{t('tray.sheet.serverRunsEndHint')}</p>
            <div className="flex gap-2">
              <Button size="sm" disabled={action.isPending} className="bg-danger-bg text-danger-fg" onClick={end}>
                {t('tray.sheet.serverRunsEnd')}
              </Button>
              <Button size="sm" variant="ghost" onClick={() => setConfirming(false)}>
                {t('tray.actions.keep')}
              </Button>
            </div>
          </div>
        ) : (
          <div>
            <Button size="sm" disabled={action.isPending} onClick={() => setConfirming(true)}>
              {t('tray.sheet.serverRunsEnd')}
            </Button>
          </div>
        ))}

      {error && <p role="alert" className="m-0 text-[12.5px] text-danger-fg">{error}</p>}

      {ended &&
        (ended.going.length === 0 ? (
          <p role="status" className="m-0 text-[12.5px]">{t('tray.sheet.serverRunsNoneGoing')}</p>
        ) : (
          <div className="flex flex-col gap-2" role="status">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="m-0 text-[13px] font-semibold">{t('tray.sheet.serverRunsEnded')}</p>
              <Button size="sm" disabled={cancel.isPending || left.length === 0} onClick={() => void stop(left)}>
                {t('tray.sheet.stopAll')}
              </Button>
            </div>
            <table className="w-full border-collapse text-left text-[13.5px]" aria-label={t('tray.sheet.serverRunsEnded')}>
              <thead>
                <tr className="border-b border-divider text-fg-muted">
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.stillPipeline')}</th>
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.stillOwner')}</th>
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.stillState')}</th>
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.stillSince')}</th>
                  <th className="py-1.5" />
                </tr>
              </thead>
              <tbody>
                {ended.going.map((r) => {
                  const done = stopped.has(r.jobId);
                  return (
                    <tr key={r.jobId} className="border-b border-divider align-top">
                      <td className="break-all py-1.5 pr-3">{r.name ?? r.jobId}</td>
                      <td className="py-1.5 pr-3">{r.ownerName ?? '—'}</td>
                      <td className="py-1.5 pr-3">
                        {done ? t('tray.sheet.stillStopped') : r.state === 'running' ? t('tray.sheet.stillRunning') : t('tray.sheet.stillDispatched')}
                      </td>
                      <td className="py-1.5 pr-3">{r.since ? formatDateTime(new Date(r.since)) : '—'}</td>
                      <td className="py-1.5 text-right">
                        <Button size="sm" variant="ghost" disabled={done || cancel.isPending} onClick={() => void stop([r])}>
                          {t('tray.sheet.stop')}
                        </Button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
            {ended.more && <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.sheet.serverRunsMore')}</p>}
            {stopErrors.map((m) => (
              <p key={m} role="alert" className="m-0 text-[12.5px] text-danger-fg">{m}</p>
            ))}
          </div>
        ))}
    </section>
  );
}
