/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ApiError } from '../http';
import type { SamplePackage } from '../sample-packages';
import { t } from '../../i18n';
import { MAIL_SECRETS, sameMailDestination, parseMailConfig, parseRolePermissions, type AccessTokenInfo, type AdminSource, type MailConfig, SAVED_SECRET, type SsoProvider, type SsoSecret, type SignInLocks, type SsoSettings, type SsoUser } from '../admin';
import { EMPTY_PRESET, PRESET_CLAIMS, PRESET_FIELDS, REQUIRED_FIELDS, isEntraMultiTenant, presetIssuer } from '../sso-providers';
import { parsePdiStatus, pdiRunActionPath, pdiRunEnded, PdiRunRefused, type PdiRun, type PdiRunDetails, type PdiStep } from '../pdi-status';
import type { InstalledPlugins, LegacyDashboards, PluginActions, SamplesState } from '../plugin-manager';
import { createFixturePluginActions, type FixturePortal } from './plugin-fixture';

const pdiStep = (name: string, status: string, rows: number, seconds: number, more: Partial<PdiStep> = {}): PdiStep => ({
  name, copy: 0, status, read: rows, written: rows, input: 0, output: 0, updated: 0, rejected: 0, errors: 0, seconds, speed: seconds ? String(Math.round(rows / seconds)) : '-', ...more,
});

/** The sample's runs, opened: their steps, and a log that comes once. */
function samplePdiRun(id: string, from: number): PdiRunDetails {
  const run = parsePdiStatus(SAMPLE_PDI_STATUS_XML).runs.find((r) => r.id === id);
  if (!run) throw new ApiError(404, id, 'No such run.');
  const at = (run.logDate ?? '').replace(/\.\d+$/, '');
  const failed = run.state === 'failed';
  const log = [`${at} - ${run.name} - ${run.kind === 'job' ? 'Start of job execution' : 'Dispatching started for transformation'}`];
  if (failed) log.push(`${at} - Update dimension.0 - ERROR (version 11.1) : ${run.error}`);
  if (run.state === 'finished') log.push(`${at} - ${run.name} - Job execution finished`);
  return {
    ...run,
    steps:
      run.kind === 'job'
        ? []
        : [
            pdiStep('Read customers', 'Finished', 48210, 9.1, { read: 0, input: 48210 }),
            pdiStep('Sort rows', failed ? 'Finished' : 'Running', 41007, 31.4),
            pdiStep('Update dimension', failed ? 'Stopped' : 'Running', failed ? 0 : 40960, failed ? 0.2 : 31.2, failed ? { errors: 1 } : { updated: 40960 }),
          ],
    entries:
      run.kind === 'job'
        ? [
            { name: 'Start', copy: 0, execution: 1, state: 'finished', started: '2026-11-28T02:00:00Z', ms: 2, result: true, errors: 0 },
            { name: 'Load orders', copy: 0, execution: 1, state: 'finished', started: '2026-11-28T02:00:00Z', ms: 3400, result: true, errors: 0 },
            { name: 'Check rows', copy: 0, execution: 3, state: 'finished', started: '2026-11-28T02:00:04Z', ms: 1100, result: false, errors: 0 },
          ]
        : undefined,
    log: from ? '' : `${log.join('\n')}\n`,
    nextLine: 43,
  };
}

