/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { ChevronFirst, ChevronLast, ChevronLeft, ChevronRight, Download, Link2, Play, Printer, RefreshCw, SlidersHorizontal } from 'lucide-react';
import { Button, cn, IconButton, Menu, toast } from '@helix/ui';
import { useRepoSource, useSession } from '../../api/repo-context';
import {
  formatExtension,
  isViewable,
  PAGED_HTML,
  parseReportPrompt,
  promptBody,
  reportUrl,
  selectedValues,
  type ReportPrompt,
  type ReportValues,
} from '../../api/reports';
import { ParameterField } from './ParameterField';
import { runFailureKey, useReportRun, type RunView } from './report-run';
import { clearReportDataCache } from '../../api/report-jobs';
import { t } from '../../i18n';

/*
 * The console's own report viewer: the parameter panel, format, paging, print and downloads are
 * the console's; only the rendered output (an HTML page or a PDF from /report) sits in a frame.
 * See api/reports.ts for the endpoints.
 */

interface PromptState {
  prompt: ReportPrompt | null;
  values: ReportValues;
  loading: boolean;
  error: Error | null;
}

/**
 * Parameter values and the server's view of them. Every change goes to the server, which answers
 * with the corrected selection (dependent lists refreshed, stale choices dropped) and errors.
 */
function useReportPrompt(file: string, initialValues?: ReportValues) {
  const source = useRepoSource();
  const [state, setState] = useState<PromptState>({ prompt: null, values: {}, loading: true, error: null });
  const latest = useRef(0);

  const load = useCallback(
    async (values: ReportValues, initial = false) => {
      const request = ++latest.current;
      setState((s) => ({ ...s, values, loading: true }));
      try {
        const prompt = parseReportPrompt(await source.reportPrompt(file, promptBody(values, 'PARAMETER')));
        if (request !== latest.current) return;
        const server = selectedValues(prompt);
        const next: ReportValues = { ...values };
        // Lists take the server's corrected selection; typed values stay as typed.
        for (const p of prompt.parameters) if (initial || p.list || !(p.name in values)) next[p.name] = server[p.name] ?? [];
        setState({ prompt, values: next, loading: false, error: null });
      } catch (error) {
        if (request === latest.current) setState((s) => ({ ...s, loading: false, error: error as Error }));
      }
    },
    [file, source],
  );

  // A shared link's values (RPT-11) are the first ask; the server answers with what applies.
  const first = useRef(initialValues ?? {});
  useEffect(() => {
    void load(first.current, true);
  }, [load]);

  return { ...state, change: (name: string, value: string[]) => load({ ...state.values, [name]: value }), reload: () => load(state.values) };
}

/** What is on screen: the values it ran with, the format and the page. */
interface Run {
  values: ReportValues;
  format: string;
  page: number;
  /** Bumped by Refresh so the frame reloads the same URL. */
  nonce: number;
}

