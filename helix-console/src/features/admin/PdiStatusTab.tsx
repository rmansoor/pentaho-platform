/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { Card, IconButton } from '@helix/ui';
import { usePdiStatus } from '../../api/admin';
import { formatUptime, type PdiRun } from '../../api/pdi-status';
import { formatSize } from '../files/format';
import { QueryError } from '../files/QueryError';
import { PdiRunActions } from './PdiRunActions';
import { PdiRunBadge, PdiRunSheet, shortDate } from './PdiRunSheet';
import { t } from '../../i18n';

/**
 * Administration > PDI status: what the server's Carte servlet is running, and the JVM's figures. Runs on this server
 * can be stopped, paused, resumed and removed (CWBA-169); runs on Tray workers are on the Tray page, `onOpenTray`.
 */
export function PdiStatusTab({ onOpenTray }: { onOpenTray?: () => void } = {}) {
  const status = usePdiStatus();
  const [open, setOpen] = useState<PdiRun | null>(null);

  if (status.isPending) return <p className="m-0 text-fg-muted">{t('admin.pdi.loading')}</p>;
  if (status.isError) return <QueryError error={status.error} onRetry={() => void status.refetch()} />;

  const s = status.data;
  const used = s.memoryTotal !== undefined && s.memoryFree !== undefined ? s.memoryTotal - s.memoryFree : undefined;
  const figures: Array<[string, string | undefined]> = [
    [t('admin.pdi.memory'), used !== undefined ? t('admin.pdi.memoryOf', { used: formatSize(used), total: formatSize(s.memoryTotal) }) : undefined],
    [t('admin.pdi.cpu'), s.cpuCores !== undefined ? t('admin.pdi.cores', { count: s.cpuCores }) : undefined],
    [t('admin.pdi.load'), s.loadAverage !== undefined && s.loadAverage >= 0 ? s.loadAverage.toFixed(2) : undefined],
    [t('admin.pdi.threads'), s.threadCount?.toString()],
    [t('admin.pdi.uptime'), s.uptimeMs !== undefined ? formatUptime(s.uptimeMs) : undefined],
    [t('admin.pdi.os'), s.os],
  ];

  return (
    <div className="flex flex-col gap-4">
      <Card className="p-5">
        <div className="mb-3 flex items-center gap-2">
          <h2 className="m-0 text-[15px] font-bold">{t('admin.pdi.server')}</h2>
          <span className="inline-flex h-6 items-center gap-1.5 rounded-full bg-success-bg px-2.5 text-[12px] font-bold text-success-fg">
            <span aria-hidden="true" className="size-1.5 rounded-full bg-success-fg" />
            {s.status || t('admin.pdi.online')}
          </span>
          <div className="flex-1" />
          <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={() => void status.refetch()}>
            <RefreshCw size={16} aria-hidden="true" className={status.isFetching ? 'animate-spin motion-reduce:animate-none' : undefined} />
          </IconButton>
        </div>
        <dl className="m-0 grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-3 lg:grid-cols-6">
          {figures.map(([label, value]) => (
            <div key={label}>
              <dt className="text-[12.5px] font-semibold text-fg-muted">{label}</dt>
              <dd className="m-0 tabular-nums">{value ?? '—'}</dd>
            </div>
          ))}
        </dl>
      </Card>

      {onOpenTray && (
        <p className="m-0 flex flex-wrap items-center gap-x-2 text-[13.5px] text-fg-muted">
          {t('admin.pdi.trayHint')}
          <button type="button" onClick={onOpenTray} className="font-semibold text-accent hover:underline">
            {t('admin.pdi.openTray')}
          </button>
        </p>
      )}
      <Card className="overflow-hidden">
        {s.runs.length === 0 ? (
          <div className="px-[18px] py-10 text-center">
            <p className="m-0 font-semibold">{t('admin.pdi.none')}</p>
            <p className="m-0 mt-1 text-fg-muted">{t('admin.pdi.noneHint')}</p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[960px] border-collapse text-left">
              <caption className="sr-only">{t('admin.pdi.runs')}</caption>
              <thead>
                <tr className="text-[12.5px] font-semibold text-fg-muted">
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('admin.pdi.columns.name')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.pdi.columns.type')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.pdi.columns.status')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.pdi.columns.logged')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.pdi.columns.error')}</th>
                  <th scope="col" className="px-[18px] py-2.5 text-right font-semibold">{t('admin.pdi.columns.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {s.runs.map((run) => (
                  <tr key={`${run.kind}:${run.id}`} className="border-t border-divider align-middle hover:bg-bg">
                    <th scope="row" className="px-[18px] py-2.5 font-normal">
                      <button
                        type="button"
                        onClick={() => setOpen(run)}
                        title={t('admin.pdi.openDetails')}
                        className="text-left font-semibold text-fg hover:text-accent hover:underline"
                      >
                        {run.name}
                      </button>
                    </th>
                    <td className="px-3 py-2.5 text-fg-soft">{t(`admin.pdi.kind.${run.kind}`)}</td>
                    <td className="px-3 py-2.5">
                      <PdiRunBadge run={run} />
                    </td>
                    <td className="px-3 py-2.5 font-mono text-[12.5px] tabular-nums text-fg-soft">{shortDate(run.logDate)}</td>
                    <td className="max-w-[320px] truncate px-3 py-2.5 text-danger-fg" title={run.error}>
                      {run.error ?? ''}
                    </td>
                    <td className="px-[18px] py-1.5">
                      <PdiRunActions run={run} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
      {open && <PdiRunSheet key={`${open.kind}:${open.id}`} run={open} onClose={() => setOpen(null)} />}
    </div>
  );
}
