/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { CloudOff } from 'lucide-react';
import { Button } from '@helix/ui';
import { CONTEXT_ROOT } from '../api/http';
import { reportReachable, useServerStatus } from '../api/server-status';
import { t } from '../i18n';

/** How often to check whether the server is back. */
export const PROBE_MS = 10_000;

/**
 * Server unavailable (CWBA-42, SYS-S4): a banner while the server doesn't answer. It checks a public
 * file (/ping/alive.gif: no credentials, so nothing that could lock an account while the server starts)
 * and, once the server answers, clears and fetches what failed again.
 */
export function ServerBanner() {
  const unreachable = useServerStatus((s) => s.unreachable);
  const queryClient = useQueryClient();
  const [checking, setChecking] = useState(false);

  const check = async () => {
    setChecking(true);
    try {
      const response = await fetch(`${CONTEXT_ROOT}/ping/alive.gif?_=${Date.now()}`, { cache: 'no-store', credentials: 'omit' });
      if (response.ok) {
        reportReachable();
        void queryClient.invalidateQueries();
      }
    } catch {
      // Still down.
    } finally {
      setChecking(false);
    }
  };

  useEffect(() => {
    if (!unreachable) return;
    const id = setInterval(() => void check(), PROBE_MS);
    return () => clearInterval(id);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- one timer per outage
  }, [unreachable]);

  if (!unreachable) return null;
  return (
    <div role="alert" className="flex flex-wrap items-center gap-3 border-b border-divider bg-warning-bg px-4 py-2 text-warning-fg md:px-8">
      <CloudOff size={18} aria-hidden="true" className="shrink-0" />
      <span className="min-w-0 flex-1">
        <strong>{t('shell.states.unreachableTitle')}</strong> {t('shell.states.unreachable')}
      </span>
      <Button size="sm" aria-disabled={checking} onClick={() => !checking && void check()}>
        {checking ? t('shell.states.checking') : t('common.retry')}
      </Button>
    </div>
  );
}
