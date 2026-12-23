import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { resetPluginModal } from '../compat/plugin-modal';
import { LogIn } from 'lucide-react';
import { Button, Dialog } from '@helix/ui';
import { CONTEXT_ROOT, signInUrl } from '../api/http';
import { useSession } from '../api/repo-context';
import { declineSessionRecovery, page, setSessionRecovery, signedInUser } from '../api/session-recovery';
import { t } from '../i18n';

/** A sign-in method from GET /api/auth/methods: the password form, or a single sign-on provider. */
interface Method {
  id: string;
  type: string;
  displayName?: string;
  /** Where its sign-in starts, relative to the web application (e.g. "sso/oidc/keycloak"). */
  url: string;
}

async function loadMethods(): Promise<Method[]> {
  try {
    const response = await fetch(`${CONTEXT_ROOT}/api/auth/methods`, { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'application/json' } });
    const list = response.ok ? ((await response.json()) as Method[]) : [];
    return Array.isArray(list) ? list.filter((m) => m && typeof m.id === 'string' && typeof m.url === 'string') : [];
  } catch {
    return [];
  }
}

/** The password form's sign-in, as the sign-in page posts it. False for a wrong name or password. */
async function signInWithPassword(user: string, password: string): Promise<boolean> {
  const response = await fetch(`${CONTEXT_ROOT}/j_spring_security_check`, {
    method: 'POST',
    credentials: 'same-origin',
    cache: 'no-store',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ j_username: user, j_password: password }),
  });
  return !/[?&]login_error\b/.test(response.url);
}

const isSso = (m: Method) => m.type !== 'form' && m.id !== 'form';

/**
 * Shown when the session ends while the console is open (CWBA-364): sign in again here, with a
 * password or through single sign-on in a small window, and carry on where you were. Calls that
 * failed meanwhile wait and run again. Signing in as someone else reloads the console, so nothing
 * of the previous person's stays on screen.
 */
