/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { chooseFor, fileRow, openFolder, pathId, REPORT } from '../../e2e/support';
import { expect, test as base } from '../support/fixtures';
import type { AdminApi } from '../support/admin-api';

/*
 * CWBA-976: Files. Browsing, filtering, a folder's .zip download and upload round trip, sharing and moving to the trash
 * are in the console e2e (FIL-01, FIL-04, FIL-06, DWN-02, UPL-02, PRP-02..04, FIL-13) and are not repeated here.
 * This file covers new folder, rename, duplicate, move, the trash (restore and delete for good), missing files, and
 * what someone without rights to a folder can do there.
 */

/** `folder(name)`: a folder under Public with the sample report in it, removed after the test, also after a time-out. */
const test = base.extend<{ folder: (name: string) => Promise<string> }>({
  folder: async ({ admin }, use) => {
    const made: string[] = [];
    await use(async (name) => {
      const path = `/public/e2e-f976-${name}`;
      await admin.server.deleteFile(path); // left over from a run that was cut off
      made.push(path);
      await admin.server.createFolder(path);
      await admin.server.copyInto(path, `${REPORT.folder}/${REPORT.file}`);
      return path;
    });
    for (const path of made) await admin.server.deleteFile(path);
  },
});

const exists = async (admin: AdminApi, path: string) =>
  (await admin.request.get(`/pentaho/api/repo/files/${pathId(path)}/properties`, { headers: { Accept: 'application/json' } })).status() === 200;

/** The trash's items, by name. */
async function trashNames(admin: AdminApi): Promise<string[]> {
  const r = await admin.request.get('/pentaho/api/repo/files/deleted', { headers: { Accept: 'application/json' } });
  expect(r.ok(), `GET deleted: ${r.status()}`).toBe(true);
  const { repositoryFileDto } = ((await r.json()) ?? {}) as { repositoryFileDto?: { name: string } | { name: string }[] | null };
  return [repositoryFileDto ?? []].flat().map((f) => f.name);
}

const newMenu = (page: import('@playwright/test').Page) => page.getByRole('banner').getByRole('button', { name: 'New', exact: true });
const trashRow = (page: import('@playwright/test').Page, name: string) =>
  page.getByRole('grid', { name: 'Items in trash' }).getByRole('row').filter({ hasText: name });
const trash = (page: import('@playwright/test').Page) => page.getByRole('tree', { name: 'Folders' }).getByRole('treeitem', { name: 'Trash', exact: true });

test.describe('folders and files', { tag: ['@CWBA-976'] }, () => {
  test('a new folder is made and renamed', async ({ adminPage: page, admin, folder }) => {
    const parent = await folder('new');
    await openFolder(page, parent);
    await newMenu(page).click();
    await page.getByRole('menuitem', { name: 'New folder' }).click();
    const dialog = page.getByRole('dialog', { name: 'New folder' });
    await dialog.getByLabel('Name').fill('Quarter 1');
    await dialog.getByRole('button', { name: 'Create' }).click();
    await expect(fileRow(page, 'Quarter 1')).toBeVisible();
    expect(await exists(admin, `${parent}/Quarter 1`)).toBe(true);

    await chooseFor(page, 'Quarter 1', 'Rename');
    const box = page.getByRole('textbox', { name: 'New name for Quarter 1' });
    await box.fill('Q1 results');
    await box.press('Enter');
    await expect(page.getByText('Renamed to "Q1 results"')).toBeVisible();
    await expect(fileRow(page, 'Q1 results')).toBeVisible();
    expect(await exists(admin, `${parent}/Q1 results`)).toBe(true);
    expect(await exists(admin, `${parent}/Quarter 1`)).toBe(false);
  });

  test('a name with a character the repository refuses is not accepted', async ({ adminPage: page, admin, folder }) => {
    const parent = await folder('badname');
    await openFolder(page, parent);
    await newMenu(page).click();
    await page.getByRole('menuitem', { name: 'New folder' }).click();
    const dialog = page.getByRole('dialog', { name: 'New folder' });
    await dialog.getByLabel('Name').fill('a/b');
    await expect(dialog.getByText('Names can\'t contain "/"')).toBeVisible();
    await page.keyboard.press('Escape');
    expect(await admin.server.list(parent)).toEqual([REPORT.file]);
  });

  test('a report is duplicated, and the copy moved to another folder', async ({ adminPage: page, admin, folder }) => {
    const parent = await folder('dup');
    const target = `${parent}/Archive`;
    await admin.server.createFolder(target);
    await openFolder(page, parent);
    await chooseFor(page, REPORT.title, 'Duplicate');
    const copy = `${REPORT.title} (copy)`;
    await expect(fileRow(page, copy)).toBeVisible();
    expect(await admin.server.list(parent)).toContain(`${copy}.prpt`);

    await chooseFor(page, copy, 'Move…');
    const dialog = page.getByRole('dialog', { name: `Move "${copy}"` });
    await dialog.getByRole('treeitem', { name: 'Archive' }).or(dialog.getByRole('button', { name: 'Archive' })).first().click();
    await dialog.getByRole('button', { name: 'Move here' }).click();
    await expect(fileRow(page, copy)).toHaveCount(0);
    expect(await admin.server.list(target)).toEqual([`${copy}.prpt`]);
    // the same bytes as the original
    const [a, b] = await Promise.all([admin.server.read(`${parent}/${REPORT.file}`), admin.server.read(`${target}/${copy}.prpt`)]);
    expect(a.equals(b)).toBe(true);
  });

  test('the trash: an item sent there is restored, then deleted for good', async ({ adminPage: page, admin, folder }) => {
    const parent = await folder('trash');
    const name = `e2e-f976-trash-${Date.now().toString(36)}`;
    await admin.server.createFolder(`${parent}/${name}`);
    await openFolder(page, parent);
    await chooseFor(page, name, 'Send to trash');
    await expect(fileRow(page, name)).toHaveCount(0);
    expect(await trashNames(admin)).toContain(name);

    await trash(page).click();
    await trashRow(page, name).click();
    await page.getByRole('button', { name: 'Restore', exact: true }).click();
    await expect(page.getByText(`Restored "${name}"`)).toBeVisible();
    expect(await exists(admin, `${parent}/${name}`)).toBe(true);

    await openFolder(page, parent);
    await chooseFor(page, name, 'Send to trash');
    await trash(page).click();
    await trashRow(page, name).click();
    await page.getByRole('button', { name: 'Delete permanently' }).click();
    await page.getByRole('dialog').getByRole('button', { name: /^Delete/ }).click();
    await expect(trashRow(page, name)).toHaveCount(0);
    expect(await trashNames(admin)).not.toContain(name);
    expect(await exists(admin, `${parent}/${name}`)).toBe(false);
  });
});

