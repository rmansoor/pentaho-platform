import { randomBytes } from 'node:crypto';
import AxeBuilder from '@axe-core/playwright';
import type { Browser, Page } from '@playwright/test';
import { de } from '../../src/i18n/de';
import { admin as deAdmin } from '../../src/i18n/de/admin';
import { datasets as deDatasets } from '../../src/i18n/de/datasets';
import { datasources as deDatasources } from '../../src/i18n/de/datasources';
import { schedules as deSchedules } from '../../src/i18n/de/schedules';
import { en } from '../../src/i18n/en';
import { admin as enAdmin } from '../../src/i18n/en/admin';
import { datasets as enDatasets } from '../../src/i18n/en/datasets';
import { datasources as enDatasources } from '../../src/i18n/en/datasources';
import { schedules as enSchedules } from '../../src/i18n/en/schedules';
import { es } from '../../src/i18n/es';
import { admin as esAdmin } from '../../src/i18n/es/admin';
import { datasets as esDatasets } from '../../src/i18n/es/datasets';
import { datasources as esDatasources } from '../../src/i18n/es/datasources';
import { schedules as esSchedules } from '../../src/i18n/es/schedules';
import { fr } from '../../src/i18n/fr';
import { admin as frAdmin } from '../../src/i18n/fr/admin';
import { datasets as frDatasets } from '../../src/i18n/fr/datasets';
import { datasources as frDatasources } from '../../src/i18n/fr/datasources';
import { schedules as frSchedules } from '../../src/i18n/fr/schedules';
import { zhCN } from '../../src/i18n/zh-CN';
import { admin as zhAdmin } from '../../src/i18n/zh-CN/admin';
import { datasets as zhDatasets } from '../../src/i18n/zh-CN/datasets';
import { datasources as zhDatasources } from '../../src/i18n/zh-CN/datasources';
import { schedules as zhSchedules } from '../../src/i18n/zh-CN/schedules';
import type { AdminApi } from '../support/admin-api';
import { ACCOUNTS, password } from '../support/accounts';
import { expect, test } from '../support/fixtures';

/*
 * CWBA-987: cross-cutting checks on a real server. They cover accessibility (axe, WCAG 2.0 to 2.2 A and AA, light and
 * dark), keyboard paths, the console's languages, and the layout at desktop and phone widths.
 *
 * The console's own gates (quality/) run the same axe rules on the sample build, with a baseline. Here, on the real
 * server and with the Studio plugins, any violation fails, since none is known.
 * Languages use a user made for the test, so no shared account's language changes. The language checks:
 *   - each of de, es, fr and zh-CN: no English text of the console is left on screen where that language has its own;
 *   - the pseudo-locale (qps, CWBA-54) wraps every console text in ⟦ ⟧. Anything else on screen must be data the
 *     server sent (names of files, roles, connections), the product name, the user's name or a date.
 */

const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa'];

const CONSOLE = ['home', 'files', 'schedules', 'datasets', 'connections', 'datasources', 'admin'].map((p) => `/pentaho/console/${p}`);
/** The Studio editors, by name: the plugin's id and a page that opens an empty editor. */
const STUDIO_IDS: Record<string, string> = {
  'Studio Analysis': 'analytics-studio', 'Studio Reporting': 'studio-reporting', 'Studio Dashboards': 'studio-dashboards', 'Studio Models': 'studio-models',
};
const STUDIO = {
  'Studio Analysis': '/pentaho/api/repos/analytics-studio/studio.new?type=analysis',
  'Studio Reporting': '/pentaho/api/repos/studio-reporting/reporting.new?type=designer',
  'Studio Dashboards': '/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard',
  'Studio Models': '/pentaho/content/studio-models/resources/web/index.html#/',
} as const;

/** Waits until a page has drawn: no request in flight for a moment, and a main landmark (or the sign-in form). */
async function settle(page: Page) {
  await page.waitForLoadState('networkidle', { timeout: 30_000 }).catch(() => undefined);
  await expect(page.locator('main, [role=main], input[name="j_username"]').first()).toBeVisible({ timeout: 30_000 });
}

async function axe(page: Page): Promise<string[]> {
  const { violations } = await new AxeBuilder({ page }).withTags(WCAG).analyze();
  return violations.map((v) =>
    `${v.id} (${v.impact}): ${v.nodes.length} element(s). ${v.help}\n${v.nodes.slice(0, 5).map((n) => `  ${n.target.join(' ')}  ${n.html.slice(0, 160)}`).join('\n')}`);
}

