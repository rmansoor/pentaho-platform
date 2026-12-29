/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazy, Suspense, useEffect, useState, type ComponentType } from 'react';
import { resetPluginModal } from '../compat/plugin-modal';
import { signInUrl } from '../api/http';
import { useSession } from '../api/repo-context';
import { setSessionRecovery } from '../api/session-recovery';
import type { RecoveryRequest } from './SessionExpiredDialog';

type DialogProps = { request: RecoveryRequest | null; userName: string | null; onSettled: () => void };

const load = () => import('./SessionExpiredDialog');

// CWBA-992: the sign-in-again dialog has its own file, out of the first download (about 1 KB gzip). If it can't be
// loaded when needed (say, the server was updated since this page opened), the full sign-in page takes over.
const SessionExpiredDialog = lazy<ComponentType<DialogProps>>(() =>
  load().then(
    (m) => ({ default: m.SessionExpiredDialog }),
    () => ({
      default: function SignInPage() {
        useEffect(() => window.location.assign(signInUrl()), []);
        return null;
      },
    }),
  ),
);

/**
 * Waits for the session to end while the console is open (CWBA-364), and then shows SessionExpiredDialog. Recovery
 * is on only once the console has a session: a 401 before that is the first sign-in.
 */
export function SessionRecovery() {
  const userName = useSession().data?.userName ?? null;
  const [request, setRequest] = useState<RecoveryRequest | null>(null);
  // Once loaded, the dialog stays mounted, so it closes with its animation.
  const [opened, setOpened] = useState(false);

  useEffect(() => {
    if (!userName) return;
    // Fetched now, while nothing waits for it, so it opens at once when needed.
    void load().catch(() => undefined);
    setSessionRecovery(
      (previous) =>
        new Promise<void>((resolve, reject) => {
          // CWBA-829: the session ended; a plugin dialog must not keep the console blocked.
          resetPluginModal();
          setRequest({ previous, resolve, reject });
          setOpened(true);
        }),
      userName,
    );
    return () => setSessionRecovery(null);
  }, [userName]);

  if (!opened) return null;
  return (
    <Suspense fallback={null}>
      <SessionExpiredDialog request={request} userName={userName} onSettled={() => setRequest(null)} />
    </Suspense>
  );
}
