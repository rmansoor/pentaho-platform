import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, getJson, getText, PLUGIN_ROOT, send, sendOk } from './http';
import { parsePdiRun, pdiJobDetailsPath, pdiJobDetailsSchema, parsePdiStatus, PDI_STATUS_PATH, pdiRunPath, type PdiRun, type PdiRunDetails, type PdiStatus } from './pdi-status';
import { httpPluginActions, installedPluginsSchema, PLUGIN_MANAGER_INSTALLED_PATH, type InstalledPlugins, type PluginActions } from './plugin-manager';
import { EMPTY_PRESET, isEntraMultiTenant, toProviderKind, type SsoPreset, type SsoProviderKind } from './sso-providers';
import { t } from '../i18n';

/*
 * Users and roles (/api/userroledao). Lists come back as {users: string | string[]} /
 * {roles: ...}. Bulk parameters are tab-separated query parameters. Passwords may be sent as
 * "ENC:" + base64 so they never appear as plain text in logs; the server decodes them.
 * Validation failures (weak password, existing user) come back as 400/403 with the reason in a
 * PUC_VALIDATION_ERROR_MESSAGE header.
 */

const list = (key: 'users' | 'roles') =>
  z.object({ [key]: z.union([z.string(), z.array(z.string())]).nullish() }).transform((o) => {
    const v = (o as Record<string, string | string[] | null | undefined>)[key];
    return v == null ? [] : Array.isArray(v) ? v : [v];
  });

const tabs = (names: string[]) => encodeURIComponent(names.join('\t'));
export const encodePassword = (password: string) => `ENC:${btoa(String.fromCharCode(...new TextEncoder().encode(password)))}`;

async function put(path: string, body?: unknown) {
  const response = await send('PUT', path, body === undefined ? {} : { body: JSON.stringify(body), contentType: 'application/json' });
  if (!response.ok) {
    const reason = response.headers.get('PUC_VALIDATION_ERROR_MESSAGE');
    throw new ApiError(response.status, path, reason || `${response.status} ${response.statusText}`.trim());
  }
}

/** How the console signs in to the mail server: the server's EmailConstants AUTH_TYPE_*. */
export type MailAuth = 'no_auth' | 'basic' | 'XOAUTH2';
export type MailGrant = 'client_credentials' | 'refresh_token' | 'authorization_code';

/**
 * What the server sends in place of a saved secret (EmailResource.SAVED_SECRET): secrets are write-only. Sent back
 * unchanged it keeps the saved value; an empty value clears it.
 */
export const SAVED_SECRET = '********';

/** The server's 400 answer when a saved secret would go to another server (EmailResource.SECRET_MOVED). */
export const SECRET_MOVED = 'EmailConfig.SAVED_SECRET_NEEDS_SAME_SERVER';

/** The secrets a mail configuration holds; the server never sends them back. */
export const MAIL_SECRETS = ['password', 'clientSecret', 'refreshToken', 'authorizationCode'] as const;
export type MailSecret = (typeof MAIL_SECRETS)[number];

/**
 * Whether a saved secret may go where this form sends mail: the server keeps one only for the same host, port,
 * protocol, TLS settings and user name, and for OAuth the same token URL and client ID (EmailResource.sameDestination).
 */
export function sameMailDestination(a: MailConfig, b: MailConfig): boolean {
  const same =
    a.smtpHost.trim().toLowerCase() === b.smtpHost.trim().toLowerCase() &&
    a.smtpPort === b.smtpPort &&
    a.smtpProtocol.toLowerCase() === b.smtpProtocol.toLowerCase() &&
    a.useSsl === b.useSsl &&
    a.useStartTls === b.useStartTls &&
    a.userId.trim() === b.userId.trim();
  return same && (a.authMechanism !== 'XOAUTH2' || (a.tokenUrl.trim() === b.tokenUrl.trim() && a.clientId.trim() === b.clientId.trim()));
}

/** Mail server settings (/api/emailconfig). */
export interface MailConfig {
  smtpHost: string;
  smtpPort: number;
  smtpProtocol: string;
  useSsl: boolean;
  useStartTls: boolean;
  /** Kept in step with authMechanism: the server reads both. */
  authenticate: boolean;
  authMechanism: MailAuth;
  userId: string;
  password: string;
  /** OAuth 2.0 (MAIL-02). */
  clientId: string;
  clientSecret: string;
  tokenUrl: string;
  scope: string;
  grantType: MailGrant;
  redirectUri: string;
  refreshToken: string;
  authorizationCode: string;
  defaultFrom: string;
  fromName: string;
  /** Everything else the server sent (authMechanism, clientId, …), returned as-is on save. */
  rest: Record<string, unknown>;
}

