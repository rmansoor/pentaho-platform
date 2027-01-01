/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { ApiError, getJson, getResponseWithErrors, send } from './http';

/** The Plugin Manager API, version 1 (CWBA-535). Needs the Manage Plugins permission (CWBA-561). */
const PLUGIN_MANAGER_ROOT = '/plugin-manager/v1';
export const PLUGIN_MANAGER_INSTALLED_PATH = `${PLUGIN_MANAGER_ROOT}/installed`;
/** The request header that carries a ticket from the local administrator check (CWBA-562). */
export const SIGN_IN_CHECK_HEADER = 'X-Helix-Sign-In-Check';

const pluginSchema = z.object({
  id: z.string(),
  name: z.string(),
  version: z.string().nullish(),
  vendor: z.string().nullish(),
  kind: z.string().nullish(),
  license: z.string().nullish(),
  builtIn: z.boolean(),
  status: z.enum(['running', 'failed', 'disabled', 'restart-needed']),
  reason: z.string().nullish(),
  /** The kind of reason a failed plugin has (CWBA-843); the page says it plainly and keeps reason as details. */
  reasonCode: z.enum(['class-missing', 'plugin-xml', 'not-registered', 'other', 'unknown']).nullish().catch(null),
  /** The missing class, or the cause's message. */
  reasonSubject: z.string().nullish(),
  source: z.string().nullish(),
  sha256: z.string().nullish(),
  installedAt: z.string().nullish(),
  installedBy: z.string().nullish(),
  /** The data folders its manifest names, as root:path; kept on remove unless asked. */
  data: z.array(z.string()).nullish(),
  /** It takes part in signing in (helix-sso): risky changes need the local administrator check. */
  signIn: z.boolean().nullish(),
  /** A previous version is kept, so it can be rolled back. */
  canRollBack: z.boolean().nullish(),
  /** The version Roll back puts back (CWBA-841); an older server doesn't say. */
  previousVersion: z.string().nullish(),
  /** That version didn't load the last time it was used here (CWBA-841). */
  previousFailed: z.boolean().nullish(),
  /** A part of the platform, not a plugin a customer installs (CWBA-761): hidden unless asked for. */
  part: z.boolean().nullish(),
  /** The plugin that needs this part (cda: pentaho-cdf-dd). */
  neededBy: z.string().nullish(),
  /** package: installed with the Plugin Manager; helix: comes with Helix; added: copied in by hand. */
  origin: z.enum(['package', 'helix', 'added']).nullish(),
  /** A samples package (CWBA-1127): it has a Samples item with its state and Restore samples. */
  samples: z.boolean().nullish(),
}).transform((p) => ({ ...p, name: readableName(p.name, p.id) }));

/**
 * A plugin whose plugin.xml title is a message key it never resolved (${title-data-access}), or that has none, is named
 * from its id: data-access becomes "Data access" (CWBA-785, AD1). The id stays shown next to it.
 */
export function readableName(name: string, id: string): string {
  if (name.trim() && !/^\$\{[^}]*\}$/.test(name.trim())) return name;
  const words = id.replace(/[-_.]+/g, ' ').trim();
  return words ? words.charAt(0).toUpperCase() + words.slice(1) : id;
}

const pendingSchema = z.object({
  id: z.string(),
  action: z.string().nullish(),
  version: z.string().nullish(),
  stagedBy: z.string().nullish(),
  stagedAt: z.string().nullish(),
});

/** The last start's plugins.yaml result (CWBA-566). */
const wantedSchema = z.object({
  file: z.string(),
  checkedAt: z.string().nullish(),
  error: z.string().nullish(),
  steps: z.array(z.object({ kind: z.string(), id: z.string(), message: z.string().nullish() })).nullish(),
});

/** A staged change the last start couldn't apply (CWBA-839): undone, the server started without it. */
const failedChangeSchema = z.object({
  id: z.string(),
  version: z.string().nullish(),
  action: z.string().nullish(),
  message: z.string().nullish(),
  at: z.string().nullish(),
  part: z.string().nullish(),
});

