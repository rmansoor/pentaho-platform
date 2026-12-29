/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Card } from '@helix/ui';
import { ApiError } from '../api/http';
import { PLUGIN_SYNC_STATES, useTrayPlugins, type PluginStatus, type WantedSet } from '../api/tray';
import { QueryError } from '../ui/QueryError';
import { formatDateTime, formatSize } from '../ui/format';
import { ago } from './format';
import { t } from '../i18n';

const COMMAND = 'java -jar tray-server.jar plugins status --url https://tray.internal:8443 --token-file ~/.tray-admin';

type KnownState = (typeof PLUGIN_SYNC_STATES)[number];
const known = (state: string): state is KnownState => (PLUGIN_SYNC_STATES as readonly string[]).includes(state);

/** A worker's state against its wanted sets, in words; a state a newer Tray adds shows as Tray names it. */
export function pluginStateLabel(s: Pick<PluginStatus, 'state' | 'waitingRuns'>): string {
  if (s.state === 'waiting_for_runs' && s.waitingRuns != null) return t('tray.plugins.state.waitingFor', { count: s.waitingRuns });
  return known(s.state) ? t(`tray.plugins.state.${s.state}`) : s.state;
}

const TONE: Partial<Record<KnownState, string>> = { in_step: 'text-success-fg', failed: 'text-danger-fg', conflict: 'text-danger-fg' };

function changeText(c: PluginStatus['changes'][number]): string {
  if (c.kind === 'install') return t('tray.plugins.change.install', { id: c.id, to: c.to ?? '' });
  if (c.kind === 'remove') return t('tray.plugins.change.remove', { id: c.id });
  return t('tray.plugins.change.change', { id: c.id, from: c.from ?? '', to: c.to ?? '' });
}

function selectorText(selector: string): string {
  return selector === '*' ? t('tray.plugins.everyWorker') : selector;
}

function pluginList(plugins: Record<string, string>): string {
  const entries = Object.entries(plugins);
  return entries.length === 0 ? t('tray.plugins.noPlugins') : entries.map(([id, v]) => `${id} ${v}`).join(', ');
}

const th = 'py-1.5 pr-3 font-semibold';
const td = 'py-1.5 pr-3';

