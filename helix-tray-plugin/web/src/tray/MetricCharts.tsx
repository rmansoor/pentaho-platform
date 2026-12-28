/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMemo, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { cn } from '@helix/ui';
import { METRIC_RANGES, STEP_MS, useTrayMetrics, type MetricPoint, type MetricRange, type TrayWorker } from '../api/tray';
import { formatDateTime, formatSize } from '../ui/format';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';

/** One measure drawn as its own small chart: the average as a line, the peak in the tooltip. */
interface Measure {
  key: string;
  title: string;
  avg: (p: MetricPoint) => number | undefined;
  max: (p: MetricPoint) => number | undefined;
  format: (v: number) => string;
  /** A fixed top for the y scale (the worker's slots or heap), else a round number above the data. */
  top?: number;
}

const W = 1000;
const H = 100;

/** The smallest of 1, 2, 2.5, 5 x 10^n that is at least v. */
export function niceCeil(v: number): number {
  if (!(v > 0)) return 1;
  const mag = 10 ** Math.floor(Math.log10(v));
  for (const m of [1, 2, 2.5, 5, 10]) if (v <= m * mag + 1e-9) return m * mag;
  return 10 * mag;
}

/**
 * Splits the points into runs with no missing step between them, so a worker that was down shows a gap rather
 * than a line drawn across the time it sent nothing.
 */
export function runs<T extends { t: number }>(points: T[], stepMs: number): T[][] {
  const out: T[][] = [];
  for (const p of points) {
    const last = out.at(-1)?.at(-1);
    if (last && p.t - last.t <= stepMs * 1.5) out.at(-1)!.push(p);
    else out.push([p]);
  }
  return out;
}

function measures(worker: TrayWorker): Measure[] {
  const two = (v: number) => v.toFixed(2);
  const whole = (v: number) => Math.round(v).toString();
  return [
    { key: 'load', title: t('tray.metrics.load'), avg: (p) => p.cpuLoadAvg, max: (p) => p.cpuLoadMax, format: two },
    {
      key: 'heap',
      title: t('tray.metrics.heap'),
      avg: (p) => p.heapUsedAvg,
      max: (p) => p.heapUsedMax,
      format: (v) => formatSize(v),
      top: worker.maxHeapBytes || undefined,
    },
    {
      key: 'slots',
      title: t('tray.metrics.slots'),
      avg: (p) => p.slotsInUseAvg,
      max: (p) => p.slotsInUseMax,
      format: (v) => (Number.isInteger(v) ? v.toString() : v.toFixed(1)),
      top: worker.slots || undefined,
    },
    { key: 'threads', title: t('tray.metrics.threads'), avg: (p) => p.threadsAvg, max: (p) => p.threadsMax, format: whole },
  ];
}

