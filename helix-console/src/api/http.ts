/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { t } from '../i18n';
import { recoverSession, setRecoveryContextRoot } from './session-recovery';
import { reportReachable, reportUnreachable } from './server-status';

/** Platform REST root. The console is served from /pentaho/console/, the API from /pentaho/api. */
export const API_ROOT: string = import.meta.env.VITE_API_ROOT ?? '/pentaho/api';

/** Signs the session out and returns to the server's login page. */
export const LOGOUT_URL = API_ROOT.replace(/\/api$/, '/Logout');

/** Plugin REST endpoints live under /pentaho/plugin/<id>/api, relative to the same root. */
export const PLUGIN_ROOT = API_ROOT.replace(/\/api$/, '/plugin');

/** Server login page; `?then=` is not supported by the platform, so the console link returns the user manually. */
export const LOGIN_URL = API_ROOT.replace(/\/api$/, '/Login');

/**
 * Where "Sign in" goes: this page itself, as a full-page load. Signed out, the server keeps the page
 * and sends the browser to its sign-in page (or straight to the identity provider when single sign-on
 * redirects automatically), then back here. A fetch cannot do that: following a redirect to the
 * identity provider fails as a cross-origin error.
 */
export function signInUrl(): string {
  return typeof window === 'undefined' ? LOGIN_URL : window.location.href;
}

/**
 * Set by the server's CSRF check on its own 403 (CWBA-396). Only that refusal is sent again with a new
 * token; a 403 of the application itself (no permission) is final, and is sent once.
 */
const CSRF_REJECTED = 'X-CSRF-REJECTED';

/** The engine a 404 says is missing (CWBA-1032, the server's EngineNotInstalledFilter). */
export interface MissingEngine {
  engine: 'reporting' | 'pipelines' | 'analysis';
  part: 'runtime' | 'designer';
}

export class ApiError extends Error {
  /** Set when the server answered that an engine plugin isn't installed: the message then says which. */
  engine?: MissingEngine;
  /** Set when the server answered that a plugin permission is missing (CWBA-1131): its label, in the user's language. */
  permission?: { id: string; label: string; plugin?: string };

  constructor(
    readonly status: number,
    readonly url: string,
    message: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }

  get signedOut(): boolean {
    return this.status === 401;
  }

  /** No response at all (server down, proxy target missing) or a gateway error. */
  get unreachable(): boolean {
    return this.status === 0 || this.status === 502 || this.status === 503 || this.status === 504;
  }
}

/** The server's answer for a call made without a session: a 401, or its sign-in page after a redirect. */
function signedOutResponse(response: Response): boolean {
  return response.status === 401 || (response.redirected && /\/Login\b/i.test(response.url));
}

async function doFetch(url: string, init: RequestInit, retried = false): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(url, { credentials: 'same-origin', cache: 'no-store', ...init });
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') throw cause;
    reportUnreachable();
    throw new ApiError(0, url, t('common.errors.serverUnreachable'));
  }
  // The server-unavailable banner follows every answer (SYS-S4).
  if (response.status === 502 || response.status === 503 || response.status === 504) reportUnreachable();
  else reportReachable();
  // The session ended while the console was open: sign in again in place, then repeat the call.
  if (!retried && signedOutResponse(response) && (await recoverSession(url))) return doFetch(url, init, true);
  // Without a session the server redirects to its login page and fetch follows the redirect,
  // so a signed-out call "succeeds" with HTML. Treat that as 401.
  if (response.redirected && /\/Login\b/i.test(response.url)) {
    throw new ApiError(401, url, t('common.errors.notSignedIn'));
  }
  if (response.status === 403) {
    const needed = await permissionRequired(response);
    if (needed) {
      const error = new ApiError(403, url, t('common.errors.permissionRequired', { permission: needed.label }));
      error.permission = needed;
      throw error;
    }
  }
  if (response.status === 404) {
    const missing = await missingEngine(response);
    if (missing) {
      const error = new ApiError(404, url, missingEngineMessage(missing));
      error.engine = missing;
      throw error;
    }
  }
  return response;
}

const ENGINES = ['reporting', 'pipelines', 'analysis'] as const;

/** The engine named by the server's 404 "engine-not-installed" answer (CWBA-1032); null for any other 404. */
async function missingEngine(response: Response): Promise<MissingEngine | null> {
  if (!/application\/json/i.test(response.headers.get('Content-Type') ?? '')) return null;
  try {
    const body = (await response.clone().json()) as { code?: unknown; engine?: unknown; part?: unknown };
    if (body?.code !== 'engine-not-installed' || !ENGINES.includes(body.engine as MissingEngine['engine'])) return null;
    return { engine: body.engine as MissingEngine['engine'], part: body.part === 'designer' ? 'designer' : 'runtime' };
  } catch {
    return null;
  }
}