function StatusTable({ workers, now }: { workers: PluginStatus[]; now: number }) {
  return (
    <table className="mt-3 w-full border-collapse text-left text-[13.5px]">
      <caption className="sr-only">{t('tray.plugins.workersCaption')}</caption>
      <thead>
        <tr className="border-b border-divider text-fg-muted">
          <th className={th}>{t('tray.plugins.columns.worker')}</th>
          <th className={th}>{t('tray.plugins.columns.state')}</th>
          <th className={th}>{t('tray.plugins.columns.changes')}</th>
          <th className="py-1.5 font-semibold">{t('tray.plugins.columns.note')}</th>
        </tr>
      </thead>
      <tbody>
        {workers.map((w) => (
          <tr key={w.workerId} className="border-b border-divider align-top">
            <td className={td}>
              <span className="font-semibold">{w.name || w.workerId}</span>
              {w.name && w.name !== w.workerId && <span className="block text-[12.5px] text-fg-muted">{w.workerId}</span>}
            </td>
            <td className={`${td} ${known(w.state) ? (TONE[w.state] ?? '') : ''}`}>
              {pluginStateLabel(w)}
              {w.since && w.state !== 'in_step' && (
                <span className="block text-[12.5px] text-fg-muted">{t('tray.plugins.since', { ago: ago(Math.max(0, Math.round((now - Date.parse(w.since)) / 1000))) })}</span>
              )}
            </td>
            <td className={td}>
              {w.changes.length === 0 ? (
                <span className="text-fg-muted">—</span>
              ) : (
                <ul className="m-0 list-none p-0">
                  {w.changes.map((c) => (
                    <li key={`${c.kind}:${c.id}`}>{changeText(c)}</li>
                  ))}
                </ul>
              )}
            </td>
            <td className="break-words py-1.5">{w.message ?? ''}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function WantedTable({ wanted }: { wanted: WantedSet[] }) {
  return (
    <table className="mt-2 w-full border-collapse text-left text-[13.5px]">
      <caption className="sr-only">{t('tray.plugins.wantedTitle')}</caption>
      <thead>
        <tr className="border-b border-divider text-fg-muted">
          <th className={th}>{t('tray.plugins.columns.label')}</th>
          <th className={th}>{t('tray.plugins.columns.plugins')}</th>
          <th className={th}>{t('tray.plugins.columns.others')}</th>
          <th className="py-1.5 font-semibold">{t('tray.plugins.columns.changed')}</th>
        </tr>
      </thead>
      <tbody>
        {wanted.map((w) => (
          <tr key={w.selector} className="border-b border-divider align-top">
            <td className={`${td} font-mono text-[12.5px]`}>{selectorText(w.selector)}</td>
            <td className={`${td} break-words`}>{pluginList(w.plugins)}</td>
            <td className={td}>{w.removeOthers ? t('tray.plugins.removeOthers') : t('tray.plugins.keepOthers')}</td>
            <td className="py-1.5">
              {w.updatedAt ? formatDateTime(new Date(w.updatedAt)) : ''}
              {w.updatedBy && <span className="block text-[12.5px] text-fg-muted">{w.updatedBy}</span>}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/**
 * CWDI-366: the plugins Tray keeps workers in step with. Each worker against the wanted sets its labels select, the
 * wanted sets, and the uploaded packages. Read only: an administrator changes them with Tray's command line.
 */
export function PluginsSection({ now }: { now: number }) {
  const plugins = useTrayPlugins(true);
  const notHere = plugins.error instanceof ApiError && plugins.error.status === 404;
  const data = plugins.data;
  const inStep = data?.workers.filter((w) => w.state === 'in_step').length ?? 0;
  const failed = data?.workers.filter((w) => w.state === 'failed' || w.state === 'conflict').length ?? 0;
  return (
    <Card className="p-5">
      <h2 className="m-0 mb-2 text-[15px] font-bold">{t('tray.plugins.title')}</h2>
      <p className="m-0 max-w-[80ch] text-fg-muted">{t('tray.plugins.hint')}</p>
      <pre className="mb-0 mt-2 overflow-x-auto rounded-control bg-bg px-3 py-2 font-mono text-[12.5px] text-fg">{COMMAND}</pre>
      {notHere ? (
        <p className="mb-0 mt-3">{t('tray.plugins.notSupported')}</p>
      ) : plugins.isError ? (
        <QueryError error={plugins.error} onRetry={() => void plugins.refetch()} />
      ) : !data ? (
        <p className="mb-0 mt-3 text-fg-muted">{t('tray.loading')}</p>
      ) : data.wanted.length === 0 ? (
        <p className="mb-0 mt-3">{t('tray.plugins.noWanted', { packages: data.packages.length })}</p>
      ) : (
        <>
          <p className="mb-0 mt-3">
            {t('tray.plugins.inStep', { inStep, total: data.workers.length })}
            {failed > 0 && <span className="font-semibold text-danger-fg"> {t('tray.plugins.failedCount', { count: failed })}</span>}
          </p>
          {data.workers.length > 0 && <StatusTable workers={data.workers} now={now} />}
          <h3 className="mb-0 mt-4 text-[14px] font-bold">{t('tray.plugins.wantedTitle')}</h3>
          <WantedTable wanted={data.wanted} />
        </>
      )}
      {data && data.packages.length > 0 && (
        <details className="mt-4">
          <summary className="cursor-pointer font-semibold">{t('tray.plugins.packagesTitle', { count: data.packages.length })}</summary>
          <table className="mt-2 w-full border-collapse text-left text-[13.5px]">
            <thead>
              <tr className="border-b border-divider text-fg-muted">
                <th className={th}>{t('tray.plugins.columns.plugin')}</th>
                <th className={th}>{t('tray.plugins.columns.version')}</th>
                <th className={th}>{t('tray.plugins.columns.size')}</th>
                <th className={th}>{t('tray.plugins.columns.uploaded')}</th>
                <th className="py-1.5 font-semibold">{t('tray.plugins.columns.sha256')}</th>
              </tr>
            </thead>
            <tbody>
              {data.packages.map((p) => (
                <tr key={p.sha256} className="border-b border-divider align-top">
                  <td className={td}>{p.id}</td>
                  <td className={td}>{p.version}</td>
                  <td className={`${td} tabular-nums`}>{formatSize(p.size)}</td>
                  <td className={td}>
                    {p.uploadedAt ? formatDateTime(new Date(p.uploadedAt)) : ''}
                    {p.uploadedBy && <span className="block text-[12.5px] text-fg-muted">{p.uploadedBy}</span>}
                  </td>
                  <td className="py-1.5 font-mono text-[12px]" title={p.sha256}>
                    {p.sha256.slice(0, 12)}…
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </details>
      )}
    </Card>
  );
}