export function SessionExpiredDialog() {
  const session = useSession();
  const userName = session.data?.userName ?? null;
  const [open, setOpen] = useState(false);
  const [methods, setMethods] = useState<Method[]>([]);
  const [user, setUser] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const waiting = useRef<{ resolve: () => void; reject: (e: Error) => void } | null>(null);
  const popupTimer = useRef<ReturnType<typeof setInterval>>(undefined);
  const passwordRef = useRef<HTMLInputElement>(null);
  const userId = useId();
  const passwordId = useId();

  // Recovery is on only once the console has a session: a 401 before that is the first sign-in.
  useEffect(() => {
    if (!userName) return;
    setSessionRecovery(
      (previous) =>
        new Promise<void>((resolve, reject) => {
          waiting.current = { resolve, reject };
          // CWBA-829: the session ended; a plugin dialog must not keep the console blocked.
          resetPluginModal();
          setUser(previous ?? '');
          setPassword('');
          setError(null);
          setOpen(true);
          void loadMethods().then(setMethods);
        }),
      userName,
    );
    return () => setSessionRecovery(null);
  }, [userName]);

  useEffect(() => () => clearInterval(popupTimer.current), []);

  // The user name is filled in: start in the password box (the dialog focuses its first field).
  useEffect(() => {
    if (!open) return;
    const id = setTimeout(() => (user ? passwordRef.current : null)?.focus(), 0);
    return () => clearTimeout(id);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only when it opens
  }, [open]);

  /** Signed in again: carry on, or start over for someone else. */
  const signedIn = async () => {
    const now = await signedInUser();
    if (!now) {
      setError(t('shell.session.notSignedIn'));
      return;
    }
    if (userName && now.toLowerCase() !== userName.toLowerCase()) {
      page.reload();
      return;
    }
    setOpen(false);
    waiting.current?.resolve();
    waiting.current = null;
  };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy || !user.trim() || !password) return;
    setBusy(true);
    setError(null);
    try {
      if (await signInWithPassword(user.trim(), password)) await signedIn();
      else setError(t('shell.session.wrongPassword'));
    } catch {
      setError(t('common.errors.serverUnreachable'));
    } finally {
      setBusy(false);
      setPassword('');
    }
  };

  /** Single sign-on in a small window, which comes back to the console when done; we close it then. */
  const signInWith = (method: Method) => {
    const popup = window.open(`${CONTEXT_ROOT}/${method.url.replace(/^\/+/, '')}`, 'helix-sign-in', 'popup,width=520,height=680');
    if (!popup) {
      // Popups blocked: the full sign-in page, which brings the person back to this page.
      window.location.assign(signInUrl());
      return;
    }
    setBusy(true);
    setError(null);
    clearInterval(popupTimer.current);
    popupTimer.current = setInterval(() => {
      if (popup.closed) {
        clearInterval(popupTimer.current);
        setBusy(false);
        return;
      }
      let path: string, search: string;
      try {
        // While at the identity provider the window is another origin and can't be read.
        if (popup.location.origin !== window.location.origin) return;
        ({ pathname: path, search } = popup.location);
      } catch {
        return;
      }
      const back = path.startsWith(`${CONTEXT_ROOT}/console`) || path === `${CONTEXT_ROOT}/Home`;
      const refused = /\/Login\b/.test(path) && /[?&](sso_error|login_error)\b/.test(search);
      if (!back && !refused) return;
      clearInterval(popupTimer.current);
      popup.close();
      setBusy(false);
      if (refused) setError(t(/[?&]sso_error=company_account\b/.test(search) ? 'shell.session.ssoCompanyAccount' : 'shell.session.ssoRefused'));
      else void signedIn();
    }, 400);
  };

  const notNow = () => {
    clearInterval(popupTimer.current);
    declineSessionRecovery();
    setOpen(false);
    setBusy(false);
    waiting.current?.reject(new Error('declined'));
    waiting.current = null;
  };

  const sso = methods.filter(isSso);
  return (
    <Dialog
      open={open}
      onClose={() => !busy && notNow()}
      dismissible={!busy}
      title={t('shell.session.title')}
      description={t('shell.session.description')}
      actions={
        <>
          <Button size="sm" variant="ghost" onClick={notNow}>
            {t('shell.session.notNow')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form="helix-session-sign-in" aria-disabled={busy || !user.trim() || !password} icon={<LogIn size={15} aria-hidden="true" />}>
            {busy ? t('shell.session.signingIn') : t('shell.session.signIn')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        {sso.length > 0 && (
          <div className="flex flex-col gap-2">
            {sso.map((m) => (
              <Button key={m.id} variant="primary" aria-disabled={busy} onClick={() => !busy && signInWith(m)}>
                {t('shell.session.signInWith', { name: m.displayName || m.id })}
              </Button>
            ))}
            <p className="m-0 text-center text-[13px] text-fg-muted">{t('shell.session.orPassword')}</p>
          </div>
        )}
        <form id="helix-session-sign-in" className="flex flex-col gap-3" onSubmit={(e) => void submit(e)}>
          <label htmlFor={userId} className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('shell.session.userName')}</span>
            <input id={userId} value={user} autoComplete="username" onChange={(e) => setUser(e.target.value)} className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg" />
          </label>
          <label htmlFor={passwordId} className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('shell.session.password')}</span>
            <input
              id={passwordId}
              type="password"
              value={password}
              ref={passwordRef}
              autoComplete="current-password"
              onChange={(e) => setPassword(e.target.value)}
              className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
            />
          </label>
          {error && (
            <p role="alert" className="m-0 text-[13px] text-danger">
              {error}
            </p>
          )}
          <a
            href={signInUrl()}
            // The page may have moved on since the dialog opened: come back to where the person is now.
            onClick={(e) => {
              e.currentTarget.href = signInUrl();
            }}
            className="text-[13px] text-fg-muted underline hover:text-accent"
          >
            {t('shell.session.fullPage')}
          </a>
        </form>
      </div>
    </Dialog>
  );
}
