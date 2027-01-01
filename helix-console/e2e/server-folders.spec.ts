/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Page } from '@playwright/test';
import { csrfHeaders, PASSWORD, test } from './support';

/** With LC_EVIDENCE set (a folder), saves a screenshot as <folder>/<ticket>/<name>.png: the live check's evidence. */
async function evidence(page: Page, ticket: string, name: string) {
  if (!process.env.LC_EVIDENCE) return;
  await page.screenshot({ path: `${process.env.LC_EVIDENCE}/${ticket}/${name}.png`, fullPage: true });
}

/*
 * Folders of the server as VFS connections of type "Local folder" (CWBA-1080), on a running server (live check of
 * 2026-12-31, round 2, group D2). The server must be started with the system property vfs.local.roots naming one
 * folder, and LC_VFS_ROOT must give the same folder, holding:
 *
 *   sales/2026/q1.csv          a small CSV
 *   hr/                        an empty folder
 *   into-server -> <the server's pentaho-solutions>   a symbolic link into the server
 *
 * Without LC_VFS_ROOT, or on a server whose operator allowed no folder, the tests check only that nothing is offered.
 * Everything made here is named "lc-D2-1080 ..." and removed afterwards; the chosen folders are put back as they were.
 */

const VFS = '/pentaho/plugin/helix-cloud-storage/api/v1/connections';
const FOLDERS = `${VFS}/server-folders`;
const FILES = '/pentaho/plugin/data-access/api/v2/connections/files';
const FILE_ACCESS = '/pentaho/plugin/data-access/api/v2/settings/file-connections';
const ROOT = process.env.LC_VFS_ROOT?.replace(/\/$/, '');
const NAME = 'lc-D2-1080 sales-local';

type Folders = { allowed: string[]; chosen: string[]; network: string[] };

async function folders(page: Page): Promise<Folders> {
  const r = await page.request.get(FOLDERS, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `GET server-folders: ${r.status()}`).toBe(true);
  return (await r.json()) as Folders;
}

async function choose(page: Page, chosen: string[]) {
  const r = await page.request.put(FOLDERS, {
    data: { folders: chosen },
    headers: { Accept: 'application/json', 'Content-Type': 'application/json', ...(await csrfHeaders(page.request, FOLDERS)) },
  });
  expect(r.ok(), `PUT server-folders: ${r.status()} ${await r.text()}`).toBe(true);
}

async function deleteConnections(page: Page, name: string) {
  const r = await page.request.get(VFS, { headers: { Accept: 'application/json' } });
  expect(r.ok()).toBe(true);
  for (const c of ((await r.json()) as { id: string; name: string }[]).filter((x) => x.name === name)) {
    const target = `${VFS}/${encodeURIComponent(c.id)}?confirm=true`;
    const d = await page.request.delete(target, { headers: { Accept: 'application/json', ...(await csrfHeaders(page.request, target)) } });
    expect(d.ok(), `delete ${name}: ${d.status()}`).toBe(true);
  }
}

const card = (page: Page, heading: string) => page.locator('div.flex.flex-col.gap-4').filter({ has: page.getByRole('heading', { name: heading, exact: true }) }).last();