/** A package the Plugin Manager refused (CWBA-1223), listed until an administrator clears the list. */
const refusedPackageSchema = z.object({
  at: z.string().nullish(),
  /** check, install, upgrade or portal-install */
  what: z.string().nullish(),
  /** The plugin's id, or the file name when the package didn't say. */
  id: z.string().nullish(),
  version: z.string().nullish(),
  file: z.string().nullish(),
  user: z.string().nullish(),
  /** Reason codes, comma-separated. */
  reasons: z.string().nullish(),
  message: z.string().nullish(),
});

export type RefusedPackage = z.infer<typeof refusedPackageSchema>;

export const installedPluginsSchema = z.object({
  restartNeeded: z.boolean(),
  plugins: z.array(pluginSchema),
  pending: z.array(pendingSchema).nullish(),
  failedChanges: z.array(failedChangeSchema).nullish(),
  refusals: z.array(refusedPackageSchema).nullish(),
  wanted: wantedSchema.nullish(),
});

/** The upgrade check for the Legacy dashboards (CWBA-774): files that need CDF, CDE or CDA. */
export const legacyDashboardsSchema = z.object({
  /** All four Legacy dashboards packages are installed. */
  installed: z.boolean(),
  packages: z.array(z.string()).nullish(),
  truncated: z.boolean().nullish(),
  files: z.array(
    z.object({
      path: z.string(),
      kind: z.string(),
      owner: z.string().nullish(),
      lastModified: z.string().nullish(),
    }),
  ),
});
export type LegacyDashboards = z.infer<typeof legacyDashboardsSchema>;
/** The same list as CSV, for a spreadsheet or the command line. */
export const LEGACY_DASHBOARDS_CSV_PATH = `${PLUGIN_MANAGER_ROOT}/legacy-dashboards?format=csv`;

export type InstalledPlugin = z.infer<typeof pluginSchema>;

/** The kinds of a samples package's pieces, in the order the server lists them: what the others need first. */
export const SAMPLE_PIECE_KINDS = ['role', 'connection', 'domain', 'catalog', 'dataset', 'file'] as const;
export type SamplePieceKind = (typeof SAMPLE_PIECE_KINDS)[number];

const samplePieceSchema = z.object({
  /** The record's key, kind:name (file:/public/..., connection:Retail): names only. */
  piece: z.string(),
  kind: z.string(),
  group: z.string(),
});

/** A samples package's state (CWBA-1127): GET /plugins/{id}/samples. */
export const samplesStateSchema = z.object({
  id: z.string(),
  version: z.string(),
  lastStart: z.string().nullish(),
  lastChange: z
    .object({ at: z.string(), imported: z.number(), adopted: z.number(), kept: z.number(), replaced: z.number(), removed: z.number() })
    .nullish(),
  stopped: z.boolean(),
  failedStarts: z.number(),
  lastFailure: z.string().nullish(),
  groups: z.array(z.object({ id: z.string(), state: z.enum(['imported', 'waiting', 'pending']).catch('pending'), waitingFor: z.array(z.string()) })),
  /** null when the package has no datasets; waitingFor null when they aren't waiting. */
  datasets: z.object({ waitingFor: z.string().nullish() }).nullish(),
  kept: z.array(samplePieceSchema.extend({ why: z.string() })),
  missing: z.array(samplePieceSchema.extend({ restorable: z.boolean(), notNow: z.string().nullish() })),
  restore: z.object({ requestedAt: z.string().nullish(), by: z.string().nullish() }).nullish(),
  /** CWBA-1193: the caller may clear the package's record (Administer Security); the server checks again. */
  canClear: z.boolean().nullish(),
  /** The record: ok, unreadable (Restore samples can't work on it) or none (nothing imported yet). */
  recordState: z.enum(['ok', 'unreadable', 'none']).nullish().catch('ok'),
});
export type SamplesState = z.infer<typeof samplesStateSchema>;

/** The name in a piece's key: file:/public/Retail/Sales.prpt gives /public/Retail/Sales.prpt. */
export const pieceName = (piece: string) => piece.slice(piece.indexOf(':') + 1);
export type InstalledPlugins = z.infer<typeof installedPluginsSchema>;
export type PendingPluginChange = z.infer<typeof pendingSchema>;
export type FailedPluginChange = z.infer<typeof failedChangeSchema>;
export type WantedReport = z.infer<typeof wantedSchema>;
export type PluginStatus = InstalledPlugin['status'];

