/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ClusterHealth, HoldReason } from '../../api/scheduler';
import { formatDateTime } from '../files/format';
import { currentLocale, t } from '../../i18n';

/** "450 ms", "2.5 s", "3 min": how far a clock is off, either way. */
export function formatOffset(ms: number): string {
  const abs = Math.abs(ms);
  const n = (value: number, digits: number) => value.toLocaleString(currentLocale(), { maximumFractionDigits: digits });
  if (abs < 1000) return `${n(abs, 0)} ms`;
  if (abs < 60_000) return `${n(abs / 1000, 1)} s`;
  return `${n(abs / 60_000, 1)} min`;
}

const REASON_KEY = { CLOCK: 'clock', VERSION: 'version', PAUSED_FOR_ALL: 'pausedForAll' } as const satisfies Record<HoldReason, string>;

export interface ClusterWarning {
  id: 'clock' | 'notPicking' | 'version' | 'paused' | 'runsNoSchedules';
  tone: 'info' | 'warning' | 'danger';
  text: string;
}

/** CWBA-608: what the Admin page warns about. Nothing for a server that isn't in a scheduler cluster. */
export function clusterWarnings(health: ClusterHealth | null | undefined): ClusterWarning[] {
  if (!health?.clustered) return [];
  const out: ClusterWarning[] = [];
  const me = health.thisServer;
  if (health.pausedForAll) {
    const since = formatDateTime(health.pausedSince) ?? t('admin.cluster.unknownTime');
    out.push({
      id: 'paused',
      tone: 'warning',
      text: health.pausedBy ? t('admin.cluster.pausedForAllBy', { by: health.pausedBy, since }) : t('admin.cluster.pausedForAll', { since }),
    });
  }
  if (me && (me.clockState === 'WARN' || me.clockState === 'STOPPED') && me.clockOffsetMs !== null) {
    const values = { server: me.name, direction: me.clockOffsetMs > 0 ? 'ahead' : 'behind', offset: formatOffset(me.clockOffsetMs), stop: me.clockStopMs === null ? '—' : formatOffset(me.clockStopMs) };
    out.push(
      me.clockState === 'STOPPED'
        ? { id: 'clock', tone: 'danger', text: t('admin.cluster.clockStopped', values) }
        : { id: 'clock', tone: 'warning', text: t('admin.cluster.clockWarn', values) },
    );
  }
  // CWBA-603: a server set not to run schedules is configured that way, not stopped: say so plainly
  if (me && !me.runsSchedules) {
    out.push({ id: 'runsNoSchedules', tone: 'info', text: t('admin.cluster.runsNoSchedules', { server: me.name }) });
  }
  // says that this server stopped, with every reason (the lines above give the details)
  if (me && me.runsSchedules && !me.pickingUpRuns) {
    const reasons = me.holdReasons.map((r) => t(`admin.cluster.reason.${REASON_KEY[r]}`)).join(', ');
    out.push({
      id: 'notPicking',
      tone: 'danger',
      text: reasons ? t('admin.cluster.notPicking', { server: me.name, reasons }) : t('admin.cluster.notPickingNoReason', { server: me.name }),
    });
  }
  const others = health.servers.filter((s) => !s.sameVersion);
  if (others.length) {
    out.push({
      id: 'version',
      tone: 'warning',
      text: t('admin.cluster.otherVersion', {
        count: others.length,
        names: others.map((s) => (s.version ? `${s.name} (${s.version})` : s.name)).join(', '),
        version: me?.version ?? '—',
      }),
    });
  }
  return out;
}
