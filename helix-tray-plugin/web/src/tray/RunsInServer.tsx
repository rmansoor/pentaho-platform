/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { Button, Card } from '@helix/ui';
import { useRunsInServer, useSetRunsInServer, type RunsInServer as Choice } from '../api/tray';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';

/** Who set the switch, in a few words. */
function setBy(now: Choice): string | null {
  if (now.source === 'ADMINISTRATOR') {
    return now.changedBy && now.changedAt
      ? t('tray.runsInServer.byAdministrator', { by: now.changedBy, at: new Date(now.changedAt) })
      : t('tray.runsInServer.byAdministratorUnknown');
  }
  if (now.source === 'CONFIGURATION') return t('tray.runsInServer.byConfiguration');
  if (now.source === 'OLDER_SETTING') return t('tray.runsInServer.byOlderSetting');
  return null;
}

/**
 * CWDI-327: may pipelines still run inside this server, or only on workers? One switch for schedules, "Run", action
 * sequences, Spoon and the designer. An upgraded server that hasn't chosen yet shows the platform's notice.
 */
export function RunsInServer() {
  const now = useRunsInServer();
  const save = useSetRunsInServer();
  const [picked, setPicked] = useState<boolean | null>(null);

  if (now.isPending) return null;
  if (now.isError) {
    // Not an administrator: the platform answers 403, and the card says why instead of an error.
    if ((now.error as { status?: number }).status === 403) {
      return (
        <Card className="p-5">
          <h2 className="m-0 text-[15px] font-bold">{t('tray.runsInServer.title')}</h2>
          <p className="mb-0 mt-2 text-fg-muted">{t('tray.runsInServer.noRights')}</p>
        </Card>
      );
    }
    return <QueryError error={now.error} onRetry={() => void now.refetch()} />;
  }
  const current = now.data;
  const allowed = picked ?? current.allowed;
  const changed = picked !== null && picked !== current.allowed;
  const by = setBy(current);
  return (
    <Card className="p-5">
      <div className="mb-2 flex items-center gap-2">
        <h2 className="m-0 text-[15px] font-bold">{t('tray.runsInServer.title')}</h2>
        {!current.decided && <span className="rounded-full bg-warning-bg px-2 py-0.5 text-[12px] text-warning-fg">{t('tray.runsInServer.notDecided')}</span>}
      </div>
      {!current.decided && current.notice && (
        <div role="status" className="mb-3 rounded-card bg-warning-bg px-4 py-3 text-warning-fg">
          {current.notice}
        </div>
      )}
      <p className="m-0 max-w-[80ch] text-fg-muted">{t('tray.runsInServer.hint')}</p>
      <fieldset className="m-0 mt-3 flex flex-col gap-2 border-0 p-0">
        <legend className="sr-only">{t('tray.runsInServer.title')}</legend>
        {[true, false].map((value) => (
          <label key={String(value)} className="flex cursor-pointer items-start gap-2">
            <input type="radio" name="runs-in-server" className="mt-1" checked={allowed === value} onChange={() => setPicked(value)} />
            <span>
              <span className="font-semibold">{value ? t('tray.runsInServer.allowed') : t('tray.runsInServer.workersOnly')}</span>
              <span className="block text-fg-muted">{value ? t('tray.runsInServer.allowedHint') : t('tray.runsInServer.workersOnlyHint')}</span>
            </span>
          </label>
        ))}
      </fieldset>
      <div className="mt-3 flex items-center gap-3">
        <Button
          size="sm"
          disabled={(!changed && current.decided) || save.isPending}
          onClick={() => save.mutate(allowed, { onSuccess: () => setPicked(null) })}
        >
          {save.isPending ? t('tray.runsInServer.saving') : t('tray.runsInServer.save')}
        </Button>
        {save.isSuccess && !changed && <span role="status">{t('tray.runsInServer.saved')}</span>}
        {by && !save.isSuccess && <span className="text-fg-muted">{by}</span>}
      </div>
      {save.isError && <QueryError error={save.error} onRetry={() => save.mutate(allowed)} />}
    </Card>
  );
}
