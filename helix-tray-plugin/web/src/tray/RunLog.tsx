/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Button } from '@helix/ui';
import { ApiError } from '../api/http';
import type { TrayRun } from '../api/tray';
import { t, type MessageKey } from '../i18n';
import { QueryError } from '../ui/QueryError';
import type { ChosenPart } from './RunDetails';
import { MAX_KEPT_LINES, MAX_LINES, useRunLog } from './useRunLog';

/** Tray's reasons for not having a log, in the page's words. Any other error shows as it does elsewhere. */
export const REASONS: Record<string, MessageKey> = {
  unknown_run: 'tray.runLog.errors.unknownRun',
  unknown_worker: 'tray.runLog.errors.unknownRun',
  run_gone: 'tray.runLog.errors.gone',
  run_log_unsupported: 'tray.runLog.errors.unsupported',
  run_log_http_refused: 'tray.runLog.errors.http',
  run_log_unavailable: 'tray.runLog.errors.unavailable',
  worker_unreachable: 'tray.runLog.errors.unreachable',
  invalid_state: 'tray.runLog.errors.state',
  audit_off: 'tray.kept.errors.auditOff',
  kept_log_locked: 'tray.kept.errors.locked',
  not_kept: 'tray.kept.errors.notKept',
  // A Tray from before CWDI-230 has no such endpoint.
  not_found: 'tray.runLog.errors.oldTray',
};

/** Where a line Kettle logged as an error says so: "2026/12/08 10:03:40 - Table input.0 - ERROR (version ...) : ...". */
const ERROR_MARK = / - ERROR\b\s*(?:\([^)]*\))?\s*:?\s*/;

interface Segment {
  error: boolean;
  text: string;
}

/** The log in as few pieces as possible, so that error lines can be marked without an element per line. */
function segmentsOf(lines: string[]): Segment[] {
  const out: Segment[] = [];
  lines.forEach((line, i) => {
    const error = ERROR_MARK.test(line);
    const text = i < lines.length - 1 ? `${line}\n` : line;
    const last = out.at(-1);
    if (last && last.error === error) last.text += text;
    else out.push({ error, text });
  });
  return out;
}

/** What the first error line says, without its time and version; null when there is none. */
export function firstErrorOf(lines: string[]): string | null {
  const line = lines.find((l) => ERROR_MARK.test(l));
  if (line === undefined) return null;
  const mark = ERROR_MARK.exec(line)!;
  return line.slice(mark.index + mark[0].length).trim() || line;
}

/** A line that starts as Kettle's do, with a time: what doesn't is the rest of the line before it, e.g. a stack trace. */
const LINE_START = /^\d{4}\/\d\d\/\d\d \d\d:\d\d:\d\d/;
const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * The lines a step or entry logged: Kettle names a step's copy ("Table input.0") and an entry by its name. A job also
 * names the entry it starts ("Starting entry [stg_orders]").
 */
export function linesOf(lines: string[], part: ChosenPart): string[] {
  const name = escape(part.name);
  const mine =
    part.kind === 'step' ? new RegExp(` - ${name}(\\.\\d+)? - `) : new RegExp(` - ${name} - |\\[${name}\\]`);
  const out: string[] = [];
  let keep = false;
  for (const line of lines) {
    if (LINE_START.test(line)) keep = mine.test(line);
    if (keep) out.push(line);
  }
  return out;
}

