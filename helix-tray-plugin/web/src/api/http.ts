import type { z } from 'zod';
import { t } from '../i18n';

/*
 * The few HTTP helpers the Tray page needs, matching the Helix Console's (helix-console/src/api/http.ts):
 * same-origin session cookie, no tokens in storage, a signed-out redirect to the login page is a 401.
 */

/** The web application's root. The page is served from /pentaho/content/helix-tray/resources/web/. */
export const CONTEXT_ROOT: string = import.meta.env.VITE_CONTEXT_ROOT ?? '/pentaho';

/** This plugin's REST root (TrayResource). */
export const TRAY_API = `${CONTEXT_ROOT}/plugin/helix-tray/api`;

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly url: string,
    message: string,
    /** The server's machine-readable error code, when its body was {"error": code, "message": ...}. */
    readonly code?: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }

  get signedOut(): boolean {
    return this.status === 401;
  }

  /** No response at all, or a gateway error from the Pentaho Server itself (not a Tray error code). */
  get unreachable(): boolean {
    return !this.code && (this.status === 0 || this.status === 502 || this.status === 503 || this.status === 504);
  }
}

async function doFetch(url: string, init: RequestInit): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(url, { credentials: 'same-origin', cache: 'no-store', ...init });
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') throw cause;
    throw new ApiError(0, url, t('common.errors.serverUnreachable'));
  }
  // Without a session the server redirects to its login page and fetch follows it: treat that as 401.
  if (response.redirected && /\/Login\b/i.test(response.url)) {
    throw new ApiError(401, url, t('common.errors.notSignedIn'));
  }
  return response;
}

/**
 * The ApiError for a failed response whose body may be {"error": code, "message": text}: the server's message and
 * code when present, the status line otherwise.
 */
export async function errorFrom(response: Response, url: string): Promise<ApiError> {
  let code: string | undefined;
  let message: string | undefined;
  try {
    const body = (await response.json()) as { error?: unknown; message?: unknown };
    if (typeof body.error === 'string') code = body.error;
    if (typeof body.message === 'string' && body.message) message = body.message;
  } catch {
    // not JSON
  }
  return new ApiError(response.status, url, message ?? `${response.status} ${response.statusText}`.trim(), code);
}

/** GET JSON and validate it; a failure carries the server's error code and message (see errorFrom). */
export async function getApiJson<T>(url: string, schema: z.ZodType<T>, signal?: AbortSignal): Promise<T> {
  const response = await doFetch(url, { method: 'GET', headers: { Accept: 'application/json' }, signal });
  if (!response.ok) throw await errorFrom(response, url);
  return schema.parse(await response.json());
}

/** GET a resource as text. */
export async function getText(url: string, signal?: AbortSignal, accept = 'application/json'): Promise<string> {
  const response = await doFetch(url, { method: 'GET', headers: { Accept: accept }, signal });
  if (!response.ok) throw new ApiError(response.status, url, `${response.status} ${response.statusText}`.trim());
  return response.status === 204 ? '' : response.text();
}