const MAIL_KEYS = [
  'smtpHost', 'smtpPort', 'smtpProtocol', 'useSsl', 'useStartTls', 'authenticate', 'authMechanism', 'userId', 'password',
  'clientId', 'clientSecret', 'tokenUrl', 'scope', 'grantType', 'redirectUri', 'refreshToken', 'authorizationCode', 'defaultFrom', 'fromName',
] as const;
const GRANTS: MailGrant[] = ['client_credentials', 'refresh_token', 'authorization_code'];

export function parseMailConfig(json: unknown): MailConfig {
  const o = (json ?? {}) as Record<string, unknown>;
  const rest = Object.fromEntries(Object.entries(o).filter(([k]) => !(MAIL_KEYS as readonly string[]).includes(k)));
  const str = (k: string) => (typeof o[k] === 'string' ? (o[k] as string) : '');
  const bool = (k: string) => o[k] === true || o[k] === 'true';
  return {
    smtpHost: str('smtpHost'),
    smtpPort: Number(o.smtpPort ?? 25) || 25,
    smtpProtocol: str('smtpProtocol') || 'smtp',
    useSsl: bool('useSsl'),
    useStartTls: bool('useStartTls'),
    authenticate: bool('authenticate'),
    // Older files have no mechanism: signing in meant a user name and password.
    authMechanism: str('authMechanism').toUpperCase() === 'XOAUTH2' ? 'XOAUTH2' : bool('authenticate') ? 'basic' : 'no_auth',
    userId: str('userId'),
    password: str('password'),
    clientId: str('clientId'),
    clientSecret: str('clientSecret'),
    tokenUrl: str('tokenUrl'),
    scope: str('scope'),
    grantType: (GRANTS as string[]).includes(str('grantType')) ? (str('grantType') as MailGrant) : 'client_credentials',
    redirectUri: str('redirectUri'),
    refreshToken: str('refreshToken'),
    authorizationCode: str('authorizationCode'),
    defaultFrom: str('defaultFrom'),
    fromName: str('fromName'),
    rest,
  };
}

export function mailConfigBody(config: MailConfig): string {
  const { rest, ...fields } = config;
  return JSON.stringify({ ...rest, ...fields, authenticate: fields.authMechanism !== 'no_auth' });
}

/** The test endpoint answers a message key; note the server's spelling of SUCESS. */
export const mailTestPassed = (result: string) => /EmailTester\.SUC+ESS/.test(result);

/** A test email's outcome; a failure carries the mail server's own words when the server sends them. */
export interface MailTestResult {
  ok: boolean;
  reason?: string;
}

/** "EmailTester.FAIL: Couldn't connect to host…" → the reason after the key. */
export function mailTestResult(result: string): MailTestResult {
  if (mailTestPassed(result)) return { ok: true };
  const reason = /EmailTester\.FAIL:\s*(.+)/s.exec(result)?.[1]?.trim();
  return reason ? { ok: false, reason } : { ok: false };
}

/** What each role may do (/api/userroledao/logicalRoleMap). */
export interface RolePermissions {
  /** Permission id ("org.pentaho.scheduler.manage") and its localized name ("Schedule Content"). */
  permissions: { id: string; label: string }[];
  roles: { name: string; granted: string[]; immutable: boolean }[];
}

const asList = <T,>(v: T | T[] | null | undefined): T[] => (v == null ? [] : Array.isArray(v) ? v : [v]);

export function parseRolePermissions(json: unknown, allRoles: string[] = []): RolePermissions {
  const o = (json ?? {}) as { assignments?: unknown; localizedRoleNames?: unknown };
  const assignments = asList(o.assignments as Record<string, unknown> | Record<string, unknown>[]).map((a) => ({
    name: String(a.roleName),
    granted: asList(a.logicalRoles as string | string[]).map(String),
    immutable: a.immutable === true || a.immutable === 'true',
  }));
  const permissions = asList(o.localizedRoleNames as Record<string, unknown> | Record<string, unknown>[]).map((p) => ({
    id: String(p.roleName),
    label: String(p.localizedName ?? p.roleName),
  }));
  const known = new Set(assignments.map((a) => a.name));
  const missing = allRoles.filter((r) => !known.has(r)).map((name) => ({ name, granted: [] as string[], immutable: false }));
  return {
    permissions,
    roles: [...assignments, ...missing].sort((a, b) => Number(b.immutable) - Number(a.immutable) || a.name.localeCompare(b.name)),
  };
}

/** A user who signs in through single sign-on (the optional Helix SSO plugin). */
export interface SsoUser {
  name: string;
  /** The roles mapped from their identity provider groups at their last sign-in. */
  roles: string[];
  /** The identity provider's id in sso.properties. */
  idp: string | null;
  email: string | null;
  /** ISO time of their last sign-in. */
  lastSignIn: string | null;
  /** Microsoft Entra ID: the directory and the account in it that this user is bound to; null for other providers. */
  tenantId?: string | null;
  objectId?: string | null;
}

