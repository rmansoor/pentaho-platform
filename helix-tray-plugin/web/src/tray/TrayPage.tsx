/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { RefreshCw } from 'lucide-react';
import { Button, Card, IconButton } from '@helix/ui';
import { trayErrorCode, trayKeys, useRememberRun, useTrayConfig, useTrayEnvironment, useTrayQueue, useTrayWorkers, type RunFilter, type TrayEnvironment } from '../api/tray';
import { QueryError } from '../ui/QueryError';
import { WorkersTable } from './WorkersTable';
import { QueueTable } from './QueueTable';
import { RunsTable } from './RunsTable';
import { RunSheet } from './RunSheet';
import { WorkerSheet } from './WorkerSheet';
import { ago } from './format';
import { goTo, usePlace } from './place';
import { t } from '../i18n';
import { PipelineReaders } from './PipelineReaders';
import { RunsInServer } from './RunsInServer';
import { PluginsSection } from './PluginsSection';
import { TraySettingsForm } from './TraySettingsForm';

const CARTE_SNIPPET = `<tray>
  <url>https://tray.internal:8443</url>
  <token>Encrypted ...</token>
</tray>`;

function Snippet({ text }: { text: string }) {
  return <pre className="m-0 overflow-x-auto rounded-control bg-bg px-3 py-2.5 font-mono text-[12.5px] text-fg">{text}</pre>;
}

/** Tray isn't configured, or its settings are incomplete: the settings form (CWBA-901), then how workers join. */
function Setup({ problem }: { problem?: string }) {
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="m-0 text-[15px] font-bold">{problem ? t('tray.setup.incomplete') : t('tray.setup.title')}</h2>
      {problem && <p role="alert" className="m-0 text-danger-fg">{t('tray.setup.incompleteHint', { problem })}</p>}
      <p className="m-0 text-fg-soft">{t('tray.setup.intro')}</p>
      <TraySettingsForm />
      <p className="m-0 border-t border-divider pt-4 text-fg-soft">{t('tray.setup.carte')}</p>
      <Snippet text={CARTE_SNIPPET} />
    </Card>
  );
}

/** CWBA-901: the settings form behind a button, for a Tray that is set up (or can't be reached with its settings). */
function SettingsSection({ startOpen = false }: { startOpen?: boolean }) {
  const [open, setOpen] = useState(startOpen);
  const id = useId();
  return (
    <Card className="flex flex-col gap-3 p-5">
      <div className="flex flex-wrap items-center gap-3">
        <div className="mr-auto">
          <h2 className="m-0 text-[15px] font-bold">{t('tray.settings.title')}</h2>
          <p className="m-0 text-[13px] text-fg-muted">{t('tray.settings.intro')}</p>
        </div>
        <Button size="sm" aria-expanded={open} aria-controls={id} onClick={() => setOpen((o) => !o)}>
          {open ? t('tray.settings.close') : t('tray.settings.open')}
        </Button>
      </div>
      <div id={id} hidden={!open}>
        {open && <TraySettingsForm />}
      </div>
    </Card>
  );
}

function Banner({ tone, title, children, onRetry }: { tone: 'danger' | 'warning'; title?: string; children: string; onRetry?: () => void }) {
  return (
    <div role="alert" className={tone === 'danger' ? 'flex items-start gap-3 rounded-card bg-danger-bg px-4 py-3 text-danger-fg' : 'flex items-start gap-3 rounded-card bg-warning-bg px-4 py-3 text-warning-fg'}>
      <div className="flex-1">
        {title && <p className="m-0 font-bold">{title}</p>}
        <p className="m-0">{children}</p>
      </div>
      {onRetry && (
        <Button size="sm" onClick={onRetry}>
          {t('common.retry')}
        </Button>
      )}
    </div>
  );
}

/** The environment at a glance: workers by state, slots in use, failed runs (which lead to their list), and the oldest heartbeat. */
function Summary({ env, onRefresh, fetching, onFailedRuns }: { env: TrayEnvironment; onRefresh: () => void; fetching: boolean; onFailedRuns: () => void }) {
  const failed = env.runs24h.failed;
  const figures: Array<[string, ReactNode]> = [
    [t('tray.summary.online'), String(env.workers.ONLINE ?? 0)],
    [t('tray.summary.stale'), String(env.workers.STALE ?? 0)],
    [t('tray.summary.offline'), String(env.workers.OFFLINE ?? 0)],
    [t('tray.summary.draining'), String(env.workers.DRAINING ?? 0)],
    ...(env.approvalRequired || (env.workers.PENDING ?? 0) > 0 ? [[t('tray.summary.pending'), String(env.workers.PENDING ?? 0)] as [string, ReactNode]] : []),
    [t('tray.summary.slots'), t('tray.summary.slotsOf', { used: env.slots.inUse, total: env.slots.total })],
    [t('tray.summary.queued'), String(env.queueDepth)],
    [
      t('tray.summary.failedRuns'),
      failed > 0 ? (
        <button type="button" onClick={onFailedRuns} aria-label={t('tray.summary.showFailed', { count: failed })} className="font-bold text-danger-fg underline underline-offset-4">
          {failed}
        </button>
      ) : (
        '0'
      ),
    ],
    [t('tray.summary.oldestBeat'), env.oldestHeartbeatAgeSeconds === null ? t('tray.summary.none') : ago(env.oldestHeartbeatAgeSeconds)],
  ];
  return (
    <Card className="p-5">
      <div className="mb-3 flex items-center gap-2">
        <h2 className="m-0 text-[15px] font-bold">{t('tray.summary.label')}</h2>
        <div className="flex-1" />
        <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={onRefresh}>
          <RefreshCw size={16} aria-hidden="true" className={fetching ? 'animate-spin motion-reduce:animate-none' : undefined} />
        </IconButton>
      </div>
      <dl className="m-0 grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4 lg:grid-cols-9">
        {figures.map(([label, value]) => (
          <div key={label}>
            <dt className="text-[12.5px] font-semibold text-fg-muted">{label}</dt>
            <dd className="m-0 text-[18px] font-bold tabular-nums">{value}</dd>
          </div>
        ))}
      </dl>
    </Card>
  );
}