function Chart({
  measure,
  points,
  from,
  to,
  stepMs,
  hover,
  onHover,
}: {
  measure: Measure;
  points: MetricPoint[];
  from: number;
  to: number;
  stepMs: number;
  hover: number | null;
  onHover: (at: number | null) => void;
}) {
  const data = useMemo(
    () =>
      points
        .map((p) => ({ t: Date.parse(p.at), v: measure.avg(p), peak: measure.max(p) }))
        .filter((d): d is { t: number; v: number; peak: number | undefined } => d.v !== undefined),
    [points, measure],
  );
  const top = measure.top ?? niceCeil(Math.max(0, ...data.map((d) => d.v)));
  const x = (time: number) => ((time - from) / (to - from)) * W;
  const y = (v: number) => H - (Math.min(v, top) / top) * H;
  const segments = runs(data, stepMs);
  const line = segments.map((s) => s.map((d, i) => `${i ? 'L' : 'M'}${x(d.t).toFixed(1)},${y(d.v).toFixed(1)}`).join('')).join('');
  const area = segments
    .map((s) => `M${x(s[0]!.t).toFixed(1)},${H}` + s.map((d) => `L${x(d.t).toFixed(1)},${y(d.v).toFixed(1)}`).join('') + `L${x(s.at(-1)!.t).toFixed(1)},${H}Z`)
    .join('');
  const latest = data.at(-1);

  // The point nearest the shared hover time, if it is within a step of it.
  const near =
    hover === null || data.length === 0
      ? undefined
      : data.reduce((best, d) => (Math.abs(d.t - hover) < Math.abs(best.t - hover) ? d : best), data[0]!);
  const shown = near && Math.abs(near.t - hover!) <= stepMs * 1.5 ? near : undefined;
  const left = shown ? (x(shown.t) / W) * 100 : 0;

  const timeAt = (e: PointerEvent<HTMLDivElement>) => {
    const r = e.currentTarget.getBoundingClientRect();
    return from + ((e.clientX - r.left) / r.width) * (to - from);
  };
  const step = (e: KeyboardEvent<HTMLDivElement>) => {
    if (data.length === 0) return;
    if (e.key === 'Escape') return onHover(null);
    if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
    e.preventDefault();
    const i = shown ? data.indexOf(shown) : data.length;
    const next = data[Math.max(0, Math.min(data.length - 1, i + (e.key === 'ArrowLeft' ? -1 : 1)))]!;
    onHover(next.t);
  };

  return (
    <figure className="m-0">
      <figcaption className="mb-1 flex items-baseline justify-between gap-3 text-[12.5px]">
        <span className="font-semibold text-fg">{measure.title}</span>
        {shown ? (
          <span role="status" className="tabular-nums text-fg">
            <span className="text-fg-muted">{formatDateTime(new Date(shown.t))} · </span>
            {t('tray.metrics.avg', { value: measure.format(shown.v) })}
            {shown.peak !== undefined ? ` · ${t('tray.metrics.peak', { value: measure.format(shown.peak) })}` : ''}
          </span>
        ) : (
          <span className="tabular-nums text-fg-muted">
            {latest ? t('tray.metrics.latest', { value: measure.format(latest.v) }) : t('tray.metrics.none')}
          </span>
        )}
      </figcaption>
      <div
        role="group"
        tabIndex={0}
        aria-label={t('tray.metrics.chartLabel', { name: measure.title })}
        className="relative h-[78px] touch-none rounded-sm outline-offset-2 focus-visible:outline-2 focus-visible:outline-focus"
        onPointerMove={(e) => onHover(timeAt(e))}
        onPointerLeave={() => onHover(null)}
        onKeyDown={step}
        onBlur={() => onHover(null)}
      >
        {/* The scale's top value sits in its own strip, above the plot, so it never covers the line. */}
        <span className="pointer-events-none absolute left-0 top-0 text-[11px] leading-none text-fg-muted tabular-nums">{measure.format(top)}</span>
        <div className="absolute inset-x-0 bottom-0 top-[14px]">
          <div className="pointer-events-none absolute inset-x-0 top-0 border-t border-divider" />
          <div className="pointer-events-none absolute inset-x-0 bottom-0 border-t border-divider" />
          <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" className="absolute inset-0 h-full w-full overflow-visible" aria-hidden="true">
            <path d={area} fill="var(--hx-accent)" fillOpacity={0.1} />
            <path d={line} fill="none" stroke="var(--hx-accent)" strokeWidth={2} strokeLinejoin="round" strokeLinecap="round" vectorEffect="non-scaling-stroke" />
          </svg>
          {shown && (
            <>
              <div className="pointer-events-none absolute inset-y-0 w-px bg-fg-muted" style={{ left: `${left}%` }} />
              <div
                className="pointer-events-none absolute size-2.5 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-surface bg-accent"
                style={{ left: `${left}%`, top: `${(y(shown.v) / H) * 100}%` }}
              />
            </>
          )}
        </div>
      </div>
    </figure>
  );
}