/** The permission named by the server's 403 "permission-required" answer (CWBA-1130/1131); null for any other 403. */
async function permissionRequired(response: Response): Promise<{ id: string; label: string; plugin?: string } | null> {
  if (!/application\/json/i.test(response.headers.get('Content-Type') ?? '')) return null;
  try {
    const body = (await response.clone().json()) as { code?: unknown; permission?: unknown; label?: unknown; plugin?: unknown };
    if (body?.code !== 'permission-required' || typeof body.permission !== 'string') return null;
    const label = typeof body.label === 'string' && body.label ? body.label : body.permission;
    return { id: body.permission, label, ...(typeof body.plugin === 'string' ? { plugin: body.plugin } : {}) };
  } catch {
    return null;
  }
}

/** "This needs the Reporting plugin.", in the user's language. */
export function missingEngineMessage(missing: MissingEngine): string {
  const engine = t(`common.engines.names.${missing.engine}`);
  return missing.part === 'designer' ? t('common.engines.needsDesigner', { engine }) : t('common.engines.needs', { engine });
}

/**
 * Like doFetch, through XMLHttpRequest, which (unlike fetch) reports upload progress. Same errors:
 * no response is ApiError 0, a redirect to the login page is 401.
 */
function xhrFetch(url: string, method: string, body: XMLHttpRequestBodyInit | undefined, headers: Record<string, string>, onProgress: (fraction: number) => void): Promise<Response> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open(method, url);
    xhr.withCredentials = true;
    for (const [name, value] of Object.entries(headers)) xhr.setRequestHeader(name, value);
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable && e.total > 0) onProgress(Math.min(1, e.loaded / e.total));
    };
    xhr.upload.onload = () => onProgress(1);
    xhr.onerror = () => reject(new ApiError(0, url, t('common.errors.serverUnreachable')));
    xhr.onload = () => {
      if (xhr.responseURL && /\/Login\b/i.test(new URL(xhr.responseURL, window.location.origin).pathname)) {
        reject(new ApiError(401, url, t('common.errors.notSignedIn')));
        return;
      }
      const kept: Record<string, string> = {};
      for (const name of ['Content-Type', CSRF_REJECTED]) {
        const value = xhr.getResponseHeader(name);
        if (value) kept[name] = value;
      }
      // Response rejects null-body statuses with a body; the import endpoint never sends those.
      const noBody = xhr.status === 204 || xhr.status === 205 || xhr.status === 304;
      resolve(new Response(noBody ? null : xhr.responseText, { status: xhr.status, statusText: xhr.statusText, headers: kept }));
    };
    xhr.send(body ?? null);
  });
}

/** GET a JSON resource and validate it. Same-origin session cookie; no tokens in storage. */
/** Paths are relative to API_ROOT unless already rooted at the API or plugin root. */
/** The web application's root (/pentaho); servlets such as UploadService live directly under it. */
export const CONTEXT_ROOT = API_ROOT.replace(/\/api$/, '');
setRecoveryContextRoot(CONTEXT_ROOT);

const resolve = (path: string) =>
  path.startsWith(PLUGIN_ROOT) || path.startsWith(`${API_ROOT}/`) || path.startsWith(`${CONTEXT_ROOT}/`) ? path : `${API_ROOT}${path}`;

/** A zod schema, classic or mini (CWBA-597: the first download uses zod/mini). */
export interface Schema<T> {
  parse(data: unknown): T;
}

export async function getJson<T>(path: string, schema: Schema<T>, signal?: AbortSignal): Promise<T> {
  const url = resolve(path);
  const response = await doFetch(url, { method: 'GET', headers: { Accept: 'application/json' }, signal });
  if (!response.ok) {
    throw new ApiError(response.status, url, `${response.status} ${response.statusText}`.trim());
  }
  const type = response.headers.get('Content-Type') ?? '';
  if (!type.includes('json')) {
    throw new ApiError(response.status, url, `Expected JSON but got ${type || 'no content type'}.`);
  }
  return schema.parse(await response.json());
}

/** GET a resource and return the response whatever its status, for callers that need its headers or error body. */
export async function getResponse(path: string, signal?: AbortSignal, accept = 'application/json'): Promise<Response> {
  const url = resolve(path);
  const response = await doFetch(url, { method: 'GET', headers: { Accept: accept }, signal });
  if (response.status === 401 || response.status >= 500) {
    throw new ApiError(response.status, url, `${response.status} ${response.statusText}`.trim());
  }
  return response;
}

