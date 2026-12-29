/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { mailTestResult } from '../../api/admin';

const SAVED = {
  smtpHost: 'smtp.office365.com',
  smtpPort: 587,
  smtpProtocol: 'smtp',
  useStartTls: true,
  authenticate: true,
  authMechanism: 'XOAUTH2',
  clientId: 'helix-mailer',
  clientSecret: 'very-secret-value',
  tokenUrl: 'https://login.example.test/token',
  scope: 'https://outlook.office365.com/.default',
  grantType: 'refresh_token',
  refreshToken: 'refresh-me-please',
  defaultFrom: 'reports@example.test',
  fromName: 'Reports',
};

async function open(admin = createFixtureAdminSource({ mail: SAVED })) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink('Mail server'));
  await screen.findByLabelText('Mail server (SMTP host)');
  return { user, admin };
}

describe('Mail server: OAuth 2.0 and write-only secrets (CWBA-38)', () => {
  it('shows every OAuth field, and never a saved secret', async () => {
    await open();
    expect(screen.getByRole('radio', { name: 'OAuth 2.0' })).toBeChecked();
    expect(screen.getByLabelText('Client ID')).toHaveValue('helix-mailer');
    expect(screen.getByLabelText('Token URL')).toHaveValue('https://login.example.test/token');
    expect(screen.getByLabelText('Scope')).toHaveValue('https://outlook.office365.com/.default');
    expect(screen.getByLabelText('Grant type')).toHaveValue('refresh_token');
    expect(screen.getByLabelText('Client secret')).toHaveValue('');
    expect(screen.getByLabelText('Refresh token')).toHaveValue('');
    expect(screen.getAllByText(/Saved\. It is never shown/)).toHaveLength(2);
    expect(document.body.innerHTML).not.toContain('very-secret-value');
    expect(document.body.innerHTML).not.toContain('refresh-me-please');
  });

  it('saves and reloads every field, keeping saved secrets it did not change', async () => {
    const { user, admin } = await open();
    await user.clear(screen.getByLabelText('Scope'));
    await user.type(screen.getByLabelText('Scope'), 'SMTP.Send');
    await user.selectOptions(screen.getByLabelText('Grant type'), 'Authorization code');
    await user.type(screen.getByLabelText('Redirect URI'), 'https://helix.example.test/callback');
    await user.type(screen.getByLabelText('Authorization code'), 'code-123');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Mail server settings saved')).toBeInTheDocument();
    expect(admin.savedMail()).toMatchObject({
      scope: 'SMTP.Send',
      grantType: 'authorization_code',
      redirectUri: 'https://helix.example.test/callback',
      authorizationCode: 'code-123',
      clientSecret: 'very-secret-value',
      refreshToken: 'refresh-me-please',
    });
    // Reloaded from the server: the new secret is masked like the others.
    await waitFor(() => expect(screen.getByLabelText('Authorization code')).toHaveValue(''));
    expect(screen.getByLabelText('Scope')).toHaveValue('SMTP.Send');
  });

  it('replaces a saved secret when one is typed, and clears it with Remove', async () => {
    const { user, admin } = await open();
    await user.type(screen.getByLabelText('Client secret'), 'brand-new');
    await user.click(screen.getByRole('button', { name: 'Remove the saved Refresh token' }));
    await user.selectOptions(screen.getByLabelText('Grant type'), 'Client credentials');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Mail server settings saved');
    expect(admin.savedMail()).toMatchObject({ clientSecret: 'brand-new', refreshToken: '' });
  });

  it('keeps the saved secret when a typed one is deleted again; only Remove clears it', async () => {
    const { user, admin } = await open();
    const field = screen.getByLabelText('Client secret');
    await user.type(field, 'x');
    await user.clear(field);
    expect(field).toHaveValue('');
    expect(screen.getAllByText(/Saved\. It is never shown/)).toHaveLength(2);
    await user.type(screen.getByLabelText('From name'), '!');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Mail server settings saved');
    expect(admin.savedMail()).toMatchObject({ clientSecret: 'very-secret-value' });
  });

  it('won’t send a saved secret to another server: the form asks for it again', async () => {
    const { user, admin } = await open();
    await user.clear(screen.getByLabelText('Mail server (SMTP host)'));
    await user.type(screen.getByLabelText('Mail server (SMTP host)'), 'smtp.elsewhere.test');
    expect(screen.getByText('Type the saved password or secret again: the server or sign-in changed')).toBeInTheDocument();
    expect(screen.getAllByText(/Saved for the previous server/).length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: 'Save' })).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByRole('button', { name: 'Send test email' })).toHaveAttribute('aria-disabled', 'true');
    // Typed again, it goes.
    await user.type(screen.getByLabelText('Client secret'), 'retyped');
    await user.type(screen.getByLabelText('Refresh token'), 'retyped-token');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Mail server settings saved');
    expect(admin.savedMail()).toMatchObject({ smtpHost: 'smtp.elsewhere.test', clientSecret: 'retyped', refreshToken: 'retyped-token' });
  });

  it('the source refuses a saved secret for another server even if the form didn’t stop it', async () => {
    const admin = createFixtureAdminSource({ mail: SAVED });
    const read = await admin.getMailConfig();
    await expect(admin.setMailConfig({ ...read, smtpHost: 'smtp.elsewhere.test' })).rejects.toThrow(/used only with the server it was saved for/);
    expect(await admin.testMail({ ...read, smtpPort: 2525 })).toMatchObject({ ok: false, reason: expect.stringMatching(/used only with the server/) });
  });

  it('shows the mail server’s own error when a test fails', async () => {
    const { user } = await open();
    await user.clear(screen.getByLabelText('Mail server (SMTP host)'));
    await user.type(screen.getByLabelText('Mail server (SMTP host)'), 'smtp.wrong.example');
    await user.type(screen.getByLabelText('Client secret'), 'typed');
    await user.type(screen.getByLabelText('Refresh token'), 'typed');
    await user.click(screen.getByRole('button', { name: 'Send test email' }));
    expect(await screen.findByText("Couldn't connect to host, port: smtp.wrong.example, 587; timeout -1")).toBeInTheDocument();
    expect(screen.getByText(/test email couldn't be sent/)).toBeInTheDocument();
  });

  it('asks before leaving the tab with unsaved changes', async () => {
    const { user } = await open();
    await user.type(screen.getByLabelText('From name'), ' team');
    expect(screen.getByText('Unsaved changes')).toBeInTheDocument();
    await user.click((await adminPageLink('Users')));
    const ask = await screen.findByRole('dialog', { name: 'Leave without saving?' });
    await user.click(within(ask).getByRole('button', { name: 'Stay' }));
    expect((await adminPageLink('Mail server'))).toHaveAttribute('aria-current', 'page');
    expect(screen.getByLabelText('From name')).toHaveValue('Reports team');

    await user.click((await adminPageLink('Users')));
    await user.click(within(await screen.findByRole('dialog', { name: 'Leave without saving?' })).getByRole('button', { name: 'Leave without saving' }));
    expect((await adminPageLink('Users'))).toHaveAttribute('aria-current', 'page');
  });

  it('reads the failure reason the server now sends', () => {
    expect(mailTestResult('EmailTester.SUCESS')).toEqual({ ok: true });
    expect(mailTestResult('EmailTester.FAIL')).toEqual({ ok: false });
    expect(mailTestResult('EmailTester.FAIL: 535 Authentication failed')).toEqual({ ok: false, reason: '535 Authentication failed' });
  });
});
