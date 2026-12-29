/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, Info } from 'lucide-react';
import { cn } from '@helix/ui';
import { schedulerKeys, useSchedulerSource } from '../../api/scheduler-context';
import { formatDateTime } from '../files/format';
import { clusterWarnings } from './cluster-warnings';
import { t } from '../../i18n';

/**
 * CWBA-608: the scheduler cluster's warnings: this server's clock, a server that stopped
 * picking up runs, servers on another version, a pause for all servers. Nothing without a cluster (or on a server
 * without the API).
 */
export function useClusterHealth() {
  const source = useSchedulerSource();
  return useQuery({
    queryKey: [...schedulerKeys.all, 'cluster-health'],
    queryFn: ({ signal }) => source.clusterHealth(signal),
    retry: false,
    refetchInterval: 60_000,
  });
}

/** Whether a cluster warning is serious enough to mark its page in the side list (CWBA-786). */
export function useClusterDanger(): boolean {
  return clusterWarnings(useClusterHealth().data).some((w) => w.tone === 'danger');
}

/** Shown on the pages they concern, Pipeline runs and Maintenance (CWBA-786), not above every page. */
export function ClusterWarnings() {
  const health = useClusterHealth();
  const warnings = clusterWarnings(health.data);
  if (!warnings.length) return null;
  const checked = formatDateTime(health.data?.checkedAt ?? null);
  return (
    <section aria-label={t('admin.cluster.title')} className="flex flex-col gap-2">
      {warnings.map((w) => (
        <p
          key={w.id}
          role={w.tone === 'danger' ? 'alert' : 'status'}
          className={cn(
            'm-0 flex items-start gap-2 rounded-control px-3 py-2 text-[13.5px]',
            w.tone === 'danger' ? 'bg-danger-bg text-danger-fg' : w.tone === 'info' ? 'bg-accent-soft text-fg' : 'bg-warning-bg text-warning-fg',
          )}
        >
          {w.tone === 'info' ? <Info size={16} aria-hidden="true" className="mt-0.5 shrink-0" /> : <AlertTriangle size={16} aria-hidden="true" className="mt-0.5 shrink-0" />}
          <span>
            <strong>{t('admin.cluster.title')}:</strong> {w.text}
          </span>
        </p>
      ))}
      {checked && <span className="text-[12px] text-fg-muted">{t('admin.cluster.checked', { when: checked })}</span>}
    </section>
  );
}
