/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_SSO_SETTINGS } from '../../api/mock/admin-fixture';
import { ssoSettingsBody } from '../../api/admin';
import { EMPTY_PRESET } from '../../api/sso-providers';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, MODELS_EXTENSION_OVERLAY } from '../../api/mock/plugin-menu-fixture';

async function openSso(admin = createFixtureAdminSource({ ssoSettings: SAMPLE_SSO_SETTINGS })) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink('Single sign-on'));
  await screen.findByRole('heading', { name: 'Identity providers' });
  return { user, admin };
}

describe('Single sign-on settings', () => {
  it('is hidden without the SSO plugin', async () => {
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource());
    await adminPageLink('Users');
    expect(screen.queryByRole('button', { name: 'Single sign-on' })).not.toBeInTheDocument();
  });

  it('is hidden when no installed plugin declares it, even if its settings answer (CWBA-590)', async () => {
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(),
      createFixtureAdminSource({ ssoSettings: SAMPLE_SSO_SETTINGS }), createFixtureDatasetSource(), createFixturePluginMenuSource([MODELS_EXTENSION_OVERLAY]));
    await adminPageLink('Users');
    expect(screen.queryByRole('button', { name: 'Single sign-on' })).not.toBeInTheDocument();
  });

  it('shows "not found" for an SSO address when no plugin declares it', async () => {
    await renderApp('/admin?tab=sso', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(),
      createFixtureAdminSource({ ssoSettings: SAMPLE_SSO_SETTINGS }), createFixtureDatasetSource(), createFixturePluginMenuSource([]));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Identity providers' })).not.toBeInTheDocument();
  });

  it('lists providers without ever showing a secret', async () => {
    await openSso();
    expect(screen.getByText('Company sign-in')).toBeInTheDocument();
    expect(screen.getByText('https://idp.example.com/realms/helix')).toBeInTheDocument();
    expect(screen.getByText('from the environment variable HELIX_SSO_KEYCLOAK_SECRET')).toBeInTheDocument();
  });

  it('shows a private key set in the file, and keeps it on save', async () => {
    const admin = createFixtureAdminSource({
      ssoSettings: {
        ...SAMPLE_SSO_SETTINGS,
        registrations: SAMPLE_SSO_SETTINGS.registrations.map((r, i) => (i === 0 ? { ...r, secret: { kind: 'key' } } : r)),
      },
    });
    const { user } = await openSso(admin);
    expect(screen.getByText('Private key (set in the file)')).toBeInTheDocument();
    expect(screen.queryByText('none (public client)')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const d = within(await screen.findByRole('dialog'));
    expect(d.getByRole('radio', { name: /^Private key \(set in the file\)/ })).toBeChecked();
    await user.clear(d.getByLabelText(/^Button label/));
    await user.type(d.getByLabelText(/^Button label/), 'Staff sign-in');
    await user.click(d.getByRole('button', { name: 'Done' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    const saved = await admin.getSsoSettings();
    expect(saved?.registrations[0]).toMatchObject({ displayName: 'Staff sign-in', secret: { kind: 'key' } });
  });

  it('adds a provider, tests it, and saves; the secret goes to the server only', async () => {
    const { user, admin } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Add identity provider' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add identity provider' });
    const d = within(dialog);
    await user.type(d.getByLabelText('ID'), 'entra');
    await user.type(d.getByLabelText('Button label'), 'Microsoft');
    await user.type(d.getByLabelText('Issuer URL'), 'https://down.example.org/v2.0');
    await user.click(d.getByRole('button', { name: 'Test connection' }));
    expect(await d.findByText(/cannot reach down.example.org/)).toBeInTheDocument();
    await user.clear(d.getByLabelText('Issuer URL'));
    await user.type(d.getByLabelText('Issuer URL'), 'https://idp.example.com/entra');
    await user.click(d.getByRole('button', { name: 'Test connection' }));
    expect(await d.findByText(/can reach this provider/)).toBeInTheDocument();
    await user.type(d.getByLabelText('Client ID'), 'abc-123');
    await user.click(d.getByRole('radio', { name: 'Enter the secret' }));
    await user.type(d.getByLabelText('Client secret'), 'pa55-word');
    await user.click(d.getByRole('button', { name: 'Done' }));

    expect(screen.getByText('new secret, stored when you save')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText(/Single sign-on settings saved/)).toBeInTheDocument();
    expect(admin.ssoSecrets.get('entra')).toBe('pa55-word');
    expect(screen.getByText('stored on the server')).toBeInTheDocument();
    expect(document.body.textContent).not.toContain('pa55-word');
    const saved = await admin.getSsoSettings();
    expect(saved?.registrations.map((r) => r.id)).toEqual(['keycloak', 'entra']);
    expect(saved?.registrations[0]?.secret).toEqual({ kind: 'env', env: 'HELIX_SSO_KEYCLOAK_SECRET' });
  });

  it('maps groups to roles and changes the default role', async () => {
    const { user, admin } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Add group' }));
    await user.type(screen.getByLabelText('Group, row 2'), 'helix-analysts');
    expect(screen.getByText('Choose at least one role for each group.')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Add a role for helix-analysts'), 'Business Analyst');
    await user.selectOptions(screen.getByLabelText('Add a role for helix-analysts'), 'Report Author');
    await user.click(screen.getByRole('button', { name: 'Remove Report Author from helix-analysts' }));
    await user.selectOptions(screen.getByLabelText('Every single sign-on user gets'), 'Power User');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    const saved = await admin.getSsoSettings();
    expect(saved?.roleMap).toEqual([
      { group: 'helix-admins', roles: ['Administrator'] },
      { group: 'helix-analysts', roles: ['Business Analyst'] },
    ]);
    expect(saved?.defaultRole).toBe('Power User');
  });

  it('shows the server’s reason when it refuses the settings, and keeps the edits', async () => {
    const { user } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const d = within(await screen.findByRole('dialog', { name: 'Edit Company sign-in' }));
    expect(d.getByLabelText('ID')).toBeDisabled();
    await user.click(d.getByRole('radio', { name: 'Read it from an environment variable on the server' }));
    await user.clear(d.getByLabelText('Environment variable name'));
    await user.type(d.getByLabelText('Environment variable name'), 'NOT_SET');
    await user.click(d.getByRole('button', { name: 'Done' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Not saved: sso.properties: sso.registration.keycloak.client-secret names environment variable NOT_SET');
    expect(screen.getByText('from the environment variable NOT_SET')).toBeInTheDocument();
  });

  it('allows going straight to the provider only with exactly one', async () => {
    const { user } = await openSso();
    const auto = screen.getByRole('checkbox', { name: 'Go straight to the identity provider' });
    expect(auto).toBeEnabled();
    await user.click(screen.getByRole('button', { name: 'Remove Company sign-in' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Remove keycloak?' })).getByRole('button', { name: 'Remove' }));
    expect(screen.getByText(/No identity providers yet/)).toBeInTheDocument();
    expect(auto).toBeDisabled();
  });

  it('hides a provider on the sign-in page; going straight to one counts only those shown', async () => {
    const second = { ...structuredClone(SAMPLE_SSO_SETTINGS.registrations[0]!), id: 'backup', displayName: '' };
    const admin = createFixtureAdminSource({ ssoSettings: { ...structuredClone(SAMPLE_SSO_SETTINGS), registrations: [...structuredClone(SAMPLE_SSO_SETTINGS.registrations), second] } });
    const { user } = await openSso(admin);
    const auto = screen.getByRole('checkbox', { name: 'Go straight to the identity provider' });
    expect(auto).toBeDisabled();
    // no display name: named by its id
    const row = screen.getByText('backup', { selector: 'p.font-semibold' }).closest('li')!;
    const show = within(row).getByRole('switch', { name: /Show on sign-in/ });
    expect(show).toHaveAttribute('aria-checked', 'true');
    await user.click(show);
    expect(show).toHaveAttribute('aria-checked', 'false');
    expect(within(row).getByText('Hidden on sign-in')).toBeInTheDocument();
    expect(auto).toBeEnabled();
    await user.click(auto);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText(/Single sign-on settings saved/)).toBeInTheDocument();
    const saved = await admin.getSsoSettings();
    expect(saved?.registrations.map((r) => [r.id, r.showOnSignIn])).toEqual([['keycloak', true], ['backup', false]]);
    expect(saved?.autoRedirect).toBe(true);

    // shown again: two on the sign-in page, so going straight to one is off
    await user.click(show);
    expect(auto).toBeDisabled();
    expect(auto).not.toBeChecked();
  });

  it('adds a Google provider: allowed domains are required, and the issuer is worked out', async () => {
    const { user, admin } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Add identity provider' }));
    const d = within(await screen.findByRole('dialog', { name: 'Add identity provider' }));
    await user.selectOptions(d.getByLabelText('Provider'), 'google');
    expect(d.queryByLabelText('Issuer URL')).not.toBeInTheDocument();
    expect(d.getByText(/Google sends no groups/)).toBeInTheDocument();
    expect(d.getByText('Helix works out the issuer: https://accounts.google.com')).toBeInTheDocument();
    await user.type(d.getByLabelText('ID'), 'google');
    await user.type(d.getByLabelText('Client ID'), 'g-123.apps.googleusercontent.com');
    await user.click(d.getByRole('radio', { name: 'Enter the secret' }));
    await user.type(d.getByLabelText('Client secret'), 's3cret');
    expect(d.getByText('Google needs at least one allowed domain, or * for any Google account.')).toBeInTheDocument();
    await user.type(d.getByLabelText('Allowed domains'), 'example.com, example.org');
    expect(d.queryByText(/Google needs at least one allowed domain/)).not.toBeInTheDocument();
    // the email default shows where the user-name claim is left empty
    expect(d.getByLabelText('User-name claim')).toHaveAttribute('placeholder', 'email');
    await user.click(d.getByRole('button', { name: 'Test connection' }));
    expect(await d.findByText(/can reach this provider/)).toBeInTheDocument();
    await user.click(d.getByRole('button', { name: 'Done' }));

    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    const google = (await admin.getSsoSettings())?.registrations.find((r) => r.id === 'google');
    expect(google).toMatchObject({
      provider: 'google',
      issuerUri: 'https://accounts.google.com',
      issuerUriOverride: null,
      allowedDomains: ['example.com', 'example.org'],
      effectiveUserNameClaim: 'email',
    });
    expect(screen.getAllByText('Google').length).toBeGreaterThan(0);
  });

  it('adds a multi-tenant Entra provider only with its allowed tenants', async () => {
    const { user, admin } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Add identity provider' }));
    const d = within(await screen.findByRole('dialog', { name: 'Add identity provider' }));
    await user.selectOptions(d.getByLabelText('Provider'), 'entra');
    await user.type(d.getByLabelText('ID'), 'entra');
    await user.type(d.getByLabelText('Client ID'), 'app-1');
    await user.type(d.getByLabelText('Environment variable name'), 'NEW_SECRET');
    expect(d.getByText('Directory (tenant) ID: required for this provider.')).toBeInTheDocument();
    expect(d.getByText('Fill in the fields above and Helix works out the issuer.')).toBeInTheDocument();
    await user.type(d.getByLabelText('Directory (tenant) ID'), 'organizations');
    expect(d.getByText('Helix works out the issuer: https://login.microsoftonline.com/organizations/v2.0')).toBeInTheDocument();
    expect(d.getByText(/With organizations or common, list the allowed tenants/)).toBeInTheDocument();
    await user.type(d.getByLabelText('Allowed tenants'), 'tenant-a, tenant-b');
    await user.click(d.getByRole('button', { name: 'Done' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    const entra = (await admin.getSsoSettings())?.registrations.find((r) => r.id === 'entra');
    expect(entra).toMatchObject({
      provider: 'entra',
      issuerUri: 'https://login.microsoftonline.com/organizations/v2.0',
      allowedTenants: ['tenant-a', 'tenant-b'],
      preset: expect.objectContaining({ tenant: 'organizations', domain: null }),
    });
  });

  it('names a preset field that is not valid', async () => {
    const { user } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Add identity provider' }));
    const d = within(await screen.findByRole('dialog', { name: 'Add identity provider' }));
    await user.selectOptions(d.getByLabelText('Provider'), 'okta');
    await user.type(d.getByLabelText('ID'), 'okta');
    await user.type(d.getByLabelText('Domain'), 'https://example.okta.com/');
    expect(d.getByText('Domain: a host name, without https:// or a path.')).toBeInTheDocument();
    expect(d.getByRole('button', { name: 'Test connection' })).toHaveAttribute('aria-disabled', 'true');
    await user.clear(d.getByLabelText('Domain'));
    await user.type(d.getByLabelText('Domain'), 'example.okta.com');
    await user.type(d.getByLabelText('Authorization server'), 'default');
    expect(d.getByText('Helix works out the issuer: https://example.okta.com/oauth2/default')).toBeInTheDocument();
  });

  it('switching a provider back to plain OpenID Connect asks for its issuer again', async () => {
    const { user } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const d = within(await screen.findByRole('dialog', { name: 'Edit Company sign-in' }));
    expect(d.getByLabelText('Provider')).toHaveValue('oidc');
    await user.selectOptions(d.getByLabelText('Provider'), 'keycloak');
    await user.type(d.getByLabelText('Keycloak address'), 'https://sso.example.com/');
    await user.type(d.getByLabelText('Realm'), 'helix');
    expect(d.getByText('Helix works out the issuer: https://sso.example.com/realms/helix')).toBeInTheDocument();
    await user.selectOptions(d.getByLabelText('Provider'), 'oidc');
    expect(d.getByLabelText('Issuer URL')).toHaveValue('https://idp.example.com/realms/helix');
  });

  it('scopes role rows to a provider when there are several, and warns about a shared map', async () => {
    const two = structuredClone(SAMPLE_SSO_SETTINGS);
    two.registrations.push({ ...structuredClone(two.registrations[0]!), id: 'google', displayName: 'Google', provider: 'google', allowedDomains: ['example.com'] });
    const { user, admin } = await openSso(createFixtureAdminSource({ ssoSettings: two }));
    // one map for both: either provider can send helix-admins and become Administrator
    expect(screen.getByRole('note')).toHaveTextContent(
      'Company sign-in, Google use the rows for all providers, so any of them can grant those roles',
    );
    expect(screen.getByLabelText('Provider for helix-admins')).toHaveValue('');
    await user.selectOptions(screen.getByLabelText('Provider for helix-admins'), 'keycloak');
    // Google now has no rows at all: it uses the (now empty) map for all providers, and nothing is shared
    expect(screen.queryByRole('note')).not.toBeInTheDocument();

    // the same group may be mapped once per provider
    await user.click(screen.getByRole('button', { name: 'Add group' }));
    await user.type(screen.getByLabelText('Group, row 2'), 'helix-admins');
    await user.selectOptions(screen.getAllByLabelText('Add a role for helix-admins')[1]!, 'Power User');
    await user.selectOptions(screen.getAllByLabelText('Provider for helix-admins')[1]!, 'google');
    expect(screen.queryByText('A group is mapped twice.')).not.toBeInTheDocument();
    await user.selectOptions(screen.getAllByLabelText('Provider for helix-admins')[1]!, 'keycloak');
    expect(screen.getByText('A group is mapped twice.')).toBeInTheDocument();
    await user.selectOptions(screen.getAllByLabelText('Provider for helix-admins')[1]!, 'google');

    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    const saved = await admin.getSsoSettings();
    expect(saved?.roleMap).toEqual([]);
    expect(saved?.registrations.find((r) => r.id === 'keycloak')?.roleMap).toEqual([{ group: 'helix-admins', roles: ['Administrator'] }]);
    expect(saved?.registrations.find((r) => r.id === 'google')?.roleMap).toEqual([{ group: 'helix-admins', roles: ['Power User'] }]);
  });

  it('hides the provider column with one provider', async () => {
    await openSso();
    expect(screen.getByLabelText('Group, row 1')).toHaveValue('helix-admins');
    expect(screen.queryByLabelText('Provider for helix-admins')).not.toBeInTheDocument();
  });

  it('removing a provider removes its own role rows', async () => {
    const two = structuredClone(SAMPLE_SSO_SETTINGS);
    two.registrations.push({ ...structuredClone(two.registrations[0]!), id: 'google', displayName: 'Google', provider: 'google', roleMap: [{ group: 'g-admins', roles: ['Administrator'] }] });
    const { user } = await openSso(createFixtureAdminSource({ ssoSettings: two }));
    expect(screen.getByLabelText('Provider for g-admins')).toHaveValue('google');
    await user.click(screen.getByRole('button', { name: 'Remove Google' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Remove google?' })).getByRole('button', { name: 'Remove' }));
    expect(screen.queryByLabelText('Group, row 2')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Group, row 1')).toHaveValue('helix-admins');
  });

  const HOME = '72f988bf-86f1-41af-91ab-2d7cd011db47';
  const PARTNER = '0a0a0a0a-0000-4000-8000-00000000000a';

  function entra(tenant: string, more: object) {
    const sample = SAMPLE_SSO_SETTINGS.registrations[0]!;
    return createFixtureAdminSource({
      ssoSettings: {
        ...SAMPLE_SSO_SETTINGS,
        registrations: [
          { ...sample, provider: 'entra', issuerUri: `https://login.microsoftonline.com/${tenant}/v2.0`, issuerUriOverride: null, preset: { ...EMPTY_PRESET, tenant }, allowedTenants: [HOME, PARTNER], ...more },
        ],
      },
    });
  }

  it('edits which domains belong to which Entra tenant', async () => {
    const { user, admin } = await openSso(entra('organizations', { tenantDomains: [{ tenant: HOME, domains: ['example.com', 'example.de'] }], allowUnlistedDomains: false, tenantRoleMaps: 2 }));
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const d = within(await screen.findByRole('dialog', { name: 'Edit Company sign-in' }));
    expect(d.getByLabelText('Tenant ID, row 1')).toHaveValue(HOME);
    expect(d.getByLabelText('Domains, row 1')).toHaveValue('example.com, example.de');
    expect(d.getByText(/^2 tenants have role maps of their own in sso.properties/)).toBeInTheDocument();

    await user.click(d.getByRole('button', { name: 'Add tenant' }));
    expect(d.getByText(/Give each tenant its directory/)).toBeInTheDocument();
    await user.type(d.getByLabelText('Tenant ID, row 2'), HOME.toUpperCase());
    await user.type(d.getByLabelText('Domains, row 2'), 'partner.example');
    expect(d.getByText('A tenant is listed twice.')).toBeInTheDocument();
    await user.clear(d.getByLabelText('Tenant ID, row 2'));
    await user.type(d.getByLabelText('Tenant ID, row 2'), 'partner.example');
    expect(d.getByText(/Give each tenant its directory/)).toBeInTheDocument();
    await user.clear(d.getByLabelText('Tenant ID, row 2'));
    await user.type(d.getByLabelText('Tenant ID, row 2'), PARTNER);
    expect(d.queryByText(/Give each tenant its directory/)).not.toBeInTheDocument();
    await user.click(d.getByRole('checkbox', { name: 'Accept new user names in other domains' }));
    await user.click(d.getByRole('button', { name: 'Remove tenant, row 1' }));
    await user.click(d.getByRole('button', { name: 'Done' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    expect((await admin.getSsoSettings())?.registrations[0]).toMatchObject({
      tenantDomains: [{ tenant: PARTNER, domains: ['partner.example'] }],
      allowUnlistedDomains: true,
      tenantRoleMaps: 2,
    });
  });

  it('shows tenants and their domains only with several Entra tenants, and only if the plugin knows them', async () => {
    const { user, admin } = await openSso(entra(HOME, { tenantDomains: [{ tenant: HOME, domains: ['example.com'] }], tenantRoleMaps: 1 }));
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const d = within(await screen.findByRole('dialog', { name: 'Edit Company sign-in' }));
    expect(d.queryByRole('group', { name: 'User names by tenant' })).not.toBeInTheDocument();
    expect(d.queryByText(/role map of its own/)).not.toBeInTheDocument();
    await user.click(d.getByRole('button', { name: 'Done' }));
    const saved = (await admin.getSsoSettings())!;
    const edit = (tenant: string, more: object) =>
      JSON.parse(
        ssoSettingsBody({ ...saved, roleMap: [], registrations: [{ ...saved.registrations[0]!, preset: { ...EMPTY_PRESET, tenant }, secret: { kind: 'keep' }, ...more }] }),
      ).registrations[0];
    // not shown, not sent: the server keeps what the file says
    expect(edit(HOME, {})).not.toHaveProperty('tenantDomains');
    expect(edit('organizations', { tenantDomains: undefined })).not.toHaveProperty('tenantDomains');
    expect(edit('organizations', {})).toMatchObject({ tenantDomains: [{ tenant: HOME, domains: ['example.com'] }], allowUnlistedDomains: false });
  });

  it('turns on refusing users whose groups give no role, per provider; an older plugin shows no such setting (CWBA-1389)', async () => {
    const { user, admin } = await openSso();
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const d = within(await screen.findByRole('dialog', { name: /^Edit / }));
    const box = d.getByRole('checkbox', { name: 'Only let in users whose groups give them a role' });
    expect(box).not.toBeChecked();
    expect(d.getByText(/On: they are refused and told to ask an administrator/)).toBeInTheDocument();
    await user.click(box);
    await user.click(d.getByRole('button', { name: 'Done' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText(/Single sign-on settings saved/);
    expect((await admin.getSsoSettings())?.registrations[0]?.requireMappedGroup).toBe(true);
  });

  it('sends only what the server reads', () => {
    const body = JSON.parse(
      ssoSettingsBody({
        version: 'v1',
        registrations: [
          {
            id: 'kc',
            displayName: null,
            issuerUri: 'https://login.microsoftonline.com/t1/v2.0',
            provider: 'entra',
            issuerUriOverride: null,
            preset: { ...EMPTY_PRESET, tenant: 't1' },
            userNameClaim: null,
            groupsClaim: 'roles',
            effectiveUserNameClaim: 'preferred_username',
            effectiveGroupsClaim: 'roles',
            allowedDomains: [],
            allowedTenants: ['t1'],
            trustUnverifiedEmail: false,
            clientId: 'c',
            scopes: ['openid'],
            bearerAudience: null,
            secret: { kind: 'keep' },
            current: { kind: 'value' },
            serviceAccounts: 2,
          },
        ],
        roleMap: [
          { group: 'helix-admins', roles: ['Administrator'], scope: null },
          { group: '6f1d', roles: ['Administrator'], scope: 'kc' },
        ],
        defaultRole: 'Authenticated',
        autoRedirect: false,
      }),
    );
    // the table's rows are split again: for all providers, and kc's own
    expect(body.roleMap).toEqual([{ group: 'helix-admins', roles: ['Administrator'] }]);
    // a preset sends its override (none), never the issuer it works out
    expect(body.registrations[0]).toEqual({
      id: 'kc',
      displayName: null,
      // not in the edit: shown, the default
      showOnSignIn: true,
      provider: 'entra',
      issuerUri: null,
      preset: { ...EMPTY_PRESET, tenant: 't1' },
      userNameClaim: null,
      groupsClaim: 'roles',
      allowedDomains: [],
      allowedTenants: ['t1'],
      trustUnverifiedEmail: false,
      roleMap: [{ group: '6f1d', roles: ['Administrator'] }],
      clientId: 'c',
      scopes: ['openid'],
      bearerAudience: null,
      secret: { kind: 'keep' },
    });
  });

  it('sends require-mapped-group only where the plugin reported it (CWBA-1389)', () => {
    const edit = (requireMappedGroup?: boolean) =>
      JSON.parse(
        ssoSettingsBody({
          version: 'v1',
          registrations: [
            {
              ...structuredClone(SAMPLE_SSO_SETTINGS.registrations[0]!),
              ...(requireMappedGroup === undefined ? {} : { requireMappedGroup }),
              secret: { kind: 'keep' },
              current: { kind: 'value' },
            },
          ],
          roleMap: [],
          defaultRole: 'Authenticated',
          autoRedirect: false,
        }),
      ).registrations[0];
    expect(edit(true).requireMappedGroup).toBe(true);
    expect(edit(false).requireMappedGroup).toBe(false);
    const older = structuredClone(SAMPLE_SSO_SETTINGS.registrations[0]!);
    delete older.requireMappedGroup;
    expect(
      JSON.parse(ssoSettingsBody({ version: 'v1', registrations: [{ ...older, secret: { kind: 'keep' }, current: { kind: 'value' } }], roleMap: [], defaultRole: 'Authenticated', autoRedirect: false }))
        .registrations[0],
    ).not.toHaveProperty('requireMappedGroup');
  });
});
