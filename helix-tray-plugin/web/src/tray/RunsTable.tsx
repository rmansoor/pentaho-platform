/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Ref } from 'react';
import { ChevronRight } from 'lucide-react';
import { Button, Card } from '@helix/ui';
import { RUN_STATES, useTrayRuns, type RunFilter, type RunState, type TrayRun, type TrayWorker } from '../api/tray';
import { formatDateTime } from '../ui/format';
import { openRow } from '../ui/openRow';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';
import { errorText } from './format';
import { RunBadge, runUnreachable, took, UnreachableNote } from './RunBadge';

const selectClass = 'h-9 rounded-control border border-border bg-surface px-2.5 text-[13px] text-fg';

interface RunsTableProps {
  workers: TrayWorker[];
  now: number;
  filter: RunFilter;
  onFilter: (filter: RunFilter) => void;
  onOpen: (run: TrayRun) => void;
  /** The heading, which gets the focus when something else on the page shows these runs. */
  headingRef?: Ref<HTMLHeadingElement>;
}

/** Run history (CWDI-177): every transformation and job the workers reported, newest first, 50 at a time. Each opens on this page. */
export function RunsTable({ workers, now, filter, onFilter, onOpen, headingRef }: RunsTableProps) {
  const runs = useTrayRuns(filter, true);
  const byId = new Map(workers.map((w) => [w.workerId, w]));
  const rows = runs.data?.pages.flatMap((p) => p.runs) ?? [];

  return (
    <Card className="overflow-hidden">
      <div className="flex flex-wrap items-center gap-3 border-b border-divider px-[18px] py-3">
        <h2 ref={headingRef} tabIndex={-1} className="m-0 scroll-mt-3 text-[15px] font-bold outline-none">{t('tray.runs.title')}</h2>
        <div className="flex-1" />
        <label className="flex items-center gap-2 text-[12.5px] font-semibold text-fg-muted">
          {t('tray.runs.filterState')}
          <select
            className={selectClass}
            value={filter.state ?? ''}
            onChange={(e) => onFilter({ ...filter, state: (e.target.value || undefined) as RunState | undefined })}
          >
            <option value="">{t('tray.runs.allStates')}</option>
            {RUN_STATES.map((s) => (
              <option key={s} value={s}>{t(`tray.runs.state.${s}`)}</option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2 text-[12.5px] font-semibold text-fg-muted">
          {t('tray.runs.filterWorker')}
          <select
            className={selectClass}
            value={filter.workerId ?? ''}
            onChange={(e) => onFilter({ ...filter, workerId: e.target.value || undefined })}
          >
            <option value="">{t('tray.runs.allWorkers')}</option>
            {workers.map((w) => (
              <option key={w.workerId} value={w.workerId}>{w.name}</option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2 text-[12.5px] font-semibold text-fg-muted">
          {t('tray.runs.filterTime')}
          <select className={selectClass} value={filter.last24h ? '24h' : ''} onChange={(e) => onFilter({ ...filter, last24h: e.target.value === '24h' || undefined })}>
            <option value="">{t('tray.runs.anyTime')}</option>
            <option value="24h">{t('tray.runs.last24h')}</option>
          </select>
        </label>
      </div>

      {runs.isPending ? (
        <p className="m-0 px-[18px] py-6 text-fg-muted">{t('tray.runs.loading')}</p>
      ) : runs.isError ? (
        <div className="p-[18px]">
          <QueryError error={runs.error} onRetry={() => void runs.refetch()} />
        </div>
      ) : rows.length === 0 ? (
        <div className="px-[18px] py-10 text-center">
          <p className="m-0 font-semibold">{filter.state || filter.workerId || filter.last24h ? t('tray.runs.noMatch') : t('tray.runs.empty')}</p>
          <p className="m-0 mx-auto mt-1 max-w-[60ch] text-fg-muted">{t('tray.runs.emptyHint')}</p>
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[900px] border-collapse text-left">
              <caption className="sr-only">{t('tray.runs.title')}</caption>
              <thead>
                <tr className="whitespace-nowrap text-[12.5px] font-semibold text-fg-muted">
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('tray.runs.columns.run')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.state')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.worker')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.started')}</th>
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('tray.runs.columns.duration')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((r) => {
                  const worker = byId.get(r.workerId);
                  return (
                    <tr key={`${r.workerId}/${r.carteId}`} onClick={openRow(() => onOpen(r))} className="group cursor-pointer border-t border-divider align-top hover:bg-bg has-[th_button:focus-visible]:bg-bg">
                      <th scope="row" className="px-[18px] py-2.5 font-normal">
                        <button type="button" onClick={() => onOpen(r)} aria-label={t('tray.runs.open', { name: r.name })} className="flex w-full items-center gap-2 text-left">
                          <span className="min-w-0 flex-1">
                            <span className="block font-semibold text-fg group-hover:text-accent group-hover:underline">{r.name}</span>
                            <span className="block font-mono text-[11.5px] text-fg-muted">
                              {t(`tray.queue.kind.${r.kind}`)} · {r.carteId}
                              {r.trayJobId ? ` · ${t('tray.runs.viaTray')}` : ''}
                            </span>
                          </span>
                          <ChevronRight size={16} aria-hidden="true" className="shrink-0 text-fg-muted group-hover:text-accent" />
                        </button>
                      </th>
                      <td className="px-3 py-2.5">
                        <RunBadge run={r} />
                        {runUnreachable(r, worker) && <span className="mt-1 block"><UnreachableNote /></span>}
                        {errorText(r) && <span className="mt-1 line-clamp-2 max-w-[320px] text-[12px] break-words text-danger-fg">{errorText(r)}</span>}
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px]">{r.workerName ?? worker?.name ?? <span className="font-mono">{r.workerId}</span>}</td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px] text-fg-soft">{r.startedAt ? formatDateTime(new Date(r.startedAt)) : '—'}</td>
                      <td className="whitespace-nowrap px-[18px] py-2.5 text-[12.5px] tabular-nums text-fg-soft">{took(r, now)}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <div className="flex items-center gap-3 border-t border-divider px-[18px] py-3 text-[12.5px] text-fg-muted">
            <span>{t('tray.runs.shown', { count: rows.length })}</span>
            <div className="flex-1" />
            {runs.hasNextPage && (
              <Button size="sm" disabled={runs.isFetchingNextPage} onClick={() => void runs.fetchNextPage()}>
                {runs.isFetchingNextPage ? t('tray.runs.loadingMore') : t('tray.runs.more')}
              </Button>
            )}
          </div>
        </>
      )}
    </Card>
  );
}
