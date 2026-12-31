/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { PLUGIN_ROOT } from './http';
import type { PdiRun, PdiRunAction, PdiRunDetails, PdiStatus } from './pdi-status';
import type { InstalledPlugins, PluginActions } from './plugin-manager';
import type { DriversApi } from './connector-drivers';
import type { SamplePackage } from './sample-packages';
import { isEntraMultiTenant, type SsoPreset, type SsoProviderKind } from './sso-providers';

/*
 * Users and roles (/api/userroledao). Lists come back as {users: string | string[]} /
 * {roles: ...}. Bulk parameters are tab-separated query parameters. Passwords may be sent as
 * "ENC:" + base64 so they never appear as plain text in logs; the server decodes them.
 * Validation failures (weak password, existing user) come back as 400/403 with the reason in a
 * PUC_VALIDATION_ERROR_MESSAGE header.
 */

export const encodePassword = (password: string) => `ENC:${btoa(String.fromCharCode(...new TextEncoder().encode(password)))}`;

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
  /**
   * Permission id ("org.pentaho.scheduler.manage"), its localized name ("Schedule Content"), and what it allows in the
   * request's language when the server has a text for it (CWBA-852).
   */
  permissions: { id: string; label: string; description?: string; plugin?: { id: string; name: string } }[];
  /**
   * system: a role the server binds for itself (SysAdmin, its own system account's role) that isn't among the
   * roles people get, so Roles doesn't list it.
   */
  roles: { name: string; granted: string[]; immutable: boolean; system?: boolean }[];
}

const asList = <T,>(v: T | T[] | null | undefined): T[] => (v == null ? [] : Array.isArray(v) ? v : [v]);