export interface PluginPreview {
  id: string;
  name: string;
  version: string;
  action: 'install' | 'upgrade';
  from?: string | null;
  sha256?: string | null;
  signedBy?: string | null;
  requires: string[];
  data: string[];
  signIn: boolean;
  warnings: string[];
  /** A new connector-only plugin is added at once on install, no restart (CWBA-633, CWBA-840). */
  appliesNow?: boolean | null;
}

/** What staging answered: a connector-only install may already be in use (CWBA-633, CWBA-840). */
export interface StageResult {
  appliedNow: boolean;
  connectors: string[];
  connectorProblems: string[];
}

export interface PluginRefusal {
  reason: string;
  message: string;
}

/** The changing actions of the Plugins page; each applies at the next start of the server. */
export interface PluginActions {
  /** Checks a package and says what would change; stages nothing. */
  check(file: File): Promise<PluginPreview>;
  /** Stages it; a new connector-only plugin is applied at once and says so (appliedNow). */
  stage(file: File, action: 'install' | 'upgrade', ticket?: string): Promise<StageResult>;
  rollback(id: string, ticket?: string): Promise<void>;
  /** Cancels the change waiting for the next start. */
  cancel(id: string): Promise<void>;
  /** Stops listing a change the last start couldn't apply (CWBA-839). */
  dismissFailed(id: string): Promise<void>;
  /** Clears the list of refused packages (CWBA-1223); the server's history keeps them. */
  clearRefusals(): Promise<void>;
  setEnabled(id: string, enabled: boolean, ticket?: string): Promise<void>;
  /** removeData also removes the data folders; the server wants the id repeated as confirmation. */
  remove(id: string, removeData: boolean, ticket?: string): Promise<void>;
  /** Shows that a local administrator signs in without SSO; answers a one-use ticket. */
  signInCheck(user: string, password: string): Promise<string>;
  /** Tokens for scripts (CWBA-565), newest first; never their secrets. */
  listTokens(): Promise<ScriptToken[]>;
  /** Makes a token for a script account; the secret is in this answer only. */
  createToken(account: string, name: string, days: number): Promise<{ token: ScriptToken; secret: string }>;
  revokeToken(id: string): Promise<void>;
  /** The upgrade check for the Legacy dashboards (CWBA-774). */
  legacyDashboards(): Promise<LegacyDashboards>;
  /** Whether the server is linked to the license portal (CWBA-588). */
  portalLink(): Promise<PortalLink>;
  /** Links it with a server link token from the portal; people only. */
  linkPortal(portal: string, token: string): Promise<PortalLink>;
  unlinkPortal(): Promise<void>;
  /** What the portal's signed catalog offers this server; PortalNotLinkedError when it isn't linked. */
  portalOffers(beta: boolean): Promise<PortalOffers>;
  /** Installs or upgrades a plugin from the catalog, through the same staged path as a package file. */
  installFromPortal(id: string, version: string | null, beta: boolean, ticket?: string): Promise<StageResult>;
  /** A samples package's state (CWBA-1127). */
  samplesState(id: string): Promise<SamplesState>;
  /** Restore samples at the next start: what is missing comes back; edited pieces are never touched. */
  restoreSamples(id: string): Promise<SamplesState>;
  /** Cancels a Restore samples request the next start hasn't used yet. */
  cancelRestoreSamples(id: string): Promise<SamplesState>;
  /** CWBA-1193: clears the package's record (Administer Security); the next start imports it from nothing. */
  clearSamplesRecord(id: string): Promise<SamplesState>;
}

/** The server's link to the license portal (CWBA-588). The token itself is never sent back. */
export interface PortalLink {
  linked: boolean;
  portal: string | null;
  linkedAt: string | null;
  linkedBy: string | null;
  /** How many catalog keys the server trusts; with none, no catalog is accepted. */
  catalogKeys: number;
  /** The internal mirror the catalog comes from instead of the portal (CWBA-568), or null. */
  mirror: string | null;
  /** CWBA-1432: NOT_ALLOWED when catalog-mirror names an address the server won't use; then `mirror` is as written. */
  mirrorProblem: 'NOT_ALLOWED' | null;
}