test.describe('Server folders as VFS connections', () => {
  test('without an allowed folder nothing is offered', { tag: ['@VFS-08', '@CWBA-1080'] }, async ({ page }) => {
    const state = await folders(page);
    test.skip(state.allowed.length > 0, 'this server allows folders (vfs.local.roots is set)');
    await page.goto('/pentaho/console/admin?tab=connections');
    const servers = card(page, 'Server folders');
    await expect(servers).toContainText('hasn’t allowed any folder');
    await expect(servers).toContainText('vfs.local.roots');
    await expect(servers.getByRole('button', { name: 'Add' })).toHaveCount(0);
    expect(state).toEqual({ allowed: [], chosen: [], network: [] });
  });

  test('an administrator chooses a folder inside the allowed one; a Local folder connection reads it', { tag: ['@VFS-08', '@CWBA-1080'] }, async ({ page, newUser, playwright, baseURL }) => {
    test.setTimeout(180_000);
    test.skip(!ROOT, 'set LC_VFS_ROOT to the folder named in the server’s vfs.local.roots');
    const before = await folders(page);
    test.skip(before.allowed.length === 0, 'the server was started without vfs.local.roots');
    const allowedRoot = before.allowed.find((a) => a === ROOT || ROOT!.endsWith(a) || a.endsWith(ROOT!));
    expect(allowedRoot, `LC_VFS_ROOT ${ROOT} is one of the allowed folders ${before.allowed.join(', ')}`).toBeTruthy();
    const root = allowedRoot!;
    const sales = `${root}/sales`;
    await deleteConnections(page, NAME);
    await choose(page, before.chosen.filter((c) => c !== sales));
    try {
      await page.goto('/pentaho/console/admin?tab=connections');
      const servers = card(page, 'Server folders');
      await expect(servers.getByRole('list', { name: 'Allowed by the operator' })).toContainText(root);

      // refused choices: outside, relative, missing, and a link into the server; the message names what was typed
      for (const bad of ['/etc', 'relative/path', `${root}/missing`, `${root}/into-server`]) {
        await servers.getByLabel(/^Folder to add/).fill(bad);
        await servers.getByRole('button', { name: 'Add', exact: true }).click();
        await expect(page.getByText(`'${bad}' can't be chosen`).first()).toBeVisible();
        if (bad.endsWith('into-server')) await evidence(page, 'CWBA-1080', 'refused-link-into-server');
      }
      expect((await folders(page)).chosen).not.toContain(sales);

      await servers.getByLabel(/^Folder to add/).fill(sales);
      await servers.getByRole('button', { name: 'Add', exact: true }).click();
      await expect(page.getByText('The server folders were saved.')).toBeVisible();
      await expect(servers.getByRole('listitem', { name: sales })).toBeVisible();
      await evidence(page, 'CWBA-1080', 'chosen-sales');

      // a Local folder connection in the chosen folder
      const vfsCard = card(page, 'VFS connections');
      await vfsCard.getByRole('button', { name: 'Add a VFS connection' }).click();
      const dialog = page.getByRole('dialog', { name: 'New VFS connection' });
      await dialog.getByLabel('Name').fill(NAME);
      await dialog.getByLabel('Type').selectOption({ label: 'Local folder' });
      const folder = dialog.getByLabel(/^Server folder/);
      await expect(folder.locator('option')).toContainText([sales]);
      await folder.selectOption(sales);
      await dialog.getByLabel(/^Folder inside it/).fill('2026');
      await evidence(page, 'CWBA-1080', 'new-local-folder-connection');
      await dialog.getByRole('button', { name: 'Save' }).click();
      await expect(vfsCard.getByRole('listitem', { name: NAME })).toContainText(`${sales}/2026`);
      await evidence(page, 'CWBA-1080', 'local-folder-connection-saved');

      // a container outside the chosen folders is refused
      const hr = await page.request.post(VFS, {
        data: { name: 'lc-D2-1080 hr', type: 'local', settings: {}, secrets: {}, container: `${root}/hr`, shares: [] },
        headers: { Accept: 'application/json', 'Content-Type': 'application/json', ...(await csrfHeaders(page.request, VFS)) },
      });
      expect(hr.status()).toBe(422);
      expect(await hr.text()).toContain('must be one of the chosen server folders, or inside one');

      // datasets read it, once it is allowed for datasets
      const access = await page.request.get(FILE_ACCESS, { headers: { Accept: 'application/json' } });
      expect(access.ok()).toBe(true);
      const list = (await access.json()) as { name: string; type: string; allowed: boolean }[];
      const allowed = list.map((c) => (c.name === NAME ? { ...c, allowed: true } : c));
      const put = await page.request.put(FILE_ACCESS, {
        data: allowed,
        headers: { Accept: 'application/json', 'Content-Type': 'application/json', ...(await csrfHeaders(page.request, FILE_ACCESS)) },
      });
      expect(put.ok(), `allow for datasets: ${put.status()} ${await put.text()}`).toBe(true);
      const files = await page.request.get(`${FILES}/${encodeURIComponent(NAME)}`, { headers: { Accept: 'application/json' } });
      expect(files.ok(), `list files: ${files.status()}`).toBe(true);
      expect(await files.text()).toContain('q1.csv');

      // somebody who isn't an administrator can neither see nor choose server folders
      const viewer = await newUser('1080-viewer');
      // no cookies: in Playwright Test a new request context starts from the project's storage state, the administrator's
      const other = await playwright.request.newContext({ baseURL, storageState: { cookies: [], origins: [] }, httpCredentials: { username: viewer, password: PASSWORD, send: 'always' } });
      try {
        expect((await other.get(FOLDERS, { headers: { Accept: 'application/json' } })).status()).toBe(403);
        const tokens = await csrfHeaders(other, FOLDERS);
        expect((await other.put(FOLDERS, { data: { folders: [root] }, headers: { 'Content-Type': 'application/json', ...tokens } })).status()).toBe(403);
      } finally {
        await other.dispose();
      }
    } finally {
      await deleteConnections(page, NAME);
      await deleteConnections(page, 'lc-D2-1080 hr');
      await choose(page, before.chosen);
    }
  });
});
