import { execFileSync } from 'node:child_process';
import { createHash, generateKeyPairSync, createSign, type KeyObject } from 'node:crypto';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer, type Server } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import type { Page } from '@playwright/test';
import { openAdmin } from '../../e2e/support';
import { expect, test } from '../support/fixtures';

/*
 * CWBA-986: the Plugin Manager's catalog, read from a local mirror, as a server without the portal does. Uploading a
 * package by hand (check, stage, cancel, too new) is in the console e2e (PM-01..04); restart, rollback and removal at
 * start-up in .github/ci-plugin-manager-e2e.sh; connectors on a real server in .github/ci-connector-e2e.sh. Installing
 * from the real portal (sign-in, link token) stays a manual test: the portal is a private service.
 *
 * Each run makes its own catalog key (EC P-256). Its private half stays in this process; its public half goes only
 * into the throwaway server's catalog-keys.json, which is put back as it was afterwards. The mirror is a small HTTP
 * server on 127.0.0.1, serving:
 *   catalog.json(.sig)  e2e-mirror 1.0.0 (withdrawn), 1.1.0 (runs here) and 9.0.0 (needs a newer Helix);
 *                       e2e-tampered 1.0.0, whose package differs from the checksum in the catalog
 *   packages/*.hpk      built with the server's own PackageWriter, unsigned (the server allows unsigned packages
 *                       for this run)
 *
 * HELIX_SERVER_DIR names the server's folder (pentaho-server); locally it defaults to the one harness/server.sh made.
 * Without it, the catalog tests are skipped. HELIX_E2E_MIRROR_PORT: the mirror's port (8968).
 */

const API = '/pentaho/api/plugin-manager/v1';
const SERVER_DIR = process.env.HELIX_SERVER_DIR ?? fileURLToPath(new URL('../.run/pentaho-server', import.meta.url));
const HAS_SERVER = existsSync(join(SERVER_DIR, 'plugin-manager/lib/helix-plugins.jar'));
const PORT = Number(process.env.HELIX_E2E_MIRROR_PORT ?? 8968);
const MIRROR = `http://127.0.0.1:${PORT}/m`;
const PM_DIR = join(SERVER_DIR, 'pentaho-solutions/system/.plugin-manager');
const NAME = 'E2E mirror demo';
const TAMPERED = 'E2E tampered package';

interface Version { version: string; file: string; helix: string; withdrawn?: string }

/** Builds the test packages with the server's own PackageWriter. */
function buildPackages(dir: string, id: string, name: string, versions: Version[]) {
  const jar = join(SERVER_DIR, 'plugin-manager/lib/helix-plugins.jar');
  for (const v of versions) {
    const src = join(dir, `src-${id}-${v.version}`);
    mkdirSync(join(src, 'server'), { recursive: true });
    writeFileSync(join(src, 'server/plugin.xml'), `<plugin title="${id}" name="${id}"></plugin>\n`);
    writeFileSync(join(src, 'helix-plugin.json'), JSON.stringify({
      manifestVersion: 1, id, name, version: v.version, vendor: 'Helix', kind: 'server', license: 'none',
      requires: { helix: v.helix, java: 17 },
    }));
    writeFileSync(join(src, 'sbom.json'), '{"bomFormat": "CycloneDX", "specVersion": "1.5", "components": []}');
    execFileSync('java', ['-cp', jar, 'org.pentaho.helix.plugins.pkg.PackageWriter', '--manifest', join(src, 'helix-plugin.json'),
      '--server', join(src, 'server'), '--sbom', join(src, 'sbom.json'), '--out', join(dir, 'packages')], { stdio: 'pipe' });
  }
}

function entry(dir: string, v: Version, sha256?: string) {
  const bytes = readFileSync(join(dir, 'packages', v.file));
  return {
    version: v.version, channel: 'stable', file: v.file, size: bytes.length,
    sha256: sha256 ?? createHash('sha256').update(bytes).digest('hex'),
    requires: { helix: v.helix }, withdrawn: !!v.withdrawn, ...(v.withdrawn ? { withdrawnReason: v.withdrawn } : {}),
    download: `/packages/${v.file}`,
  };
}

const publicKeyFile = (key: KeyObject, id: string) =>
  JSON.stringify({ version: 1, keys: [{ id, status: 'active', publicKey: key.export({ type: 'spki', format: 'der' }).toString('base64') }] });

/** Puts back a file of the server's as it was (or removes it, if it wasn't there). */
function keep(file: string) {
  const before = existsSync(file) ? readFileSync(file) : null;
  return () => (before === null ? rmSync(file, { force: true }) : writeFileSync(file, before));
}

async function catalogPage(page: Page) {
  await openAdmin(page, 'Plugins from the portal');
  return page.getByRole('region', { name: 'Plugins from the portal' });
}

async function pending(page: Page) {
  const r = await page.request.get(`${API}/installed`, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `GET installed: ${r.status()}`).toBe(true);
  return (((await r.json()) as { pending?: Array<{ id: string; version?: string }> | null }).pending ?? []);
}

