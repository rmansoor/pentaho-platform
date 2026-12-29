/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { KeptLog } from '../api/tray';
import { t } from '../i18n';
import { formatDateTime } from '../ui/format';
import { REASONS } from './RunLog';

/** What Tray keeps of an ended run's log, and if nothing, why and what to do about it (CWDI-250). */
export function KeptNote({ kept }: { kept: KeptLog }) {
  const { state, reason, retentionDays: days } = kept;
  const why = reason && REASONS[reason] ? t(REASONS[reason]!) : '';
  if (state === 'off') {
    return (
      <div role="note" aria-label={t('tray.kept.title')} className="rounded-control bg-warning-bg px-4 py-3 text-[13px] text-warning-fg">
        <p className="m-0 font-bold">{t(reason === 'bad_key' ? 'tray.kept.badKey' : 'tray.kept.noKey')}</p>
        <p className="m-0 mt-1 max-w-[80ch]">{t(reason === 'bad_key' ? 'tray.kept.badKeyHint' : 'tray.kept.noKeyHint', { days })}</p>
      </div>
    );
  }
  const text =
    state === 'kept'
      ? [kept.expiresAt && t('tray.kept.until', { time: formatDateTime(new Date(kept.expiresAt)) }), kept.shortened && t('tray.kept.shortened')].filter(Boolean).join(' ')
      : state === 'wanted'
        ? t(reason ? 'tray.kept.again' : 'tray.kept.wanted', { why })
        : t(`tray.kept.${state}`, { days, why, key: (reason ?? '').replace(/^key /, '') });
  return <p className="m-0 max-w-[80ch] text-[12.5px] text-fg-muted">{text.trim()}</p>;
}
