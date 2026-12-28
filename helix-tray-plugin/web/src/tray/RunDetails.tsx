/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Component, Suspense, lazy, useEffect, useRef, useState, type ReactNode } from 'react';
import { ChevronRight } from 'lucide-react';
import { Button, cn } from '@helix/ui';
import { ApiError } from '../api/http';
import { isActiveRun, useRunDetails, type RunDetails as Details, type RunEntry, type RunPart, type RunState, type RunStep, type TrayRun } from '../api/tray';
import { t, type MessageKey } from '../i18n';
import { formatCount, formatDateTime } from '../ui/format';
import { QueryError } from '../ui/QueryError';
import { StateBadge } from './RunBadge';
import { span } from './format';

// Fetched when a run opens, so the page itself stays small.
const RunPicture = lazy(() => import('./RunPicture'));

/** Why there are no steps, in the page's words. Any other error shows as it does elsewhere. */
const REASONS: Record<string, MessageKey> = {
  unknown_run: 'tray.runLog.errors.unknownRun',
  unknown_worker: 'tray.runLog.errors.unknownRun',
  run_gone: 'tray.details.errors.gone',
  no_such_sub_run: 'tray.details.errors.noSubRun',
  run_details_unsupported: 'tray.details.errors.unsupported',
  run_details_http_refused: 'tray.details.errors.http',
  run_details_unavailable: 'tray.details.errors.unavailable',
  worker_unreachable: 'tray.details.errors.unreachable',
  invalid_state: 'tray.details.errors.state',
  audit_off: 'tray.kept.errors.auditOff',
  kept_log_locked: 'tray.kept.errors.locked',
  not_kept: 'tray.kept.errors.notKept',
  // A Tray from before CWDI-247 has no such endpoint.
  not_found: 'tray.details.errors.oldTray',
};

const ENDED: readonly RunState[] = ['finished', 'failed', 'stopped'];

/**
 * The one that took longest. Null for a single one, and while the run is active: what still runs or hasn't started may
 * take longer yet.
 */
export function slowestOf<T extends { state: RunState; ms?: number }>(rows: T[], active: boolean): T | null {
  if (active) return null;
  const ended = rows.filter((r) => ENDED.includes(r.state) && r.ms !== undefined);
  if (ended.length < 2) return null;
  const [first, second] = [...ended].sort((a, b) => b.ms! - a.ms!);
  return first!.ms! > second!.ms! ? first! : null;
}

/** Tall enough for a layout to be drawn at full size (1.2), up to 420 px. What is wide is drawn smaller, so needs less. */
export function boxHeight({ nodes, notes }: NonNullable<Details['layout']>): number {
  const all = [...nodes.map((n) => ({ x: n.x, y: n.y, width: 100, height: 66 })), ...notes];
  if (!all.length) return 300;
  const across = (from: 'x' | 'y', size: 'width' | 'height') =>
    all.reduce((max, a) => Math.max(max, a[from] + a[size]), -Infinity) - all.reduce((min, a) => Math.min(min, a[from]), Infinity);
  const zoom = Math.min(1.2, 770 / Math.max(across('x', 'width'), 1));
  // 80: the room the diagram leaves around it.
  return Math.round(Math.min(420, Math.max(300, across('y', 'height') * zoom + 80)));
}

/** The table has the same figures, so a diagram that can't be loaded or drawn takes nothing else with it. */
class DiagramBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  override state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  override render() {
    return this.state.failed ? <p className="m-0 p-4 text-fg-muted">{t('tray.details.diagramFailed')}</p> : this.props.children;
  }
}

const headCell = 'px-2 py-2 font-semibold';
const numberCell = 'px-2 py-2 text-right tabular-nums whitespace-nowrap';

function Slowest() {
  return <span className="ml-2 inline-flex h-5 items-center rounded-full bg-warning-bg px-2 text-[11.5px] font-bold whitespace-nowrap text-warning-fg">{t('tray.details.slowest')}</span>;
}

const FIGURES = ['read', 'written', 'input', 'output', 'rejected', 'errors'] as const;

/** A step or entry chosen in the diagram or a table: its log lines are shown (CWDI-249). */
export interface ChosenPart extends RunPart {
  kind: 'step' | 'entry';
}

const keyOf = (p: RunPart) => `${p.copy}:${p.name}`;

/** The name as a button that chooses its row and the same node in the diagram; again, and nothing is chosen. */
function ChooseButton({ name, chosen, onChoose }: { name: string; chosen: boolean; onChoose: () => void }) {
  return (
    <button type="button" aria-pressed={chosen} title={t('tray.details.chooseHint')} onClick={onChoose} className="text-left font-semibold break-words hover:underline">
      {name}
    </button>
  );
}