/** GET a resource and return the response whatever its status but 401, for callers that show a 5xx's own reason. */
export async function getResponseWithErrors(path: string, signal?: AbortSignal, accept = 'application/json'): Promise<Response> {
  const url = resolve(path);
  const response = await doFetch(url, { method: 'GET', headers: { Accept: accept }, signal });
  if (response.status === 401) {
    throw new ApiError(response.status, url, `${response.status} ${response.statusText}`.trim());
  }
  return response;
}

/** GET a resource as text; '' for 204 No Content. Some endpoints only answer `text/plain`. */
export async function getText(path: string, signal?: AbortSignal, accept = 'application/json'): Promise<string> {
  const url = resolve(path);
  const response = await doFetch(url, { method: 'GET', headers: { Accept: accept }, signal });
  if (!response.ok) {
    throw new ApiError(response.status, url, `${response.status} ${response.statusText}`.trim());
  }
  return response.status === 204 ? '' : response.text();
}

/*
 * CSRF. With the Helix Security Web plugin installed, unsafe requests need a token header.
 * GET /api/csrf/token?url=<absolute target> answers 204 with X-CSRF-HEADER (the header name)
 * and X-CSRF-TOKEN; without the plugin it answers 204 with neither, and nothing is sent.
 * The token is per session, so it is cached and refetched once if the server rejects it.
 */
let csrfCache: Promise<Record<string, string>> | null = null;

function csrfRejected(response: Response): boolean {
  return response.status === 403 && response.headers.get(CSRF_REJECTED) === 'true';
}

async function fetchCsrfHeaders(targetUrl: string): Promise<Record<string, string>> {
  const absolute = new URL(targetUrl, window.location.origin).href;
  const response = await doFetch(`${API_ROOT}/csrf/token?url=${encodeURIComponent(absolute)}`, { method: 'GET' });
  const header = response.headers.get('X-CSRF-HEADER');
  const token = response.headers.get('X-CSRF-TOKEN');
  return response.ok && header && token ? { [header]: token } : {};
}

function csrfHeaders(targetUrl: string, refresh = false): Promise<Record<string, string>> {
  if (refresh || !csrfCache) {
    csrfCache = fetchCsrfHeaders(targetUrl).catch((e: unknown) => {
      csrfCache = null;
      throw e;
    });
  }
  return csrfCache;
}

/** Test seam: forget the cached token. */
export function resetCsrfCache() {
  csrfCache = null;
}

export interface SendOptions {
  /** A FormData body is sent as multipart; the browser sets its Content-Type and boundary. */
  body?: string | FormData | Blob;
  contentType?: string;
  accept?: string;
  /** More request headers, such as If-Match. */
  headers?: Record<string, string>;
  /** Called with 0..1 as the body is sent; the request then goes through XMLHttpRequest. */
  onUploadProgress?: (fraction: number) => void;
  /** Aborts the request (not with onUploadProgress); the promise then rejects with an AbortError. */
  signal?: AbortSignal;
}

/**
 * An unsafe request (PUT/POST/DELETE) with the CSRF header. Resolves with the response for any
 * status the caller wants to interpret (the restore endpoint answers 406 and 409 meaningfully);
 * throws ApiError for no response, a signed-out redirect, or a 5xx.
 */
export async function send(
  method: 'PUT' | 'POST' | 'DELETE',
  path: string,
  { body, contentType = 'text/plain', accept, headers, onUploadProgress, signal }: SendOptions = {},
): Promise<Response> {
  const url = resolve(path);
  const attempt = async (refresh: boolean) => {
    const all = {
      ...(body instanceof FormData ? {} : { 'Content-Type': contentType }),
      ...(accept ? { Accept: accept } : {}),
      ...headers,
      ...(await csrfHeaders(url, refresh)),
    };
    return onUploadProgress ? xhrFetch(url, method, body, all, onUploadProgress) : doFetch(url, { method, body, headers: all, signal });
  };
  let response = await attempt(false).catch(async (e: unknown) => {
    // An upload (XMLHttpRequest) that found the session gone: sign in again, then send it again.
    if (e instanceof ApiError && e.signedOut && onUploadProgress && (await recoverSession(url))) return attempt(true);
    throw e;
  });
  if (onUploadProgress && response.status === 401 && (await recoverSession(url))) response = await attempt(true);
  // A stale or missing token is rejected with the CSRF check's own 403 (as after signing in again); refetch it once.
  if (csrfRejected(response)) response = await attempt(true);
  if (response.status === 401 || response.status >= 500) {
    throw new ApiError(response.status, url, `${response.status} ${response.statusText}`.trim());
  }
  return response;
}

/** Like `send`, but any non-2xx is an error. */
export async function sendOk(method: 'PUT' | 'POST' | 'DELETE', path: string, options?: SendOptions): Promise<void> {
  const response = await send(method, path, options);
  if (!response.ok) {
    throw new ApiError(response.status, response.url || path, `${response.status} ${response.statusText}`.trim());
  }
}