export interface PortalOffer {
  id: string;
  name: string;
  installed: string | null;
  /** The newest version this server can run; null when only a newer one it can't run is known. */
  version: string | null;
  channel: string | null;
  size: number | null;
  license: string | null;
  /** A newer version this server can't run, and why. */
  newerVersion: string | null;
  newerNotHere: string[];
}

export interface PortalOffers {
  portal: string | null;
  generatedAt: string | null;
  /** Whole days since the catalog was generated, and whether that is past 7 days (CWBA-568); null when unknown. */
  ageDays: number | null;
  old: boolean;
  available: PortalOffer[];
  updates: PortalOffer[];
  /** Installed versions the catalog marks withdrawn: each shows a warning with the reason. */
  withdrawn: { id: string; version: string; reason: string | null }[];
  notOffered: string[];
}

/** The server isn't linked to the portal (409). */
/** The portal's refusal codes (CWBA-1233): the page says each in the user's language. */
export const PORTAL_REFUSALS = ['portal-token-refused', 'portal-forbidden', 'portal-not-found', 'portal-unavailable', 'portal-error'] as const;
export type PortalRefusalCode = (typeof PORTAL_REFUSALS)[number];

/**
 * The license portal refused a call the server made for this page; the portal's own text is in the server log, except
 * the reason for a 403 (CWBA-1434), which is about the person's own account and is shown: {@link portalText}.
 */
export class PortalRefusedError extends ApiError {
  constructor(status: number, url: string, message: string, readonly code: PortalRefusalCode, readonly portalStatus: number, readonly portalText?: string) {
    super(status, url, message);
    this.name = 'PortalRefusedError';
  }
}

/** What is wrong with the catalog mirror set in plugin-manager.properties (CWBA-1432). */
export const MIRROR_PROBLEMS = ['MIRROR_UNREACHABLE', 'MIRROR_NOT_ALLOWED'] as const;
export type MirrorProblemCode = (typeof MIRROR_PROBLEMS)[number];

/** The catalog mirror can't be reached, or its address isn't allowed: the mirror, not the portal (CWBA-1432). */
export class MirrorProblemError extends ApiError {
  constructor(status: number, url: string, message: string, readonly code: MirrorProblemCode, readonly mirror: string) {
    super(status, url, message);
    this.name = 'MirrorProblemError';
  }
}

export class PortalNotLinkedError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'PortalNotLinkedError';
  }
}

/** A token a script signs in with, as `<account>:<token>`, on the Plugin Manager's API only (CWBA-565). */
export interface ScriptToken {
  id: string;
  account: string;
  name: string;
  created: string | null;
  expires: string | null;
  lastUsed: string | null;
}

/** A script account's name, as the server accepts it. */
export const SCRIPT_ACCOUNT = /^[a-z][a-z0-9-]{1,39}$/;
/** The longest a token may be valid, in days. */
export const SCRIPT_TOKEN_MAX_DAYS = 366;

const pluginPreviewSchema = z.object({
  id: z.string(),
  name: z.string(),
  version: z.string(),
  action: z.enum(['install', 'upgrade']),
  from: z.string().nullish(),
  sha256: z.string().nullish(),
  signedBy: z.string().nullish(),
  requires: z.array(z.string()),
  data: z.array(z.string()),
  signIn: z.boolean(),
  warnings: z.array(z.string()),
  appliesNow: z.boolean().nullish(),
});

const stageResultSchema = z.object({
  appliedNow: z.boolean().nullish(),
  connectors: z.array(z.string()).nullish(),
  connectorProblems: z.array(z.string()).nullish(),
});

const scriptTokenSchema = z.object({
  id: z.string(),
  account: z.string(),
  name: z.string().nullish(),
  created: z.string().nullish(),
  expires: z.string().nullish(),
  lastUsed: z.string().nullish(),
});
const toScriptToken = (r: z.infer<typeof scriptTokenSchema>): ScriptToken => ({
  id: r.id,
  account: r.account,
  name: r.name ?? '',
  created: r.created ?? null,
  expires: r.expires ?? null,
  lastUsed: r.lastUsed ?? null,
});

