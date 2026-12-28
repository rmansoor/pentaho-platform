/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { httpPluginActions } from '../../api/plugin-manager';
import * as http from '../../api/http';

afterEach(() => vi.restoreAllMocks());

async function openTokens(admin = createFixtureAdminSource()) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink('Tokens for scripts'));
  const section = (await screen.findByRole('heading', { name: 'Tokens for scripts' })).closest('section')!;
  return { user, admin, section };
}

describe('Tokens for scripts', () => {
  it('makes a token for a script account, shows it once, lists it and revokes it', async () => {
    const { user, admin, section } = await openTokens();
    expect(await within(section).findByText('No tokens for scripts.')).toBeInTheDocument();

    await user.type(within(section).getByLabelText('Script account'), 'Deploy-Bot');
    expect(within(section).getByLabelText('Script account')).toHaveValue('deploy-bot');
    await user.type(within(section).getByLabelText('Name'), 'Nightly');
    await user.selectOptions(within(section).getByLabelText('Expires in'), '366');
    await user.click(within(section).getByRole('button', { name: 'Make token' }));

    const fresh = await within(section).findByRole('region', { name: 'Copy your new token now' });
    expect(within(fresh).getByRole('textbox')).toHaveValue('hpm_fixture-1');
    expect(fresh).toHaveTextContent('--account deploy-bot');
    expect(admin.pluginActions.calls).toContain('create-token deploy-bot Nightly 366');
    expect(await within(section).findByText('deploy-bot · Nightly')).toBeInTheDocument();
    expect(section).not.toHaveTextContent(/hpm_fixture-1.*hpm_fixture-1/);

    await user.click(within(section).getByRole('button', { name: 'Revoke deploy-bot · Nightly' }));
    expect(await within(section).findByText('No tokens for scripts.')).toBeInTheDocument();
    expect(within(section).queryByRole('region', { name: 'Copy your new token now' })).toBeNull();
    expect(admin.pluginActions.calls).toContain('revoke-token pm-1');
  });

  it('needs a valid script account and a name', async () => {
    const { user, admin, section } = await openTokens();
    const make = within(section).getByRole('button', { name: 'Make token' });
    expect(make).toHaveAttribute('aria-disabled', 'true');
    await user.type(within(section).getByLabelText('Script account'), 'x');
    await user.type(within(section).getByLabelText('Name'), 'CI');
    expect(make).toHaveAttribute('aria-disabled', 'true');
    expect(make).toHaveAttribute('title', expect.stringContaining('2 to 40 characters'));
    await user.click(make);
    expect(admin.pluginActions.calls.some((c) => c.startsWith('create-token'))).toBe(false);
  });
});

describe('httpPluginActions tokens', () => {
  it('posts account, name and validDays, and revokes by id', async () => {
    const send = vi.spyOn(http, 'send').mockResolvedValueOnce(
      new Response(JSON.stringify({ id: 'a1', account: 'deploy-bot', name: 'CI', created: null, expires: null, lastUsed: null, secret: 'hpm_x' }), { status: 200 }),
    );
    const made = await httpPluginActions.createToken('deploy-bot', 'CI', 90);
    expect(made.secret).toBe('hpm_x');
    expect(send.mock.calls[0]![0]).toBe('POST');
    expect(send.mock.calls[0]![1]).toBe('/plugin-manager/v1/tokens');
    expect(JSON.parse(send.mock.calls[0]![2]!.body as string)).toEqual({ account: 'deploy-bot', name: 'CI', validDays: 90 });

    send.mockResolvedValueOnce(new Response(null, { status: 204 }));
    await httpPluginActions.revokeToken('a/1');
    expect(send.mock.calls[1]!.slice(0, 2)).toEqual(['DELETE', '/plugin-manager/v1/tokens/a%2F1']);
  });
});
