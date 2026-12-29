/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_SSO_USERS } from '../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, MODELS_EXTENSION_OVERLAY } from '../api/mock/plugin-menu-fixture';

const rail = () => screen.getAllByRole('navigation', { name: 'Areas' })[0]!;
const open = (admin = createFixtureAdminSource(), path = '/home') =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin);

async function openTokens(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
  await user.click(await screen.findByRole('menuitem', { name: 'Access tokens' }));
  return screen.findByRole('dialog', { name: 'Access tokens' });
}

describe('Access tokens (CWBA-293)', () => {
  it('are not offered without the SSO plugin', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
    expect(screen.getByRole('menuitem', { name: 'Change password' })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: 'Access tokens' })).not.toBeInTheDocument();
  });

  it('asks neither the tokens nor the SSO settings when the SSO plugin is not installed (CWBA-844)', async () => {
    const admin = createFixtureAdminSource();
    const myTokens = vi.spyOn(admin, 'listMyTokens');
    const settings = vi.spyOn(admin, 'getSsoSettings');
    const user = userEvent.setup();
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin,
      createFixtureDatasetSource(), createFixturePluginMenuSource([MODELS_EXTENSION_OVERLAY]));
    await screen.findByRole('heading', { name: 'Administration' });
    await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
    expect(screen.getByRole('menuitem', { name: 'Change password' })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: 'Access tokens' })).not.toBeInTheDocument();
    expect(myTokens).not.toHaveBeenCalled();
    expect(settings).not.toHaveBeenCalled();
  });

  it('asks both when the SSO plugin is installed', async () => {
    const admin = createFixtureAdminSource({ sso: SAMPLE_SSO_USERS });
    const myTokens = vi.spyOn(admin, 'listMyTokens');
    const settings = vi.spyOn(admin, 'getSsoSettings');
    await open(admin, '/admin');
    await screen.findByRole('heading', { name: 'Administration' });
    await waitFor(() => expect(myTokens).toHaveBeenCalled());
    await waitFor(() => expect(settings).toHaveBeenCalled());
  });

  it('makes a token, shows it once with Copy, and revokes it', async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const admin = createFixtureAdminSource({ tokens: 'admin' });
    await open(admin);
    const dialog = await openTokens(user);
    expect(within(dialog).getByText('You have no access tokens.')).toBeInTheDocument();

    await user.type(within(dialog).getByLabelText('Name'), 'Spoon on my laptop');
    expect(within(dialog).getByLabelText('Expires in')).toHaveValue('90');
    await user.selectOptions(within(dialog).getByLabelText('Expires in'), '30');
    await user.click(within(dialog).getByRole('button', { name: 'Make token' }));

    const fresh = await within(dialog).findByRole('region', { name: 'Copy your new token now' });
    expect(within(fresh).getByText(/user name admin and this token as the password/)).toBeInTheDocument();
    expect(within(fresh).getByRole('textbox', { name: 'Spoon on my laptop' })).toHaveValue('hlx_fixturet1');
    await user.click(within(fresh).getByRole('button', { name: 'Copy' }));
    expect(writeText).toHaveBeenCalledWith('hlx_fixturet1');

    const list = within(dialog).getByRole('region', { name: 'Your tokens' });
    expect(await within(list).findByText('Spoon on my laptop')).toBeInTheDocument();
    expect(within(list).getByText(/Expires .* · Not used yet/)).toBeInTheDocument();

    await user.click(within(list).getByRole('button', { name: 'Revoke Spoon on my laptop' }));
    expect(await screen.findByText('Revoked Spoon on my laptop')).toBeInTheDocument();
    await waitFor(() => expect(within(dialog).getByText('You have no access tokens.')).toBeInTheDocument());
  });

  it('makes a token that can only run schedules (CWBA-614)', async () => {
    const user = userEvent.setup();
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: vi.fn().mockResolvedValue(undefined) }, configurable: true });
    const admin = createFixtureAdminSource({ tokens: 'admin' });
    const create = vi.spyOn(admin, 'createToken');
    await open(admin);
    const dialog = await openTokens(user);
    await user.type(within(dialog).getByLabelText('Name'), 'Airflow');
    expect(within(dialog).getByLabelText('Can be used for')).toHaveValue('');
    await user.selectOptions(within(dialog).getByLabelText('Can be used for'), 'Running schedules from another scheduler');
    expect(within(dialog).getByText(/can only run your schedules now and list them/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Make token' }));
    await within(dialog).findByRole('region', { name: 'Copy your new token now' });
    expect(create).toHaveBeenCalledWith('Airflow', 90, ['scheduler:run-now']);
    const list = within(dialog).getByRole('region', { name: 'Your tokens' });
    expect(await within(list).findByText(/Not used yet · Runs schedules only/)).toBeInTheDocument();
  });

  it('makes an ordinary token without a scope', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource({ tokens: 'admin' });
    const create = vi.spyOn(admin, 'createToken');
    await open(admin);
    const dialog = await openTokens(user);
    await user.type(within(dialog).getByLabelText('Name'), 'Spoon');
    await user.click(within(dialog).getByRole('button', { name: 'Make token' }));
    await within(dialog).findByRole('region', { name: 'Copy your new token now' });
    expect(create).toHaveBeenCalledWith('Spoon', 90, undefined);
  });

  it('needs a name and stops at the limit', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource({ tokens: 'admin' });
    for (const n of ['a', 'b', 'c']) await admin.createToken(n, 30);
    await open(admin);
    const dialog = await openTokens(user);
    expect(await within(dialog).findByText(/You have 3 tokens, the most you can have/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Make token' })).toHaveAttribute('aria-disabled', 'true');
  });

  it("lets an administrator revoke an SSO user's token", async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource({ sso: SAMPLE_SSO_USERS, tokens: 'alice' });
    await admin.createToken('Kitchen on the build server', 90);
    await open(admin, '/admin');
    await user.click(within(await screen.findByRole('list', { name: 'Single sign-on users' })).getByRole('button', { name: 'alice' }));
    const tokens = await screen.findByRole('region', { name: 'Access tokens' });
    await user.click(within(tokens).getByRole('button', { name: 'Revoke Kitchen on the build server' }));
    expect(await screen.findByText('Revoked Kitchen on the build server')).toBeInTheDocument();
    expect(await admin.listTokensOf('alice')).toEqual([]);
  });
});
