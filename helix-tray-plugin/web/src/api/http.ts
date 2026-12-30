/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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

/*
 * CSRF, as in the Helix Console (helix-console/src/api/http.ts): with the Helix Security Web plugin installed, a POST
 * needs a token header. GET /api/csrf/token?url=<absolute target> answers with X-CSRF-HEADER and X-CSRF-TOKEN, or
 * with neither when CSRF protection is off. The token is per session: cached, and fetched again once if refused.
 */
let csrfCache: Promise<Record<string, string>> | null = null;

async function fetchCsrfHeaders(targetUrl: string): Promise<Record<string, string>> {
  const absolute = new URL(targetUrl, window.location.origin).href;
  const response = await doFetch(`${CONTEXT_ROOT}/api/csrf/token?url=${encodeURIComponent(absolute)}`, { method: 'GET' });
  const header = response.headers.get('X-CSRF-HEADER');
  const token = response.headers.get('X-CSRF-TOKEN');
  return response.ok && header && token ? { [header]: token } : {};
}

function csrfHeaders(targetUrl: string, refresh: boolean): Promise<Record<string, string>> {
  if (refresh || !csrfCache) {
    csrfCache = fetchCsrfHeaders(targetUrl).catch((e: unknown) => {
      csrfCache = null;
      throw e;
    });
  }
  return csrfCache;
}

/** Test seam: forget the cached CSRF token. */
export function resetCsrfCache() {
  csrfCache = null;
}

/** POST with no body and the CSRF header; validates the JSON answer. A 403 is retried once with a fresh token. */
export async function postApiJson<T>(url: string, schema: z.ZodType<T>): Promise<T> {
  const attempt = async (refresh: boolean) =>
    doFetch(url, { method: 'POST', headers: { Accept: 'application/json', ...(await csrfHeaders(url, refresh)) } });
  let response = await attempt(false);
  if (response.status === 403) {
    const retry = await attempt(true);
    if (retry.status !== 403) response = retry;
  }
  if (!response.ok) throw await errorFrom(response, url);
  return schema.parse(await response.json());
}

/** PUT, DELETE or POST with the CSRF handshake, like {@link postApiJson}, with an optional JSON body; validates the JSON answer. */
export async function sendApiJson<T>(method: 'PUT' | 'DELETE' | 'POST', url: string, schema: z.ZodType<T>, body?: unknown): Promise<T> {
  const attempt = async (refresh: boolean) =>
    doFetch(url, {
      method,
      headers: {
        Accept: 'application/json',
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(await csrfHeaders(url, refresh)),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  let response = await attempt(false);
  if (response.status === 403) {
    const retry = await attempt(true);
    if (retry.status !== 403) response = retry;
  }
  if (!response.ok) throw await errorFrom(response, url);
  return schema.parse(await response.json());
}

/** DELETE with the CSRF handshake, like {@link postApiJson}; for calls that answer 204 with no body. */
export async function deleteApi(url: string): Promise<void> {
  const attempt = async (refresh: boolean) =>
    doFetch(url, { method: 'DELETE', headers: { Accept: 'application/json', ...(await csrfHeaders(url, refresh)) } });
  let response = await attempt(false);
  if (response.status === 403) {
    const retry = await attempt(true);
    if (retry.status !== 403) response = retry;
  }
  if (!response.ok) throw await errorFrom(response, url);
}