const chosenRow = 'bg-accent-soft';

/** A step as the diagram knows it: by name, with the copy its layout gives it. */
function stepPart(details: Details, name: string): ChosenPart {
  return { name, copy: details.layout?.nodes.find((n) => n.name === name)?.copy ?? 0, kind: 'step' };
}

/** The step or entry that failed; a step with errors when none says it failed. Null when nothing failed. */
export function failedPartOf(details: Details | undefined): ChosenPart | null {
  if (!details) return null;
  if (details.kind === 'job') {
    const entry = details.entries?.find((e) => e.state === 'failed');
    return entry ? { name: entry.name, copy: entry.copy, kind: 'entry' } : null;
  }
  const steps = details.steps ?? [];
  const step = steps.find((s) => s.state === 'failed') ?? steps.find((s) => s.errors > 0);
  return step ? stepPart(details, step.name) : null;
}

function Steps({ steps, active, chosen, onChoose }: { steps: RunStep[]; active: boolean; chosen: string | undefined; onChoose: (step: RunStep) => void }) {
  const slowest = slowestOf(steps, active);
  const longest = Math.max(...steps.map((s) => s.ms), 1);
  return (
    <table className="w-full min-w-[760px] border-collapse text-left text-[13px]">
      <caption className="sr-only">{t('tray.details.steps')}</caption>
      <thead>
        <tr className="text-[12px] whitespace-nowrap text-fg-muted">
          <th scope="col" className={headCell}>{t('tray.details.columns.step')}</th>
          <th scope="col" className={headCell}>{t('tray.details.columns.state')}</th>
          {FIGURES.map((f) => (
            <th key={f} scope="col" className={cn(headCell, 'text-right')}>{t(`tray.details.columns.${f}`)}</th>
          ))}
          <th scope="col" className={headCell}>{t('tray.details.columns.time')}</th>
          <th scope="col" className={cn(headCell, 'text-right')}>{t('tray.details.columns.speed')}</th>
        </tr>
      </thead>
      <tbody>
        {steps.map((s) => {
          const bad = s.state === 'failed' || s.errors > 0;
          const here = chosen === s.name;
          return (
            <tr key={s.name} className={cn('border-t border-divider align-top', bad && 'bg-danger-bg', here && chosenRow)}>
              <th scope="row" className={cn('px-2 py-2 font-semibold break-words', here && 'border-l-4 border-accent')}>
                <ChooseButton name={s.name} chosen={here} onChoose={() => onChoose(s)} />
                {s === slowest && <Slowest />}
              </th>
              <td className="px-2 py-1.5"><StateBadge state={s.state} /></td>
              {FIGURES.map((f) => (
                <td key={f} className={cn(numberCell, f === 'errors' && s.errors > 0 && 'font-bold text-danger-fg')}>{formatCount(s[f])}</td>
              ))}
              <td className="px-2 py-2 whitespace-nowrap tabular-nums">
                {s.state === 'waiting' ? '—' : span(s.ms)}
                <span aria-hidden="true" className="mt-1 block h-1 w-20">
                  <span className="block h-full rounded-full bg-accent" style={{ width: `${(s.ms / longest) * 100}%` }} />
                </span>
              </td>
              <td className={numberCell}>{s.rowsPerSecond === undefined ? '—' : formatCount(s.rowsPerSecond)}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

function Entries({ entries, notStarted, active, stopped, now, onOpen, chosen, onChoose }: { entries: RunEntry[]; notStarted: RunPart[]; active: boolean; stopped: boolean; now: number; onOpen: (part: RunPart) => void; chosen: string | undefined; onChoose: (part: RunPart) => void }) {
  const slowest = slowestOf(entries, active);
  return (
    <table className="w-full border-collapse text-left text-[13px]">
      <caption className="sr-only">{t('tray.details.entries')}</caption>
      <thead>
        <tr className="text-[12px] whitespace-nowrap text-fg-muted">
          <th scope="col" className={headCell}>{t('tray.details.columns.entry')}</th>
          <th scope="col" className={headCell}>{t('tray.details.columns.result')}</th>
          <th scope="col" className={cn(headCell, 'text-right')}>{t('tray.details.columns.errors')}</th>
          <th scope="col" className={cn(headCell, 'text-right')}>{t('tray.details.columns.took')}</th>
        </tr>
      </thead>
      <tbody>
        {entries.map((e) => {
          const here = chosen === keyOf(e);
          return (
          <tr key={keyOf(e)} className={cn('border-t border-divider align-top', e.state === 'failed' && 'bg-danger-bg', here && chosenRow)}>
            <th scope="row" className={cn('px-2 py-2 font-semibold break-words', here && 'border-l-4 border-accent')}>
              <ChooseButton name={e.name} chosen={here} onChoose={() => onChoose(e)} />
              {e.opens && (
                <button
                  type="button"
                  aria-label={t('tray.details.open', { name: e.name })}
                  title={t('tray.details.open', { name: e.name })}
                  onClick={() => onOpen(e)}
                  className="ml-1 inline-flex items-center rounded-control px-1 align-middle text-accent hover:bg-accent-soft"
                >
                  <ChevronRight size={14} aria-hidden="true" className="shrink-0" />
                </button>
              )}
              {e === slowest && <Slowest />}
              {e.execution > 1 && <span className="block text-[12px] font-normal text-fg-muted">{t('tray.details.times', { count: e.execution })}</span>}
            </th>
            <td className="px-2 py-1.5"><StateBadge state={e.state} label={stopped && e.state === 'stopped' ? t('tray.details.endedByStop') : undefined} /></td>
            <td className={cn(numberCell, !!e.errors && 'font-bold text-danger-fg')}>{e.errors === undefined ? '—' : formatCount(e.errors)}</td>
            <td className={numberCell}>{span(e.ms ?? now - Date.parse(e.started))}</td>
          </tr>
          );
        })}
        {notStarted.map((n) => (
          <tr key={keyOf(n)} className="border-t border-divider align-top text-fg-muted">
            <th scope="row" className="px-2 py-2 font-normal break-words">{n.name}</th>
            <td className="px-2 py-2">{t(active ? 'tray.runs.state.waiting' : 'tray.details.notRun')}</td>
            <td className={numberCell}>—</td>
            <td className={numberCell}>—</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

const sameAs = (a: RunPart) => (b: RunPart) => a.name === b.name && a.copy === b.copy;

/**
 * What a run is doing inside (CWDI-247): its diagram, and a row for each step or entry. In a job, a transformation or
 * job it ran opens in the same place, with the way back above it. That isn't in the address: names are people's own text.
 */
export function RunDetails({ run, now, kept = false, onChoose }: { run: TrayRun; now: number; kept?: boolean; onChoose?: (part: ChosenPart | null) => void }) {
  const [path, setPath] = useState<RunPart[]>([]);
  const heading = useRef<HTMLHeadingElement>(null);
  const query = useRunDetails(run, path, true, kept);
  const details = query.data;
  /** The step or entry chosen here; the failed one until someone chooses. */
  const [chosen, setChosen] = useState<ChosenPart | null>(null);
  /** Where the diagram should move to: only when it may be out of view, not when it was pressed in the diagram. */
  const [focus, setFocus] = useState<{ key: string; at: number }>();
  const someoneChose = useRef(false);

  const choose = (part: ChosenPart | null, move: boolean) => {
    setChosen(part);
    setFocus(part && move ? { key: keyOf(part), at: Date.now() } : undefined);
    onChoose?.(part);
  };
  const byHand = (part: ChosenPart, move: boolean) => {
    someoneChose.current = true;
    // Again, and nothing is chosen: the whole log shows.
    choose(chosen && keyOf(chosen) === keyOf(part) && chosen.kind === part.kind ? null : part, move);
  };

  // What failed is what people open a run for: choose it and bring it into view, once, until someone chooses.
  const failed = failedPartOf(details);
  const failedKey = failed && `${JSON.stringify(path)}/${failed.kind}/${keyOf(failed)}`;
  useEffect(() => {
    if (failed && !someoneChose.current) choose(failed, true);
    // Only a newly failed part counts, not each new set of figures.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [failedKey]);

  const go = (to: RunPart[]) => {
    someoneChose.current = false;
    choose(null, false);
    setPath(to);
    // What was pressed is gone now; carry on from the top of what took its place.
    heading.current?.focus({ preventScroll: true });
    heading.current?.scrollIntoView?.({ block: 'nearest' });
  };
  const open = (part: RunPart) => go([...path, { name: part.name, copy: part.copy }]);

  const reason = query.error instanceof ApiError && query.error.code ? REASONS[query.error.code] : undefined;
  const here = path.at(-1)?.name ?? run.name;
  const job = details?.kind === 'job';
  const entries = details?.entries ?? [];
  const notStarted = job ? (details.layout?.nodes ?? []).filter((n) => !entries.some(sameAs(n))) : [];

  return (
    <>
      <section aria-labelledby="tray-run-diagram" className="flex flex-col gap-2">
        {path.length > 0 && (
          <nav aria-label={t('tray.details.path')}>
            <ol className="m-0 flex list-none flex-wrap items-center gap-1 p-0 text-[13px]">
              {[run.name, ...path.map((p) => p.name)].map((name, i) => (
                <li key={i} className="flex min-w-0 items-center gap-1">
                  {i > 0 && <ChevronRight size={14} aria-hidden="true" className="shrink-0 text-fg-muted" />}
                  {i < path.length ? (
                    <button type="button" onClick={() => go(path.slice(0, i))} className="font-semibold text-accent hover:underline">{name}</button>
                  ) : (
                    <span aria-current="location" className="font-semibold">{name}</span>
                  )}
                </li>
              ))}
            </ol>
          </nav>
        )}
        <div className="flex flex-wrap items-baseline gap-x-3">
          <h3 id="tray-run-diagram" ref={heading} tabIndex={-1} className="m-0 flex-1 text-[14px] font-bold outline-none">
            {t('tray.details.diagram')}
            {path.length > 0 && <span className="sr-only">: {here}</span>}
          </h3>
          {entries.some((e) => e.opens) && <span className="text-[12.5px] text-fg-muted">{t('tray.details.openHint')}</span>}
        </div>

        {details?.execution && details.execution.number > 1 && (
          <p className="m-0 text-[12.5px] text-fg-soft">
            {t('tray.details.latest', { count: details.execution.number, time: formatDateTime(new Date(details.execution.started)) })}
          </p>
        )}
        {query.error &&
          (reason ? (
            <div role={details ? 'status' : 'alert'} className="flex flex-col items-start gap-2 rounded-control bg-warning-bg px-3 py-2 text-[12.5px] text-warning-fg">
              <p className="m-0">
                {details && `${t('tray.details.notUpdated')} `}
                {t(reason)}
              </p>
              <Button size="sm" onClick={() => void query.refetch()}>{t('common.retry')}</Button>
            </div>
          ) : (
            <QueryError error={query.error} onRetry={() => void query.refetch()} />
          ))}
        {query.isPending && <p className="m-0 text-fg-muted">{t('tray.details.loading')}</p>}
        {details?.layout?.truncated && <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.details.truncated')}</p>}
        {details?.layout && (
          <div className="overflow-hidden rounded-control border border-border" style={{ height: boxHeight(details.layout) }}>
            <DiagramBoundary>
              <Suspense fallback={<p className="m-0 p-4 text-fg-muted">{t('tray.details.loadingDiagram')}</p>}>
                {/* Another file is fitted to the box anew. */}
                <RunPicture
                  key={`${JSON.stringify(path)}${details.layoutId}`}
                  name={here}
                  details={details}
                  now={now}
                  onOpen={open}
                  chosen={chosen ? keyOf(chosen) : undefined}
                  focus={focus}
                  onChoose={(part) => byHand({ ...part, kind: job ? 'entry' : 'step' }, false)}
                />
              </Suspense>
            </DiagramBoundary>
          </div>
        )}
      </section>

      {details && (
        <section aria-labelledby="tray-run-steps" className="flex flex-col gap-1">
          <h3 id="tray-run-steps" className="m-0 text-[14px] font-bold">{t(job ? 'tray.details.entries' : 'tray.details.steps')}</h3>
          {entries.length + notStarted.length + (details.steps?.length ?? 0) === 0 ? (
            <p className="m-0 text-fg-muted">{t(isActiveRun(details) ? 'tray.details.waiting' : 'tray.details.none')}</p>
          ) : (
            <div className="overflow-x-auto">
              {job ? (
                <Entries
                  entries={entries}
                  notStarted={notStarted}
                  active={isActiveRun(details)}
                  stopped={details.state === 'stopped'}
                  now={now}
                  onOpen={open}
                  chosen={chosen?.kind === 'entry' ? keyOf(chosen) : undefined}
                  onChoose={(part) => byHand({ name: part.name, copy: part.copy, kind: 'entry' }, true)}
                />
              ) : (
                <Steps
                  steps={details.steps ?? []}
                  active={isActiveRun(details)}
                  chosen={chosen?.kind === 'step' ? chosen.name : undefined}
                  onChoose={(step) => byHand(stepPart(details, step.name), true)}
                />
              )}
            </div>
          )}
        </section>
      )}
    </>
  );
}