const portalLinkSchema = z.object({
  linked: z.boolean(),
  portal: z.string().nullish(),
  linkedAt: z.string().nullish(),
  linkedBy: z.string().nullish(),
  catalogKeys: z.number().nullish(),
  mirror: z.string().nullish(),
  mirrorProblem: z.string().nullish(),
});
const toPortalLink = (r: z.infer<typeof portalLinkSchema>): PortalLink => ({
  linked: r.linked,
  portal: r.portal ?? null,
  linkedAt: r.linkedAt ?? null,
  linkedBy: r.linkedBy ?? null,
  catalogKeys: r.catalogKeys ?? 0,
  mirror: r.mirror ?? null,
  mirrorProblem: r.mirrorProblem === 'NOT_ALLOWED' ? 'NOT_ALLOWED' : null,
});

const portalOfferSchema = z.object({
  id: z.string(),
  name: z.string().nullish(),
  installed: z.string().nullish(),
  version: z.string().nullish(),
  channel: z.string().nullish(),
  size: z.number().nullish(),
  license: z.string().nullish(),
  newerVersion: z.string().nullish(),
  newerNotHere: z.array(z.string()).nullish(),
});
const toPortalOffer = (r: z.infer<typeof portalOfferSchema>): PortalOffer => ({
  id: r.id,
  name: r.name ?? r.id,
  installed: r.installed ?? null,
  version: r.version ?? null,
  channel: r.channel ?? null,
  size: r.size ?? null,
  license: r.license ?? null,
  newerVersion: r.newerVersion ?? null,
  newerNotHere: r.newerNotHere ?? [],
});
const portalOffersSchema = z.object({
  portal: z.string().nullish(),
  generatedAt: z.string().nullish(),
  ageDays: z.number().nullish(),
  old: z.boolean().nullish(),
  available: z.array(portalOfferSchema),
  updates: z.array(portalOfferSchema),
  withdrawn: z.array(z.object({ id: z.string(), version: z.string(), reason: z.string().nullish() })),
  notOffered: z.array(z.string()).nullish(),
});

const refusalSchema = z.object({ reason: z.string(), message: z.string() });
const refusedSchema = z.object({ refusals: z.array(refusalSchema) });


/** The server said no (422, or 409 when in use), with its reasons. */
export class PluginRefusedError extends Error {
  constructor(readonly refusals: PluginRefusal[]) {
    super(refusals.map((r) => r.message).join(' '));
    this.name = 'PluginRefusedError';
  }

  /** The change needs the local administrator check first (CWBA-562). */
  get needsSignInCheck(): boolean {
    return this.refusals.some((r) => r.reason === 'SIGN_IN_SAFETY');
  }
}

/**
 * The server refused with 403 (CWBA-1190), and why, so the page can say what to do:
 * - `permission`: the Plugin Manager's own answer, without a body: the caller lacks Manage Plugins;
 * - `token`: the page's security token was refused even after a fresh one was fetched;
 * - `server`: another check before the Plugin Manager refused it and said why (`message`).
 */
export class PluginForbiddenError extends ApiError {
  constructor(
    url: string,
    readonly why: 'permission' | 'token' | 'server',
    readonly serverMessage?: string,
  ) {
    super(403, url, serverMessage ?? '403 Forbidden');
    this.name = 'PluginForbiddenError';
  }
}