const SSO_USERS = `${PLUGIN_ROOT}/helix-sso/api/users`;
const SSO_SETTINGS = `${PLUGIN_ROOT}/helix-sso/api/settings`;

/** How an identity provider gets its client secret, as the server reports it: never the value. */
export type SsoSecret = { kind: 'none' } | { kind: 'value' } | { kind: 'env'; env: string } | /** a private key, set in the file */ { kind: 'key' };

/** One identity provider in sso.properties. */
export interface SsoProvider {
  id: string;
  displayName: string | null;
  /** The issuer that applies: the one written, or the one a preset works out. */
  issuerUri: string | null;
  /** The preset (sso.registration.<id>.provider); oidc for any other provider. */
  provider: SsoProviderKind;
  /** The issuer-uri written in the file: the issuer for oidc, an override for a preset. */
  issuerUriOverride: string | null;
  /** The preset's own settings, as written. */
  preset: SsoPreset;
  /** The user-name and groups claims written for this provider; null = the preset's or the global one. */
  userNameClaim: string | null;
  groupsClaim: string | null;
  /** The claims that apply, for placeholders; null when the file has a mistake. */
  effectiveUserNameClaim: string | null;
  effectiveGroupsClaim: string | null;
  /** Only users of these domains / Entra tenants may sign in; empty = any. */
  allowedDomains: string[];
  allowedTenants: string[];
  /** Several Entra tenants: whose user names are whose. Undefined = an older plugin that doesn't report it. */
  tenantDomains?: SsoTenantDomains[];
  /** Several Entra tenants: new names in other domains go to whichever allowed tenant sends them first. */
  allowUnlistedDomains?: boolean;
  /** How many tenants have a role map of their own; edited in the file. */
  tenantRoleMaps?: number;
  trustUnverifiedEmail: boolean;
  clientId: string | null;
  scopes: string[];
  /** Accept this provider's access tokens on the REST API with this audience; null = off. */
  bearerAudience: string | null;
  secret: SsoSecret;
  /** Client-credentials clients acting as Helix users; kept as they are, edited in the file. */
  serviceAccounts: number;
  /** This provider's own group-to-role map; empty = it uses the map for all providers. */
  roleMap: SsoRoleMapping[];
}

/** The user-name domains that belong to one Entra tenant. */
export interface SsoTenantDomains {
  tenant: string;
  domains: string[];
}

export interface SsoRoleMapping {
  group: string;
  roles: string[];
}

/** A row of the screen's role table: for every provider (scope null), or for one provider's id. */
export interface SsoScopedRoleMapping extends SsoRoleMapping {
  scope: string | null;
}

/** The Single sign-on screen's settings, with the file version they were read at. */
export interface SsoSettings {
  version: string;
  registrations: SsoProvider[];
  roleMap: SsoRoleMapping[];
  defaultRole: string;
  autoRedirect: boolean;
}

/** What to do with a provider's client secret when saving. */
export type SsoSecretChoice = { kind: 'keep' } | { kind: 'none' } | { kind: 'env'; env: string } | { kind: 'value'; value: string };

export interface SsoProviderEdit extends Omit<SsoProvider, 'secret' | 'serviceAccounts' | 'roleMap'> {
  secret: SsoSecretChoice;
  /** Shown only; not sent. */
  current?: SsoSecret;
  serviceAccounts?: number;
}

export interface SsoSettingsEdit {
  version: string;
  registrations: SsoProviderEdit[];
  /** Every row, global and per provider: split again when sent. */
  roleMap: SsoScopedRoleMapping[];
  defaultRole: string;
  autoRedirect: boolean;
}

export type SsoSaveResult = { saved: true; settings: SsoSettings } | { saved: false; problem: string };

/** One step of "Test connection": discovery, issuer, endpoints, keys. */
export interface SsoIssuerCheck {
  id: string;
  ok: boolean;
  detail: string;
}

/** What "Test connection" checks: an issuer, or a preset whose issuer the server works out. */
export type SsoTestRequest = { issuerUri: string } | { provider: SsoProviderKind; preset: SsoPreset };

export interface SsoTestResult {
  ok: boolean;
  checks: SsoIssuerCheck[];
  /** The issuer tested, as the server worked it out. */
  issuer: string | null;
}

const presetSchema = z
  .object({
    tenant: z.string().nullish(),
    authorityHost: z.string().nullish(),
    domain: z.string().nullish(),
    authorizationServer: z.string().nullish(),
    userPoolId: z.string().nullish(),
    region: z.string().nullish(),
    baseUrl: z.string().nullish(),
    realm: z.string().nullish(),
  })
  .nullish();