/** A run's log, followed while it runs. Mount it per run: unmounting drops the text. */
export function RunLog({
  run,
  kept = false,
  part = null,
  onFirstError,
  onFailed,
}: {
  run: TrayRun;
  kept?: boolean;
  /** Shows only what this step or entry logged, until the reader asks for the whole log. */
  part?: ChosenPart | null;
  onFirstError?: (text: string | null) => void;
  onFailed?: () => void;
}) {
  const log = useRunLog(run.workerId, run.carteId, kept);
  // A newly chosen part shows its own lines again.
  const [whole, setWhole] = useState<ChosenPart | null>(null);
  const only = part && whole !== part ? part : null;
  const shown = useMemo(() => (only ? linesOf(log.lines, only) : log.lines), [log.lines, only]);
  useEffect(() => {
    if (log.error) onFailed?.();
  }, [log.error, onFailed]);
  const box = useRef<HTMLPreElement>(null);
  const firstMark = useRef<HTMLElement>(null);
  /** Stay at the end until the reader scrolls up, and again once they scroll back down. */
  const atEnd = useRef(true);

  useLayoutEffect(() => {
    if (box.current && atEnd.current) box.current.scrollTop = box.current.scrollHeight;
  }, [shown]);

  const segments = useMemo(() => segmentsOf(shown), [shown]);
  const first = segments.findIndex((s) => s.error);
  const firstError = useMemo(() => firstErrorOf(log.lines), [log.lines]);
  useEffect(() => onFirstError?.(firstError), [firstError, onFirstError]);

  const showFirstError = () => {
    if (!box.current || !firstMark.current) return;
    atEnd.current = false;
    // The box is the mark's offset parent.
    box.current.scrollTop = firstMark.current.offsetTop - 12;
    box.current.focus({ preventScroll: true });
  };

  const reason = log.error instanceof ApiError && log.error.code ? REASONS[log.error.code] : undefined;

  return (
    <>
      <div className="flex min-h-9 flex-wrap items-center gap-3 text-[12.5px] text-fg-muted">
        <span role="status">{log.status === 'error' ? t('tray.runLog.stopped') : t(`tray.runLog.${log.status}`)}</span>
        <div className="flex-1" />
        {first >= 0 && (
          <Button size="sm" onClick={showFirstError}>
            {t('tray.runLog.firstError')}
          </Button>
        )}
      </div>

      {part && (
        <div className="flex flex-wrap items-center gap-3 rounded-control bg-accent-soft px-3 py-1.5 text-[12.5px]">
          <span className="flex-1">
            {only ? t('tray.runLog.only', { name: part.name, count: shown.length }) : t('tray.runLog.whole', { name: part.name })}
          </span>
          <Button size="sm" onClick={() => setWhole(only ? part : null)}>
            {t(only ? 'tray.runLog.showWhole' : 'tray.runLog.showOnly', { name: part.name })}
          </Button>
        </div>
      )}

      {log.truncated && <p className="m-0 rounded-control bg-warning-bg px-3 py-2 text-[12.5px] text-warning-fg">{t('tray.runLog.truncated')}</p>}
      {log.dropped && <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.runLog.dropped', { count: kept ? MAX_KEPT_LINES : MAX_LINES })}</p>}

      {log.error &&
        (reason ? (
          <div role="alert" className="flex flex-col items-start gap-2 rounded-control bg-danger-bg px-3 py-2 text-[12.5px] text-danger-fg">
            <p className="m-0">{t(reason)}</p>
            <Button size="sm" onClick={log.resume}>{t('common.retry')}</Button>
          </div>
        ) : (
          <QueryError error={log.error} onRetry={log.resume} />
        ))}

      {shown.length > 0 ? (
        // Plain text: React escapes it, so nothing in a log can become markup.
        <pre
          ref={box}
          role="log"
          aria-live="off"
          aria-label={only ? t('tray.runLog.labelOnly', { name: only.name }) : t('tray.runLog.label', { name: run.name })}
          tabIndex={0}
          onScroll={(e) => {
            const el = e.currentTarget;
            atEnd.current = el.scrollHeight - el.scrollTop - el.clientHeight < 24;
          }}
          className="relative m-0 min-h-[220px] flex-[1_1_0] overflow-auto rounded-control border border-border bg-bg p-3 font-mono text-[11.5px] leading-relaxed break-words whitespace-pre-wrap text-fg"
        >
          {segments.map((s, i) =>
            s.error ? (
              <mark key={i} ref={i === first ? firstMark : undefined} className="bg-danger-bg font-semibold text-danger-fg">
                {s.text}
              </mark>
            ) : (
              s.text
            ),
          )}
        </pre>
      ) : (
        (log.status === 'following' || log.status === 'ended') && (
          <p className="m-0 py-6 text-center text-fg-muted">{only && log.lines.length > 0 ? t('tray.runLog.noneFrom', { name: only.name }) : t('tray.runLog.empty')}</p>
        )
      )}
    </>
  );
}
