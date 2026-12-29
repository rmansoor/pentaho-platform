/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { TrayWorker } from '../api/tray';
import { offersRunLog } from '../api/tray';
import { t, type MessageKey } from '../i18n';

/** Why Tray can't ask this worker for logs, and what to do about it; null when it can. */
export function noLogsReason(worker: TrayWorker | undefined): MessageKey | null {
  if (!worker) return 'tray.noLogs.gone';
  if (offersRunLog(worker)) return null;
  if (worker.legacy) return 'tray.noLogs.legacy';
  if (worker.capabilities === undefined) return 'tray.noLogs.oldTray';
  if (!worker.capabilities.includes('run-log')) return 'tray.noLogs.oldPlugin';
  return worker.state === 'PENDING' ? 'tray.noLogs.pending' : 'tray.noLogs.deregistered';
}

/** What a worker that can't deliver logs is missing (CWDI-246). */
export function NoLogsNotice({ reason }: { reason: MessageKey }) {
  return (
    <div role="note" aria-label={t('tray.noLogs.title')} className="rounded-control bg-warning-bg px-4 py-3 text-[13px] text-warning-fg">
      <p className="m-0 font-bold">{t('tray.noLogs.title')}</p>
      <p className="m-0 mt-1">{t(reason)}</p>
    </div>
  );
}