const ssoSettingsSchema = z.object({
  version: z.string(),
  registrations: z.array(
    z.object({
      id: z.string(),
      displayName: z.string().nullish(),
      issuerUri: z.string().nullish(),
      // an older plugin sends none of these: then the issuer is the one written
      provider: z.string().nullish(),
      issuerUriOverride: z.string().nullish(),
      preset: presetSchema,
      userNameClaim: z.string().nullish(),
      groupsClaim: z.string().nullish(),
      effectiveUserNameClaim: z.string().nullish(),
      effectiveGroupsClaim: z.string().nullish(),
      allowedDomains: z.array(z.string()).nullish(),
      allowedTenants: z.array(z.string()).nullish(),
      tenantDomains: z.array(z.object({ tenant: z.string(), domains: z.array(z.string()) })).nullish(),
      allowUnlistedDomains: z.boolean().nullish(),
      tenantRoleMaps: z.number().nullish(),
      trustUnverifiedEmail: z.boolean().nullish(),
      roleMap: z.array(z.object({ group: z.string(), roles: z.array(z.string()) })).nullish(),
      clientId: z.string().nullish(),
      scopes: z.array(z.string()),
      bearerAudience: z.string().nullish(),
      secret: z.object({ kind: z.enum(['none', 'value', 'env', 'key']), env: z.string().nullish() }),
      serviceAccounts: z.number(),
    }),
  ),
  roleMap: z.array(z.object({ group: z.string(), roles: z.array(z.string()) })),
  defaultRole: z.string(),
  autoRedirect: z.boolean(),
});

function toSsoSettings(body: z.infer<typeof ssoSettingsSchema>): SsoSettings {
  return {
    version: body.version,
    registrations: body.registrations.map((r) => ({
      id: r.id,
      displayName: r.displayName ?? null,
      issuerUri: r.issuerUri ?? null,
      provider: toProviderKind(r.provider),
      issuerUriOverride: r.issuerUriOverride !== undefined ? (r.issuerUriOverride ?? null) : (r.issuerUri ?? null),
      preset: { ...EMPTY_PRESET, ...Object.fromEntries(Object.entries(r.preset ?? {}).map(([k, v]) => [k, v ?? null])) },
      userNameClaim: r.userNameClaim ?? null,
      groupsClaim: r.groupsClaim ?? null,
      effectiveUserNameClaim: r.effectiveUserNameClaim ?? null,
      effectiveGroupsClaim: r.effectiveGroupsClaim ?? null,
      allowedDomains: r.allowedDomains ?? [],
      allowedTenants: r.allowedTenants ?? [],
      tenantDomains: r.tenantDomains ?? undefined,
      allowUnlistedDomains: r.allowUnlistedDomains ?? undefined,
      tenantRoleMaps: r.tenantRoleMaps ?? undefined,
      trustUnverifiedEmail: r.trustUnverifiedEmail ?? false,
      roleMap: r.roleMap ?? [],
      clientId: r.clientId ?? null,
      scopes: r.scopes,
      bearerAudience: r.bearerAudience ?? null,
      secret: r.secret.kind === 'env' ? { kind: 'env', env: r.secret.env ?? '' } : { kind: r.secret.kind },
      serviceAccounts: r.serviceAccounts,
    })),
    roleMap: body.roleMap,
    defaultRole: body.defaultRole,
    autoRedirect: body.autoRedirect,
  };
}

/** The body PUT sends: only what the server reads. */
export function ssoSettingsBody(edit: SsoSettingsEdit): string {
  return JSON.stringify({
    version: edit.version,
    registrations: edit.registrations.map((r) => ({
      id: r.id,
      displayName: r.displayName,
      provider: r.provider,
      // oidc: the issuer; a preset: an optional override (null = the issuer the preset works out)
      issuerUri: r.provider === 'oidc' ? r.issuerUri : r.issuerUriOverride,
      preset: r.preset,
      userNameClaim: r.userNameClaim,
      groupsClaim: r.groupsClaim,
      allowedDomains: r.allowedDomains,
      allowedTenants: r.allowedTenants,
      // only where the screen shows them; left out, the server keeps what the file says
      ...(isEntraMultiTenant(r.provider, r.preset) && r.tenantDomains
        ? { tenantDomains: r.tenantDomains, allowUnlistedDomains: r.allowUnlistedDomains ?? false }
        : {}),
      trustUnverifiedEmail: r.trustUnverifiedEmail,
      // this provider's rows: with any, the map for all providers no longer applies to it
      roleMap: edit.roleMap.filter((m) => m.scope === r.id).map(({ group, roles }) => ({ group, roles })),
      clientId: r.clientId,
      scopes: r.scopes,
      bearerAudience: r.bearerAudience,
      secret: r.secret,
    })),
    roleMap: edit.roleMap.filter((m) => m.scope == null).map(({ group, roles }) => ({ group, roles })),
    defaultRole: edit.defaultRole,
    autoRedirect: edit.autoRedirect,
  });
}
const TOKENS = `${PLUGIN_ROOT}/helix-sso/api/tokens`;

