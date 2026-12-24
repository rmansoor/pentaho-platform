import { request as apiRequest, type APIRequestContext, type FullConfig } from '@playwright/test';

/*
 * Global setup for the live SSO checks: the plugin ships with no identity provider, so the checks set up their
 * own. Through the console's settings API (as an administrator would on Administration > Single sign-on), it adds
 * the test Keycloak (helix-sso-plugin/src/test/keycloak/keycloak.sh) as provider HELIX_SSO_IDP ("keycloak") with
 * the test role map, unless the server already has that provider. What it added is removed again at the end.
 *
 * The client secret is read on the server from the environment variable HELIX_SSO_SECRET_ENV
 * (HELIX_SSO_KEYCLOAK_SECRET): start the server with
 *   export HELIX_SSO_KEYCLOAK_SECRET="$(helix-sso-plugin/src/test/keycloak/keycloak.sh secret)"
 */

const SETTINGS = '/pentaho/plugin/helix-sso/api/settings';
const IDP = process.env.HELIX_SSO_IDP ?? 'keycloak';
const IDP_NAME = process.env.HELIX_SSO_IDP_NAME ?? 'Keycloak';
const KEYCLOAK = process.env.HELIX_KEYCLOAK_URL ?? 'http://localhost:8180';
const SECRET_ENV = process.env.HELIX_SSO_SECRET_ENV ?? 'HELIX_SSO_KEYCLOAK_SECRET';
const TEST_ROLE_MAP = [
  { group: 'helix-admins', roles: ['Administrator'] },
  { group: 'helix-analysts', roles: ['Business Analyst', 'Report Author'] },
];

type Row = { group: string; roles: string[] };
type Registration = {
  id: string; provider?: string; issuerUri?: string | null; issuerUriOverride?: string | null;
  secret?: { kind: string; env?: string }; [k: string]: unknown;
};
type Settings = { version: string; registrations: Registration[]; roleMap: Row[]; defaultRole: string; autoRedirect: boolean };

async function csrf(admin: APIRequestContext, baseURL: string): Promise<Record<string, string>> {
  const url = new URL(SETTINGS, baseURL).toString();
  const r = await admin.get(`/pentaho/api/csrf/token?url=${encodeURIComponent(url)}`);
  const header = r.headers()['x-csrf-header'];
  const token = r.headers()['x-csrf-token'];
  return header && token ? { [header]: token } : {};
}

async function read(admin: APIRequestContext): Promise<Settings> {
  const r = await admin.get(SETTINGS, { headers: { Accept: 'application/json' } });
  if (!r.ok()) throw new Error(`GET ${SETTINGS}: HTTP ${r.status()}. Is the Helix SSO plugin installed?`);
  return r.json();
}

/**
 * A provider as GET shows it, sent back unchanged (as the console's ssoSettingsBody does): a preset's worked-out
 * issuer is not written into the file, and a stored secret or key stays as it is.
 */
function unchanged(r: Registration): Registration {
  const { tenantDomains, allowUnlistedDomains, ...rest } = r as Registration & { tenantDomains?: unknown[]; allowUnlistedDomains?: boolean };
  return {
    ...rest,
    issuerUri: r.provider === 'oidc' ? r.issuerUri : (r.issuerUriOverride ?? null),
    ...(tenantDomains && tenantDomains.length ? { tenantDomains, allowUnlistedDomains } : {}),
    secret: r.secret?.kind === 'value' || r.secret?.kind === 'key' ? { kind: 'keep' } : r.secret,
  };
}

/** Saves the settings: `added` as given, every other provider unchanged. */
async function save(admin: APIRequestContext, baseURL: string, s: Settings, added: Registration[] = []) {
  const body = { ...s, registrations: [...s.registrations.map(unchanged), ...added] };
  const r = await admin.put(SETTINGS, { data: body, headers: { 'Content-Type': 'application/json', ...(await csrf(admin, baseURL)) } });
  const text = await r.text();
  if (!r.ok() || !JSON.parse(text).saved) throw new Error(`PUT ${SETTINGS}: HTTP ${r.status()} ${text}`);
}

export default async function globalSetup(config: FullConfig) {
  const baseURL = config.projects[0]?.use.baseURL ?? process.env.HELIX_URL ?? 'http://localhost:8080';
  const user = process.env.HELIX_ADMIN_USER ?? '';
  const password = process.env.HELIX_ADMIN_PASSWORD ?? '';
  if (!user || !password) throw new Error('Set HELIX_ADMIN_USER and HELIX_ADMIN_PASSWORD (a local administrator).');
  const admin = await apiRequest.newContext({ baseURL, httpCredentials: { username: user, password, send: 'always' } });
  try {
    const current = await read(admin);
    if (current.registrations.some((r) => r.id === IDP)) {
      console.log(`SSO e2e: the server already has provider '${IDP}'; its settings are used as they are.`);
      await admin.dispose();
      return async () => {};
    }
    const addedRows = TEST_ROLE_MAP.filter((row) => !current.roleMap.some((r) => r.group === row.group));
    await save(admin, baseURL, { ...current, roleMap: [...current.roleMap, ...addedRows] }, [{
      id: IDP, displayName: IDP_NAME, provider: 'oidc', issuerUri: `${KEYCLOAK}/realms/helix`, clientId: 'helix-server',
      scopes: ['openid', 'profile', 'email'], bearerAudience: 'helix-server', secret: { kind: 'env', env: SECRET_ENV },
    }]);
    console.log(`SSO e2e: added provider '${IDP}' (${KEYCLOAK}/realms/helix) and ${addedRows.length} role map row(s); removed at the end.`);
    await admin.dispose();
    return async () => {
      const teardown = await apiRequest.newContext({ baseURL, httpCredentials: { username: user, password, send: 'always' } });
      try {
        const now = await read(teardown);
        await save(teardown, baseURL, {
          ...now,
          registrations: now.registrations.filter((r) => r.id !== IDP),
          roleMap: now.roleMap.filter((r) => !addedRows.some((a) => a.group === r.group)),
        });
      } finally {
        await teardown.dispose();
      }
    };
  } catch (e) {
    await admin.dispose();
    throw e;
  }
}
