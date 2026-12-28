/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * The identity provider presets of the Helix SSO plugin (sso.registration.<id>.provider), as the
 * Single sign-on screen needs them: the fields each one uses, the claims it sends, and the issuer it
 * works out. The plugin is the authority: it checks every save and test the same way, so this only
 * shapes the form and previews the issuer.
 */

export const SSO_PROVIDER_KINDS = ['entra', 'google', 'okta', 'auth0', 'cognito', 'keycloak', 'oidc'] as const;
export type SsoProviderKind = (typeof SSO_PROVIDER_KINDS)[number];

/** A preset's own settings; null when not set. */
export interface SsoPreset {
  tenant: string | null;
  authorityHost: string | null;
  domain: string | null;
  authorizationServer: string | null;
  userPoolId: string | null;
  region: string | null;
  baseUrl: string | null;
  realm: string | null;
}

export const EMPTY_PRESET: SsoPreset = {
  tenant: null,
  authorityHost: null,
  domain: null,
  authorizationServer: null,
  userPoolId: null,
  region: null,
  baseUrl: null,
  realm: null,
};

/** The fields each provider uses, in the order the form shows them. */
export const PRESET_FIELDS: Record<SsoProviderKind, (keyof SsoPreset)[]> = {
  entra: ['tenant', 'authorityHost'],
  google: [],
  okta: ['domain', 'authorizationServer'],
  auth0: ['domain'],
  cognito: ['userPoolId', 'region'],
  keycloak: ['baseUrl', 'realm'],
  oidc: [],
};

/** The fields a provider can't do without. */
export const REQUIRED_FIELDS: Record<SsoProviderKind, (keyof SsoPreset)[]> = {
  entra: ['tenant'],
  google: [],
  okta: ['domain'],
  auth0: ['domain'],
  cognito: ['userPoolId'],
  keycloak: ['baseUrl', 'realm'],
  oidc: [],
};

/** The claims a provider sends where they differ from the plugin's defaults. */
export const PRESET_CLAIMS: Partial<Record<SsoProviderKind, { userName?: string; groups?: string }>> = {
  google: { userName: 'email' },
  auth0: { userName: 'email' },
  cognito: { userName: 'cognito:username', groups: 'cognito:groups' },
};

/** The plugin's name for a provider, as sso.properties may spell it; unknown names are plain OpenID Connect. */
export function toProviderKind(value: string | null | undefined): SsoProviderKind {
  const v = (value ?? 'oidc').trim().toLowerCase();
  if (['azure', 'azure-ad', 'azuread', 'microsoft'].includes(v)) return 'entra';
  if (['aws', 'aws-cognito'].includes(v)) return 'cognito';
  return (SSO_PROVIDER_KINDS as readonly string[]).includes(v) ? (v as SsoProviderKind) : 'oidc';
}

const HOST = /^[A-Za-z0-9.-]+(:[0-9]{1,5})?$/;
const SEGMENT = /^[A-Za-z0-9._-]+$/;
const POOL = /^[a-z0-9-]+_[A-Za-z0-9]+$/;

/** Why a preset field is not valid, or null; the same rules as the plugin. */
export function presetFieldProblem(field: keyof SsoPreset, value: string): 'host' | 'segment' | 'pool' | 'url' | null {
  switch (field) {
    case 'authorityHost':
    case 'domain':
      return HOST.test(value) ? null : 'host';
    case 'tenant':
    case 'authorizationServer':
    case 'region':
    case 'realm':
      return SEGMENT.test(value) ? null : 'segment';
    case 'userPoolId':
      return POOL.test(value) ? null : 'pool';
    case 'baseUrl':
      return /^https?:\/\/[^/\s]+/.test(value) ? null : 'url';
  }
}

/** The issuer a preset works out, as the plugin does; null while a needed field is missing or invalid. */
export function presetIssuer(kind: SsoProviderKind, preset: SsoPreset): string | null {
  const get = (f: keyof SsoPreset) => {
    const v = preset[f]?.trim();
    return v && !presetFieldProblem(f, v) ? v : null;
  };
  switch (kind) {
    case 'google':
      return 'https://accounts.google.com';
    case 'entra': {
      const tenant = get('tenant');
      const host = preset.authorityHost?.trim() ? get('authorityHost') : 'login.microsoftonline.com';
      return tenant && host ? `https://${host}/${tenant}/v2.0` : null;
    }
    case 'okta': {
      const domain = get('domain');
      if (!domain) return null;
      if (!preset.authorizationServer?.trim()) return `https://${domain}`;
      const server = get('authorizationServer');
      return server ? `https://${domain}/oauth2/${server}` : null;
    }
    case 'auth0': {
      const domain = get('domain');
      return domain ? `https://${domain}/` : null;
    }
    case 'cognito': {
      const pool = get('userPoolId');
      if (!pool) return null;
      const region = preset.region?.trim() ? get('region') : pool.slice(0, pool.indexOf('_'));
      return region ? `https://cognito-idp.${region}.amazonaws.com/${pool}` : null;
    }
    case 'keycloak': {
      const base = get('baseUrl');
      const realm = get('realm');
      return base && realm ? `${base.replace(/\/$/, '')}/realms/${realm}` : null;
    }
    case 'oidc':
      return null;
  }
}

/** Microsoft Entra ID accepting several organizations: tenant organizations or common. */
export function isEntraMultiTenant(kind: SsoProviderKind, preset: SsoPreset): boolean {
  return kind === 'entra' && ['organizations', 'common'].includes(preset.tenant?.trim().toLowerCase() ?? '');
}