/** A personal access token as listed: never its value. */
export interface AccessTokenInfo {
  id: string;
  name: string;
  /** ISO times; expires null = never. */
  created: string | null;
  expires: string | null;
  lastUsed: string | null;
  /** Only in the administrator's list. */
  user?: string;
}

/** The signed-in user's tokens and the limits for new ones. */
export interface MyAccessTokens {
  defaultDays: number;
  maxDays: number;
  maxPerUser: number;
  tokens: AccessTokenInfo[];
}

const tokenRow = z.object({
  id: z.string(),
  name: z.string().nullish(),
  created: z.string().nullish(),
  expires: z.string().nullish(),
  lastUsed: z.string().nullish(),
  user: z.string().optional(),
});
const toToken = (r: z.infer<typeof tokenRow>): AccessTokenInfo => ({
  id: r.id,
  name: r.name ?? '',
  created: r.created ?? null,
  expires: r.expires ?? null,
  lastUsed: r.lastUsed ?? null,
  ...(r.user ? { user: r.user } : {}),
});

const ssoUsers = z.object({
  enabled: z.boolean(),
  users: z.array(
    z.object({
      name: z.string(),
      roles: z.array(z.string()),
      idp: z.string().nullish(),
      email: z.string().nullish(),
      lastSignIn: z.string().nullish(),
      tenantId: z.string().nullish(),
      objectId: z.string().nullish(),
    }),
  ),
});

export interface AdminSource {
  listUsers(signal?: AbortSignal): Promise<string[]>;
  listRoles(signal?: AbortSignal): Promise<string[]>;
  rolesOf(user: string, signal?: AbortSignal): Promise<string[]>;
  membersOf(role: string, signal?: AbortSignal): Promise<string[]>;
  createUser(name: string, password: string): Promise<void>;
  deleteUsers(names: string[]): Promise<void>;
  /** Sets another user's password; the server asks for the administrator's own password too. */
  setPassword(user: string, password: string, administratorPassword: string): Promise<void>;
  /** The signed-in user changes their own password. */
  changeOwnPassword(user: string, oldPassword: string, newPassword: string): Promise<void>;
  assignRoles(user: string, roles: string[]): Promise<void>;
  removeRoles(user: string, roles: string[]): Promise<void>;
  createRole(name: string): Promise<void>;
  deleteRoles(names: string[]): Promise<void>;
  getRolePermissions(signal?: AbortSignal): Promise<RolePermissions>;
  /** Replaces one role's permissions. */
  setRolePermissions(role: string, permissionIds: string[]): Promise<void>;
  getMailConfig(signal?: AbortSignal): Promise<MailConfig>;
  setMailConfig(config: MailConfig): Promise<void>;
  /** Sends a test email with these (unsaved) settings; true when the server reports success. */
  testMail(config: MailConfig): Promise<MailTestResult>;
  /** Users who sign in through SSO; null when the SSO plugin is not installed or keeps no users. */
  listSsoUsers(signal?: AbortSignal): Promise<SsoUser[] | null>;
  /** Forgets an SSO user: they leave the pickers until they sign in again. */
  removeSsoUser(name: string): Promise<void>;
  /** Your access tokens; null when the SSO plugin is not installed or tokens are turned off. */
  listMyTokens(signal?: AbortSignal): Promise<MyAccessTokens | null>;
  /** Makes a token; the answer carries its value, the only time it is shown. */
  createToken(name: string, days: number): Promise<{ token: AccessTokenInfo; secret: string }>;
  /** Revokes a token: your own, or anyone's for an administrator. */
  revokeToken(id: string): Promise<void>;
  /** An administrator's view of one user's tokens. */
  listTokensOf(user: string, signal?: AbortSignal): Promise<AccessTokenInfo[]>;
  /** Transformations and jobs registered with the server's Carte servlet, and JVM figures. */
  getPdiStatus(signal?: AbortSignal): Promise<PdiStatus>;
  /** The installed plugins and their status, from the Plugin Manager API v1. */
  getInstalledPlugins(signal?: AbortSignal): Promise<InstalledPlugins>;
  /** Install, upgrade, roll back, turn off/on, remove and cancel; each applies at the next start (CWBA-563). */
  pluginActions: PluginActions;
  /** One of them, with the log after line `from`. Not for React Query: log text must not stay in a cache. */
  getPdiRun(run: Pick<PdiRun, 'kind' | 'name' | 'id'>, from: number, signal?: AbortSignal): Promise<PdiRunDetails>;
  /** The Single sign-on settings; null when the SSO plugin is not installed. */
  getSsoSettings(signal?: AbortSignal): Promise<SsoSettings | null>;
  /** Saves them; the server checks them first and applies them at once. */
  saveSsoSettings(edit: SsoSettingsEdit): Promise<SsoSaveResult>;
  /** Reads an issuer's discovery document and keys; a preset's issuer is worked out first. */
  testSsoIssuer(request: SsoTestRequest): Promise<SsoTestResult>;
  /** Clears a server cache: a GET of a /system/refresh endpoint or of a plugin's clear-cache URL. */
  refreshCache(path: string): Promise<void>;
  /**
   * Where users and roles live: "jackrabbit" (the repository, editable here), "ldap", "jdbc"…
   * null when the server doesn't say.
   */
  authenticationType(signal?: AbortSignal): Promise<string | null>;
  /** The roles the platform needs (Administrator, Anonymous, Authenticated): they can't be deleted. */
  systemRoles(signal?: AbortSignal): Promise<string[]>;
}

