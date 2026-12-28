/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useMemo, useState } from 'react';
import { ArrowDown, ArrowUp, ChevronRight, X } from 'lucide-react';
import { Button, Card, cn } from '@helix/ui';
import { heartbeatAgeSeconds, heartbeatLate, MISSED_BEATS_ALERT, usesSharedLogin, WORKER_STATES, type TrayWorker, type WorkerState } from '../api/tray';
import { formatClock, formatSize } from '../ui/format';
import { openRow } from '../ui/openRow';
import { t } from '../i18n';
import { ago, labelPairs, percent, STATE_ORDER, STATE_TONE, stateLabel } from './format';
import { noJobsReason } from './NoJobs';

type SortKey = 'name' | 'state' | 'heartbeat';

const fieldClass = 'h-9 rounded-control border border-border-strong bg-surface px-3 text-fg';

/** A thin bar with its figure, for slots and heap. */
function Meter({ value, max, text, tone = 'bg-accent' }: { value: number; max: number; text: string; tone?: string }) {
  const p = percent(value, max);
  return (
    <div className="flex min-w-[96px] flex-col gap-1">
      <span className="whitespace-nowrap tabular-nums text-[12.5px]">{text}</span>
      <span aria-hidden="true" className="h-1.5 w-full overflow-hidden rounded-full bg-divider">
        <span className={cn('block h-full rounded-full', p >= 90 ? 'bg-danger-fg' : tone)} style={{ width: `${p}%` }} />
      </span>
    </div>
  );
}