/** The Tray page: the Carte workers registered with Tray, through this plugin's proxy. The Helix Console shows it as Administration > Tray. */
export function TrayPage() {
  return (
    <div className="flex flex-col gap-4">
      <RunsInServer />
      <TrayStatus />
      <PipelineReaders />
    </div>
  );
}

function TrayStatus() {
  const config = useTrayConfig();
  const usable = config.data?.enabled === true && config.data.usable !== false;
  const environment = useTrayEnvironment(usable);
  const workers = useTrayWorkers(usable);
  const queue = useTrayQueue(usable);
  const queryClient = useQueryClient();
  const place = usePlace();
  const remember = useRememberRun();
  const [runFilter, setRunFilter] = useState<RunFilter>({});
  const runsHeading = useRef<HTMLHeadingElement>(null);

  if (config.isPending) return <p className="m-0 text-fg-muted">{t('tray.loading')}</p>;
  if (config.isError) return <QueryError error={config.error} onRetry={() => void config.refetch()} />;
  if (!config.data.enabled) return <Setup />;
  if (config.data.usable === false) return <Setup problem={config.data.problem ?? ''} />;

  const refresh = () => void queryClient.invalidateQueries({ queryKey: trayKeys.all });
  const failure = workers.error ?? environment.error;
  if (failure) {
    const code = trayErrorCode(failure);
    if (code === 'tray_unreachable' || code === 'tray_error') {
      return (
        <div className="flex flex-col gap-4">
          <Banner tone="danger" title={t('tray.banners.unreachable')} onRetry={refresh}>
            {t('tray.banners.unreachableHint', { url: config.data.url ?? '' })}
          </Banner>
          <SettingsSection startOpen />
        </div>
      );
    }
    if (code === 'tray_auth_failed') {
      return (
        <div className="flex flex-col gap-4">
          <Banner tone="danger" title={t('tray.banners.authFailed')} onRetry={refresh}>
            {t('tray.banners.authFailedHint')}
          </Banner>
          <SettingsSection startOpen />
        </div>
      );
    }
    if (code === 'tray_disabled') return <Setup problem={failure.message} />;
    return <QueryError error={failure} onRetry={refresh} />;
  }
  const env = environment.data;
  const list = workers.data;
  if (!env || !list) return <p className="m-0 text-fg-muted">{t('tray.loading')}</p>;

  const now = Date.now();
  const showFailedRuns = () => {
    setRunFilter({ state: 'failed', last24h: true });
    runsHeading.current?.scrollIntoView?.({ block: 'start' });
    runsHeading.current?.focus({ preventScroll: true });
  };
  const stale = env.workers.STALE ?? 0;
  const noJobs = list.filter((w) => w.dispatchProblem).length;
  return (
    <div className="flex flex-col gap-4">
      <Summary env={env} onRefresh={refresh} fetching={workers.isFetching || environment.isFetching || queue.isFetching} onFailedRuns={showFailedRuns} />
      {stale > 0 && <Banner tone="warning">{t('tray.banners.stale', { count: stale })}</Banner>}
      {noJobs > 0 && <Banner tone="warning">{t('tray.banners.noJobs', { count: noJobs })}</Banner>}
      {list.length === 0 ? (
        <Card className="px-[18px] py-10 text-center">
          <p className="m-0 font-semibold">{t('tray.empty.title')}</p>
          <p className="m-0 mx-auto mt-1 max-w-[60ch] text-fg-muted">{t('tray.empty.hint')}</p>
        </Card>
      ) : (
        <WorkersTable workers={list} now={now} onOpen={(w) => goTo({ workerId: w.workerId })} />
      )}
      {queue.isError ? (
        <QueryError error={queue.error} onRetry={() => void queue.refetch()} />
      ) : queue.data ? (
        <QueueTable jobs={queue.data} workers={list} now={now} />
      ) : null}
      <RunsTable
        workers={list}
        now={now}
        filter={runFilter}
        onFilter={setRunFilter}
        onOpen={(run) => {
          remember(run);
          goTo({ run });
        }}
        headingRef={runsHeading}
      />
      <PluginsSection now={now} />
      <SettingsSection />
      <WorkerSheet workerId={place.workerId} worker={list.find((w) => w.workerId === place.workerId)} now={now} onClose={() => goTo({})} />
      {/* After the worker's sheet: a run opened from it lies on top. */}
      <RunSheet run={place.run} from={place.workerId} workers={list} now={now} />
    </div>
  );
}