const BASE = '/userroledao';

export const httpAdminSource: AdminSource = {
  authenticationType: async (signal) => {
    try {
      return (await getJson('/system/authentication-provider', z.object({ authenticationType: z.string().nullish() }), signal)).authenticationType ?? null;
    } catch (e) {
      if (e instanceof ApiError) return null;
      throw e;
    }
  },
  systemRoles: async (signal) => {
    try {
      return await getJson('/userrolelist/systemRoles', list('roles'), signal);
    } catch (e) {
      if (e instanceof ApiError) return ['Administrator', 'Anonymous', 'Authenticated'];
      throw e;
    }
  },
  listUsers: async (signal) => (await getJson(`${BASE}/users`, list('users'), signal)).sort(),
  listRoles: async (signal) => (await getJson(`${BASE}/roles`, list('roles'), signal)).sort(),
  rolesOf: async (user, signal) => getJson(`${BASE}/userRoles?userName=${encodeURIComponent(user)}`, list('roles'), signal),
  membersOf: async (role, signal) => getJson(`${BASE}/roleMembers?roleName=${encodeURIComponent(role)}`, list('users'), signal),
  createUser: (name, password) => put(`${BASE}/createUser`, { userName: name, password: encodePassword(password) }),
  deleteUsers: (names) => put(`${BASE}/deleteUsers?userNames=${tabs(names)}`),
  setPassword: (user, password, administratorPassword) =>
    put(`${BASE}/updatePassword`, {
      userName: user,
      password: encodePassword(password),
      administratorPassword: encodePassword(administratorPassword),
    }),
  changeOwnPassword: (user, oldPassword, newPassword) =>
    put(`${BASE}/user`, { userName: user, oldPassword: encodePassword(oldPassword), newPassword: encodePassword(newPassword) }),
  assignRoles: (user, roles) => put(`${BASE}/assignRoleToUser?userName=${encodeURIComponent(user)}&roleNames=${tabs(roles)}`),
  removeRoles: (user, roles) => put(`${BASE}/removeRoleFromUser?userName=${encodeURIComponent(user)}&roleNames=${tabs(roles)}`),
  createRole: (name) => put(`${BASE}/createRole?roleName=${encodeURIComponent(name)}`),
  deleteRoles: (names) => put(`${BASE}/deleteRoles?roleNames=${tabs(names)}`),
  async getRolePermissions(signal) {
    const [map, roles] = await Promise.all([
      getJson(`${BASE}/logicalRoleMap?locale=${encodeURIComponent(navigator.language || 'en')}`, z.unknown(), signal),
      getJson(`${BASE}/roles`, list('roles'), signal),
    ]);
    return parseRolePermissions(map, roles);
  },
  setRolePermissions: (role, permissionIds) => put(`${BASE}/roleAssignments`, { assignments: [{ roleName: role, logicalRoles: permissionIds }] }),
  getMailConfig: async (signal) => parseMailConfig(await getJson('/emailconfig/getEmailConfig', z.unknown(), signal)),
  async setMailConfig(config) {
    const response = await send('PUT', '/emailconfig/setEmailConfig', { body: mailConfigBody(config), contentType: 'application/json' });
    if (response.status === 400 && (await response.text()).includes(SECRET_MOVED)) throw new ApiError(400, '/emailconfig/setEmailConfig', t('admin.mail.secretMoved'));
    if (!response.ok) throw new ApiError(response.status, '/emailconfig/setEmailConfig', t('common.errors.mailNotSaved', { status: response.status }));
  },
  async testMail(config) {
    const response = await send('PUT', '/emailconfig/sendEmailTest', { body: mailConfigBody(config), contentType: 'application/json', accept: 'text/plain' });
    if (response.status === 400 && (await response.clone().text()).includes(SECRET_MOVED)) return { ok: false, reason: t('admin.mail.secretMoved') };
    if (!response.ok) throw new ApiError(response.status, '/emailconfig/sendEmailTest', t('common.errors.mailTestFailed', { status: response.status }));
    return mailTestResult(await response.text());
  },
  getPdiStatus: async (signal) => parsePdiStatus(await getText(PDI_STATUS_PATH, signal, 'text/xml')),
  getInstalledPlugins: (signal) => getJson(PLUGIN_MANAGER_INSTALLED_PATH, installedPluginsSchema, signal),
  pluginActions: httpPluginActions,
  async getPdiRun(run, from, signal) {
    try {
      const [xml, job] = await Promise.all([
        getText(pdiRunPath(run, from), signal, 'text/xml'),
        // The state and log are worth showing without the entries.
        run.kind === 'job' ? getJson(pdiJobDetailsPath(run.id), pdiJobDetailsSchema, signal).catch(() => undefined) : undefined,
      ]);
      return { ...(await parsePdiRun(xml, run.kind)), entries: job?.entries };
    } catch (e) {
      // For a transformation it has dropped, Carte fails with a 500 and an error page. Its list knows better.
      if (!(e instanceof ApiError) || e.status < 500) throw e;
      const now = await httpAdminSource.getPdiStatus(signal).catch(() => null);
      if (!now || now.runs.some((r) => r.id === run.id)) throw e;
      throw new ApiError(404, pdiRunPath(run, from), 'The server no longer has this run.');
    }
  },
  refreshCache: async (path) => void (await getText(path, undefined, 'text/plain, text/html, */*')),
  async listSsoUsers(signal) {
    try {
      const body = await getJson(SSO_USERS, ssoUsers, signal);
      if (!body.enabled) return null;
      return body.users
        .map((u) => ({ name: u.name, roles: u.roles, idp: u.idp ?? null, email: u.email ?? null, lastSignIn: u.lastSignIn ?? null, tenantId: u.tenantId ?? null, objectId: u.objectId ?? null }))
        .sort((a, b) => a.name.localeCompare(b.name));
    } catch (e) {
      // No SSO plugin: the plugin path does not exist.
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }
  },
  removeSsoUser: (name) => sendOk('DELETE', `${SSO_USERS}/${encodeURIComponent(name)}`),
  async getSsoSettings(signal) {
    try {
      return toSsoSettings(await getJson(SSO_SETTINGS, ssoSettingsSchema, signal));
    } catch (e) {
      // No SSO plugin (404), or a plugin from before the settings screen.
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }
  },
  async saveSsoSettings(edit) {
    const response = await send('PUT', SSO_SETTINGS, { body: ssoSettingsBody(edit), contentType: 'application/json' });
    // The server's error page replaces error bodies: a mistake in the settings comes back as 200 {saved:false}.
    if (!response.ok) {
      const message =
        response.status === 409
          ? t('admin.sso.errors.stale')
          : response.status === 403
            ? t('admin.sso.errors.forbidden')
            : `${response.status} ${response.statusText}`.trim();
      throw new ApiError(response.status, SSO_SETTINGS, message);
    }
    const body = z
      .union([z.object({ saved: z.literal(false), problem: z.string() }), ssoSettingsSchema.extend({ saved: z.literal(true) })])
      .parse(await response.json());
    return body.saved ? { saved: true, settings: toSsoSettings(body) } : { saved: false, problem: body.problem };
  },
  async testSsoIssuer(request) {
    const response = await send('POST', `${SSO_SETTINGS}/test`, { body: JSON.stringify(request), contentType: 'application/json' });
    if (!response.ok) throw new ApiError(response.status, SSO_SETTINGS, t('admin.sso.test.notAUrl'));
    const body = z
      .object({ ok: z.boolean(), issuer: z.string().nullish(), checks: z.array(z.object({ id: z.string(), ok: z.boolean(), detail: z.string() })) })
      .parse(await response.json());
    return { ok: body.ok, checks: body.checks, issuer: body.issuer ?? ('issuerUri' in request ? request.issuerUri : null) };
  },
  async listMyTokens(signal) {
    try {
      const body = await getJson(
        TOKENS,
        z.object({ defaultDays: z.number(), maxDays: z.number(), maxPerUser: z.number(), tokens: z.array(tokenRow) }),
        signal,
      );
      return { defaultDays: body.defaultDays, maxDays: body.maxDays, maxPerUser: body.maxPerUser, tokens: body.tokens.map(toToken) };
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }
  },
  async createToken(name, days) {
    const response = await send('POST', TOKENS, { body: JSON.stringify({ name, days }), contentType: 'application/json' });
    // The server's error page replaces error bodies, so the status says what went wrong.
    if (!response.ok) {
      const message =
        response.status === 409
          ? t('shell.tokens.errors.limit')
          : response.status === 403
            ? t('shell.tokens.errors.signInAgain')
            : response.status === 400
              ? t('shell.tokens.errors.invalid')
              : `${response.status} ${response.statusText}`.trim();
      throw new ApiError(response.status, TOKENS, message);
    }
    const body = tokenRow.extend({ token: z.string() }).parse(await response.json());
    return { token: toToken(body), secret: body.token };
  },
  revokeToken: (id) => sendOk('DELETE', `${TOKENS}/${encodeURIComponent(id)}`),
  listTokensOf: async (user, signal) =>
    (await getJson(`${TOKENS}/all?user=${encodeURIComponent(user)}`, z.object({ tokens: z.array(tokenRow) }), signal)).tokens.map(toToken),
};