/** What GET /kettle/status?xml=Y returns on a server with a few runs (Kettle's own layout). */
export const SAMPLE_PDI_STATUS_XML = `<?xml version="1.0" encoding="UTF-8"?>
<serverstatus>
<statusdesc>Online</statusdesc>
<memory_free>412090368</memory_free>
<memory_total>1073741824</memory_total>
<cpu_cores>8</cpu_cores>
<cpu_process_time>51230000000</cpu_process_time>
<uptime>273900000</uptime>
<thread_count>164</thread_count>
<load_avg>1.42</load_avg>
<os_name>Linux</os_name>
<os_version>6.8.0</os_version>
<os_arch>amd64</os_arch>
  <transstatuslist>
    <transstatus>
  <transname>Load sales &amp; returns</transname>
  <id>0b1c7a8e-3f5d-4a21-9c1e-6d2f3b4a5c6d</id>
  <status_desc>Running</status_desc>
  <error_desc/>
  <log_date>2026/11/28 16:02:11.318</log_date>
  <paused>N</paused>
  <stepstatuslist>
  </stepstatuslist>
  <first_log_line_nr>0</first_log_line_nr>
  <last_log_line_nr>0</last_log_line_nr>
  <logging_string><![CDATA[]]></logging_string>
</transstatus>
    <transstatus>
  <transname>Customer dimension</transname>
  <id>7e2d1f00-1111-4c4c-8888-0a0b0c0d0e0f</id>
  <status_desc>Finished (with errors)</status_desc>
  <error_desc>Table "dim_customer" not found</error_desc>
  <log_date>2026/11/28 15:40:02.004</log_date>
  <paused>N</paused>
</transstatus>
  </transstatuslist>
  <jobstatuslist>
    <jobstatus>
  <jobname>Nightly warehouse</jobname>
  <id>c3a9e2b1-2222-4d4d-9999-1a2b3c4d5e6f</id>
  <status_desc>Finished</status_desc>
  <error_desc/>
  <log_date>2026/11/28 02:00:05.771</log_date>
</jobstatus>
  </jobstatuslist>
</serverstatus>
`;

/** The sample install's users and roles. */
const USERS: Record<string, string[]> = {
  admin: ['Administrator'],
  suzy: ['Power User'],
  pat: ['Business Analyst'],
  tiffany: ['Report Author'],
  bob: ['Report Author'],
};
const ROLES = ['Administrator', 'Business Analyst', 'Power User', 'Report Author', 'Schedule Power User'];

/** SSO users as the Helix SSO plugin lists them, for tests that install it. */
export const SAMPLE_SSO_USERS: SsoUser[] = [
  { name: 'alice', roles: ['Business Analyst', 'Authenticated'], idp: 'keycloak', email: 'alice@example.test', lastSignIn: '2026-12-07T13:57:00Z' },
  { name: 'carol', roles: ['Administrator', 'Authenticated'], idp: 'keycloak', email: null, lastSignIn: null },
];

/** Single sign-on settings as the plugin reports them, for tests that install it. */
export const SAMPLE_SSO_SETTINGS: SsoSettings = {
  version: 'v1',
  registrations: [
    {
      id: 'keycloak',
      displayName: 'Company sign-in',
      issuerUri: 'https://idp.example.com/realms/helix',
      provider: 'oidc',
      issuerUriOverride: 'https://idp.example.com/realms/helix',
      preset: EMPTY_PRESET,
      userNameClaim: null,
      groupsClaim: null,
      effectiveUserNameClaim: 'preferred_username',
      effectiveGroupsClaim: 'groups',
      allowedDomains: [],
      allowedTenants: [],
      trustUnverifiedEmail: false,
      requireMappedGroup: false,
      roleMap: [],
      clientId: 'helix-server',
      scopes: ['openid', 'profile', 'email'],
      bearerAudience: null,
      secret: { kind: 'env', env: 'HELIX_SSO_KEYCLOAK_SECRET' },
      serviceAccounts: 0,
    },
  ],
  roleMap: [{ group: 'helix-admins', roles: ['Administrator'] }],
  defaultRole: 'Authenticated',
  autoRedirect: false,
};

/**
 * `sso`: the SSO plugin's users, or null (the default) when the plugin is not installed.
 * `ssoSettings`: its settings screen (null by default). Saving checks what the server checks first:
 * automatic redirect needs exactly one provider, an environment variable must be set (only
 * `HELIX_SSO_KEYCLOAK_SECRET` and `NEW_SECRET` are), a preset needs its fields, Google its allowed
 * domains and multi-tenant Entra its allowed tenants.
 * `tokens`: the signed-in user's name when the plugin offers access tokens (off by default).
 */
