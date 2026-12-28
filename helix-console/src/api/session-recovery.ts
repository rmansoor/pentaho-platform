/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * Signing in again in place when the session ends (CWBA-364, SYS-S1). The GWT console opened its
 * sign-in dialog over the page; so does this one. A call that finds the session gone waits while the
 * person signs in, then runs again, so nothing open on the page (tabs, a half-filled form, an
 * unsaved edit) is lost.
 *
 * The shell registers what to do (open the dialog) once it has a session: before that, at startup,
 * a 401 means the console was never signed in and the server's own sign-in page handles it.
 */

/** Opens the dialog; resolves once signed in again, rejects when the person gives up. */
export type SignInAgain = (user: string | null) => Promise<void>;

let handler: SignInAgain | null = null;
let user: string | null = null;
let pending: Promise<void> | null = null;
/** "Not now" in the dialog: don't ask again until the next reload. */
let declined = false;

const CONTEXT_ROOT_FALLBACK = '/pentaho';

/** The shell's dialog, and the user signed in now; null turns recovery off. */
export function setSessionRecovery(next: SignInAgain | null, currentUser: string | null = null) {
  handler = next;
  user = currentUser;
  if (next) declined = false;
}

export function declineSessionRecovery() {
  declined = true;
}

/** Calls that are about signing in themselves: a 401 from these is the answer, not an ended session. */
const EXEMPT = /\/(j_spring_security_check|Logout|Login)\b|\/api\/(session\/userName|auth\/methods)\b/;

let contextRoot = CONTEXT_ROOT_FALLBACK;
export function setRecoveryContextRoot(root: string) {
  contextRoot = root;
}

/**
 * Who is signed in, asked without going through recovery: null when no one. Some endpoints answer
 * 401 for "not allowed" (the cache refreshes, for anyone but an administrator), so a 401 alone
 * doesn't mean the session ended.
 */
export async function signedInUser(): Promise<string | null> {
  try {
    const response = await fetch(`${contextRoot}/api/session/userName`, { credentials: 'same-origin', cache: 'no-store', headers: { Accept: 'text/plain' } });
    if (!response.ok || (response.redirected && /\/Login\b/i.test(response.url))) return null;
    return (await response.text()).trim() || null;
  } catch {
    return null;
  }
}

/**
 * A call to `url` came back signed out. True when the person has signed in again and the call should
 * be repeated; false to let it fail as before. Every call that fails while the dialog is open waits
 * for the same sign-in.
 */
export async function recoverSession(url: string): Promise<boolean> {
  if (!handler || declined || EXEMPT.test(url)) return false;
  if (!pending) {
    const signIn = handler;
    pending = (async () => {
      if (await signedInUser()) throw new StillSignedIn();
      await signIn(user);
    })().finally(() => {
      pending = null;
    });
  }
  try {
    await pending;
    return true;
  } catch {
    return false;
  }
}

class StillSignedIn extends Error {}

/** Starts the console over (someone else signed in). Replaceable in tests. */
export const page = { reload: () => window.location.reload() };

/** For tests. */
export function resetSessionRecovery() {
  handler = null;
  user = null;
  pending = null;
  declined = false;
}