/** Every string of a catalog, flattened. */
function strings(catalog: unknown, out: string[] = []): string[] {
  if (typeof catalog === 'string') out.push(catalog);
  else if (catalog && typeof catalog === 'object') for (const v of Object.values(catalog)) strings(v, out);
  return out;
}

const CATALOGS = {
  en: [en, enAdmin, enDatasets, enDatasources, enSchedules],
  de: [de, deAdmin, deDatasets, deDatasources, deSchedules],
  es: [es, esAdmin, esDatasets, esDatasources, esSchedules],
  fr: [fr, frAdmin, frDatasets, frDatasources, frSchedules],
  'zh-CN': [zhCN, zhAdmin, zhDatasets, zhDatasources, zhSchedules],
} as const;

/**
 * English texts that, shown in `language`, mean a translation is missing: whole sentences or labels of at least two
 * words, without placeholders, that the language's catalog doesn't also use as they are (a name like "Helix" may
 * stay the same in every language).
 */
function englishOnly(language: Exclude<keyof typeof CATALOGS, 'en'>): Set<string> {
  const theirs = new Set(CATALOGS[language].flatMap((c) => strings(c)));
  return new Set(CATALOGS.en.flatMap((c) => strings(c)).filter((s) => /[a-z]+ [a-z]+/i.test(s) && !/[{}<]/.test(s) && !theirs.has(s)));
}

/** The visible text of a page, one entry per text node. */
const visibleTexts = (page: Page) =>
  page.evaluate(() => {
    const out: string[] = [];
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      const text = n.textContent?.trim();
      const el = n.parentElement;
      if (!text || !el || el.closest('script,style,svg,[aria-hidden="true"]')) continue;
      const box = el.getBoundingClientRect();
      if (box.width && box.height) out.push(text);
    }
    return out;
  });

/** A user of the test's own, signed in, with `locale` saved as their language. Removed by `done()`. */
async function userWithLanguage(browser: Browser, admin: AdminApi, locale: string) {
  const user = `e2e-c987-${locale.toLowerCase().replace(/[^a-z]/g, '')}`;
  const secret = `E2e-${randomBytes(12).toString('base64url')}-1`;
  await admin.server.deleteUser(user);
  await admin.makeUser(user, secret, ['Power User']);
  const context = await browser.newContext();
  const page = await context.newPage();
  await signIn(page, user, secret);
  const url = '/pentaho/api/system/locale';
  const token = await page.request.get(`/pentaho/api/csrf/token?url=${encodeURIComponent(new URL(url, page.url()).href)}`);
  const header = token.headers()['x-csrf-header'];
  const set = await page.request.post(url, {
    headers: { 'Content-Type': 'text/plain', Accept: 'text/plain', ...(header ? { [header]: token.headers()['x-csrf-token']! } : {}) },
    data: locale,
  });
  expect(set.ok(), `set the language: ${set.status()}`).toBe(true);
  return { user, page, done: async () => { await context.close(); await admin.server.deleteUser(user); } };
}

/** Signs in through the login page with the keyboard only, once (a refused sign-in is not retried). */
async function signIn(page: Page, user: string, secret: string) {
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(user);
  await page.locator('input[name="j_password"]').fill(secret);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
  expect(page.url(), `the sign-in of ${user}`).not.toMatch(/login_error|\/Login$/);
}

test.describe('Accessibility', { tag: ['@CWBA-987'] }, () => {
  for (const theme of ['light', 'dark'] as const) {
    test(`the console's pages have no axe violations (${theme})`, async ({ adminPage: page }) => {
      test.setTimeout(180_000);
      await page.emulateMedia({ colorScheme: theme, reducedMotion: 'reduce' });
      const problems: string[] = [];
      for (const path of CONSOLE) {
        await page.goto(path);
        await settle(page);
        for (const v of await axe(page)) problems.push(`${path}: ${v}`);
      }
      expect(problems, problems.join('\n\n')).toEqual([]);
    });

    for (const [name, path] of Object.entries(STUDIO)) {
      test(`${name} has no axe violations (${theme})`, async ({ adminPage: page, admin }, info) => {
        // Studio Models is in a private repository: not on every server (not on CI). A missing plugin's page answers
        // 200 with an empty page, so the server's list of plugins decides.
        const installed = await admin.request.get('/pentaho/api/plugin-manager/v1/installed', { headers: { Accept: 'application/json' } });
        expect(installed.ok(), `installed plugins: ${installed.status()}`).toBe(true);
        const ids = ((await installed.json()) as { plugins: Array<{ id: string }> }).plugins.map((p) => p.id);
        test.skip(!ids.includes(STUDIO_IDS[name]!), `${name} is not installed on this server`);
        if (theme === 'dark' && (name === 'Studio Dashboards' || name === 'Studio Models')) {
          info.annotations.push({ type: 'bug', description: 'CWBA-1092' });
          test.fail(true, 'CWBA-1092: white on the accent colour is 2.8:1 in the dark theme');
        }
        await page.emulateMedia({ colorScheme: theme, reducedMotion: 'reduce' });
        page.on('dialog', (d) => void d.accept());
        await page.goto(path);
        await page.waitForLoadState('networkidle', { timeout: 30_000 }).catch(() => undefined);
        await expect(page.getByRole('button').first()).toBeVisible({ timeout: 30_000 });
        const problems = await axe(page);
        expect(problems, problems.join('\n\n')).toEqual([]);
      });
    }
  }

  test('the sign-in page has no axe violations', async ({ browser }) => {
    const context = await browser.newContext();
    try {
      const page = await context.newPage();
      await page.goto('/pentaho/Login?local=1');
      await settle(page);
      const problems = await axe(page);
      expect(problems, problems.join('\n\n')).toEqual([]);
    } finally {
      await context.close();
    }
  });
});