const Context = createContext<AdminSource>(httpAdminSource);

export function AdminSourceProvider({ source, children }: { source: AdminSource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

export const adminKeys = {
  all: ['admin'] as const,
  mail: ['admin', 'mail'] as const,
  permissions: ['admin', 'permissions'] as const,
  pdiStatus: ['admin', 'pdi-status'] as const,
  installedPlugins: ['admin', 'installed-plugins'] as const,
  pluginTokens: ['admin', 'plugin-tokens'] as const,
  ssoUsers: ['admin', 'sso-users'] as const,
  ssoSettings: ['admin', 'sso-settings'] as const,
  myTokens: ['admin', 'my-tokens'] as const,
  tokensOf: (user: string) => ['admin', 'tokens-of', user] as const,
  users: ['admin', 'users'] as const,
  roles: ['admin', 'roles'] as const,
  rolesOf: (user: string) => ['admin', 'rolesOf', user] as const,
  membersOf: (role: string) => ['admin', 'membersOf', role] as const,
  authenticationType: ['admin', 'authentication-type'] as const,
  systemRoles: ['admin', 'system-roles'] as const,
};

export const useAdminSource = () => useContext(Context);

export function useUsers() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.users, queryFn: ({ signal }) => s.listUsers(signal) });
}
export function useRoles() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.roles, queryFn: ({ signal }) => s.listRoles(signal) });
}
export function useRolesOf(user: string | null) {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.rolesOf(user ?? ''), queryFn: ({ signal }) => s.rolesOf(user!, signal), enabled: !!user });
}
export function useMembersOf(role: string | null) {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.membersOf(role ?? ''), queryFn: ({ signal }) => s.membersOf(role!, signal), enabled: !!role });
}