async function ok(response: Response, path: string): Promise<Response> {
  if (response.status === 422) {
    const body = refusedSchema.safeParse(await response.json().catch(() => null));
    throw new PluginRefusedError(body.success ? body.data.refusals : [{ reason: 'REFUSED', message: `422 ${response.statusText}`.trim() }]);
  }
  if (response.status === 409) {
    // in use (CWBA-632: a connector plugin whose connectors saved connections use); other conflicts stay ApiErrors
    const body = refusedSchema.safeParse(await response.clone().json().catch(() => null));
    if (body.success) throw new PluginRefusedError(body.data.refusals);
  }
  if (response.status === 403) {
    // PluginAccessFilter says {"message": ...}; the portal calls {"error": ...}
    const json = await response.clone().json().catch(() => null);
    const said = z.object({ message: z.string() }).or(z.object({ error: z.string() })).safeParse(json);
    if (said.success) throw new PluginForbiddenError(response.url || path, 'server', 'message' in said.data ? said.data.message : said.data.error);
    throw new PluginForbiddenError(response.url || path, response.headers.get('X-CSRF-REJECTED') === 'true' ? 'token' : 'permission');
  }
  if (!response.ok) {
    // the portal calls answer {"error": "..."}: the reason is worth showing (CWBA-588)
    const json = await response.clone().json().catch(() => null);
    const mirror = z.object({ error: z.string(), code: z.enum(MIRROR_PROBLEMS), mirror: z.string() }).safeParse(json);
    if (mirror.success) throw new MirrorProblemError(response.status, response.url || path, mirror.data.error, mirror.data.code, mirror.data.mirror);
    const refused = z.object({ error: z.string(), code: z.enum(PORTAL_REFUSALS), portalStatus: z.number().int(), portalText: z.string().optional() }).safeParse(json);
    if (refused.success) throw new PortalRefusedError(response.status, response.url || path, refused.data.error, refused.data.code, refused.data.portalStatus, refused.data.portalText);
    const body = z.object({ error: z.string() }).safeParse(json);
    if (response.status === 409 && body.success && path.endsWith('/available')) throw new PortalNotLinkedError(body.data.error);
    throw new ApiError(response.status, response.url || path, body.success ? body.data.error : `${response.status} ${response.statusText}`.trim());
  }
  return response;
}

const ticketHeader = (ticket?: string): Record<string, string> => (ticket ? { [SIGN_IN_CHECK_HEADER]: ticket } : {});

function fileBody(file: File): FormData {
  const form = new FormData();
  form.append('file', file, file.name);
  return form;
}

const pluginPath = (id: string, what: string) => `${PLUGIN_MANAGER_ROOT}/plugins/${encodeURIComponent(id)}/${what}`;