test.describe('Plugins from a catalog mirror', { tag: ['@CWBA-986'] }, () => {
  test.skip(!HAS_SERVER, `needs the server's folder (HELIX_SERVER_DIR; not found at ${SERVER_DIR})`);
  test.describe.configure({ mode: 'serial' });

  const work = HAS_SERVER ? mkdtempSync(join(tmpdir(), 'e2e-a986-')) : '';
  const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const restore: Array<() => void> = [];
  const served: string[] = [];
  let server: Server;

  test.beforeAll(async () => {
    const mirror: Version[] = [
      { version: '1.0.0', file: 'e2e-mirror-1.0.0.hpk', helix: '>=1.0.0 <2.0.0', withdrawn: 'E2E: replaced by 1.1.0' },
      { version: '1.1.0', file: 'e2e-mirror-1.1.0.hpk', helix: '>=1.0.0 <2.0.0' },
      { version: '9.0.0', file: 'e2e-mirror-9.0.0.hpk', helix: '>=9.0.0' },
    ];
    const tampered: Version = { version: '1.0.0', file: 'e2e-tampered-1.0.0.hpk', helix: '>=1.0.0 <2.0.0' };
    buildPackages(work, 'e2e-mirror', NAME, mirror);
    buildPackages(work, 'e2e-tampered', TAMPERED, [tampered]);
    const catalog = Buffer.from(JSON.stringify({
      catalogVersion: 1, generatedAt: new Date().toISOString(), publisher: MIRROR,
      plugins: [
        { id: 'e2e-mirror', name: NAME, kind: 'server', license: 'none', versions: mirror.map((v) => entry(work, v)) },
        // the catalog promises other bytes than the mirror serves
        { id: 'e2e-tampered', name: TAMPERED, kind: 'server', license: 'none', versions: [entry(work, tampered, '0'.repeat(64))] },
      ],
    }));
    writeFileSync(join(work, 'catalog.json'), catalog);
    writeFileSync(join(work, 'catalog.json.sig'), createSign('SHA256').update(catalog).sign(privateKey).toString('base64'));

    server = createServer((req, res) => {
      const path = (req.url ?? '').replace(/^\/m\//, '');
      const file = join(work, path);
      if (!/^(catalog\.json(\.sig)?|packages\/[\w.-]+\.hpk)$/.test(path) || !existsSync(file)) {
        res.writeHead(404).end();
        return;
      }
      served.push(path);
      res.writeHead(200).end(readFileSync(file));
    });
    await new Promise<void>((ok, fail) => server.once('error', fail).listen(PORT, '127.0.0.1', ok));

    mkdirSync(PM_DIR, { recursive: true });
    const keys = join(PM_DIR, 'catalog-keys.json');
    const props = join(PM_DIR, 'plugin-manager.properties');
    restore.push(keep(keys), keep(props));
    const old = existsSync(props) ? readFileSync(props, 'utf8').split('\n').filter((l) => !/^\s*(catalog-mirror|allow-unsigned)\s*=/.test(l)) : [];
    writeFileSync(props, [...old.filter(Boolean), 'allow-unsigned=true', `catalog-mirror=${MIRROR}`, ''].join('\n'));
    writeFileSync(keys, publicKeyFile(publicKey, 'e2e-a986'));
  });

  test.afterAll(async ({ admin }) => {
    for (const id of ['e2e-mirror', 'e2e-tampered']) await admin.write('delete', `${API}/pending/${id}`).catch(() => undefined);
    restore.reverse().forEach((r) => r());
    await new Promise((ok) => (server ? server.close(ok) : ok(undefined)));
    if (work) rmSync(work, { recursive: true, force: true });
  });

  test('the catalog API leaves the withdrawn version out of what it offers', async ({ admin }) => {
    const r = await admin.request.get(`${API}/available`, { headers: { Accept: 'application/json' } });
    expect(r.ok(), `GET available: ${r.status()}`).toBe(true);
    const body = (await r.json()) as { available: Array<{ id: string; version: string }> };
    const offered = body.available.filter((o) => o.id === 'e2e-mirror').map((o) => o.version);
    expect(offered).toEqual(['1.1.0']);
  });

  test('the catalog offers what this server can run, and names what it can\'t and why', async ({ adminPage: page }) => {
    const region = await catalogPage(page);
    await expect(region).toContainText(`reads the plugin catalog from the mirror ${MIRROR}`);
    await expect(region).toContainText(/Catalog generated on \d{4}-\d{2}-\d{2}/);
    const notInstalled = region.getByRole('list', { name: 'Not installed yet' });
    const demo = notInstalled.getByRole('listitem').filter({ hasText: NAME });
    // 1.1.0 is offered; 1.0.0 is withdrawn, so it isn't; 9.0.0 is named with the reason it can't run here
    await expect(demo).toContainText('Version 1.1.0');
    await expect(demo).not.toContainText('Version 1.0.0');
    await expect(demo).toContainText(/9\.0\.0 can't run here: .*needs Helix >=9\.0\.0/);
    await expect(demo.getByRole('button', { name: `Install ${NAME} 1.1.0` })).toBeVisible();
    await expect(region.getByRole('button', { name: /^Install .* 9\.0\.0$/ })).toHaveCount(0);
    await expect(region.getByRole('button', { name: /^Install .* 1\.0\.0$/ }).filter({ hasText: NAME })).toHaveCount(0);
    expect(served).toContain('catalog.json.sig');
  });

  test('Install downloads the package from the mirror and stages it; Cancel takes it back', async ({ adminPage: page }) => {
    const region = await catalogPage(page);
    await region.getByRole('button', { name: `Install ${NAME} 1.1.0` }).click();
    await expect(page.getByText(`${NAME} 1.1.0 is staged. It is installed at the next start of the server.`)).toBeVisible({ timeout: 30_000 });
    expect(served).toContain('packages/e2e-mirror-1.1.0.hpk');
    expect(await pending(page)).toContainEqual(expect.objectContaining({ id: 'e2e-mirror', version: '1.1.0' }));

    await openAdmin(page, 'Installed plugins');
    const waiting = page.getByRole('status', { name: 'Waiting for the next start' });
    await expect(waiting).toContainText(`Install ${NAME} 1.1.0`);
    await expect(page.getByRole('table', { name: 'Installed plugins' }).getByRole('row').filter({ hasText: NAME })).toContainText('Restart needed');
    await waiting.getByRole('button', { name: `Cancel the change to ${NAME}` }).click();
    await expect(waiting).toHaveCount(0);
    expect(await pending(page)).not.toContainEqual(expect.objectContaining({ id: 'e2e-mirror' }));
  });

  test("a package that doesn't match the catalog's checksum is refused, and nothing is staged", async ({ adminPage: page }) => {
    const region = await catalogPage(page);
    await region.getByRole('button', { name: `Install ${TAMPERED} 1.0.0` }).click();
    await expect(page.getByText(new RegExp(`${TAMPERED} 1\\.0\\.0 is staged`))).toHaveCount(0);
    await expect.poll(() => served.includes('packages/e2e-tampered-1.0.0.hpk'), { timeout: 30_000 }).toBe(true);
    await expect(page.getByRole('alert').or(page.getByRole('status')).filter({ hasText: /checksum|sha-?256|doesn't match|does not match/i }).first())
      .toBeVisible({ timeout: 30_000 });
    expect(await pending(page)).not.toContainEqual(expect.objectContaining({ id: 'e2e-tampered' }));
  });

  test('a catalog signed by a key this server doesn\'t trust is refused', async ({ adminPage: page }) => {
    const keys = join(PM_DIR, 'catalog-keys.json');
    const ours = readFileSync(keys);
    writeFileSync(keys, publicKeyFile(generateKeyPairSync('ec', { namedCurve: 'prime256v1' }).publicKey, 'e2e-a986-other'));
    try {
      const region = await catalogPage(page);
      await expect(region.getByRole('alert')).toContainText("The portal's catalog can't be read: The plugin catalog's signature matches none of the trusted catalog keys");
      await expect(region.getByRole('list', { name: 'Not installed yet' })).toHaveCount(0);
      await expect(region.getByRole('button', { name: /^Install / })).toHaveCount(0);
    } finally {
      writeFileSync(keys, ours);
    }
  });

  test('someone without administration rights can read neither the catalog nor the installed plugins', async ({ noRightsApi, userApi }) => {
    for (const api of [noRightsApi, userApi]) {
      for (const path of ['available', 'installed', 'portal']) {
        const r = await api.request.get(`${API}/${path}`, { headers: { Accept: 'application/json' } });
        expect(r.status(), `${path} as a non-administrator`).toBeGreaterThanOrEqual(401);
        expect(r.status()).toBeLessThan(500);
      }
      const install = await api.write('post', `${API}/install-from-portal`, { data: { id: 'e2e-mirror', version: '1.1.0', beta: false } });
      expect(install.status(), 'install from the catalog as a non-administrator').toBeGreaterThanOrEqual(401);
      expect(install.status()).toBeLessThan(500);
    }
    expect(served.filter((p) => p.startsWith('packages/e2e-mirror-1.1.0')).length, 'no download for a non-administrator').toBeLessThanOrEqual(1);
  });
});

test('Connector drivers says when no installed connector needs a driver, and links to Installed plugins', { tag: ['@CWBA-986'] }, async ({ adminPage: page }) => {
  await openAdmin(page, 'Connector drivers');
  const region = page.getByRole('region', { name: 'Connector drivers' });
  const none = region.getByText('No installed connector needs a driver you supply.');
  // the page has drawn once it says either that none is needed or which connectors need one
  await expect(none.or(region.getByRole('list')).first()).toBeVisible({ timeout: 30_000 });
  test.skip(!(await none.isVisible()), 'a connector on this server needs a driver; the list is checked by hand');
  await region.getByRole('button', { name: 'Installed plugins' }).click();
  await expect(page.getByRole('table', { name: 'Installed plugins' })).toBeVisible();
});