/** Users and roles can be changed here only when the repository keeps them (not LDAP or JDBC). */
export function useUsersEditable() {
  const s = useAdminSource();
  const q = useQuery({ queryKey: adminKeys.authenticationType, queryFn: ({ signal }) => s.authenticationType(signal), staleTime: Infinity });
  return { pending: q.isPending, editable: q.data == null || q.data === 'jackrabbit', provider: q.data ?? null };
}

export function useSystemRoles() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.systemRoles, queryFn: ({ signal }) => s.systemRoles(signal), staleTime: Infinity });
}

/** How many members each role has: one request per role, shared with the role's own member list. */
export function useMemberCounts(roles: string[]) {
  const s = useAdminSource();
  return useQueries({
    queries: roles.map((role) => ({ queryKey: adminKeys.membersOf(role), queryFn: ({ signal }: { signal: AbortSignal }) => s.membersOf(role, signal) })),
    combine: (results) => new Map(roles.map((r, i) => [r, results[i]?.data?.length] as const)),
  });
}

export function useSsoUsers() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.ssoUsers, queryFn: ({ signal }) => s.listSsoUsers(signal) });
}

export function useSsoSettings() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.ssoSettings, queryFn: ({ signal }) => s.getSsoSettings(signal) });
}

export function useMyTokens() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.myTokens, queryFn: ({ signal }) => s.listMyTokens(signal) });
}

export function useTokensOf(user: string | null) {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.tokensOf(user ?? ''), queryFn: ({ signal }) => s.listTokensOf(user!, signal), enabled: !!user });
}

export function useMailConfig() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.mail, queryFn: ({ signal }) => s.getMailConfig(signal) });
}

/** Refreshes every 10 seconds while shown, so running work moves on by itself. */
export function usePdiStatus() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.pdiStatus, queryFn: ({ signal }) => s.getPdiStatus(signal), refetchInterval: 10_000 });
}

export function useInstalledPlugins() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.installedPlugins, queryFn: ({ signal }) => s.getInstalledPlugins(signal) });
}

export function useRolePermissions() {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.permissions, queryFn: ({ signal }) => s.getRolePermissions(signal) });
}
