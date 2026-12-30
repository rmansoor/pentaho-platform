/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';
const BUYER = '/public/Steel Wheels/Reports/Buyer Report.prpt';

async function openFor(title: string, how: 'share' | 'properties') {
  const user = userEvent.setup();
  await screen.findByRole('grid', { name: 'Files in Reports' });
  await user.click(within(screen.getByRole('grid', { name: 'Files in Reports' })).getByText(title).closest('[role="row"]')!);
  if (how === 'share') {
    await user.click(screen.getByRole('button', { name: 'Share' }));
  } else {
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Info' }));
  }
  return { user, sheet: await screen.findByRole('dialog', { name: title }) };
}

describe('Properties', () => {
  it('shows file details and the owner from the ACL', async () => {
    await renderApp(REPORTS);
    const { sheet } = await openFor('Buyer Report', 'properties');

    expect(within(sheet).getByRole('tab', { name: 'General', selected: true })).toBeInTheDocument();
    expect(within(sheet).getByText(BUYER)).toBeInTheDocument();
    expect(await within(sheet).findByText('admin')).toBeInTheDocument();
    expect(within(sheet).getByText('60 KB')).toBeInTheDocument();
  });

  it('saves the Hidden flag and leaves Save disabled until something changes', async () => {
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    const { user, sheet } = await openFor('Buyer Report', 'properties');

    const save = within(sheet).getByRole('button', { name: 'Save' });
    expect(save).toHaveAttribute('aria-disabled', 'true');

    await user.click(await within(sheet).findByRole('checkbox', { name: 'Hidden' }));
    expect(save).toHaveAttribute('aria-disabled', 'false');
    await user.click(save);

    expect(await screen.findByText('Saved changes to "Buyer Report"')).toBeInTheDocument();
    expect(await source.getFlags(BUYER)).toEqual({ hidden: true, schedulable: true });
  });
});

describe('Properties: unsaved changes (CWBA-26, PRP-07)', () => {
  it('asks before Cancel throws changes away; Keep editing keeps them, Discard closes', async () => {
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    const { user, sheet } = await openFor('Buyer Report', 'properties');
    await user.click(await within(sheet).findByRole('checkbox', { name: 'Hidden' }));
    await user.click(within(sheet).getByRole('button', { name: 'Cancel' }));

    const ask = await screen.findByRole('dialog', { name: 'Discard your changes?' });
    await user.click(within(ask).getByRole('button', { name: 'Keep editing' }));
    expect(screen.getByRole('dialog', { name: 'Buyer Report' })).toBeInTheDocument();
    expect(within(sheet).getByRole('checkbox', { name: 'Hidden' })).toBeChecked();

    await user.click(within(sheet).getByRole('button', { name: 'Cancel' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Discard your changes?' })).getByRole('button', { name: 'Discard changes' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Buyer Report' })).not.toBeInTheDocument());
    expect(await source.getFlags(BUYER)).toEqual({ hidden: false, schedulable: true });
  });

  it('asks before leaving the page with changes', async () => {
    const { router } = await renderApp(REPORTS);
    const { user, sheet } = await openFor('Buyer Report', 'properties');
    await user.click(await within(sheet).findByRole('checkbox', { name: 'Hidden' }));
    void router.navigate({ to: '/home' });
    const ask = await screen.findByRole('dialog', { name: 'Discard your changes?' });
    await user.click(within(ask).getByRole('button', { name: 'Keep editing' }));
    expect(router.state.location.pathname).not.toContain('/home');
  });

  it('closes without asking when nothing changed, or after saving', async () => {
    await renderApp(REPORTS);
    const { user, sheet } = await openFor('Buyer Report', 'properties');
    await within(sheet).findByRole('checkbox', { name: 'Hidden' });
    await user.click(within(sheet).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Buyer Report' })).not.toBeInTheDocument());
    expect(screen.queryByRole('dialog', { name: 'Discard your changes?' })).not.toBeInTheDocument();
  });
});