/** What a server with Studio Reporting from the Plugin Manager, a failed plugin and a pending change lists. */
export const SAMPLE_INSTALLED_PLUGINS: InstalledPlugins = {
  restartNeeded: true,
  plugins: [
    { id: 'helix-prompt-libs', name: 'Report prompt libraries', version: '11.1.0.0-SNAPSHOT', builtIn: true, status: 'running', origin: 'helix' },
    // the platform's own parts: hidden unless asked for (CWBA-761)
    {
      id: 'common-ui', name: 'Common UI', version: '11.1.0.0-SNAPSHOT', builtIn: true, status: 'running',
      part: true, origin: 'helix',
    },
    { id: 'data-access', name: 'Pentaho Data Access', version: null, builtIn: true, status: 'running', part: true, origin: 'helix' },
    { id: 'old-reports', name: 'old-reports', version: null, builtIn: true, status: 'disabled', origin: 'added' },
    {
      id: 'sales-widgets', name: 'sales-widgets', builtIn: true, status: 'failed', origin: 'added',
      reason: 'PluginManager.ERROR_0011 - Failed to register plugin sales-widgets (caused by java.lang.ClassNotFoundException: org.example.SalesWidget)',
      reasonCode: 'class-missing', reasonSubject: 'org.example.SalesWidget',
    },
    {
      id: 'studio-pipelines', name: 'Studio Pipelines', version: '0.3.0', vendor: 'Helix', kind: 'both', license: 'none',
      builtIn: false, status: 'restart-needed', origin: 'package',
    },
    {
      id: 'studio-reporting', name: 'Studio Reporting', version: '0.2.0', vendor: 'Helix', kind: 'server', license: 'helix.studio-reporting',
      builtIn: false, status: 'running', source: 'upload:studio-reporting-0.2.0.hpk', origin: 'package',
      sha256: '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08', installedAt: '2026-12-22T10:00:00Z', installedBy: 'admin',
      data: ['solution:public/studio-reporting', 'system:studio-reporting/settings'], canRollBack: true, previousVersion: '0.1.0',
    },
    { id: 'helix-sso', name: 'Helix SSO', version: '1.0.0', vendor: 'Helix', kind: 'server', builtIn: false, status: 'running', signIn: true, canRollBack: true },
  ],
  pending: [{ id: 'studio-pipelines', action: 'install', version: '0.3.0', stagedBy: 'admin', stagedAt: '2026-12-22T09:00:00Z' }],
};

/**
 * CWBA-1123: the three samples packages as a demo server has them (packages.properties): the mock app shows Sample
 * users… with these; a test passes its own, or none.
 */
export const DEMO_SAMPLE_PACKAGES: SamplePackage[] = [
  ['samples-meridian-health', 'Meridian Health'],
  ['samples-flowboard-saas', 'Flowboard SaaS'],
  ['samples-retail', 'Retail'],
].map(([id, business]) => ({
  id: id!,
  version: '1.0.0',
  business: business!,
  sampleUsers:
    id === 'samples-meridian-health'
      ? [
          { name: 'power', roles: ['Power User', 'Regional Manager West'] },
          { name: 'analyst', roles: ['Business Analyst', 'Regional Manager Midwest'] },
          { name: 'author', roles: ['Report Author', 'Finance'] },
          { name: 'viewer', roles: [] },
          { name: 'regional', roles: ['Regional Analyst'] },
        ]
      : [
          { name: 'power', roles: ['Power User'] },
          { name: 'analyst', roles: ['Business Analyst'] },
          { name: 'author', roles: ['Report Author'] },
          { name: 'viewer', roles: [] },
        ],
}));

