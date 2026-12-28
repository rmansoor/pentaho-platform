/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Page } from '@playwright/test';
import { adminPage, signIn, test } from './support';

/*
 * CWBA-1131: the console hides what a plugin's own permissions leave a user out of. console-e2e.yml puts a built-in
 * test plugin, e2e-guarded, in the server: one permission ("Use the E2E guarded plugin", held by Administrator from
 * the first start) guards its perspective, its Administration panel and its API, whose address its New item uses.
 * HELIX_E2E_GUARDED=1 says it is there; without it these tests are skipped. Removing and installing a plugin again
 * needs restarts: .github/ci-plugin-manager-e2e.sh checks the hidden items across those.
 */

const AREA = 'E2E guarded area';
const PANEL = 'E2E guarded panel';
const NEW_ITEM = 'E2E guarded item';
const LABELS: Record<string, string> = {
  en: 'Use the E2E guarded plugin',
  de: 'Das E2E-Schutz-Plugin verwenden',
  es: 'Usar el plugin protegido E2E',
  fr: 'Utiliser le plugin protégé E2E',
  'zh-CN': '使用 E2E 受保护插件',
};

test.skip(!process.env.HELIX_E2E_GUARDED, 'needs the e2e-guarded test plugin (HELIX_E2E_GUARDED=1)');

const areas = (p: Page) => p.getByRole('navigation', { name: 'Areas' });

// a pull request's run tests the published server, which may predate CWBA-1131: then there is nothing to check yet
test.beforeEach(async ({ page }) => {
  const response = await page.request.get('/pentaho/api/helix/hidden', { headers: { Accept: 'application/json' } });
  test.skip(response.status() === 404, 'the server has no /api/helix/hidden yet (before CWBA-1131)');
});

async function newMenuItems(p: Page) {
  await p.goto(`/pentaho/console/files?path=${encodeURIComponent('/public')}`);
  await expect(p.getByRole('grid', { name: 'Files in Public' })).toBeVisible();
  await p.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
  await expect(p.getByRole('menuitem', { name: 'New folder', exact: true })).toBeVisible();
  return p.getByRole('menuitem', { name: NEW_ITEM, exact: true });
}

test('the administrator, who holds the permission, sees the area, the panel and the New item', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ page }) => {
  await page.goto('/pentaho/console/home');
  await expect(areas(page).getByRole('link', { name: AREA, exact: true })).toBeVisible();
  await expect(await newMenuItems(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await page.goto('/pentaho/console/admin');
  await expect(adminPage(page, PANEL)).toBeVisible();
});

test('an analyst without it sees none of them, and the server says why', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ newUser, visitor }) => {
  const user = await newUser('guarded-analyst');
  const page = await visitor();
  await signIn(page, user);
  await expect(areas(page).getByRole('link', { name: 'Home', exact: true })).toBeVisible();
  await expect(areas(page).getByRole('link', { name: AREA, exact: true })).toHaveCount(0);
  await expect(await newMenuItems(page)).toHaveCount(0);
  await page.keyboard.press('Escape');

  const response = await page.request.get('/pentaho/api/helix/hidden', { headers: { Accept: 'application/json' } });
  expect(response.ok(), `GET hidden: ${response.status()}`).toBe(true);
  const hidden = (await response.json()) as { menus: { id: string; reason: string; label?: string }[]; newItems: { id: string; reason: string }[] };
  expect(hidden.menus).toContainEqual(expect.objectContaining({ id: 'e2e.guarded.area', reason: 'permission', label: LABELS.en }));
  expect(hidden.newItems).toContainEqual(expect.objectContaining({ id: 'e2e-guarded', reason: 'permission' }));
  // the plugin's API refuses the analyst with the permission's label
  const refused = await page.request.get('/pentaho/plugin/e2e-guarded/api/anything', { headers: { Accept: 'application/json' } });
  expect(refused.status()).toBe(403);
  expect(await refused.json()).toMatchObject({ code: 'permission-required', permission: 'e2e.guarded.use', label: LABELS.en });
});

test('the permission is named in each of the five languages', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ newUser, visitor }) => {
  const user = await newUser('guarded-languages');
  const page = await visitor();
  await signIn(page, user);
  for (const [language, label] of Object.entries(LABELS)) {
    const response = await page.request.get('/pentaho/api/helix/hidden', { headers: { Accept: 'application/json', 'Accept-Language': language } });
    expect(response.ok(), `GET hidden (${language}): ${response.status()}`).toBe(true);
    const { menus } = (await response.json()) as { menus: { id: string; label?: string }[] };
    expect(menus.find((m) => m.id === 'e2e.guarded.area')?.label, language).toBe(label);
  }
});

test('a security administrator without it sees Administration but not the panel', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ server, newUser, visitor }) => {
  const role = 'e2e-security-only';
  await server.createRole(role, ['org.pentaho.security.administerSecurity', 'org.pentaho.repository.read']);
  try {
    const user = await newUser('guarded-security', [role]);
    const page = await visitor();
    await signIn(page, user);
    await page.goto('/pentaho/console/admin');
    await expect(adminPage(page, 'Users')).toBeVisible();
    await expect(adminPage(page, PANEL)).toHaveCount(0);
  } finally {
    await server.deleteRole(role);
  }
});
