import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_SSO_SETTINGS } from '../../api/mock/admin-fixture';
import { ssoSettingsBody } from '../../api/admin';

async function openSso(admin = createFixtureAdminSource({ ssoSettings: SAMPLE_SSO_SETTINGS })) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await screen.findByRole('tab', { name: 'Single sign-on' }));
  await screen.findByRole('heading', { name: 'Identity providers' });
  return { user, admin };
}

describe('Single sign-on settings', () => {
  it('is hidden without the SSO plugin', async () => {
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource());
    await screen.findByRole('tab', { name: 'Users' });
    expect(screen.queryByRole('tab', { name: 'Single sign-on' })).not.toBeInTheDocument();
  });

  it('lists providers without ever showing a secret', async () => {
    await openSso();
    expect(screen.getByText('Company sign-in')).toBeInTheDocument();
    expect(screen.getByText('https://idp.example.com/realms/helix')).toBeInTheDocument();
    expect(screen.getByText('from the environment variable HELIX_SSO_KEYCLOAK_SECRET')).toBeInTheDocument();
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

  it('sends only what the server reads', () => {
    const body = JSON.parse(
      ssoSettingsBody({
        version: 'v1',
        registrations: [
          {
            id: 'kc',
            displayName: null,
            issuerUri: 'https://i',
            clientId: 'c',
            scopes: ['openid'],
            bearerAudience: null,
            secret: { kind: 'keep' },
            current: { kind: 'value' },
            serviceAccounts: 2,
          },
        ],
        roleMap: [],
        defaultRole: 'Authenticated',
        autoRedirect: false,
      }),
    );
    expect(body.registrations[0]).toEqual({ id: 'kc', displayName: null, issuerUri: 'https://i', clientId: 'c', scopes: ['openid'], bearerAudience: null, secret: { kind: 'keep' } });
  });
});