export function createFixtureAdminSource(
  options: { plugins?: InstalledPlugins; legacyDashboards?: LegacyDashboards; portal?: FixturePortal; sso?: SsoUser[] | null; signInLocks?: SignInLocks | null; tokens?: string | null; ssoSettings?: SsoSettings | null; authenticationType?: string | null; mail?: Record<string, unknown>; samplePackages?: SamplePackage[]; samplesStates?: Record<string, SamplesState> } = {},
): AdminSource & {
  passwords: Map<string, string>;
  /** Plugin Manager calls, in order. */
  pluginActions: PluginActions & { calls: string[] };
  savedMail: () => MailConfig;
  tokenValues: Map<string, string>;
  /** Secrets the fixture has stored, by provider id: the server's file, which the screen never reads. */
  ssoSecrets: Map<string, string>;
  /** The caches cleared, in order. */
  refreshed: string[];
} {
  const refreshed: string[] = [];
  // CWBA-169: runs stopped, paused, resumed (a changed part) or removed (null)
  const pdiChanged = new Map<string, Partial<PdiRun> | null>();
  let ssoSettings = options.ssoSettings == null ? null : structuredClone(options.ssoSettings);
  let ssoVersion = 1;
  const ssoSecrets = new Map<string, string>();
  const tokenOwner = options.tokens ?? null;
  const tokens: AccessTokenInfo[] = [];
  const tokenValues = new Map<string, string>();
  let tokenSeq = 0;
  // locked password sign-ins (CWBA-1105); null: the user may not see them
  const locks = options.signInLocks === null ? null : structuredClone(options.signInLocks ?? { accounts: [], addresses: [] });
  const sso = options.sso == null ? null : new Map(options.sso.map((u) => [u.name, structuredClone(u)]));
  const users = new Map(Object.entries(structuredClone(USERS)));
  const roles = new Set(ROLES);
  const passwords = new Map<string, string>([['admin', 'password']]);
  const pluginState = {
    current: structuredClone(options.plugins ?? SAMPLE_INSTALLED_PLUGINS),
    legacy: options.legacyDashboards == null ? undefined : structuredClone(options.legacyDashboards),
    portal: options.portal == null ? undefined : structuredClone(options.portal),
    samples: options.samplesStates == null ? undefined : structuredClone(options.samplesStates),
  };
  const pluginActions = createFixturePluginActions(pluginState, passwords);
  const PERMS = [
    ['org.pentaho.repository.read', 'Read Content'],
    ['org.pentaho.repository.create', 'Create Content'],
    ['org.pentaho.repository.execute', 'Execute'],
    ['org.pentaho.scheduler.manage', 'Schedule Content'],
    ['org.pentaho.security.publish', 'Publish Content'],
    ['org.pentaho.security.administerSecurity', 'Administer Security'],
    ['org.pentaho.scheduler.execute', 'Execute Schedules'],
    ['org.pentaho.platform.dataaccess.datasource.security.manage', 'Manage Data Sources'],
    ['org.pentaho.platform.dataaccess.dataset.security.certify', 'Certify Datasets'],
    ['org.pentaho.studio.reporting.writeQueries', 'Write Report Queries'],
    ['org.pentaho.repository.use-shared-connections', 'Use Shared Connections'],
    ['org.pentaho.helix.plugins.manage', 'Manage Plugins'],
    ['org.pentaho.helix.branding.manage', 'Manage Branding'],
  ];
  const LOCKED = new Set(['Administrator', 'SysAdmin']);
  const grants = new Map<string, string[]>([
    ['Administrator', PERMS.map(([id]) => id!)],
    // as on a real server: the role of its own system account, bound and locked, but not a role people get
    ['SysAdmin', PERMS.map(([id]) => id!)],
    ['Authenticated', ['org.pentaho.repository.read']],
    ['Business Analyst', ['org.pentaho.security.publish']],
    ['Power User', ['org.pentaho.repository.read', 'org.pentaho.repository.create', 'org.pentaho.scheduler.manage']],
  ]);
  let mail: MailConfig = parseMailConfig(options.mail ?? { authenticate: true, smtpPort: 25, smtpProtocol: 'smtp', authMechanism: 'basic', debug: false });
  const need = (user: string) => {
    const r = users.get(user);
    if (!r) throw new ApiError(404, user, `No user ${user}`);
    return r;
  };

  return {
    ssoSecrets,
    tokenValues,
    passwords,
    savedMail: () => mail,
    authenticationType: async () => (options.authenticationType === undefined ? 'jackrabbit' : options.authenticationType),
    // CWBA-1123: no samples package unless the test installs some
    samplePackages: async () => options.samplePackages ?? [],
    systemRoles: async () => ['Administrator', 'Anonymous', 'Authenticated'],
    listSignInLocks: async () => (locks ? structuredClone(locks) : null),
    async unlockSignIn(lock) {
      if (!locks) throw new ApiError(403, '/pentaho/api/sign-in-locks', '403 Forbidden');
      const before = locks.accounts.length + locks.addresses.length;
      if ('name' in lock) locks.accounts = locks.accounts.filter((a) => a.name !== lock.name);
      else locks.addresses = locks.addresses.filter((a) => a.address !== lock.address);
      if (locks.accounts.length + locks.addresses.length === before) throw new ApiError(404, '/pentaho/api/sign-in-locks', '404 Not Found');
    },
    listUsers: async () => [...users.keys()].sort(),
    listRoles: async () => [...roles].sort(),
    rolesOf: async (user) => [...need(user)],
    membersOf: async (role) => [...users].filter(([, r]) => r.includes(role)).map(([u]) => u).sort(),
    async createUser(name, password) {
      if (users.has(name)) throw new ApiError(400, name, 'A user with that name already exists.');
      users.set(name, []);
      passwords.set(name, password);
    },
    async deleteUsers(names) {
      names.forEach((n) => users.delete(n));
    },
    async setPassword(user, password, administratorPassword) {
      need(user);
      if (administratorPassword !== passwords.get('admin')) throw new ApiError(403, user, 'The administrator password is incorrect.');
      passwords.set(user, password);
    },
    async changeOwnPassword(user, oldPassword, newPassword) {
      // As the server answers: 403 for a wrong current password, 400 with its rule for a refused new one.
      if (passwords.get(user) !== oldPassword) throw new ApiError(403, user, 'Forbidden');
      if (newPassword.length < 3) throw new ApiError(400, user, 'Passwords need at least 3 characters.');
      passwords.set(user, newPassword);
    },
    async assignRoles(user, add) {
      const r = need(user);
      add.forEach((role) => !r.includes(role) && r.push(role));
    },
    async removeRoles(user, remove) {
      users.set(user, need(user).filter((role) => !remove.includes(role)));
    },
    async createRole(name) {
      if (roles.has(name)) throw new ApiError(400, name, 'A role with that name already exists.');
      roles.add(name);
    },
    async getRolePermissions() {
      return parseRolePermissions(
        {
          assignments: [...grants].map(([roleName, logicalRoles]) => ({ roleName, logicalRoles, immutable: LOCKED.has(roleName) })),
          localizedRoleNames: PERMS.map(([roleName, localizedName]) => ({ roleName, localizedName })),
        },
        [...roles],
      );
    },
    async setRolePermissions(role, ids) {
      if (LOCKED.has(role)) throw new ApiError(403, role, `The ${role} role cannot be changed.`);
      grants.set(role, [...ids]);
    },
    // As the server does: saved secrets go out as SAVED_SECRET, and SAVED_SECRET coming back keeps them.
    getMailConfig: async () => {
      const out = structuredClone(mail);
      for (const k of MAIL_SECRETS) if (out[k]) out[k] = SAVED_SECRET;
      return out;
    },
    async setMailConfig(config) {
      if (MAIL_SECRETS.some((k) => config[k] === SAVED_SECRET) && !sameMailDestination(config, mail)) {
        throw new ApiError(400, '/emailconfig/setEmailConfig', t('admin.mail.secretMoved'));
      }
      const next = structuredClone(config);
      for (const k of MAIL_SECRETS) if (next[k] === SAVED_SECRET) next[k] = mail[k];
      mail = next;
    },
    // A host named "smtp.example.com" works; anything else fails, as an unreachable server does, with its words.
    testMail: async (config) =>
      MAIL_SECRETS.some((k) => config[k] === SAVED_SECRET) && !sameMailDestination(config, mail)
        ? { ok: false, reason: t('admin.mail.secretMoved') }
        : config.smtpHost === 'smtp.example.com'
        ? { ok: true }
        : { ok: false, reason: `Couldn't connect to host, port: ${config.smtpHost}, ${config.smtpPort}; timeout -1` },
    async getPdiStatus() {
      const status = parsePdiStatus(SAMPLE_PDI_STATUS_XML);
      status.runs = status.runs.flatMap((r) => {
        const changed = pdiChanged.get(r.id);
        return changed === null ? [] : [{ ...r, ...changed }];
      });
      return status;
    },
    // CWBA-169: the server's rules
    async controlPdiRun(run, action) {
      const path = pdiRunActionPath(run, action);
      const now = (await this.getPdiStatus()).runs.find((r) => r.id === run.id);
      if (!now) throw new PdiRunRefused(404, path, 'run_gone', 'This server has no such run any more.');
      const ended = pdiRunEnded(now);
      if (action === 'remove') {
        if (!ended) throw new PdiRunRefused(409, path, 'run_active', 'The run hasn’t ended yet. Stop it first.');
        pdiChanged.set(run.id, null);
      } else if (ended) {
        throw new PdiRunRefused(409, path, 'run_ended', 'The run has already ended.');
      } else if (action === 'stop') {
        pdiChanged.set(run.id, { status: 'Stopped', state: 'stopped', paused: false });
      } else if (action === 'pause') {
        if (now.paused) throw new PdiRunRefused(409, path, 'already_paused', 'The run is already paused.');
        pdiChanged.set(run.id, { status: 'Paused', paused: true });
      } else {
        if (!now.paused) throw new PdiRunRefused(409, path, 'not_paused', 'The run isn’t paused.');
        pdiChanged.set(run.id, { status: 'Running', paused: false });
      }
    },
    getInstalledPlugins: async () => structuredClone(pluginState.current),
    pluginActions,
    getPdiRun: async (run, from) => samplePdiRun(run.id, from),
    refreshed,
    // A path with "broken" in it fails, like a cache whose plugin errors.
    async refreshCache(path) {
      if (path.includes('broken')) throw new ApiError(500, path, '500 Internal Server Error');
      refreshed.push(path);
    },
    listMyTokens: async () =>
      tokenOwner == null
        ? null
        : { defaultDays: 90, maxDays: 365, maxPerUser: 3, scopes: ['scheduler:run-now'], tokens: tokens.filter((x) => x.user === tokenOwner).map(({ user: _u, ...x }) => ({ ...x })) },
    async createToken(name, days, scopes) {
      if (tokenOwner == null) throw new ApiError(404, 'tokens', 'No tokens');
      if (tokens.filter((x) => x.user === tokenOwner).length >= 3) throw new ApiError(409, 'tokens', 'You already have 3 access tokens. Revoke one before making another.');
      const id = `t${++tokenSeq}`;
      const created = new Date('2026-12-08T10:00:00Z');
      const token: AccessTokenInfo = { id, name, created: created.toISOString(), expires: new Date(created.getTime() + days * 864e5).toISOString(), lastUsed: null, ...(scopes?.length ? { scopes } : {}), user: tokenOwner };
      tokens.push(token);
      const secret = `hlx_fixture${id}`;
      tokenValues.set(id, secret);
      const { user: _u, ...shown } = token;
      return { token: shown, secret };
    },
    async revokeToken(id) {
      const i = tokens.findIndex((x) => x.id === id);
      if (i < 0) throw new ApiError(404, id, 'No such token');
      tokens.splice(i, 1);
    },
    listTokensOf: async (user) => tokens.filter((x) => x.user === user).map((x) => ({ ...x })),
    getSsoSettings: async () => (ssoSettings ? structuredClone(ssoSettings) : null),
    async saveSsoSettings(edit) {
      if (!ssoSettings) throw new ApiError(404, 'settings', 'No SSO plugin');
      if (edit.version !== ssoSettings.version) throw new ApiError(409, 'settings', 'The settings changed since this page loaded.');
      // as the server: only the providers shown on sign-in count; with none shown the page shows the password form
      if (edit.autoRedirect && edit.registrations.filter((r) => r.showOnSignIn !== false).length > 1)
        return { saved: false, problem: 'sso.properties: sso.auto-redirect=true needs exactly one identity provider shown on the sign-in page' };
      const before = new Map(ssoSettings.registrations.map((r) => [r.id, r]));
      const registrations: SsoProvider[] = [];
      for (const r of edit.registrations) {
        if (r.secret.kind === 'env' && !['HELIX_SSO_KEYCLOAK_SECRET', 'NEW_SECRET'].includes(r.secret.env))
          return { saved: false, problem: `sso.properties: sso.registration.${r.id}.client-secret names environment variable ${r.secret.env}, which is not set` };
        const secret: SsoSecret =
          r.secret.kind === 'keep' ? (before.get(r.id)?.secret ?? { kind: 'none' }) : r.secret.kind === 'env' ? { kind: 'env', env: r.secret.env } : { kind: r.secret.kind };
        const prefix = `sso.properties: sso.registration.${r.id}.`;
        const missing = REQUIRED_FIELDS[r.provider].find((f) => !r.preset[f]?.trim());
        if (missing) return { saved: false, problem: `${prefix}${missing} is required for this provider` };
        if (r.provider === 'google' && r.allowedDomains.length === 0)
          return { saved: false, problem: `${prefix}allowed-domains is required for Google sign-in` };
        if (isEntraMultiTenant(r.provider, r.preset) && r.allowedTenants.length === 0)
          return { saved: false, problem: `${prefix}allowed-tenants is required with a multi-tenant Microsoft Entra issuer` };
        const override = r.provider === 'oidc' ? r.issuerUri : r.issuerUriOverride;
        const issuer = override || presetIssuer(r.provider, r.preset);
        if (!issuer) return { saved: false, problem: `${prefix}issuer-uri is required` };
        if (r.secret.kind === 'value') ssoSecrets.set(r.id, r.secret.value);
        const used = PRESET_FIELDS[r.provider];
        registrations.push({
          id: r.id,
          displayName: r.displayName,
          // as the server: an older screen that doesn't send it keeps what was there
          showOnSignIn: r.showOnSignIn ?? before.get(r.id)?.showOnSignIn ?? true,
          issuerUri: issuer,
          provider: r.provider,
          issuerUriOverride: override || null,
          preset: Object.fromEntries(Object.entries(r.preset).map(([k, v]) => [k, used.includes(k as keyof typeof r.preset) ? v : null])) as typeof r.preset,
          userNameClaim: r.userNameClaim,
          groupsClaim: r.groupsClaim,
          effectiveUserNameClaim: r.userNameClaim ?? PRESET_CLAIMS[r.provider]?.userName ?? 'preferred_username',
          effectiveGroupsClaim: r.groupsClaim ?? PRESET_CLAIMS[r.provider]?.groups ?? 'groups',
          allowedDomains: [...r.allowedDomains],
          allowedTenants: [...r.allowedTenants],
          // as the server: kept as they were when the screen doesn't send them
          ...(isEntraMultiTenant(r.provider, r.preset) && r.tenantDomains
            ? { tenantDomains: structuredClone(r.tenantDomains), allowUnlistedDomains: r.allowUnlistedDomains ?? false }
            : { tenantDomains: before.get(r.id)?.tenantDomains, allowUnlistedDomains: before.get(r.id)?.allowUnlistedDomains }),
          tenantRoleMaps: before.get(r.id)?.tenantRoleMaps,
          trustUnverifiedEmail: r.trustUnverifiedEmail,
          requireMappedGroup: r.requireMappedGroup ?? false,
          clientId: r.clientId,
          scopes: r.scopes,
          bearerAudience: r.bearerAudience,
          secret,
          serviceAccounts: before.get(r.id)?.serviceAccounts ?? 0,
          roleMap: edit.roleMap.filter((m) => m.scope === r.id).map(({ group, roles }) => ({ group, roles: [...roles] })),
        });
      }
      const globalMap = edit.roleMap.filter((m) => m.scope == null).map(({ group, roles }) => ({ group, roles: [...roles] }));
      ssoSettings = { version: `v${++ssoVersion}`, registrations, roleMap: globalMap, defaultRole: edit.defaultRole, autoRedirect: edit.autoRedirect };
      return { saved: true, settings: structuredClone(ssoSettings) };
    },
    // An issuer on idp.example.com, Google or Microsoft answers; anything else cannot be reached.
    testSsoIssuer: async (request) => {
      const issuerUri = 'issuerUri' in request ? request.issuerUri : presetIssuer(request.provider, request.preset);
      if (!issuerUri) return { ok: false, issuer: null, checks: [{ id: 'issuer', ok: false, detail: 'a required field is missing' }] };
      return {
        issuer: issuerUri,
        ...(/^https:\/\/(idp\.example\.com\/|accounts\.google\.com$|login\.microsoftonline\.com\/)/.test(issuerUri)
        ? {
            ok: true,
            checks: [
              { id: 'discovery', ok: true, detail: `${issuerUri}/.well-known/openid-configuration` },
              { id: 'issuer', ok: true, detail: issuerUri },
              { id: 'endpoints', ok: true, detail: `${issuerUri}/protocol/openid-connect/auth` },
              { id: 'keys', ok: true, detail: '2 keys' },
            ],
          }
          : { ok: false, checks: [{ id: 'discovery', ok: false, detail: `cannot reach ${new URL(issuerUri).host}: Connection refused` }] }),
      };
    },
    listSsoUsers: async () => (sso ? [...sso.values()].sort((a, b) => a.name.localeCompare(b.name)) : null),
    async removeSsoUser(name) {
      if (!sso?.delete(name)) throw new ApiError(404, name, `No SSO user ${name}`);
    },
    async deleteRoles(names) {
      const builtIn = names.find((n) => ['Administrator', 'Anonymous', 'Authenticated'].includes(n));
      if (builtIn) throw new ApiError(400, builtIn, `${builtIn} is a system role.`);
      names.forEach((n) => roles.delete(n));
      for (const [u, r] of users) users.set(u, r.filter((role) => !names.includes(role)));
    },
  };
}
