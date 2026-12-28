/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Button, cn, Dialog } from '@helix/ui';
import { useAdminSource } from '../../api/admin';
import { ApiError } from '../../api/http';
import type { PdiEntry, PdiRun, PdiRunDetails, PdiRunState, PdiStep } from '../../api/pdi-status';
import { t } from '../../i18n';

const STATE_TONE: Record<PdiRunState, string> = {
  running: 'bg-accent-soft text-accent',
  waiting: 'bg-divider text-fg-soft',
  finished: 'bg-success-bg text-success-fg',
  failed: 'bg-danger-bg text-danger-fg',
  stopped: 'bg-divider text-fg-soft',
  other: 'bg-divider text-fg-soft',
};

export function PdiRunBadge({ run }: { run: Pick<PdiRun, 'state' | 'status' | 'paused'> }) {
  return (
    <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATE_TONE[run.state])}>
      {run.paused ? t('admin.pdi.paused') : run.status}
    </span>
  );
}

/** Kettle writes "yyyy/MM/dd HH:mm:ss.SSS" in the server's time zone; show it without the milliseconds. */
export const shortDate = (logDate?: string) => logDate?.replace(/\//g, '-').replace(/\.\d+$/, '') ?? '—';

const POLL_MS = 5_000;
const RETRY_MS = 2_000;
/** How often a read that failed is tried again by itself before the panel says so. */
const RETRIES = 2;
/** Asking again can't help: the server no longer has the run, or the user may not see it. */
const isFinal = (e: unknown) => e instanceof ApiError && [401, 403, 404].includes(e.status);
const MAX_LINES = 10_000;
const canChange = (run: PdiRun) => run.state === 'running' || run.state === 'waiting';

/**
 * The open run, read again every 5 seconds until it ends, each time with only the log's new lines. Kept in this
 * component and nowhere else, so the log's text is gone when the panel closes.
 */
function useOpenRun(run: PdiRun) {
  const source = useAdminSource();
  const [details, setDetails] = useState<PdiRunDetails | null>(null);
  const [log, setLog] = useState<{ lines: string[]; shortened: boolean }>({ lines: [], shortened: false });
  const [error, setError] = useState<unknown>(null);
  const [attempt, setAttempt] = useState(0);
  const nextLine = useRef(0);

  useEffect(() => {
    const abort = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    let failures = 0;
    const later = (ms = POLL_MS) => void (timer = setTimeout(() => void read(), ms));
    const read = async () => {
      if (document.hidden) return later();
      try {
        const now = await source.getPdiRun(run, nextLine.current, abort.signal);
        if (abort.signal.aborted) return;
        nextLine.current = now.nextLine;
        setDetails(now);
        setError(null);
        failures = 0;
        const more = now.log.replace(/\r?\n$/, '');
        if (more) {
          setLog((before) => {
            const all = [...before.lines, ...more.split(/\r?\n/)];
            return all.length > MAX_LINES ? { lines: all.slice(-MAX_LINES), shortened: true } : { ...before, lines: all };
          });
        }
        if (canChange(now)) later();
      } catch (e) {
        if (abort.signal.aborted) return;
        if (!isFinal(e) && ++failures <= RETRIES) later(RETRY_MS);
        else setError(e);
      }
    };
    void read();
    return () => {
      abort.abort();
      clearTimeout(timer);
    };
  }, [source, run, attempt]);

  return { details, ...log, error, retry: () => setAttempt((n) => n + 1) };
}

/** The row that took longest, given those that have ended; null for a single one. */
function longest<T>(ended: T[], took: (row: T) => number): T | null {
  const [first, second] = [...ended].sort((a, b) => took(b) - took(a));
  return first && second && took(first) > took(second) ? first : null;
}

function Slowest() {
  return <span className="ml-2 inline-flex h-5 items-center rounded-full bg-warning-bg px-2 text-[12px] font-bold whitespace-nowrap text-warning-fg">{t('admin.pdi.run.slowest')}</span>;
}

const numbers = () => new Intl.NumberFormat(document.documentElement.lang || undefined, { maximumFractionDigits: 1 });

const FIGURES = ['read', 'written', 'input', 'output', 'updated', 'rejected', 'errors'] as const;
const numberCell = 'px-2 py-2 text-right tabular-nums whitespace-nowrap';

function Steps({ steps, active }: { steps: PdiStep[]; active: boolean }) {
  // While the run is active, what still runs may take longer yet.
  const slowest = active ? null : longest(steps.filter((s) => /^(finished|stopped)/i.test(s.status)), (s) => s.seconds);
  const format = numbers();
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[820px] border-collapse text-left text-[13px]">
        <caption className="sr-only">{t('admin.pdi.run.steps')}</caption>
        <thead>
          <tr className="text-[12px] whitespace-nowrap text-fg-muted">
            <th scope="col" className="px-2 py-2 font-semibold">{t('admin.pdi.run.columns.step')}</th>
            <th scope="col" className="px-2 py-2 font-semibold">{t('admin.pdi.run.columns.status')}</th>
            {[...FIGURES, 'time' as const, 'speed' as const].map((c) => (
              <th key={c} scope="col" className="px-2 py-2 text-right font-semibold">{t(`admin.pdi.run.columns.${c}`)}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {steps.map((s) => (
            <tr key={`${s.copy}:${s.name}`} className={cn('border-t border-divider align-top', s.errors > 0 && 'bg-danger-bg')}>
              <th scope="row" className="px-2 py-2 font-semibold break-words">
                {s.name}
                {steps.some((o) => o.name === s.name && o.copy !== s.copy) && <span className="ml-1.5 font-normal text-fg-muted">{t('admin.pdi.run.copy', { number: s.copy + 1 })}</span>}
                {s === slowest && <Slowest />}
              </th>
              <td className="px-2 py-2 whitespace-nowrap">{s.status}</td>
              {FIGURES.map((f) => (
                <td key={f} className={cn(numberCell, f === 'errors' && s.errors > 0 && 'font-bold text-danger-fg')}>{format.format(s[f])}</td>
              ))}
              <td className={numberCell}>{format.format(s.seconds)}</td>
              <td className={numberCell}>{s.speed === '-' ? '—' : s.speed}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function Entries({ entries, active }: { entries: PdiEntry[]; active: boolean }) {
  const slowest = active ? null : longest(entries.filter((e) => e.ms !== undefined), (e) => e.ms!);
  const format = numbers();
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[480px] border-collapse text-left text-[13px]">
        <caption className="sr-only">{t('admin.pdi.run.entries')}</caption>
        <thead>
          <tr className="text-[12px] whitespace-nowrap text-fg-muted">
            <th scope="col" className="px-2 py-2 font-semibold">{t('admin.pdi.run.columns.entry')}</th>
            <th scope="col" className="px-2 py-2 font-semibold">{t('admin.pdi.run.columns.status')}</th>
            <th scope="col" className="px-2 py-2 font-semibold">{t('admin.pdi.run.columns.result')}</th>
            <th scope="col" className="px-2 py-2 text-right font-semibold">{t('admin.pdi.run.columns.errors')}</th>
            <th scope="col" className="px-2 py-2 text-right font-semibold">{t('admin.pdi.run.columns.time')}</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((e) => (
            <tr key={`${e.copy}:${e.name}`} className={cn('border-t border-divider align-top', e.state === 'failed' && 'bg-danger-bg')}>
              <th scope="row" className="px-2 py-2 font-semibold break-words">
                {e.name}
                {e === slowest && <Slowest />}
                {e.execution > 1 && <span className="block text-[12px] font-normal text-fg-muted">{t('admin.pdi.run.times', { count: e.execution })}</span>}
              </th>
              <td className="px-2 py-1.5"><PdiRunBadge run={{ state: e.state, status: t(`admin.pdi.run.state.${e.state}`) }} /></td>
              <td className="px-2 py-2">{e.result === undefined ? '—' : t(e.result ? 'admin.pdi.run.yes' : 'admin.pdi.run.no')}</td>
              <td className={cn(numberCell, !!e.errors && 'font-bold text-danger-fg')}>{e.errors === undefined ? '—' : format.format(e.errors)}</td>
              <td className={numberCell}>{e.ms === undefined ? '—' : format.format(e.ms / 1000)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** Plain text: React escapes it, so nothing in a log can become markup. Stays at the end until the reader scrolls up. */
function Log({ name, lines }: { name: string; lines: string[] }) {
  const box = useRef<HTMLPreElement>(null);
  const atEnd = useRef(true);
  const text = useMemo(() => lines.join('\n'), [lines]);
  useLayoutEffect(() => {
    if (box.current && atEnd.current) box.current.scrollTop = box.current.scrollHeight;
  }, [text]);
  return (
    <pre
      ref={box}
      role="log"
      aria-live="off"
      aria-label={t('admin.pdi.run.logOf', { name })}
      tabIndex={0}
      onScroll={(e) => {
        const el = e.currentTarget;
        atEnd.current = el.scrollHeight - el.scrollTop - el.clientHeight < 24;
      }}
      className="m-0 min-h-[220px] flex-[1_1_0] overflow-auto rounded-control border border-border bg-bg p-3 font-mono text-[12px] leading-relaxed break-words whitespace-pre-wrap text-fg"
    >
      {text}
    </pre>
  );
}

/**
 * One run on this server (CWDI-248): how it is, its steps with their figures, and its log, followed while it runs. In
 * place of Carte's own page.
 */
export function PdiRunSheet({ run, onClose }: { run: PdiRun; onClose: () => void }) {
  const { details, lines, shortened, error, retry } = useOpenRun(run);
  const now = details ?? run;
  // An open dialog that is taken away doesn't give the focus back, as a closed one does.
  const [opener] = useState(() => document.activeElement);
  useEffect(() => () => void setTimeout(() => opener instanceof HTMLElement && opener.focus()), [opener]);

  return (
    <Dialog open onClose={onClose} variant="sheet" wide title={run.name} actions={<Button onClick={onClose}>{t('admin.pdi.run.close')}</Button>}>
      <div className="flex min-h-full flex-col gap-5">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <PdiRunBadge run={now} />
          <span className="text-fg-soft">{t(`admin.pdi.kind.${run.kind}`)}</span>
          <span className="text-fg-muted">
            {t('admin.pdi.columns.logged')}: <span className="tabular-nums">{shortDate(now.logDate)}</span>
          </span>
        </div>

        {now.error && (
          <section aria-labelledby="pdi-run-why" className="rounded-control bg-danger-bg px-4 py-3 text-danger-fg">
            <h3 id="pdi-run-why" className="m-0 text-[14px] font-bold">{t('admin.pdi.run.why')}</h3>
            <p className="m-0 mt-1 break-words whitespace-pre-wrap">{now.error}</p>
          </section>
        )}

        {!!error && (
          <div role="alert" className="flex flex-col items-start gap-2 rounded-control bg-warning-bg px-3 py-2 text-[12.5px] text-warning-fg">
            <p className="m-0">
              {error instanceof ApiError && error.status === 404
                ? t('admin.pdi.run.gone')
                : t('admin.pdi.run.failed', { message: error instanceof Error ? error.message : String(error) })}
            </p>
            <Button size="sm" onClick={retry}>{t('common.retry')}</Button>
          </div>
        )}
        {!details && !error && <p className="m-0 text-fg-muted">{t('admin.pdi.run.loading')}</p>}

        {details && (
          <section aria-labelledby="pdi-run-steps" className="flex flex-col gap-1">
            <h3 id="pdi-run-steps" className="m-0 text-[14px] font-bold">{t(run.kind === 'job' ? 'admin.pdi.run.entries' : 'admin.pdi.run.steps')}</h3>
            {details.steps.length ? (
              <Steps steps={details.steps} active={canChange(details)} />
            ) : details.entries?.length ? (
              <Entries entries={details.entries} active={canChange(details)} />
            ) : (
              <p className="m-0 max-w-[70ch] text-fg-muted">
                {t(run.kind !== 'job' ? 'admin.pdi.run.noSteps' : details.entries ? 'admin.pdi.run.noEntryYet' : 'admin.pdi.run.noEntries')}
              </p>
            )}
          </section>
        )}

        {details && (
          <section aria-labelledby="pdi-run-log" className="flex min-h-[280px] flex-1 flex-col gap-2">
            <h3 id="pdi-run-log" className="m-0 text-[14px] font-bold">{t('admin.pdi.run.log')}</h3>
            {shortened && <p className="m-0 text-[12.5px] text-fg-muted">{t('admin.pdi.run.shortened', { count: MAX_LINES })}</p>}
            {lines.length ? <Log name={run.name} lines={lines} /> : <p className="m-0 text-fg-muted">{t('admin.pdi.run.noLog')}</p>}
          </section>
        )}
      </div>
    </Dialog>
  );
}
