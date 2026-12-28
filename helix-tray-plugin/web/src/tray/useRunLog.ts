/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useCallback, useEffect, useRef, useState } from 'react';
import { useTraySource } from '../api/tray';

/** How often a running run's log is read again. */
export const LOG_POLL_MS = 5_000;
/** What the panel keeps: the newest lines, within both limits (a single line can be long). */
export const MAX_LINES = 5_000;
export const MAX_CHARS = 2_000_000;
/** A kept log is shown whole: Tray has shortened it to 5 MB already, unless it was told to keep more. */
export const MAX_KEPT_LINES = 200_000;
export const MAX_KEPT_CHARS = 12_000_000;

export interface RunLog {
  lines: string[];
  /** Older lines were dropped here to stay within the limits. */
  dropped: boolean;
  /** Tray says lines are missing, or may be. */
  truncated: boolean;
  /** `error`: reading stopped; `resume` goes on from the same place. */
  status: 'loading' | 'following' | 'ended' | 'error';
  error: Error | null;
  resume: () => void;
}

const EMPTY = { lines: [] as string[], dropped: false, truncated: false };

/** The newest lines of `old` followed by `text`, within the limits. */
export function appendLines(old: string[], text: string, maxLines = MAX_LINES, maxChars = MAX_CHARS): { lines: string[]; dropped: boolean } {
  if (!text) return { lines: old, dropped: false };
  const lines = old.concat((text.endsWith('\n') ? text.slice(0, -1) : text).split('\n'));
  let start = Math.max(0, lines.length - maxLines);
  let chars = 0;
  for (let i = lines.length - 1; i >= start; i--) {
    chars += lines[i]!.length + 1;
    if (chars > maxChars) start = Math.min(i + 1, lines.length - 1);
  }
  return { lines: start ? lines.slice(start) : lines, dropped: start > 0 };
}

/**
 * Reads a run's log and follows it while the run is going (CWDI-230): the next part at once while there is more, then
 * every LOG_POLL_MS. It stops when the run ends, on an error, and when the component unmounts, and it waits while the
 * browser tab is hidden. A kept log (CWDI-250) comes from Tray itself, from its start, and doesn't change any more. The text lives only in this component's state: not in the query cache, not in storage.
 */
export function useRunLog(workerId: string, carteId: string, kept = false): RunLog {
  const source = useTraySource();
  const [log, setLog] = useState(EMPTY);
  const [status, setStatus] = useState<RunLog['status']>('loading');
  const [error, setError] = useState<Error | null>(null);
  const [attempt, setAttempt] = useState(0);
  const next = useRef(0);

  useEffect(() => {
    next.current = 0;
    setLog(EMPTY);
  }, [source, workerId, carteId, kept]);

  useEffect(() => {
    const abort = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    let waitingForTab = false;

    const read = async () => {
      if (document.hidden) {
        waitingForTab = true;
        return;
      }
      try {
        const part = await (kept ? source.getKeptLogText : source.getRunLog)(workerId, carteId, next.current, abort.signal);
        if (abort.signal.aborted) return;
        const moved = part.nextLine !== next.current;
        next.current = part.nextLine;
        setLog((old) => {
          const { lines, dropped } = appendLines(old.lines, part.text, ...(kept ? [MAX_KEPT_LINES, MAX_KEPT_CHARS] : []));
          return { lines, dropped: old.dropped || dropped, truncated: old.truncated || part.truncated };
        });
        if (part.more && moved) {
          void read();
        } else if (part.more || part.running) {
          setStatus('following');
          timer = setTimeout(() => void read(), LOG_POLL_MS);
        } else {
          setStatus('ended');
        }
      } catch (e) {
        if (abort.signal.aborted) return;
        setError(e instanceof Error ? e : new Error(String(e)));
        setStatus('error');
      }
    };
    const onVisibility = () => {
      if (!document.hidden && waitingForTab) {
        waitingForTab = false;
        void read();
      }
    };

    setError(null);
    setStatus('loading');
    document.addEventListener('visibilitychange', onVisibility);
    void read();
    return () => {
      abort.abort();
      clearTimeout(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [source, workerId, carteId, kept, attempt]);

  const resume = useCallback(() => setAttempt((n) => n + 1), []);
  return { ...log, status, error, resume };
}