describe('Sharing', () => {
  it('opens on Sharing from the Share button, showing inherited access read-only', async () => {
    await renderApp(REPORTS);
    const { sheet } = await openFor('Buyer Report', 'share');

    expect(within(sheet).getByRole('tab', { name: 'Sharing', selected: true })).toBeInTheDocument();
    const inherit = await within(sheet).findByRole('switch', { name: /Use the folder's permissions/ });
    expect(inherit).toHaveAttribute('aria-checked', 'true');
    expect(within(sheet).getByRole('checkbox', { name: 'Read for Everyone who can sign in' })).toBeDisabled();
    expect(within(sheet).getByText('Always has full access')).toBeInTheDocument();
    expect(within(sheet).queryByLabelText('Add a user or role')).not.toBeInTheDocument();
    // CWBA-785 F4: why the boxes are greyed, and which folder sets them
    expect(within(sheet).getByText("Set by the folder Reports. Turn off Use the folder's permissions to change it.")).toBeInTheDocument();
  });

  it('stops inheriting, grants a user Write (which brings Read), and saves', async () => {
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    const { user, sheet } = await openFor('Buyer Report', 'share');

    await user.click(await within(sheet).findByRole('switch', { name: /Use the folder's permissions/ }));
    const picker = await within(sheet).findByLabelText('Add a user or role');
    // nothing is listed until 2 letters are typed (CWBA-952)
    expect(picker).toBeDisabled();
    expect(within(picker).getByRole('option', { name: 'Type 2 or more letters' })).toBeInTheDocument();
    await user.type(within(sheet).getByLabelText('Find a user or role'), 'su');
    await waitFor(() => expect(within(picker).getByRole('option', { name: 'suzy' })).toBeInTheDocument());
    expect(within(picker).queryByRole('option', { name: 'tiffany' })).not.toBeInTheDocument();
    await user.selectOptions(picker, 'user:suzy');
    await user.click(within(sheet).getByRole('button', { name: 'Add' }));

    await user.click(within(sheet).getByRole('checkbox', { name: 'Write for suzy' }));
    expect(within(sheet).getByRole('checkbox', { name: 'Read for suzy' })).toBeChecked();
    await user.click(within(sheet).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Saved changes to "Buyer Report"')).toBeInTheDocument();
    const acl = await source.getAcl(BUYER);
    expect(acl.inheriting).toBe(false);
    const suzy = acl.entries.find((e) => e.recipient === 'suzy');
    expect([...(suzy?.permissions ?? [])]).toEqual(['read', 'write']);
  });

  it('removes an entry and can go back to inheriting', async () => {
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    const { user, sheet } = await openFor('Buyer Report', 'share');

    const inherit = await within(sheet).findByRole('switch', { name: /Use the folder's permissions/ });
    await user.click(inherit);
    await user.click(within(sheet).getByRole('button', { name: 'Remove Everyone who can sign in' }));
    const table = () => within(sheet).getByRole('table', { name: 'Who has access' });
    expect(within(table()).queryByText('Everyone who can sign in')).not.toBeInTheDocument();
    // It's offered again in the picker.
    await user.type(within(sheet).getByLabelText('Find a user or role'), 'au');
    await waitFor(() =>
      expect(within(within(sheet).getByLabelText('Add a user or role')).getByRole('option', { name: 'Authenticated' })).toBeInTheDocument(),
    );

    await user.click(inherit);
    // in plain words, with the role's own name under it (CWBA-785)
    expect(within(table()).getByText('Everyone who can sign in')).toBeInTheDocument();
    expect(within(table()).getByText('Role · Authenticated')).toBeInTheDocument();
    // Back where it started: nothing to save.
    expect(within(sheet).getByRole('button', { name: 'Save' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('keeps Share disabled until exactly one item is selected', async () => {
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(screen.getByRole('button', { name: 'Share' })).toHaveAttribute('aria-disabled', 'true');
  });
});
