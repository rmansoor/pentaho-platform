/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { TrayWorker } from '../api/tray';
import { t, type MessageKey } from '../i18n';

/**
 * Tray's reason comes as an English sentence that names the setting behind it. The setting names are part of Tray's
 * contract, so they pick the translated explanation; any other reason is shown as Tray wrote it.
 */
const BY_SETTING: Array<[string, MessageKey]> = [
  ['tray.carte.allow-http', 'tray.noJobs.http'],
  ['tray.workers.allowed-cidrs', 'tray.noJobs.ranges'],
  ['tray.carte.username', 'tray.noJobs.account'],
];

/** Why this worker gets no jobs, in the user's language, or null when it can get them. */
export function noJobsReason(worker: TrayWorker): string | null {
  const problem = worker.dispatchProblem;
  if (!problem) return null;
  const known = BY_SETTING.find(([setting]) => problem.includes(setting));
  return known ? t(known[1]) : problem;
}

/** The worker sheet's notice: why Tray sends this worker no jobs, and what to do about it (CWDI-236). */
export function NoJobsNotice({ worker }: { worker: TrayWorker }) {
  const reason = noJobsReason(worker);
  if (!reason) return null;
  const known = BY_SETTING.some(([setting]) => worker.dispatchProblem!.includes(setting));
  return (
    <section aria-labelledby="tray-sheet-no-jobs" className="rounded-control bg-danger-bg px-4 py-3 text-danger-fg">
      <h3 id="tray-sheet-no-jobs" className="m-0 text-[14px] font-bold">{t('tray.noJobs.title')}</h3>
      <p className="m-0 mt-1">{reason}</p>
      {known && <p className="m-0 mt-2">{t('tray.noJobs.fix')}</p>}
    </section>
  );
}
