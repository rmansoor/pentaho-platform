import { RefreshCw } from 'lucide-react';
import { Card, IconButton, cn } from '@helix/ui';
import { useInstalledPlugins } from '../../api/admin';
import { ApiError } from '../../api/http';
import type { InstalledPlugin, PluginStatus } from '../../api/plugin-manager';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const STATUS_TONE: Record<PluginStatus, string> = {
  running: 'bg-success-bg text-success-fg',
  failed: 'bg-danger-bg text-danger-fg',
  disabled: 'bg-divider text-fg-soft',
  'restart-needed': 'bg-accent-soft text-accent',
};

/**
 * Administration > Plugins (CWBA-556): what is installed, read-only. Installing, updating and removing come with the
 * Plugin Manager's later stories; this tab only lists what GET /api/plugin-manager/v1/installed says.
 */
export function PluginsTab() {
  const plugins = useInstalledPlugins();

  if (plugins.isPending) return <p className="m-0 text-fg-muted">{t('admin.plugins.loading')}</p>;
  if (plugins.isError) {
    if (plugins.error instanceof ApiError && plugins.error.status === 403) {
      return <p role="alert" className="m-0 text-fg-muted">{t('admin.plugins.forbidden')}</p>;
    }
    return <QueryError error={plugins.error} onRetry={() => void plugins.refetch()} />;
  }

  const { restartNeeded, plugins: list } = plugins.data;
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center gap-2">
        <p className="m-0 text-fg-muted">{t('admin.plugins.intro')}</p>
        <div className="flex-1" />
        <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={() => void plugins.refetch()}>
          <RefreshCw size={16} aria-hidden="true" className={plugins.isFetching ? 'animate-spin motion-reduce:animate-none' : undefined} />
        </IconButton>
      </div>
      {restartNeeded && (
        <p role="status" className="m-0 rounded-control bg-accent-soft px-3.5 py-2.5 font-semibold text-accent">
          {t('admin.plugins.restartNeeded')}
        </p>
      )}
      <Card className="overflow-hidden">
        {list.length === 0 ? (
          <p className="m-0 px-[18px] py-10 text-center font-semibold">{t('admin.plugins.none')}</p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[640px] border-collapse text-left">
              <caption className="sr-only">{t('admin.plugins.caption')}</caption>
              <thead>
                <tr className="text-[12.5px] font-semibold text-fg-muted">
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('admin.plugins.columns.name')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.plugins.columns.version')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.plugins.columns.from')}</th>
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('admin.plugins.columns.status')}</th>
                </tr>
              </thead>
              <tbody>
                {list.map((p) => (
                  <PluginRow key={p.id} plugin={p} />
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  );
}

function PluginRow({ plugin: p }: { plugin: InstalledPlugin }) {
  return (
    <tr className="border-t border-divider align-top">
      <th scope="row" className="px-[18px] py-2.5 font-normal">
        <span className="font-semibold">{p.name}</span>
        {p.name !== p.id && <span className="ml-2 text-[12.5px] text-fg-muted">{p.id}</span>}
        {p.vendor && <span className="block text-[12.5px] text-fg-muted">{p.vendor}</span>}
      </th>
      <td className="px-3 py-2.5 tabular-nums">{p.version ?? t('admin.plugins.noVersion')}</td>
      <td className="px-3 py-2.5">
        {p.builtIn ? t('admin.plugins.builtIn') : t('admin.plugins.installed')}
        {p.installedBy && p.installedAt && (
          <span className="block text-[12.5px] text-fg-muted">
            {t('admin.plugins.installedBy', { user: p.installedBy, date: p.installedAt.slice(0, 10) })}
          </span>
        )}
        {p.sha256 && (
          <span className="block font-mono text-[11.5px] text-fg-muted" title={p.sha256}>
            {t('admin.plugins.checksum', { sum: p.sha256.slice(0, 12) })}
          </span>
        )}
      </td>
      <td className="px-[18px] py-2.5">
        <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATUS_TONE[p.status])}>
          {t(`admin.plugins.status.${p.status}`)}
        </span>
        {p.reason && <span className="mt-1 block max-w-[48ch] text-[12.5px] text-danger-fg">{p.reason}</span>}
      </td>
    </tr>
  );
}