test.describe('Keyboard', { tag: ['@CWBA-987'] }, () => {
  test('sign in, skip to the content, and reach every area from the menu with the keyboard only', async ({ browser }) => {
    const context = await browser.newContext();
    try {
      const page = await context.newPage();
      const { user } = ACCOUNTS.analyst;
      await page.goto('/pentaho/Login?local=1');
      await page.locator('input[name="j_username"]').focus();
      await page.keyboard.type(user);
      await page.keyboard.press('Tab');
      await expect(page.locator('input[name="j_password"]')).toBeFocused();
      await page.keyboard.type(password('analyst'));
      await page.keyboard.press('Enter');
      await page.waitForURL((url) => !url.pathname.endsWith('/Login'), { timeout: 30_000 });
      await page.goto('/pentaho/console/home');
      await settle(page);

      // the first Tab reaches "Skip to content", which moves the focus into the page's content
      await page.keyboard.press('Tab');
      const skip = page.getByRole('link', { name: 'Skip to content' });
      await expect(skip).toBeFocused();
      await page.keyboard.press('Enter');
      await expect.poll(() => page.evaluate(() => !!document.activeElement?.closest('main, #main'))).toBe(true);

      // the menu's links come next, in order, and Enter opens each area
      for (const [name, path] of [['Files', '/files'], ['Schedules', '/schedules']] as const) {
        await page.goto('/pentaho/console/home');
        await settle(page);
        await page.keyboard.press('Tab');
        let found = false;
        for (let i = 0; i < 12 && !found; i++) {
          await page.keyboard.press('Tab');
          found = await page.getByRole('link', { name, exact: true }).evaluate((el) => el === document.activeElement).catch(() => false);
        }
        expect(found, `Tab reaches ${name}`).toBe(true);
        await page.keyboard.press('Enter');
        await expect(page).toHaveURL(new RegExp(`/pentaho/console${path}`));
      }
    } finally {
      await context.close();
    }
  });

  test('in Files, the arrow keys move through the list and Enter opens a folder; a row menu takes the focus and Escape gives it back', async ({ userPage: page }) => {
    await page.goto('/pentaho/console/files?path=%2Fpublic');
    const grid = page.getByRole('grid', { name: /^Files in/ });
    await expect(grid.getByRole('row').nth(2)).toBeVisible({ timeout: 30_000 });
    await grid.getByRole('row').nth(1).click();
    await page.keyboard.press('ArrowDown');
    const second = grid.getByRole('row').nth(2);
    await expect(second).toBeFocused();
    const name = (await second.getByRole('gridcell').first().textContent())!.replace(/Folder$/, '').trim();

    // the row's own menu: Enter opens it on its first item, Escape closes it and gives the focus back
    const rowMenu = page.getByRole('button', { name: `Actions for ${name}` });
    await rowMenu.focus();
    await page.keyboard.press('Enter');
    await expect(page.getByRole('menu')).toBeVisible();
    await expect(page.getByRole('menu').getByRole('menuitem').first()).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('menu')).toHaveCount(0);
    await expect(rowMenu).toBeFocused();

    await second.focus();
    await page.keyboard.press('Enter');
    await expect(page).toHaveURL(new RegExp(`path=${encodeURIComponent(`/public/${name}`).replace(/%20/g, '(\\+|%20)')}`));
  });

  test("the folder's More actions menu takes the focus, and Escape closes it", async ({ userPage: page }) => {
    test.info().annotations.push({ type: 'bug', description: 'CWBA-1091' });
    test.fail(true, "CWBA-1091: Files' toolbar More actions menu takes no focus and doesn't close with Escape");
    await page.goto('/pentaho/console/files?path=%2Fpublic');
    await expect(page.getByRole('grid', { name: /^Files in/ })).toBeVisible({ timeout: 30_000 });
    const more = page.getByRole('main').getByRole('button', { name: 'More actions' });
    await more.focus();
    await page.keyboard.press('Enter');
    await expect(page.getByRole('menu')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('menu')).toHaveCount(0, { timeout: 5_000 });
    await expect(more).toBeFocused();
  });
});

