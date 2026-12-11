import { RefreshCw } from 'lucide-react';
import { Button, Card } from '@helix/ui';
import { useCacheRefresh } from './cache-refresh';
import { t } from '../../i18n';

/** Administration › Settings: clear the server's caches, as the classic console's Tools › Refresh did (CWBA-362). */
export function RefreshCachesCard() {
  const { caches, pending, refresh, refreshAll } = useCacheRefresh();
  const busy = pending.has('all');
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div className="flex flex-wrap items-start gap-3">
        <div className="min-w-0 flex-1">
          <h2 className="m-0 text-[17px] font-extrabold">{t('admin.refresh.title')}</h2>
          <p className="m-0 mt-1 text-fg-muted">{t('admin.refresh.intro')}</p>
        </div>
        <Button size="sm" icon={<RefreshCw size={15} aria-hidden="true" />} aria-disabled={busy} onClick={() => !busy && void refreshAll()}>
          {busy ? t('admin.refresh.refreshingAll') : t('admin.refresh.all')}
        </Button>
      </div>
      <ul className="m-0 flex list-none flex-col divide-y divide-divider p-0">
        {caches.map((cache) => {
          const running = pending.has(cache.id);
          return (
            <li key={cache.id} className="flex items-center gap-3 py-2.5">
              <div className="min-w-0 flex-1">
                <div className="font-semibold">{cache.label}</div>
                {cache.hint && <div className="text-[13px] text-fg-muted">{cache.hint}</div>}
              </div>
              <Button
                size="sm"
                variant="ghost"
                aria-label={t('admin.refresh.one', { name: cache.label })}
                aria-disabled={running}
                onClick={() => !running && void refresh(cache)}
              >
                {running ? t('admin.refresh.refreshing') : t('admin.refresh.button')}
              </Button>
            </li>
          );
        })}
      </ul>
    </Card>
  );
}
