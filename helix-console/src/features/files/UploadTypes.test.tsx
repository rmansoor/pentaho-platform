/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { canStore, importExtensionOf, isDataFile } from './upload-types';

/* CWBA-1019: the upload dialog lists what it can store and sends data files to Datasets. */
async function openUpload(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: /^New/ }));
  await user.click(screen.getByRole('menuitem', { name: 'Upload files' }));
  return screen.findByRole('dialog', { name: 'Upload files' });
}

describe('Upload file types (CWBA-1019)', () => {
  it('judges a file as the server does', () => {
    expect(importExtensionOf('a.b.prpt')).toBe('prpt');
    expect(canStore('Q4.prpt', ['prpt'])).toBe(true);
    expect(canStore('Q4.PRPT', ['prpt'])).toBe(false);
    expect(canStore('notes.txt', ['prpt'])).toBe(false);
    expect(canStore('notes.txt', null)).toBe(true);
    expect(['a.csv', 'b.XLSX', 'c.parquet', 'd.txt', 'e.json'].every(isDataFile)).toBe(true);
    expect(isDataFile('f.prpt')).toBe(false);
  });

  it('lists the types and names a file it can’t store before sending it', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource());
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);
    await user.click(await within(dialog).findByText('Which files can be uploaded?'));
    expect(within(dialog).getByText(/\.prpt, .*\.zip/)).toBeInTheDocument();

    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['a,b'], 'orders.csv', { type: 'text/csv' })]);
    const list = within(dialog).getByRole('list', { name: 'Files to upload' });
    expect(within(list).getByText(/Can't be stored in Files/)).toBeInTheDocument();
    const upload = within(dialog).getByRole('button', { name: 'Upload' });
    expect(upload).toHaveAttribute('aria-disabled', 'true');
    expect(upload).toHaveAttribute('title', "Remove the files Files can't store");
  });

  it('makes a dataset from a data file, with the file already chosen', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource());
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);
    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['a,b'], 'orders.csv', { type: 'text/csv' })]);
    await user.click(await within(dialog).findByRole('button', { name: 'Make a dataset' }));

    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/datasets\/new$/));
    expect(screen.queryByRole('dialog', { name: 'Upload files' })).toBeNull();
    expect(await screen.findByText('Chosen file: orders.csv')).toBeInTheDocument();
    expect(screen.getByDisplayValue('orders')).toBeInTheDocument();
  });

  it('offers no dataset to someone without data access', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource({ permissions: { hasDataAccess: false } }));
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);
    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['a,b'], 'orders.csv', { type: 'text/csv' })]);
    await within(dialog).findByText(/Can't be stored in Files/);
    expect(within(dialog).queryByRole('button', { name: 'Make a dataset' })).toBeNull();
  });
});