test.describe('Languages', { tag: ['@CWBA-987'] }, () => {
  for (const language of ['de', 'es', 'fr', 'zh-CN'] as const) {
    test(`the console in ${language} shows no English text it has a translation for`, async ({ browser, admin }) => {
      test.setTimeout(180_000);
      const english = englishOnly(language);
      const { page, done } = await userWithLanguage(browser, admin, language.replace('-', '_'));
      try {
        const found: string[] = [];
        for (const path of CONSOLE) {
          await page.goto(path);
          await settle(page);
          await expect(page.locator('html')).toHaveAttribute('lang', new RegExp(`^${language.split('-')[0]}`));
          for (const text of await visibleTexts(page)) if (english.has(text)) found.push(`${path}: "${text}"`);
        }
        expect(found, `English left in ${language}:\n${found.join('\n')}`).toEqual([]);
      } finally {
        await done();
      }
    });
  }

  test('in the pseudo-locale, every text on screen is a console text, or data the server sent', async ({ browser, admin }) => {
    test.setTimeout(180_000);
    const { user, page, done } = await userWithLanguage(browser, admin, 'qps');
    try {
      const found: string[] = [];
      for (const path of CONSOLE) {
        // what the server sends is data: names of files, roles, connections and models may show untranslated
        const sent: string[] = [];
        const listen = (r: import('@playwright/test').Response) => {
          const type = r.headers()['content-type'] ?? '';
          if (/json|xml|text\/plain/.test(type)) void r.text().then((t) => sent.push(t), () => undefined);
        };
        page.on('response', listen);
        await page.goto(path);
        await settle(page);
        await page.waitForTimeout(500);
        page.off('response', listen);
        const data = sent.join('\n');
        for (const text of await visibleTexts(page)) {
          if (text.includes('⟦') || text.includes('⟧')) continue;
          const pieces = text.split(/\s*·\s*/).filter(Boolean);
          // key names in shortcut hints (⌘K on a Mac, Ctrl K elsewhere) and file sizes (83 B, 1.2 MB) are not words
          const isData = pieces.every((p) => p === 'Helix' || /^([⌘⌃⌥⇧]+|((Ctrl|Alt|Shift)[+ ])+)\w$/.test(p)
            || /^\d+([.,]\d+)? ?(B|KB|MB|GB)$/.test(p) || p === user || /^\w{3} \d{1,2}, \d{4}/.test(p) || data.includes(p)
            || data.includes(JSON.stringify(p).slice(1, -1)));
          if (!isData) found.push(`${path}: "${text}"`);
        }
      }
      expect(found, `Texts the console doesn't translate:\n${found.join('\n')}`).toEqual([]);
    } finally {
      await done();
    }
  });
});

test.describe('Layout', { tag: ['@CWBA-987'] }, () => {
  for (const [name, width, height] of [['desktop', 1280, 800], ['phone', 390, 844]] as const) {
    test(`the console's pages fit a ${name} window (${width} px) without scrolling sideways`, async ({ adminPage: page }, info) => {
      test.setTimeout(180_000);
      if (name === 'phone') {
        info.annotations.push({ type: 'bug', description: 'CWBA-1087' });
        test.fail(true, 'CWBA-1087: Files scrolls sideways as a whole at phone width');
      }
      await page.setViewportSize({ width, height });
      const wide: string[] = [];
      for (const path of CONSOLE) {
        await page.goto(path);
        await settle(page);
        await page.waitForTimeout(300);
        await info.attach(`${name} ${path.split('/').at(-1)}`, { body: await page.screenshot(), contentType: 'image/png' });
        const [scroll, client] = await page.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.clientWidth]);
        if (scroll > client + 1) wide.push(`${path}: ${scroll} px wide in a ${client} px window`);
      }
      expect(wide, wide.join('\n')).toEqual([]);
    });
  }
});