/** The worker sheet's charts (CWDI-176): load, heap, slots and threads over the last hour, day or week. */
export function MetricCharts({ worker }: { worker: TrayWorker }) {
  const [range, setRange] = useState<MetricRange>('1h');
  const [hover, setHover] = useState<number | null>(null);
  const metrics = useTrayMetrics(worker.workerId, range, !worker.legacy);
  const all = useMemo(() => measures(worker), [worker]);

  if (worker.legacy) return null;

  const to = metrics.dataUpdatedAt || Date.now();
  const from = to - METRIC_RANGES[range].ms;
  const series = metrics.data;
  const points = series?.points ?? [];
  const shownMeasures = all.filter((m) => points.some((p) => m.avg(p) !== undefined));

  return (
    <section aria-labelledby="tray-sheet-metrics">
      <div className="mb-3 flex items-center justify-between gap-3">
        <h3 id="tray-sheet-metrics" className="m-0 text-[14px] font-bold">{t('tray.metrics.title')}</h3>
        <div role="group" aria-label={t('tray.metrics.range')} className="inline-flex rounded-md border border-border p-0.5">
          {(Object.keys(METRIC_RANGES) as MetricRange[]).map((r) => (
            <button
              key={r}
              type="button"
              aria-pressed={range === r}
              onClick={() => setRange(r)}
              className={cn(
                'h-7 rounded px-2.5 text-[12.5px] font-semibold',
                range === r ? 'bg-accent-soft text-fg' : 'text-fg-muted hover:text-fg',
              )}
            >
              {t(`tray.metrics.ranges.${r}`)}
            </button>
          ))}
        </div>
      </div>

      {metrics.isPending ? (
        <p className="m-0 text-fg-muted">{t('tray.metrics.loading')}</p>
      ) : metrics.isError ? (
        <QueryError error={metrics.error} onRetry={() => void metrics.refetch()} />
      ) : points.length === 0 ? (
        <p className="m-0 text-fg-muted">{t('tray.metrics.empty')}</p>
      ) : (
        <>
          <div className="flex flex-col gap-5 pt-2">
            {shownMeasures.map((m) => (
              <Chart key={m.key} measure={m} points={points} from={from} to={to} stepMs={STEP_MS[series!.step]} hover={hover} onHover={setHover} />
            ))}
          </div>
          <div className="mt-1 flex justify-between text-[11px] text-fg-muted tabular-nums">
            <span>{formatDateTime(new Date(from))}</span>
            <span>{formatDateTime(new Date(to))}</span>
          </div>
          <p className="m-0 mt-2 text-[12px] text-fg-muted">{t('tray.metrics.note', { step: series!.step })}</p>
          <details className="mt-2 text-[12.5px]">
            <summary className="cursor-pointer font-semibold text-fg-soft">{t('tray.metrics.table')}</summary>
            <div className="mt-2 max-h-64 overflow-auto">
              <table className="w-full border-collapse tabular-nums">
                <caption className="sr-only">{t('tray.metrics.title')}</caption>
                <thead>
                  <tr className="text-left text-fg-muted">
                    <th scope="col" className="py-1 pr-3 font-semibold">{t('tray.metrics.time')}</th>
                    {shownMeasures.map((m) => (
                      <th key={m.key} scope="col" className="py-1 pr-3 font-semibold">{m.title}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {[...points].reverse().map((p) => (
                    <tr key={p.at} className="border-t border-divider">
                      <th scope="row" className="py-1 pr-3 text-left font-normal">{formatDateTime(new Date(p.at))}</th>
                      {shownMeasures.map((m) => {
                        const v = m.avg(p);
                        const peak = m.max(p);
                        return (
                          <td key={m.key} className="py-1 pr-3">
                            {v === undefined ? '—' : m.format(v)}
                            {peak !== undefined ? <span className="text-fg-muted"> ({m.format(peak)})</span> : null}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </details>
        </>
      )}
    </section>
  );
}