export function ReportViewer({
  file,
  title,
  initialValues,
  onValuesChange,
}: {
  file: string;
  title: string;
  /** Values to start from: a shared link's (RPT-11). */
  initialValues?: ReportValues;
  onValuesChange?: (values: ReportValues) => void;
}) {
  const source = useRepoSource();
  const { data: session } = useSession();
  const { prompt, values, loading, error, change, reload } = useReportPrompt(file, initialValues);
  const [run, setRun] = useState<Run | null>(null);
  const [panel, setPanel] = useState<boolean | null>(null);
  const [frameLoaded, setFrameLoaded] = useState(false);
  const frame = useRef<HTMLIFrameElement>(null);

  const viewFormats = useMemo(() => (prompt?.formats ?? []).filter((f) => isViewable(f.value)), [prompt]);
  const defaultFormat = useMemo(() => {
    const chosen = prompt?.formats.find((f) => f.selected)?.value;
    return chosen && isViewable(chosen) ? chosen : (viewFormats[0]?.value ?? PAGED_HTML);
  }, [prompt, viewFormats]);
  const [format, setFormat] = useState<string | null>(null);
  const viewFormat = format ?? defaultFormat;

  const userValues = useCallback((v: ReportValues) => {
    const rest = { ...v };
    delete rest['output-target'];
    return rest;
  }, []);

  // Run automatically when the values are valid and the report allows it.
  useEffect(() => {
    if (!prompt || loading || prompt.promptNeeded || !prompt.autoSubmit) return;
    setRun((r) => ({ values: userValues(values), format: viewFormat, page: 0, nonce: r?.nonce ?? 0 }));
    // Only the server's answer should trigger a run, not every keystroke-level state change.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [prompt, loading]);

  // The values on screen, for Schedule and Run in background (RPT-10): they start from these, not the defaults.
  useEffect(() => {
    if (prompt && !loading) onValuesChange?.(userValues(values));
    // eslint-disable-next-line react-hooks/exhaustive-deps -- report the settled values only
  }, [prompt, loading, values]);

  // Show the panel by default when there is something to fill in.
  const showPanel = panel ?? !!prompt?.parameters.length;

  const pages = useQuery({
    queryKey: ['report-pages', file, run?.values, run?.format],
    queryFn: async () => parseReportPrompt(await source.reportPrompt(file, promptBody({ ...run!.values, 'output-target': [run!.format] }, 'XML', 0))).pageCount ?? 1,
    enabled: !!run && run.format === PAGED_HTML,
    staleTime: 60_000,
  });
  const pageCount = run?.format === PAGED_HTML ? pages.data : undefined;

  // The run goes through the reporting plugin's background jobs: progress, Cancel (CWBA-365).
  const { view, cancel } = useReportRun(file, run);
  const src = view?.kind === 'done' || view?.kind === 'direct' ? view.src : null;
  useEffect(() => setFrameLoaded(false), [src]);
  const navigate = useNavigate();
  const onFrameLoad = () => {
    setFrameLoaded(true);
    wireLinks(frame.current, (url, linkTitle) => void navigate({ to: '/content', search: { url, title: linkTitle } } as never));
  };
  const runAgain = () => run && setRun({ ...run, nonce: run.nonce + 1 });

  const goTo = (page: number) => run && pageCount && setRun({ ...run, page: Math.max(0, Math.min(pageCount - 1, page)) });
  const chooseFormat = (next: string) => {
    setFormat(next);
    if (run) setRun({ ...run, format: next, page: 0 });
  };
  const download = (target: string) => {
    const a = document.createElement('a');
    // The server names the file after the report; `download` keeps the browser from opening it.
    a.href = reportUrl(file, userValues(run?.values ?? values), { format: target });
    a.download = `${title}.${formatExtension(target)}`;
    document.body.append(a);
    a.click();
    a.remove();
  };
  const canRun = !!prompt && !prompt.promptNeeded && !loading;

  const message = error
    ? t('files.report.failed', { message: error.message })
    : !prompt
      ? t('files.report.loading')
      : prompt.promptNeeded
        ? t('files.report.fillIn')
        : !run
          ? prompt.autoSubmit
            ? t('files.report.running')
            : t('files.report.chooseThenRun')
          : null;

  return (
    <div className="flex h-full min-h-0 flex-col md:flex-row">
      {showPanel && prompt && (
        <aside
          aria-label={t('files.report.parameters')}
          className="flex max-h-[45vh] shrink-0 flex-col gap-4 overflow-y-auto border-b border-divider p-4 md:max-h-none md:w-[300px] md:border-r md:border-b-0"
        >
          {prompt.errors['']?.map((e) => (
            <p key={e} role="alert" className="m-0 rounded-card bg-danger-bg px-3 py-2 text-[13px] text-danger-fg">
              {e}
            </p>
          ))}
          {prompt.parameters.map((p) => (
            <ParameterField key={p.name} param={p} value={values[p.name] ?? []} errors={prompt.errors[p.name]} onChange={(v) => void change(p.name, v)} />
          ))}
          {!prompt.autoSubmit && (
            <Button
              variant="primary"
              size="sm"
              icon={<Play size={15} aria-hidden="true" />}
              aria-disabled={!canRun}
              onClick={() => canRun && setRun((r) => ({ values: userValues(values), format: viewFormat, page: 0, nonce: (r?.nonce ?? 0) + 1 }))}
              className="self-start"
            >
              {t('files.report.run')}
            </Button>
          )}
        </aside>
      )}

      <div className="flex min-h-0 min-w-0 flex-1 flex-col">
        <div role="toolbar" aria-label={t('files.report.toolbar')} className="flex flex-wrap items-center gap-2 border-b border-divider px-3 py-2">
          {!!prompt?.parameters.length && (
            <IconButton
              size="sm"
              variant="ghost"
              aria-pressed={showPanel}
              aria-label={showPanel ? t('files.report.hideParameters') : t('files.report.showParameters')}
              title={showPanel ? t('files.report.hideParameters') : t('files.report.showParameters')}
              onClick={() => setPanel(!showPanel)}
            >
              <SlidersHorizontal size={16} aria-hidden="true" />
            </IconButton>
          )}
          {viewFormats.length > 1 && (
            <label className="flex items-center gap-2 text-[13px] text-fg-muted">
              {t('files.report.viewAs')}
              <select value={viewFormat} onChange={(e) => chooseFormat(e.target.value)} className="h-8 rounded-control border border-border-strong bg-surface px-2 text-fg">
                {viewFormats.map((f) => (
                  <option key={f.value} value={f.value}>
                    {f.label}
                  </option>
                ))}
              </select>
            </label>
          )}
          {pageCount !== undefined && pageCount > 1 && run && (
            <nav aria-label={t('files.report.pageStatus', { page: run.page + 1, count: pageCount })} className="flex items-center gap-0.5">
              <IconButton size="sm" variant="ghost" aria-label={t('files.report.first')} title={t('files.report.first')} aria-disabled={run.page === 0} onClick={() => goTo(0)}>
                <ChevronFirst size={16} aria-hidden="true" />
              </IconButton>
              <IconButton size="sm" variant="ghost" aria-label={t('files.report.previous')} title={t('files.report.previous')} aria-disabled={run.page === 0} onClick={() => goTo(run.page - 1)}>
                <ChevronLeft size={16} aria-hidden="true" />
              </IconButton>
              <PageInput page={run.page} count={pageCount} onGo={goTo} />
              <IconButton size="sm" variant="ghost" aria-label={t('files.report.next')} title={t('files.report.next')} aria-disabled={run.page >= pageCount - 1} onClick={() => goTo(run.page + 1)}>
                <ChevronRight size={16} aria-hidden="true" />
              </IconButton>
              <IconButton size="sm" variant="ghost" aria-label={t('files.report.last')} title={t('files.report.last')} aria-disabled={run.page >= pageCount - 1} onClick={() => goTo(pageCount - 1)}>
                <ChevronLast size={16} aria-hidden="true" />
              </IconButton>
            </nav>
          )}
          <div className="flex-1" />
          <IconButton
            size="sm"
            variant="ghost"
            aria-label={t('files.report.copyLink')}
            title={t('files.report.copyLinkHint')}
            onClick={() =>
              void navigator.clipboard
                .writeText(window.location.href)
                .then(() => toast(t('files.report.linkCopied')))
                .catch(() => toast(t('files.report.copyFailed'), { tone: 'danger' }))
            }
          >
            <Link2 size={16} aria-hidden="true" />
          </IconButton>
          <IconButton
            size="sm"
            variant="ghost"
            aria-label={t('common.refresh')}
            title={t('common.refresh')}
            onClick={() => {
              void reload();
              // Fresh data, as the classic viewer's Refresh: drop the cached query results, then run again.
              if (run) void clearReportDataCache().catch(() => undefined).then(runAgain);
            }}
          >
            <RefreshCw size={16} aria-hidden="true" className={loading ? 'animate-spin motion-reduce:animate-none' : undefined} />
          </IconButton>
          {run?.format.startsWith('table/html') && (
            <IconButton size="sm" variant="ghost" aria-label={t('files.report.print')} title={t('files.report.print')} aria-disabled={!frameLoaded} onClick={() => frameLoaded && frame.current?.contentWindow?.print()}>
              <Printer size={16} aria-hidden="true" />
            </IconButton>
          )}
          {prompt && prompt.formats.length > 0 && (
            <Menu
              items={prompt.formats.map((f) => ({
                label: f.label,
                icon: <Download size={15} aria-hidden="true" />,
                disabled: !canRun,
                onSelect: () => download(f.value),
              }))}
              trigger={(props) => (
                <Button size="sm" icon={<Download size={15} aria-hidden="true" />} {...props}>
                  {t('files.report.download')}
                </Button>
              )}
            />
          )}
        </div>

        <div className="relative flex min-h-0 flex-1 flex-col bg-surface">
          {view?.kind === 'done' && view.rowLimitReached && (
            <p role="note" className="m-0 border-b border-divider bg-warning-bg px-4 py-2 text-[13px] text-warning-fg">
              {t('files.report.rowLimit')}
            </p>
          )}
          {src && !error && (!prompt?.promptNeeded || loading) && (
            <iframe
              key={src}
              ref={frame}
              src={src}
              title={title}
              onLoad={onFrameLoad}
              className={cn('block min-h-0 w-full flex-1 border-0 transition-opacity', frameLoaded ? 'opacity-100' : 'opacity-40')}
              // HTML output is sandboxed like plugin content (it can't navigate the console away).
              // Chrome refuses to show a PDF in any sandboxed frame, so PDFs get none; the output
              // is the server's own and same-origin either way.
              sandbox={run?.format.startsWith('pageable/pdf') ? undefined : 'allow-scripts allow-same-origin allow-popups allow-downloads allow-modals'}
            />
          )}
          {!message && view?.kind === 'running' && <RunProgress view={view} onCancel={cancel} />}
          {!message && (view?.kind === 'failed' || view?.kind === 'cancelled') && (
            <div role={view.kind === 'failed' ? 'alert' : 'status'} className="flex h-full flex-col items-center justify-center gap-3 p-8 text-center text-fg-muted">
              <p className="m-0">{view.kind === 'failed' ? t(runFailureKey(view.message)) : t('files.report.cancelled')}</p>
              {view.kind === 'failed' && view.message && session?.isAdministrator === true && (
                <details className="max-w-[560px] text-left text-[12.5px]">
                  <summary className="cursor-pointer text-center font-semibold">{t('files.report.details')}</summary>
                  <p className="m-0 mt-1 whitespace-pre-wrap break-words font-mono">{view.message}</p>
                </details>
              )}
              <Button size="sm" icon={<Play size={15} aria-hidden="true" />} onClick={runAgain}>
                {t('files.report.runAgain')}
              </Button>
            </div>
          )}
          {(message || (src && !frameLoaded)) && (
            <p role="status" className={cn('m-0 grid place-items-center p-8 text-center text-fg-muted', src && !message ? 'absolute inset-0' : 'h-full')}>
              {message ?? t('files.report.running')}
            </p>
          )}
        </div>
      </div>
    </div>
  );
}

function PageInput({ page, count, onGo }: { page: number; count: number; onGo: (page: number) => void }) {
  const [draft, setDraft] = useState(String(page + 1));
  useEffect(() => setDraft(String(page + 1)), [page]);
  const go = () => {
    const n = Number(draft);
    if (Number.isInteger(n) && n >= 1 && n <= count) onGo(n - 1);
    else setDraft(String(page + 1));
  };
  return (
    <label className="flex items-center gap-1.5 px-1 text-[13px] text-fg-muted">
      <span className="sr-only">{t('files.report.page')}</span>
      <input
        inputMode="numeric"
        value={draft}
        onChange={(e) => setDraft(e.target.value)}
        onBlur={go}
        onKeyDown={(e) => e.key === 'Enter' && go()}
        className="h-8 w-12 rounded-control border border-border-strong bg-surface px-1.5 text-center text-fg tabular-nums"
      />
      <span aria-hidden="true">{t('files.report.pageOf', { count })}</span>
    </label>
  );
}

const ACTIVITIES: Record<string, Parameters<typeof t>[0]> = {
  AsyncComputingLayoutTitle: 'files.report.activity.layout',
  AsyncPrecomputingValuesTitle: 'files.report.activity.precompute',
  AsyncPaginatingTitle: 'files.report.activity.paginate',
  AsyncGeneratingContentTitle: 'files.report.activity.content',
};

/** A run in progress: what it is doing, how far it is, and Cancel (RPT-08). */
function RunProgress({ view, onCancel }: { view: Extract<RunView, { kind: 'running' }>; onCancel: () => void }) {
  if (!view.showProgress) {
    return (
      <p role="status" className="m-0 grid h-full place-items-center p-8 text-center text-fg-muted">
        {t('files.report.running')}
      </p>
    );
  }
  const s = view.status;
  const activity = s?.activity && ACTIVITIES[s.activity] ? t(ACTIVITIES[s.activity]!) : t('files.report.activity.query');
  return (
    <div className="absolute inset-0 grid place-items-center p-8">
      <div role="status" aria-live="polite" className="flex w-[min(360px,100%)] flex-col gap-3 rounded-card border border-divider bg-surface p-5 shadow-overlay">
        <p className="m-0 font-semibold">{activity}</p>
        <progress max={100} value={s?.progress || undefined} aria-label={t('files.report.progress')} className="h-2 w-full accent-[var(--hx-accent,currentColor)]" />
        {s && s.totalRows > 0 && <p className="m-0 text-[13px] text-fg-muted">{t('files.report.rows', { row: s.row, total: s.totalRows })}</p>}
        {s && s.pages > 0 && <p className="m-0 text-[13px] text-fg-muted">{t('files.report.pagesDone', { count: s.pages })}</p>}
        <Button size="sm" onClick={onCancel} className="self-end">
          {t('common.cancel')}
        </Button>
      </div>
    </div>
  );
}

/**
 * Links in the report's HTML (RPT-12). Drill-down links call the console (top.mantle_openTab, which
 * the bridge opens in a console tab) and are left alone; a plain link to this server opens in a
 * console tab, and one to another site in a new browser tab, instead of replacing the report in its
 * frame (where most sites refuse to show).
 */
export function wireLinks(frame: HTMLIFrameElement | null, openInConsole: (url: string, title: string) => void) {
  let doc: Document | null | undefined;
  try {
    doc = frame?.contentDocument;
  } catch {
    return;
  }
  if (!doc?.body || doc.body.dataset.helixLinks) return;
  doc.body.dataset.helixLinks = 'on';
  doc.addEventListener('click', (e) => {
    const link = (e.target as Element | null)?.closest?.('a[href]');
    const href = link?.getAttribute('href')?.trim();
    if (!link || !href || href.startsWith('#') || /^javascript:/i.test(href)) return;
    let url: URL;
    try {
      url = new URL(href, doc!.baseURI);
    } catch {
      return;
    }
    if (url.protocol !== 'http:' && url.protocol !== 'https:') return;
    e.preventDefault();
    if (url.origin === window.location.origin) openInConsole(url.pathname + url.search, link.textContent?.trim() ?? '');
    else window.open(url.href, '_blank', 'noopener');
  });
}
