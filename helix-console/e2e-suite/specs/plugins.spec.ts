/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { execFileSync, spawn, type ChildProcess } from 'node:child_process';
import { createHash, generateKeyPairSync, createSign, randomBytes, type KeyObject } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer, type Server } from 'node:http';
import { connect } from 'node:net';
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
 *                       e2e-tampered 1.0.0, whose package differs from the checksum in the catalog;
 *                       a connector-only plugin with a fresh id each run (CWBA-1236), added at once with no restart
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
const HAS_H2 = !!process.env.HELIX_E2E_H2_JAR && existsSync(process.env.HELIX_E2E_H2_JAR);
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

/**
 * A connector-only plugin (CWBA-1236), like the live connector test's below: H2's driver (HELIX_E2E_H2_JAR) as a
 * connector. A package must bundle its driver, so without that jar there is no such plugin and its test skips.
 */
function buildConnector(dir: string, id: string, connector: string, name: string, v: Version) {
  const jar = join(SERVER_DIR, 'plugin-manager/lib/helix-plugins.jar');
  const src = join(dir, `src-${id}`);
  const lib = join(src, 'server/connectors', connector, 'lib');
  mkdirSync(lib, { recursive: true });
  writeFileSync(join(src, 'server/connectors', connector, 'connector.json'), JSON.stringify({
    descriptorVersion: 1, id: connector, name, category: 'database', kind: 'jdbc',
    jdbc: { driverClass: 'org.h2.Driver', urlTemplate: 'jdbc:h2:tcp://{host}:{port}/mem:{database}', urlPrefixes: ['jdbc:h2:tcp:'], validationQuery: 'SELECT 1' },
    properties: [
      { name: 'host', label: 'Host', type: 'string', required: true },
      { name: 'port', label: 'Port', type: 'int', required: true },
      { name: 'database', label: 'Database', type: 'string', required: true },
    ],
    capabilities: ['read', 'test'],
  }));
  copyFileSync(H2_JAR!, join(lib, 'h2.jar'));
  writeFileSync(join(src, 'server/plugin.xml'), `<plugin name="${id}" title="${name}"/>\n`);
  writeFileSync(join(src, 'helix-plugin.json'), JSON.stringify({
    manifestVersion: 1, id, name, version: v.version, vendor: 'Helix', kind: 'server', license: 'none',
    requires: { helix: v.helix }, provides: { connectors: [connector] },
  }));
  writeFileSync(join(src, 'sbom.json'), '{"bomFormat": "CycloneDX", "specVersion": "1.5", "components": []}');
  execFileSync('java', ['-cp', jar, 'org.pentaho.helix.plugins.pkg.PackageWriter', '--manifest', join(src, 'helix-plugin.json'),
    '--server', join(src, 'server'), '--sbom', join(src, 'sbom.json'), '--out', join(dir, 'packages')], { stdio: 'pipe' });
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
  // CWBA-1236: a fresh connector each run, so a server that kept the last run's is no problem
  const run = randomBytes(3).toString('hex');
  const CONNECTOR_ID = `connector-e2e${run}`;
  const CONNECTOR_NAME = `E2E live connector ${run}`;
  const connector: Version = { version: '1.0.0', file: `${CONNECTOR_ID}-1.0.0.hpk`, helix: '>=1.0.0-0 <2.0.0' };

  test.beforeAll(async () => {
    const mirror: Version[] = [
      { version: '1.0.0', file: 'e2e-mirror-1.0.0.hpk', helix: '>=1.0.0 <2.0.0', withdrawn: 'E2E: replaced by 1.1.0' },
      { version: '1.1.0', file: 'e2e-mirror-1.1.0.hpk', helix: '>=1.0.0 <2.0.0' },
      { version: '9.0.0', file: 'e2e-mirror-9.0.0.hpk', helix: '>=9.0.0' },
    ];
    const tampered: Version = { version: '1.0.0', file: 'e2e-tampered-1.0.0.hpk', helix: '>=1.0.0 <2.0.0' };
    buildPackages(work, 'e2e-mirror', NAME, mirror);
    buildPackages(work, 'e2e-tampered', TAMPERED, [tampered]);
    if (HAS_H2) buildConnector(work, CONNECTOR_ID, `e2e${run}`, CONNECTOR_NAME, connector);
    const catalog = Buffer.from(JSON.stringify({
      catalogVersion: 1, generatedAt: new Date().toISOString(), publisher: MIRROR,
      plugins: [
        { id: 'e2e-mirror', name: NAME, kind: 'server', license: 'none', versions: mirror.map((v) => entry(work, v)) },
        // the catalog promises other bytes than the mirror serves
        { id: 'e2e-tampered', name: TAMPERED, kind: 'server', license: 'none', versions: [entry(work, tampered, '0'.repeat(64))] },
        ...(HAS_H2 ? [{ id: CONNECTOR_ID, name: CONNECTOR_NAME, kind: 'server', license: 'none', versions: [entry(work, connector)] }] : []),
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

  test('a new connector from the catalog is in use at once and says so; it waits for no restart (CWBA-1236)', async ({ adminPage: page }) => {
    test.skip(!HAS_H2, 'needs H2 (HELIX_E2E_H2_JAR) to bundle in the connector package');
    const region = await catalogPage(page);
    await region.getByRole('button', { name: `Install ${CONNECTOR_NAME} 1.0.0` }).click();
    // in use, possibly with its connector named as unusable when the server has no H2 driver to bundle
    await expect(page.getByText(new RegExp(`^${CONNECTOR_NAME} 1\\.0\\.0 is installed(,| and in use)`))).toBeVisible({ timeout: 30_000 });
    await expect(page.getByText(`${CONNECTOR_NAME} 1.0.0 is staged. It is installed at the next start of the server.`)).toHaveCount(0);
    expect(await pending(page)).not.toContainEqual(expect.objectContaining({ id: CONNECTOR_ID }));

    await openAdmin(page, 'Installed plugins');
    const row = page.getByRole('table', { name: 'Installed plugins' }).getByRole('row').filter({ hasText: CONNECTOR_NAME });
    await expect(row).toContainText('Running');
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

/*
 * A connector plugin installed through the console while the server runs, then used: a JDBC connector made of H2's
 * driver (as .github/ci-connector-e2e.sh builds it), against an H2 database this file starts on 127.0.0.1 with a
 * password made for the run. HELIX_E2E_H2_JAR names the H2 jar (h2-2.3.232.jar from Maven Central); without it, these
 * tests skip. HELIX_E2E_H2_PORT: H2's port (8969). Native connectors and write-through need a native test connector
 * package: not here yet (see the test plan).
 */
const H2_JAR = process.env.HELIX_E2E_H2_JAR;
const H2_PORT = Number(process.env.HELIX_E2E_H2_PORT ?? 8969);
const DATASETS = '/pentaho/plugin/data-access/api/v2/datasets';

test.describe('A connector plugin, installed while the server runs', { tag: ['@CWBA-986'] }, () => {
  test.skip(!HAS_SERVER || !H2_JAR || !existsSync(H2_JAR), 'needs the server folder and HELIX_E2E_H2_JAR (an H2 jar)');
  test.describe.configure({ mode: 'serial' });

  const run = randomBytes(3).toString('hex');
  const pluginId = `e2e-a986-h2-${run}`;
  const connectorId = `e2ea986h2${run}`;
  const connectorName = `H2 (e2e 986 ${run})`;
  const connection = `e2e 986 h2 ${run}`;
  const datasetName = `e2e 986 h2 ${run}`;
  const datasetId = `e2e-986-h2-${run}`;
  const dbPassword = `kit-${randomBytes(9).toString('base64url')}`;
  const work = HAS_SERVER && H2_JAR ? mkdtempSync(join(tmpdir(), 'e2e-a986-h2-')) : '';
  let h2: ChildProcess | undefined;
  let hpk = '';
  let restoreProps: (() => void) | undefined;

  test.beforeAll(async () => {
    // the test package is unsigned: this throwaway server allows unsigned packages while these tests run
    mkdirSync(PM_DIR, { recursive: true });
    const props = join(PM_DIR, 'plugin-manager.properties');
    restoreProps = keep(props);
    const old = existsSync(props) ? readFileSync(props, 'utf8').split('\n').filter((l) => l.trim() && !/^\s*allow-unsigned\s*=/.test(l)) : [];
    writeFileSync(props, [...old, 'allow-unsigned=true', ''].join('\n'));
    h2 = spawn('java', ['-cp', H2_JAR!, 'org.h2.tools.Server', '-tcp', '-tcpPort', String(H2_PORT), '-ifNotExists'], { stdio: 'ignore' });
    await expect.poll(() => new Promise<boolean>((ok) => {
      const s = connect(H2_PORT, '127.0.0.1', () => { s.end(); ok(true); }).on('error', () => ok(false));
    }), { timeout: 30_000 }).toBe(true);
    const fixture = join(work, 'fixture.sql');
    writeFileSync(fixture, [
      'CREATE TABLE QUADRANT_ACTUALS (REGION VARCHAR(50), DEPARTMENT VARCHAR(50), ACTUAL DECIMAL(18,2));',
      "INSERT INTO QUADRANT_ACTUALS VALUES ('Kit North', 'Sales', 100.00), ('Kit North', 'Sales', 200.00), ('Kit South', 'Operations', 50.00);",
    ].join('\n'));
    // the password goes to H2 as an argument of this process only, never into a file
    execFileSync('java', ['-cp', H2_JAR!, 'org.h2.tools.RunScript', '-url', `jdbc:h2:tcp://127.0.0.1:${H2_PORT}/mem:kit;DB_CLOSE_DELAY=-1`,
      '-user', 'kit', '-password', dbPassword, '-script', fixture], { stdio: 'pipe' });

    const b = join(work, 'build');
    mkdirSync(join(b, 'server/connectors', connectorId, 'lib'), { recursive: true });
    writeFileSync(join(b, 'server/connectors', connectorId, 'connector.json'), JSON.stringify({
      descriptorVersion: 1, id: connectorId, name: connectorName, category: 'database', kind: 'jdbc',
      jdbc: { driverClass: 'org.h2.Driver', urlTemplate: 'jdbc:h2:tcp://{host}:{port}/mem:{database}', urlPrefixes: ['jdbc:h2:tcp:'], validationQuery: 'SELECT 1' },
      properties: [
        { name: 'host', label: 'Host', type: 'string', required: true },
        { name: 'port', label: 'Port', type: 'int', required: true },
        { name: 'database', label: 'Database', type: 'string', required: true },
        { name: 'user', label: 'User', type: 'string' },
        { name: 'password', label: 'Password', type: 'string', secret: true },
      ],
      capabilities: ['read', 'browse', 'test'],
    }));
    writeFileSync(join(b, 'server/connectors', connectorId, 'lib/h2.jar'), readFileSync(H2_JAR!));
    writeFileSync(join(b, 'server/plugin.xml'), `<plugin name="${pluginId}" title="${connectorName}"/>\n`);
    writeFileSync(join(b, 'sbom.json'), '{"bomFormat":"CycloneDX","specVersion":"1.5","components":[{"type":"library","name":"h2","version":"2.3.232"}]}');
    writeFileSync(join(b, 'helix-plugin.json'), JSON.stringify({
      manifestVersion: 1, id: pluginId, name: connectorName, version: '1.0.0', vendor: 'Helix', kind: 'server', license: 'none',
      requires: { helix: '>=1.0.0-0 <2.0.0' }, provides: { connectors: [connectorId] },
    }));
    execFileSync('java', ['-cp', join(SERVER_DIR, 'plugin-manager/lib/helix-plugins.jar'), 'org.pentaho.helix.plugins.pkg.PackageWriter',
      '--manifest', join(b, 'helix-plugin.json'), '--server', join(b, 'server'), '--sbom', join(b, 'sbom.json'), '--out', join(work, 'packages')], { stdio: 'pipe' });
    hpk = join(work, 'packages', `${pluginId}-1.0.0.hpk`);
  });

  test.afterAll(async ({ admin }) => {
    const got = await admin.request.get(`${DATASETS}/${encodeURIComponent(datasetId)}`, { headers: { Accept: 'application/json' } });
    if (got.ok()) {
      await admin.write('delete', `${DATASETS}/${encodeURIComponent(datasetId)}?confirm=true`, { headers: { Accept: 'application/json', 'If-Match': got.headers()['etag'] ?? '' } });
    }
    await admin.server.deleteConnection(connection);
    restoreProps?.();
    h2?.kill();
    if (work) rmSync(work, { recursive: true, force: true });
  });

  test('a connector package is installed from Installed plugins and is in use at once, without a restart', async ({ adminPage: page }) => {
    await openAdmin(page, 'Installed plugins');
    await page.getByLabel('Plugin package (.hpk)').setInputFiles(hpk);
    const dialog = page.getByRole('dialog', { name: `Install ${connectorName}?` });
    await expect(dialog).toContainText('This connector is added at once; no restart is needed.');
    await dialog.getByRole('button', { name: 'Install now' }).click();
    await expect(page.getByText(`${connectorName} 1.0.0 is installed and in use.`)).toBeVisible({ timeout: 30_000 });
    const row = page.getByRole('table', { name: 'Installed plugins' }).getByRole('row').filter({ hasText: connectorName });
    await expect(row).toContainText('Running');
    await expect(page.getByRole('status', { name: 'Waiting for the next start' }).filter({ hasText: connectorName })).toHaveCount(0);
  });

  test('a connection on it: Test connection refuses a wrong password and connects with the right one', async ({ adminPage: page }) => {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    await sheet.getByLabel('Connection name').fill(connection);
    await sheet.getByLabel('Database type').selectOption({ label: connectorName });
    await expect(sheet).toContainText('Can: read, browse, test the connection');
    await sheet.getByRole('textbox', { name: /^Host/ }).fill('127.0.0.1');
    await sheet.getByRole('textbox', { name: /^Port/ }).fill(String(H2_PORT));
    await sheet.getByRole('textbox', { name: /^Database/ }).fill('kit');
    await sheet.getByRole('textbox', { name: /^User/ }).fill('kit');
    await sheet.getByRole('textbox', { name: /^Password/ }).fill(`wrong-${run}`);
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    await expect(sheet.getByRole('status')).not.toContainText('Connected', { timeout: 30_000 });
    await expect(sheet.getByRole('status')).not.toBeEmpty();
    await sheet.getByRole('textbox', { name: /^Password/ }).fill(dbPassword);
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    await expect(sheet.getByRole('status')).toContainText('Connected', { timeout: 30_000 });
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${connection}"`)).toBeVisible();
  });

  test('a SQL dataset on the connector returns what the database holds', async ({ adminPage: page }) => {
    test.setTimeout(180_000);
    await page.goto('/pentaho/console/datasets/new');
    await page.getByRole('textbox', { name: 'Name', exact: true }).fill(datasetName);
    await page.getByRole('radio', { name: 'SQL query' }).check();
    await page.getByRole('combobox', { name: /connection/i }).selectOption({ label: connection });
    await page.getByRole('textbox', { name: /SQL|query/i }).fill('SELECT REGION, SUM(ACTUAL) AS ACTUAL FROM QUADRANT_ACTUALS GROUP BY REGION ORDER BY REGION');
    await page.getByRole('button', { name: 'Preview data' }).click();
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    const table = page.getByRole('region', { name: 'What reports will see' }).getByRole('table');
    await expect(table).toBeVisible({ timeout: 60_000 });
    const rows = await table.getByRole('rowgroup').nth(1).getByRole('row').evaluateAll((trs) =>
      trs.map((r) => [...r.querySelectorAll('td,th')].map((c) => c.textContent?.trim() ?? '')));
    expect(rows.map((r) => [r[0], Number(String(r[1]).replace(/[^\d.-]/g, ''))])).toEqual([['Kit North', 300], ['Kit South', 50]]);
  });

  test('the connection\'s password is never sent back to the browser', async ({ admin }) => {
    const r = await admin.request.get('/pentaho/plugin/data-access/api/v2/connections', { headers: { Accept: 'application/json' } });
    const body = r.ok() ? await r.text() : '';
    const one = await admin.request.get(`/pentaho/plugin/data-access/api/connection/get?name=${encodeURIComponent(connection)}`, { headers: { Accept: 'application/json' } });
    expect(`${body}${one.ok() ? await one.text() : ''}`).not.toContain(dbPassword);
  });
});
