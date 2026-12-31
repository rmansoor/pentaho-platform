/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { ApiError, getJson, getText, send, sendOk } from './http';
import { parsePdiRun, pdiJobDetailsPath, pdiJobDetailsSchema, parsePdiStatus, PDI_STATUS_PATH, pdiRunActionPath, PdiRunRefused, pdiRunPath, PDI_RUN_STATES_PATH, pdiRunStatesSchema, refusalOf, withServerStates } from './pdi-status';
import { httpPluginActions, installedPluginsSchema, PLUGIN_MANAGER_INSTALLED_PATH } from './plugin-manager';
import { httpDriversApi } from './connector-drivers';
import { fetchSamplePackages } from './sample-packages';
import { EMPTY_PRESET, toProviderKind } from './sso-providers';
import { t } from '../i18n';
import { encodePassword, mailConfigBody, mailTestResult, parseMailConfig, parseRolePermissions, SECRET_MOVED, ssoSettingsBody, SSO_SETTINGS, SSO_USERS, TOKENS } from './admin';
import type { AccessTokenInfo, AdminSource, SsoSettings } from './admin';

/*
 * The HTTP implementation of AdminSource (CWBA-597). It loads with the first call, not in the console's
 * first download: ./admin.ts's httpAdminSource forwards each call here. The APIs are described in ./admin.ts.
 */

const list = (key: 'users' | 'roles') =>
  z.object({ [key]: z.union([z.string(), z.array(z.string())]).nullish() }).transform((o) => {
    const v = (o as Record<string, string | string[] | null | undefined>)[key];
    return v == null ? [] : Array.isArray(v) ? v : [v];
  });

const lockUntil = z.object({ until: z.string() });
const signInLocksSchema = z.object({
  accounts: z.array(lockUntil.extend({ name: z.string() })),
  addresses: z.array(lockUntil.extend({ address: z.string() })),
});
const tabs = (names: string[]) => encodeURIComponent(names.join('\t'));
async function put(path: string, body?: unknown) {
  const response = await send('PUT', path, body === undefined ? {} : { body: JSON.stringify(body), contentType: 'application/json' });
  if (!response.ok) {
    const reason = response.headers.get('PUC_VALIDATION_ERROR_MESSAGE');
    throw new ApiError(response.status, path, reason || `${response.status} ${response.statusText}`.trim());
  }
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
      requireMappedGroup: z.boolean().nullish(),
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
      requireMappedGroup: r.requireMappedGroup ?? undefined,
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

const tokenRow = z.object({
  id: z.string(),
  name: z.string().nullish(),
  created: z.string().nullish(),
  expires: z.string().nullish(),
  lastUsed: z.string().nullish(),
  scopes: z.array(z.string()).nullish(),
  user: z.string().optional(),
});
const toToken = (r: z.infer<typeof tokenRow>): AccessTokenInfo => ({
  id: r.id,
  name: r.name ?? '',
  created: r.created ?? null,
  expires: r.expires ?? null,
  lastUsed: r.lastUsed ?? null,
  ...(r.scopes?.length ? { scopes: r.scopes } : {}),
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

const BASE = '/userroledao';

export const httpAdminSource: AdminSource = {
  samplePackages: (signal) => fetchSamplePackages(signal),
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
  listSignInLocks: async (signal) => {
    try {
      return await getJson('/sign-in-locks', signInLocksSchema, signal);
    } catch (e) {
      if (e instanceof ApiError && e.status === 403) return null;
      throw e;
    }
  },
  unlockSignIn: (lock) =>
    sendOk('DELETE', 'name' in lock ? `/sign-in-locks/accounts?name=${encodeURIComponent(lock.name)}` : `/sign-in-locks/addresses?address=${encodeURIComponent(lock.address)}`),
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
  getPdiStatus: async (signal) => {
    const [xml, states] = await Promise.all([
      getText(PDI_STATUS_PATH, signal, 'text/xml'),
      getJson(PDI_RUN_STATES_PATH, pdiRunStatesSchema, signal).catch(() => null),
    ]);
    return withServerStates(parsePdiStatus(xml), states);
  },
  getInstalledPlugins: (signal) => getJson(PLUGIN_MANAGER_INSTALLED_PATH, installedPluginsSchema, signal),
  pluginActions: httpPluginActions,
  async controlPdiRun(run, action) {
    const path = pdiRunActionPath(run, action);
    // the server refuses a change without it: a page on another site can't send it without asking the server first
    const response = await send('POST', path, { accept: 'application/json', headers: { 'X-Requested-With': 'helix-console' } });
    if (response.ok) return;
    const body = (await response.json().catch(() => ({}))) as { error?: unknown; message?: unknown };
    const message = typeof body.message === 'string' ? body.message : `${response.status} ${response.statusText}`.trim();
    if (response.status === 404 || response.status === 409) throw new PdiRunRefused(response.status, path, refusalOf(body.error), message);
    throw new ApiError(response.status, path, message);
  },
  connectorDrivers: httpDriversApi,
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
        z.object({ defaultDays: z.number(), maxDays: z.number(), maxPerUser: z.number(), scopes: z.array(z.string()).nullish(), tokens: z.array(tokenRow) }),
        signal,
      );
      return { defaultDays: body.defaultDays, maxDays: body.maxDays, maxPerUser: body.maxPerUser, scopes: body.scopes ?? [], tokens: body.tokens.map(toToken) };
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }
  },
  async createToken(name, days, scopes) {
    const response = await send('POST', TOKENS, {
      body: JSON.stringify(scopes?.length ? { name, days, scopes } : { name, days }),
      contentType: 'application/json',
    });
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