export const httpPluginActions: PluginActions = {
  async check(file) {
    const path = `${PLUGIN_MANAGER_ROOT}/check`;
    const response = await ok(await send('POST', path, { body: fileBody(file), accept: 'application/json' }), path);
    return pluginPreviewSchema.parse(await response.json()) as PluginPreview;
  },
  async stage(file, action, ticket) {
    const path = `${PLUGIN_MANAGER_ROOT}/${action}`;
    const response = await ok(await send('POST', path, { body: fileBody(file), accept: 'application/json', headers: ticketHeader(ticket) }), path);
    // an older server answers without these: staged for the next start
    const body = stageResultSchema.safeParse(await response.json().catch(() => ({})));
    const r = body.success ? body.data : {};
    return { appliedNow: r.appliedNow === true, connectors: r.connectors ?? [], connectorProblems: r.connectorProblems ?? [] };
  },
  async rollback(id, ticket) {
    const path = pluginPath(id, 'rollback');
    await ok(await send('POST', path, { accept: 'application/json', headers: ticketHeader(ticket) }), path);
  },
  async cancel(id) {
    const path = `${PLUGIN_MANAGER_ROOT}/pending/${encodeURIComponent(id)}`;
    await ok(await send('DELETE', path), path);
  },
  async dismissFailed(id) {
    const path = `${PLUGIN_MANAGER_ROOT}/failed-changes/${encodeURIComponent(id)}`;
    await ok(await send('DELETE', path), path);
  },
  async clearRefusals() {
    const path = `${PLUGIN_MANAGER_ROOT}/refusals`;
    await ok(await send('DELETE', path), path);
  },
  async setEnabled(id, enabled, ticket) {
    const path = pluginPath(id, enabled ? 'enable' : 'disable');
    await ok(await send('POST', path, { accept: 'application/json', headers: ticketHeader(ticket) }), path);
  },
  async remove(id, removeData, ticket) {
    const path = pluginPath(id, 'remove');
    const body = JSON.stringify({ removeData, confirm: removeData ? id : '' });
    await ok(await send('POST', path, { body, contentType: 'application/json', accept: 'application/json', headers: ticketHeader(ticket) }), path);
  },
  async signInCheck(user, password) {
    const path = `${PLUGIN_MANAGER_ROOT}/sign-in-check`;
    const response = await ok(
      await send('POST', path, { body: JSON.stringify({ user, password }), contentType: 'application/json', accept: 'application/json' }),
      path,
    );
    return z.object({ ticket: z.string() }).parse(await response.json()).ticket;
  },
  async listTokens() {
    const list = await getJson(`${PLUGIN_MANAGER_ROOT}/tokens`, z.object({ tokens: z.array(scriptTokenSchema) }));
    return list.tokens.map(toScriptToken);
  },
  async createToken(account, name, validDays) {
    const path = `${PLUGIN_MANAGER_ROOT}/tokens`;
    const body = JSON.stringify({ account, name, validDays });
    const response = await ok(await send('POST', path, { body, contentType: 'application/json', accept: 'application/json' }), path);
    const r = scriptTokenSchema.extend({ secret: z.string() }).parse(await response.json());
    return { token: toScriptToken(r), secret: r.secret };
  },
  async revokeToken(id) {
    const path = `${PLUGIN_MANAGER_ROOT}/tokens/${encodeURIComponent(id)}`;
    await ok(await send('DELETE', path), path);
  },
  async legacyDashboards() {
    return getJson(`${PLUGIN_MANAGER_ROOT}/legacy-dashboards`, legacyDashboardsSchema);
  },
  async portalLink() {
    return toPortalLink(await getJson(`${PLUGIN_MANAGER_ROOT}/portal`, portalLinkSchema));
  },
  async linkPortal(portal, token) {
    const path = `${PLUGIN_MANAGER_ROOT}/portal`;
    const response = await ok(
      await send('POST', path, { body: JSON.stringify({ portal, token }), contentType: 'application/json', accept: 'application/json' }),
      path,
    );
    return toPortalLink(portalLinkSchema.parse(await response.json()));
  },
  async unlinkPortal() {
    const path = `${PLUGIN_MANAGER_ROOT}/portal`;
    await ok(await send('DELETE', path), path);
  },
  async portalOffers(beta) {
    const path = `${PLUGIN_MANAGER_ROOT}/available`;
    const response = await ok(await getResponseWithErrors(`${path}${beta ? '?beta=true' : ''}`), path);
    const r = portalOffersSchema.parse(await response.json());
    return {
      portal: r.portal ?? null,
      generatedAt: r.generatedAt ?? null,
      ageDays: r.ageDays ?? null,
      old: r.old ?? false,
      available: r.available.map(toPortalOffer),
      updates: r.updates.map(toPortalOffer),
      withdrawn: r.withdrawn.map((w) => ({ id: w.id, version: w.version, reason: w.reason ?? null })),
      notOffered: r.notOffered ?? [],
    };
  },
  async installFromPortal(id, version, beta, ticket) {
    const path = `${PLUGIN_MANAGER_ROOT}/install-from-portal`;
    const body = JSON.stringify({ id, version, beta });
    const response = await ok(
      await send('POST', path, { body, contentType: 'application/json', accept: 'application/json', headers: ticketHeader(ticket) }),
      path,
    );
    const r = stageResultSchema.safeParse(await response.json().catch(() => ({})));
    const d = r.success ? r.data : {};
    return { appliedNow: d.appliedNow === true, connectors: d.connectors ?? [], connectorProblems: d.connectorProblems ?? [] };
  },
  async samplesState(id) {
    return getJson(pluginPath(id, 'samples'), samplesStateSchema);
  },
  async restoreSamples(id) {
    const path = pluginPath(id, 'samples/restore');
    const response = await ok(await send('POST', path, { accept: 'application/json' }), path);
    return samplesStateSchema.parse(await response.json());
  },
  async cancelRestoreSamples(id) {
    const path = pluginPath(id, 'samples/restore');
    const response = await ok(await send('DELETE', path, { accept: 'application/json' }), path);
    return samplesStateSchema.parse(await response.json());
  },
  async clearSamplesRecord(id) {
    const path = pluginPath(id, 'samples/record');
    const response = await ok(await send('DELETE', path, { accept: 'application/json' }), path);
    return samplesStateSchema.parse(await response.json());
  },
};