export function parseRolePermissions(json: unknown, allRoles: string[] = []): RolePermissions {
  const o = (json ?? {}) as { assignments?: unknown; localizedRoleNames?: unknown };
  const listed = new Set(allRoles);
  const assignments = asList(o.assignments as Record<string, unknown> | Record<string, unknown>[]).map((a) => {
    const name = String(a.roleName);
    const immutable = a.immutable === true || a.immutable === 'true';
    const role = { name, granted: asList(a.logicalRoles as string | string[]).map(String), immutable };
    return immutable && listed.size > 0 && !listed.has(name) ? { ...role, system: true } : role;
  });
  const permissions = asList(o.localizedRoleNames as Record<string, unknown> | Record<string, unknown>[]).map((p) => {
    const description = typeof p.description === 'string' ? p.description.trim() : '';
    // CWBA-1114: a permission a plugin declares comes with its plugin, for its own column group
    const g = (p.group ?? null) as { pluginId?: unknown; pluginName?: unknown } | null;
    const plugin = g && typeof g.pluginId === 'string' && g.pluginId
      ? { id: g.pluginId, name: typeof g.pluginName === 'string' && g.pluginName ? g.pluginName : g.pluginId }
      : undefined;
    return {
      id: String(p.roleName),
      label: String(p.localizedName ?? p.roleName),
      ...(description ? { description } : {}),
      ...(plugin ? { plugin } : {}),
    };
  });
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

export const SSO_USERS = `${PLUGIN_ROOT}/helix-sso/api/users`;
export const SSO_SETTINGS = `${PLUGIN_ROOT}/helix-sso/api/settings`;

/** How an identity provider gets its client secret, as the server reports it: never the value. */
export type SsoSecret = { kind: 'none' } | { kind: 'value' } | { kind: 'env'; env: string } | /** a private key, set in the file */ { kind: 'key' };

/** One identity provider in sso.properties. */
export interface SsoProvider {
  id: string;
  displayName: string | null;
  /** False: no button on the sign-in page; its own sign-in address and bearer tokens still work. Missing = shown. */
  showOnSignIn?: boolean;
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
  /** CWBA-1389: refuse users whose groups give no role beyond the default one. Undefined = an older plugin. */
  requireMappedGroup?: boolean;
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

/** The body PUT sends: only what the server reads. */
export function ssoSettingsBody(edit: SsoSettingsEdit): string {
  return JSON.stringify({
    version: edit.version,
    registrations: edit.registrations.map((r) => ({
      id: r.id,
      displayName: r.displayName,
      showOnSignIn: r.showOnSignIn !== false,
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
      // CWBA-1389: only where the plugin reported it; left out, the server keeps what the file says
      ...(r.requireMappedGroup !== undefined ? { requireMappedGroup: r.requireMappedGroup } : {}),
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
export const TOKENS = `${PLUGIN_ROOT}/helix-sso/api/tokens`;
/** A token that may only run schedules now and list its user's schedules (CWBA-614). */
export const SCOPE_RUN_NOW = 'scheduler:run-now';

/** A personal access token as listed: never its value. */
export interface AccessTokenInfo {
  id: string;
  name: string;
  /** ISO times; expires null = never. */
  created: string | null;
  expires: string | null;
  lastUsed: string | null;
  /** What the token may be used for (CWBA-614); empty: whatever its user may do. */
  scopes?: string[];
  /** Only in the administrator's list. */
  user?: string;
}

/** The signed-in user's tokens and the limits for new ones. */
export interface MyAccessTokens {
  defaultDays: number;
  maxDays: number;
  maxPerUser: number;
  /** The scopes a new token may be limited to; empty when the server offers none. */
  scopes: string[];
  tokens: AccessTokenInfo[];
}

/** Password sign-ins locked after failed attempts (CWBA-1105): names trimmed and lower case, `until` ISO-8601. */
export interface SignInLocks {
  accounts: { name: string; until: string }[];
  addresses: { address: string; until: string }[];
}

export interface AdminSource {
  listUsers(signal?: AbortSignal): Promise<string[]>;
  listRoles(signal?: AbortSignal): Promise<string[]>;
  rolesOf(user: string, signal?: AbortSignal): Promise<string[]>;
  membersOf(role: string, signal?: AbortSignal): Promise<string[]>;
  createUser(name: string, password: string): Promise<void>;
  deleteUsers(names: string[]): Promise<void>;
  /** Locked password sign-ins; null when this user may not see them (CWBA-1105). */
  listSignInLocks?(signal?: AbortSignal): Promise<SignInLocks | null>;
  /** Unlocks an account (`name`) or an address. */
  unlockSignIn?(lock: { name: string } | { address: string }): Promise<void>;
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
  createToken(name: string, days: number, scopes?: string[]): Promise<{ token: AccessTokenInfo; secret: string }>;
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
  /** Customer-supplied connector drivers (CWBA-623); absent where the server has none to offer. */
  connectorDrivers?: DriversApi;
  /** One of them, with the log after line `from`. Not for React Query: log text must not stay in a cache. */
  getPdiRun(run: Pick<PdiRun, 'kind' | 'name' | 'id'>, from: number, signal?: AbortSignal): Promise<PdiRunDetails>;
  /** Stops, pauses, resumes or removes a run on this server (CWBA-169); PdiRunRefused when the list was out of date. */
  controlPdiRun(run: Pick<PdiRun, 'kind' | 'id'>, action: PdiRunAction): Promise<void>;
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
  /** CWBA-1123: the installed samples packages and their sample users (names and roles only). */
  samplePackages(signal?: AbortSignal): Promise<SamplePackage[]>;
}

/** The HTTP implementation, loaded with the first call (CWBA-597: it isn't needed for the first screen). */
const http = () => import('./admin-http').then((m) => m.httpAdminSource);

/** Every call loads the HTTP implementation first, then forwards. */
const pluginActions = new Proxy({} as PluginActions, {
  get: (_, name) => (...args: unknown[]) => http().then((source) => (source.pluginActions[name as keyof PluginActions] as (...a: unknown[]) => unknown)(...args)),
});
const connectorDrivers = new Proxy({} as DriversApi, {
  get: (_, name) => (...args: unknown[]) =>
    http().then((source) => (source.connectorDrivers![name as keyof DriversApi] as (...a: unknown[]) => unknown)(...args)),
});
export const httpAdminSource = new Proxy({} as AdminSource, {
  get: (_, name) =>
    name === 'pluginActions'
      ? pluginActions
      : name === 'connectorDrivers'
        ? connectorDrivers
        : (...args: unknown[]) => http().then((source) => (source[name as keyof AdminSource] as (...a: unknown[]) => unknown)(...args)),
});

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
  signInLocks: ['admin', 'sign-in-locks'] as const,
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
export function useSignInLocks() {
  const s = useAdminSource();
  return useQuery({
    queryKey: adminKeys.signInLocks,
    queryFn: ({ signal }) => (s.listSignInLocks ? s.listSignInLocks(signal) : Promise.resolve(null)),
    refetchInterval: 60_000,
  });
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

/** helix-sso's settings; pass enabled = false when the plugin isn't installed, so nothing is asked (CWBA-844). */
export function useSsoSettings(enabled = true) {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.ssoSettings, queryFn: ({ signal }) => s.getSsoSettings(signal), enabled });
}

/** The caller's access tokens from helix-sso; pass enabled = false when the plugin isn't installed (CWBA-844). */
export function useMyTokens(enabled = true) {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.myTokens, queryFn: ({ signal }) => s.listMyTokens(signal), enabled });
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

export function useRolePermissions(enabled = true) {
  const s = useAdminSource();
  return useQuery({ queryKey: adminKeys.permissions, queryFn: ({ signal }) => s.getRolePermissions(signal), enabled });
}
