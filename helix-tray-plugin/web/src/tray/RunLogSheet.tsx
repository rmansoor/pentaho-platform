import { ExternalLink } from 'lucide-react';
import { useLayoutEffect, useRef } from 'react';
import { Button, Dialog } from '@helix/ui';
import { ApiError } from '../api/http';
import type { TrayRun, TrayWorker } from '../api/tray';
import { t, type MessageKey } from '../i18n';
import { QueryError } from '../ui/QueryError';
import { carteRunUrl } from './format';
import { MAX_LINES, useRunLog } from './useRunLog';

/** Tray's reasons for not having a log, in the page's words. Any other error shows as it does elsewhere. */
const REASONS: Record<string, MessageKey> = {
  unknown_run: 'tray.runLog.errors.unknownRun',
  unknown_worker: 'tray.runLog.errors.unknownRun',
  run_gone: 'tray.runLog.errors.gone',
  run_log_unsupported: 'tray.runLog.errors.unsupported',
  run_log_http_refused: 'tray.runLog.errors.http',
  run_log_unavailable: 'tray.runLog.errors.unavailable',
  worker_unreachable: 'tray.runLog.errors.unreachable',
  invalid_state: 'tray.runLog.errors.state',
  // A Tray from before CWDI-230 has no such endpoint.
  not_found: 'tray.runLog.errors.oldTray',
};

/** A run's log, followed while it runs. Mount it per run: closing it drops the text. */
export function RunLogSheet({ run, worker, onClose }: { run: TrayRun; worker: TrayWorker | undefined; onClose: () => void }) {
  return (
    <Dialog
      open
      onClose={onClose}
      variant="sheet"
      title={t('tray.runLog.title', { name: run.name })}
      description={run.workerName ?? worker?.name ?? run.workerId}
      actions={<Button onClick={onClose}>{t('tray.sheet.close')}</Button>}
    >
      <RunLogView run={run} carteUrl={carteRunUrl(worker?.advertisedUrl, run.kind, run.name, run.carteId)} />
    </Dialog>
  );
}

function RunLogView({ run, carteUrl }: { run: TrayRun; carteUrl: string | null }) {
  const log = useRunLog(run.workerId, run.carteId);
  const box = useRef<HTMLPreElement>(null);
  /** Stay at the end until the reader scrolls up, and again once they scroll back down. */
  const atEnd = useRef(true);

  useLayoutEffect(() => {
    if (box.current && atEnd.current) box.current.scrollTop = box.current.scrollHeight;
  }, [log.lines]);

  const reason = log.error instanceof ApiError && log.error.code ? REASONS[log.error.code] : undefined;

  return (
    <div className="flex h-full flex-col gap-3">
      <div className="flex flex-wrap items-center gap-3 text-[12.5px] text-fg-muted">
        <span role="status">{log.status === 'error' ? t('tray.runLog.stopped') : t(`tray.runLog.${log.status}`)}</span>
        <div className="flex-1" />
        {carteUrl && (
          <a href={carteUrl} target="_blank" rel="noopener noreferrer" aria-label={t('tray.runs.logFor', { name: run.name })} className="inline-flex items-center gap-1 text-accent hover:underline">
            {t('tray.runs.log')}
            <ExternalLink aria-hidden="true" className="size-3" />
          </a>
        )}
      </div>

      {log.truncated && <p className="m-0 rounded-control bg-warning-bg px-3 py-2 text-[12.5px] text-warning-fg">{t('tray.runLog.truncated')}</p>}
      {log.dropped && <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.runLog.dropped', { count: MAX_LINES })}</p>}

      {log.error &&
        (reason ? (
          <div role="alert" className="flex flex-col items-start gap-2 rounded-control bg-danger-bg px-3 py-2 text-[12.5px] text-danger-fg">
            <p className="m-0">{t(reason)}</p>
            <Button size="sm" onClick={log.resume}>{t('common.retry')}</Button>
          </div>
        ) : (
          <QueryError error={log.error} onRetry={log.resume} />
        ))}

      {log.lines.length > 0 ? (
        // Plain text: React escapes it, so nothing in a log can become markup.
        <pre
          ref={box}
          role="log"
          aria-live="off"
          aria-label={t('tray.runLog.label', { name: run.name })}
          tabIndex={0}
          onScroll={(e) => {
            const el = e.currentTarget;
            atEnd.current = el.scrollHeight - el.scrollTop - el.clientHeight < 24;
          }}
          className="m-0 min-h-[200px] flex-1 overflow-auto rounded-control border border-border bg-bg p-3 font-mono text-[11.5px] leading-relaxed break-words whitespace-pre-wrap text-fg"
        >
          {log.lines.join('\n')}
        </pre>
      ) : (
        (log.status === 'following' || log.status === 'ended') && <p className="m-0 py-6 text-center text-fg-muted">{t('tray.runLog.empty')}</p>
      )}
    </div>
  );
}