test.describe('missing files', { tag: ['@CWBA-976'] }, () => {
  test('a file that does not exist answers 404, and its folder page says so', async ({ adminApi, adminPage: page }) => {
    const missing = '/public/e2e-f976-no-such-folder/nothing.prpt';
    expect((await adminApi.request.get(`/pentaho/api/repo/files/${pathId(missing)}/download`)).status()).toBe(404);
    await page.goto(`/pentaho/console/files?path=${encodeURIComponent('/public/e2e-f976-no-such-folder')}`);
    await expect(page.getByText("This folder isn't available")).toBeVisible();
    await page.getByRole('button', { name: 'Go to Public' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Public' })).toBeVisible();
  });
});

test.describe('permissions on files', { tag: ['@CWBA-976'] }, () => {
  test('a user without rights to a folder can read it but not add to it', async ({ admin, noRightsApi, noRightsPage, folder }) => {
    const parent = await folder('readonly');
    // the API: listing works, writing is refused and changes nothing
    const list = await noRightsApi.request.get(`/pentaho/api/repo/files/${pathId(parent)}/children`, { headers: { Accept: 'application/json' } });
    expect(list.status()).toBe(200);
    const made = await noRightsApi.write('put', `/pentaho/api/repo/dirs/${pathId(`${parent}/sneaky`)}`);
    expect(made.status()).toBeGreaterThanOrEqual(400);
    expect(await exists(admin, `${parent}/sneaky`)).toBe(false);
    const renamed = await noRightsApi.write('put', `/pentaho/api/repo/files/${pathId(`${parent}/${REPORT.file}`)}/rename?newName=taken.prpt`);
    expect(renamed.status()).toBeGreaterThanOrEqual(400);
    expect(await admin.server.list(parent)).toEqual([REPORT.file]);

    // the screen: the file is there. New folder is offered (it follows the Create Content permission, not the
    // folder), and making one there is refused with a message
    await openFolder(noRightsPage, parent);
    await expect(fileRow(noRightsPage, REPORT.title)).toBeVisible();
    await newMenu(noRightsPage).click();
    await noRightsPage.getByRole('menuitem', { name: 'New folder' }).click();
    const dialog = noRightsPage.getByRole('dialog', { name: 'New folder' });
    await dialog.getByLabel('Name').fill('sneaky');
    const answer = noRightsPage.waitForResponse((r) => r.request().method() === 'PUT' && r.url().includes('/api/repo/dirs/'));
    await dialog.getByRole('button', { name: 'Create' }).click();
    expect((await answer).status(), 'the server refuses the folder').toBeGreaterThanOrEqual(400);
    // the refusal is told in a notification (the dialog stays open)
    await expect(noRightsPage.locator('[role="status"]').filter({ hasText: /\w/ }).first()).toBeVisible();
    await expect(dialog).toBeVisible();
    expect(await exists(admin, `${parent}/sneaky`)).toBe(false);
  });
});