/** Administration > Tray: the workers, filterable by state, label and text, sortable by name, state and heartbeat. */
export function WorkersTable({ workers, now, onOpen }: { workers: TrayWorker[]; now: number; onOpen: (worker: TrayWorker) => void }) {
  const searchId = useId();
  const stateId = useId();
  const [query, setQuery] = useState('');
  const [state, setState] = useState<WorkerState | ''>('');
  const [labels, setLabels] = useState<string[]>([]);
  const [sort, setSort] = useState<{ key: SortKey; asc: boolean }>({ key: 'name', asc: true });

  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    const rows = workers.filter(
      (w) =>
        (!state || w.state === state) &&
        labels.every((l) => labelPairs(w.labels).includes(l)) &&
        (!q || [w.name, w.workerId, w.advertisedUrl].some((s) => s.toLowerCase().includes(q))),
    );
    const dir = sort.asc ? 1 : -1;
    const beat = (w: TrayWorker) => heartbeatAgeSeconds(w, now) ?? Number.MAX_SAFE_INTEGER;
    return rows.sort((a, b) => {
      const c =
        sort.key === 'state'
          ? (STATE_ORDER[a.state] ?? 2) - (STATE_ORDER[b.state] ?? 2)
          : sort.key === 'heartbeat'
            ? beat(a) - beat(b)
            : 0;
      return (c || a.name.localeCompare(b.name)) * dir;
    });
  }, [workers, query, state, labels, sort, now]);

  const filtered = !!query || !!state || labels.length > 0;
  const clear = () => {
    setQuery('');
    setState('');
    setLabels([]);
  };
  const addLabel = (pair: string) => setLabels((current) => (current.includes(pair) ? current : [...current, pair]));

  const header = (key: SortKey, label: string) => {
    const active = sort.key === key;
    return (
      <th scope="col" aria-sort={active ? (sort.asc ? 'ascending' : 'descending') : 'none'} className="px-3 py-2.5 font-semibold first:pl-[18px]">
        <button
          type="button"
          onClick={() => setSort((s) => ({ key, asc: s.key === key ? !s.asc : true }))}
          title={t('tray.sortBy', { column: label })}
          className="inline-flex items-center gap-1 font-semibold hover:text-fg"
        >
          {label}
          {active && (sort.asc ? <ArrowUp size={13} aria-hidden="true" /> : <ArrowDown size={13} aria-hidden="true" />)}
        </button>
      </th>
    );
  };

  return (
    <Card className="overflow-hidden">
      <div className="flex flex-wrap items-end gap-3 border-b border-divider px-[18px] py-3">
        <div className="flex flex-col gap-1">
          <label htmlFor={searchId} className="text-[12.5px] font-semibold text-fg-muted">{t('tray.filters.search')}</label>
          <input id={searchId} type="search" value={query} onChange={(e) => setQuery(e.target.value)} placeholder={t('tray.filters.searchPlaceholder')} className={cn(fieldClass, 'w-64')} />
        </div>
        <div className="flex flex-col gap-1">
          <label htmlFor={stateId} className="text-[12.5px] font-semibold text-fg-muted">{t('tray.filters.state')}</label>
          <select id={stateId} value={state} onChange={(e) => setState(e.target.value as WorkerState | '')} className={fieldClass}>
            <option value="">{t('tray.filters.allStates')}</option>
            {WORKER_STATES.map((s) => (
              <option key={s} value={s}>
                {stateLabel(s)}
              </option>
            ))}
          </select>
        </div>
        {labels.map((pair) => (
          <button
            key={pair}
            type="button"
            onClick={() => setLabels((current) => current.filter((l) => l !== pair))}
            aria-label={t('tray.filters.removeLabel', { label: pair })}
            className="inline-flex h-9 items-center gap-1.5 rounded-full bg-accent-soft px-3 text-[12.5px] font-semibold text-accent"
          >
            {pair}
            <X size={13} aria-hidden="true" />
          </button>
        ))}
      </div>

      {shown.length === 0 ? (
        <div className="px-[18px] py-10 text-center">
          <p className="m-0 font-semibold">{t('tray.empty.noMatch')}</p>
          {filtered && (
            <Button size="sm" className="mt-3" onClick={clear}>
              {t('tray.empty.clear')}
            </Button>
          )}
        </div>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[1120px] border-collapse text-left">
            <caption className="sr-only">{t('tray.workers')}</caption>
            <thead>
              <tr className="whitespace-nowrap text-[12.5px] font-semibold text-fg-muted">
                {header('name', t('tray.columns.name'))}
                {header('state', t('tray.columns.state'))}
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.columns.address')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.columns.slots')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.columns.cpu')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.columns.heap')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.columns.running')}</th>
                {header('heartbeat', t('tray.columns.heartbeat'))}
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.columns.version')}</th>
                <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('tray.columns.labels')}</th>
              </tr>
            </thead>
            <tbody>
              {shown.map((w) => {
                const m = w.snapshot?.metrics;
                const age = heartbeatAgeSeconds(w, now);
                const late = heartbeatLate(w, now);
                const noJobs = noJobsReason(w);
                return (
                  <tr key={w.workerId} onClick={openRow(() => onOpen(w))} className="group cursor-pointer border-t border-divider align-middle hover:bg-bg has-[th_button:focus-visible]:bg-bg">
                    <th scope="row" className="whitespace-nowrap px-[18px] py-2.5 font-normal">
                      <button type="button" onClick={() => onOpen(w)} aria-label={t('tray.open', { name: w.name })} className="flex w-full items-center gap-2 text-left">
                        <span className="flex-1">
                          <span className="block font-semibold text-fg group-hover:text-accent group-hover:underline">{w.name}</span>
                          <span className="block font-mono text-[11.5px] text-fg-muted">{w.workerId}</span>
                        </span>
                        <ChevronRight size={16} aria-hidden="true" className="shrink-0 text-fg-muted group-hover:text-accent" />
                      </button>
                    </th>
                    <td className="px-3 py-2.5">
                      <div className="flex flex-wrap gap-1">
                        <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATE_TONE[w.state])}>{stateLabel(w.state)}</span>
                        {w.resting && !w.legacy && (
                          <span
                            title={t('tray.actions.resting', { until: formatClock(new Date(w.resting.until)), count: w.resting.failures })}
                            className="inline-flex h-6 items-center rounded-full bg-danger-bg px-2.5 text-[12px] font-bold whitespace-nowrap text-danger-fg"
                          >
                            {t('tray.actions.restingBadge')}
                          </span>
                        )}
                        {noJobs && (
                          <span title={noJobs} className="inline-flex h-6 items-center rounded-full bg-danger-bg px-2.5 text-[12px] font-bold whitespace-nowrap text-danger-fg">
                            {t('tray.noJobs.badge')}
                          </span>
                        )}
                      </div>
                    </td>
                    <td title={w.advertisedUrl} className="max-w-[190px] truncate px-3 py-2.5 font-mono text-[12px] text-fg-soft">
                      {w.advertisedUrl}
                    </td>
                    <td className="px-3 py-2.5">{m ? <Meter value={m.slotsInUse} max={w.slots} text={`${m.slotsInUse} / ${w.slots}`} /> : <span className="text-fg-muted">— / {w.slots}</span>}</td>
                    <td className="whitespace-nowrap px-3 py-2.5 tabular-nums text-[12.5px]">
                      {m?.loadAverage !== undefined && m.loadAverage >= 0 && w.cpuCores ? `${m.loadAverage.toFixed(2)} (${percent(m.loadAverage, w.cpuCores)}%)` : '—'}
                    </td>
                    <td className="px-3 py-2.5">
                      {m ? <Meter value={m.heapUsedBytes} max={m.heapMaxBytes} text={`${formatSize(m.heapUsedBytes)} / ${formatSize(m.heapMaxBytes)}`} tone="bg-fg-soft" /> : '—'}
                    </td>
                    <td className="px-3 py-2.5 tabular-nums">{w.snapshot ? w.snapshot.runningCount : '—'}</td>
                    <td className={cn('whitespace-nowrap px-3 py-2.5 text-[12.5px]', late ? 'font-semibold text-danger-fg' : 'text-fg-soft')} title={late ? t('tray.late', { count: MISSED_BEATS_ALERT }) : w.lastHeartbeatAt ?? undefined}>
                      {age === null ? t('tray.never') : ago(age)}
                    </td>
                    <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px] text-fg-soft">
                      <span className="tabular-nums">{w.pdiVersion ?? '—'}</span>
                      {w.legacy && (
                        <span title={t('tray.legacyHint')} className="ml-1.5 inline-flex h-5 items-center rounded-full bg-divider px-2 text-[11px] font-bold text-fg-soft">
                          {t('tray.legacy')}
                        </span>
                      )}
                      {usesSharedLogin(w) && !noJobs && (
                        <span title={t('tray.sharedLoginHint')} className="ml-1.5 inline-flex h-5 items-center rounded-full bg-warning-bg px-2 text-[11px] font-bold text-warning-fg">
                          {t('tray.sharedLogin')}
                        </span>
                      )}
                    </td>
                    <td className="px-[18px] py-2.5">
                      <div className="flex flex-wrap gap-1">
                        {labelPairs(w.labels).map((pair) => (
                          <button
                            key={pair}
                            type="button"
                            onClick={() => addLabel(pair)}
                            title={t('tray.filters.filterOnLabel', { label: pair })}
                            className="inline-flex h-6 items-center rounded-full border border-border px-2 font-mono text-[11.5px] text-fg-soft hover:border-accent hover:text-accent"
                          >
                            {pair}
                          </button>
                        ))}
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  );
}
