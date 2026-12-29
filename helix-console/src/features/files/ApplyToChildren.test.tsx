/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import type { AclEntry, FileAcl, Permission } from '../../api/repo';

const FOLDER = '/public/Steel Wheels';
const BUYER = '/public/Steel Wheels/Reports/Buyer Report.prpt';
const entry = (recipient: string, kind: 'user' | 'role', ...perms: Permission[]): AclEntry => ({ recipient, kind, permissions: new Set(perms), modifiable: true });
const own = (...entries: AclEntry[]): FileAcl => ({ owner: 'admin', ownerKind: 'user', inheriting: false, entries });

describe('Sharing › Apply to everything inside (CWBA-26, PRP-05)', () => {
  it('previews who gains access, warns when items open up, applies, and undoes', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await source.setAcl(FOLDER, own(entry('Authenticated', 'role', 'read')));
    await source.setAcl(BUYER, own(entry('suzy', 'user', 'read', 'write')));
    await renderApp('/files?path=/public', source);
    const grid = await screen.findByRole('grid', { name: 'Files in Public' });
    await user.click(within(grid).getByText('Steel Wheels').closest('[role="row"]')!);
    await user.click(screen.getByRole('button', { name: 'Share' }));
    const sheet = await screen.findByRole('dialog', { name: 'Steel Wheels' });
    await user.click(await within(sheet).findByRole('button', { name: 'Apply to everything inside…' }));

    const dialog = await screen.findByRole('dialog', { name: 'Apply the permissions of "Steel Wheels" to everything inside' });
    const list = await within(dialog).findByRole('list', { name: 'Items that will change' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(1);
    expect(list).toHaveTextContent('Gains access: Authenticated (Read)');
    expect(list).toHaveTextContent('Loses access: suzy (Read, Write)');
    expect(dialog).toHaveTextContent('1 item becomes visible to more people.');
    expect(dialog).toHaveTextContent('Items you can’t see aren’t included.');

    await user.click(within(dialog).getByRole('button', { name: 'Replace permissions on 1 item (1 become visible to more people)' }));
    expect(await within(dialog).findByText('1 item now uses this folder’s permissions.')).toBeInTheDocument();
    expect((await source.getAcl(BUYER)).inheriting).toBe(true);

    await user.click(within(dialog).getByRole('button', { name: 'Undo' }));
    expect(await within(dialog).findByText('1 item has its own permissions back.')).toBeInTheDocument();
    expect((await source.getAcl(BUYER)).inheriting).toBe(false);
  });

  it('waits for the folder’s own changes to be saved first', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public');
    const grid = await screen.findByRole('grid', { name: 'Files in Public' });
    await user.click(within(grid).getByText('Steel Wheels').closest('[role="row"]')!);
    await user.click(screen.getByRole('button', { name: 'Share' }));
    const sheet = await screen.findByRole('dialog', { name: 'Steel Wheels' });
    const apply = await within(sheet).findByRole('button', { name: 'Apply to everything inside…' });
    expect(apply).toHaveAttribute('aria-disabled', 'false');
    await user.click(within(sheet).getByRole('switch', { name: /Use the folder's permissions/ }));
    await waitFor(() => expect(apply).toHaveAttribute('aria-disabled', 'true'));
    expect(apply).toHaveAttribute('title', 'Save this folder’s permissions first');
  });
});
