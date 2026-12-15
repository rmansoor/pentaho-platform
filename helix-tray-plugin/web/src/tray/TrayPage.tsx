import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { RefreshCw } from 'lucide-react';
import { Button, Card, IconButton } from '@helix/ui';
import { trayErrorCode, trayKeys, useTrayConfig, useTrayEnvironment, useTrayQueue, useTrayWorkers, type TrayEnvironment, type TrayWorker } from '../api/tray';
import { QueryError } from '../ui/QueryError';
import { WorkersTable } from './WorkersTable';
import { QueueTable } from './QueueTable';
import { RunsTable } from './RunsTable';
import { WorkerSheet } from './WorkerSheet';
import { ago } from './format';
import { t } from '../i18n';

const PROPERTIES_SNIPPET = `tray.enabled=true
tray.url=https://tray.internal:8443
tray.adminToken=<Tray's tray.admin-token>`;

const CARTE_SNIPPET = `<tray>
  <url>https://tray.internal:8443</url>
  <token>Encrypted ...</token>
</tray>`;

function Snippet({ text }: { text: string }) {
  return <pre className="m-0 overflow-x-auto rounded-control bg-bg px-3 py-2.5 font-mono text-[12.5px] text-fg">{text}</pre>;
}

/** Tray isn't configured, or its settings are incomplete: what to put where. */
function Setup({ problem }: { problem?: string }) {
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="m-0 text-[15px] font-bold">{problem ? t('tray.setup.incomplete') : t('tray.setup.title')}</h2>
      {problem && <p role="alert" className="m-0 text-danger-fg">{t('tray.setup.incompleteHint', { problem })}</p>}
      <p className="m-0 text-fg-soft">{t('tray.setup.intro')}</p>
      <Snippet text={PROPERTIES_SNIPPET} />
      <p className="m-0 text-fg-soft">{t('tray.setup.carte')}</p>
      <Snippet text={CARTE_SNIPPET} />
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

/** The environment at a glance: workers by state, slots in use, and the oldest heartbeat. */
function Summary({ env, onRefresh, fetching }: { env: TrayEnvironment; onRefresh: () => void; fetching: boolean }) {
  const figures: Array<[string, string]> = [
    [t('tray.summary.online'), String(env.workers.ONLINE ?? 0)],
    [t('tray.summary.stale'), String(env.workers.STALE ?? 0)],
    [t('tray.summary.offline'), String(env.workers.OFFLINE ?? 0)],
    [t('tray.summary.draining'), String(env.workers.DRAINING ?? 0)],
    ...(env.approvalRequired || (env.workers.PENDING ?? 0) > 0 ? [[t('tray.summary.pending'), String(env.workers.PENDING ?? 0)] as [string, string]] : []),
    [t('tray.summary.slots'), t('tray.summary.slotsOf', { used: env.slots.inUse, total: env.slots.total })],
    [t('tray.summary.queued'), String(env.queueDepth)],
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
      <dl className="m-0 grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4 lg:grid-cols-8">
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
  const config = useTrayConfig();
  const usable = config.data?.enabled === true && config.data.usable !== false;
  const environment = useTrayEnvironment(usable);
  const workers = useTrayWorkers(usable);
  const queue = useTrayQueue(usable);
  const queryClient = useQueryClient();
  const [open, setOpen] = useState<TrayWorker | null>(null);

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
        <Banner tone="danger" title={t('tray.banners.unreachable')} onRetry={refresh}>
          {t('tray.banners.unreachableHint', { url: config.data.url ?? '' })}
        </Banner>
      );
    }
    if (code === 'tray_auth_failed') {
      return (
        <Banner tone="danger" title={t('tray.banners.authFailed')} onRetry={refresh}>
          {t('tray.banners.authFailedHint')}
        </Banner>
      );
    }
    if (code === 'tray_disabled') return <Setup problem={failure.message} />;
    return <QueryError error={failure} onRetry={refresh} />;
  }
  const env = environment.data;
  const list = workers.data;
  if (!env || !list) return <p className="m-0 text-fg-muted">{t('tray.loading')}</p>;

  const now = Date.now();
  const stale = env.workers.STALE ?? 0;
  const noJobs = list.filter((w) => w.dispatchProblem).length;
  return (
    <div className="flex flex-col gap-4">
      <Summary env={env} onRefresh={refresh} fetching={workers.isFetching || environment.isFetching || queue.isFetching} />
      {stale > 0 && <Banner tone="warning">{t('tray.banners.stale', { count: stale })}</Banner>}
      {noJobs > 0 && <Banner tone="warning">{t('tray.banners.noJobs', { count: noJobs })}</Banner>}
      {list.length === 0 ? (
        <Card className="px-[18px] py-10 text-center">
          <p className="m-0 font-semibold">{t('tray.empty.title')}</p>
          <p className="m-0 mx-auto mt-1 max-w-[60ch] text-fg-muted">{t('tray.empty.hint')}</p>
        </Card>
      ) : (
        <WorkersTable workers={list} now={now} onOpen={setOpen} />
      )}
      {queue.isError ? (
        <QueryError error={queue.error} onRetry={() => void queue.refetch()} />
      ) : queue.data ? (
        <QueueTable jobs={queue.data} workers={list} now={now} />
      ) : null}
      <RunsTable workers={list} now={now} />
      <WorkerSheet worker={open} onClose={() => setOpen(null)} />
    </div>
  );
}
