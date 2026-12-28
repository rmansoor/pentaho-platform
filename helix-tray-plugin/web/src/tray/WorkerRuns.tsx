/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ChevronRight } from 'lucide-react';
import { useState } from 'react';
import { Button } from '@helix/ui';
import { isActiveRun, useRememberRun, useTrayRuns, type TrayRun, type TrayWorker } from '../api/tray';
import { formatDateTime } from '../ui/format';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';
import { goTo } from './place';
import { errorText, runStateLabel } from './format';
import { RunBadge, runUnreachable, took, UnreachableNote } from './RunBadge';

const STEP = 10;

function RunList({ label, runs, worker, now }: { label: string; runs: TrayRun[]; worker: TrayWorker; now: number }) {
  const remember = useRememberRun();
  return (
    <ul aria-label={label} className="m-0 list-none overflow-hidden rounded-control border border-border p-0">
      {runs.map((r) => (
        <li key={r.carteId} className="border-t border-divider first:border-t-0">
          <button
            type="button"
            aria-label={t('tray.runs.openLabel', { name: r.name, state: [runStateLabel(r.state), runUnreachable(r, worker) && t('tray.runs.unreachable')].filter(Boolean).join(', '), time: took(r, now) })}
            onClick={() => {
              remember(r);
              goTo({ workerId: r.workerId, run: r });
            }}
            className="flex w-full items-center gap-3 px-3 py-2.5 text-left -outline-offset-2 hover:bg-bg"
          >
            <span className="min-w-0 flex-1">
              <span className="block truncate font-semibold text-fg">{r.name}</span>
              <span className="block text-[12px] text-fg-muted">
                {t(`tray.queue.kind.${r.kind}`)}
                {r.startedAt ? ` · ${formatDateTime(new Date(r.startedAt))}` : ''}
              </span>
              {errorText(r) && <span className="line-clamp-2 text-[12px] break-words text-danger-fg">{errorText(r)}</span>}
            </span>
            <span className="text-[12.5px] whitespace-nowrap tabular-nums text-fg-soft">{took(r, now)}</span>
            {runUnreachable(r, worker) && <UnreachableNote />}
            <RunBadge run={r} />
            <ChevronRight size={16} aria-hidden="true" className="shrink-0 text-fg-muted" />
          </button>
        </li>
      ))}
    </ul>
  );
}

/** A worker's runs in its panel: what runs now, then the latest that ended. Each opens on this page. */
export function WorkerRuns({ worker, now }: { worker: TrayWorker; now: number }) {
  const { workerId } = worker;
  const [shown, setShown] = useState(STEP);
  const latest = useTrayRuns({ workerId }, true);
  // Asked for separately: a run that started long ago can be older than the latest fifty.
  const running = useTrayRuns({ workerId, state: 'running' }, true);
  const paused = useTrayRuns({ workerId, state: 'paused' }, true);

  const all = latest.data?.pages.flatMap((p) => p.runs) ?? [];
  const known = new Set(all.map((r) => r.carteId));
  const older = [running, paused].flatMap((q) => q.data?.pages.flatMap((p) => p.runs) ?? []).filter((r) => !known.has(r.carteId));
  const active = [...all.filter(isActiveRun), ...older];
  const ended = all.filter((r) => !isActiveRun(r));
  const more = ended.length > shown || latest.hasNextPage;

  return (
    <>
      <section aria-labelledby="tray-sheet-running">
        <h3 id="tray-sheet-running" className="m-0 mb-2 text-[14px] font-bold">{t('tray.sheet.runningNow')}</h3>
        {latest.isPending ? (
          <p className="m-0 text-fg-muted">{t('tray.runs.loading')}</p>
        ) : latest.isError ? (
          <QueryError error={latest.error} onRetry={() => void latest.refetch()} />
        ) : active.length ? (
          <RunList label={t('tray.sheet.runningNow')} runs={active} worker={worker} now={now} />
        ) : (
          <p className="m-0 text-fg-muted">{t('tray.sheet.nothingRunning')}</p>
        )}
      </section>
      {latest.data && (
        <section aria-labelledby="tray-sheet-recent">
          <h3 id="tray-sheet-recent" className="m-0 mb-2 text-[14px] font-bold">{t('tray.sheet.recentRuns')}</h3>
          {ended.length ? (
            <RunList label={t('tray.sheet.recentRuns')} runs={ended.slice(0, shown)} worker={worker} now={now} />
          ) : (
            <p className="m-0 text-fg-muted">{t('tray.sheet.noRecentRuns')}</p>
          )}
          {more && (
            <Button
              size="sm"
              className="mt-2"
              disabled={latest.isFetchingNextPage}
              onClick={() => {
                if (ended.length < shown + STEP && latest.hasNextPage) void latest.fetchNextPage();
                setShown(shown + STEP);
              }}
            >
              {latest.isFetchingNextPage ? t('tray.runs.loadingMore') : t('tray.runs.more')}
            </Button>
          )}
        </section>
      )}
    </>
  );
}
