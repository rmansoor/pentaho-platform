/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { expect, type APIRequestContext } from '@playwright/test';
import { csrfHeaders, test } from './support';

/*
 * Helix Data Services and Tray's kept run logs, on a running server (live check 2026-12-31, round 2, group T2).
 *
 * - Needs the helix-data-services plugin and a Tray worker: without them the tests skip (CI's server has neither).
 * - The service reads a Data grid, so no database is needed. It is published through the authoring API (the same
 *   call Studio Pipelines' panel makes), queried, and unpublished at the end.
 * - The kept-log test needs a Tray with tray.runs.logs.key set and one ended run; it skips otherwise.
 *
 * Everything made here is in a /public/e2e-... folder or named "lc_t2_...", and removed afterwards.
 */

const HDS = '/pentaho/plugin/helix-data-services/api/v1';
const SP = '/pentaho/plugin/studio-pipelines/api/v1';
const json = { Accept: 'application/json', 'Content-Type': 'application/json' };
const fixture = (name: string) => readFileSync(new URL(`./fixtures/data-services/${name}.ktr`, import.meta.url), 'utf8');

async function post(request: APIRequestContext, path: string, data: unknown) {
  return request.post(path, { headers: { ...json, ...(await csrfHeaders(request, path)) }, data: JSON.stringify(data) });
}

/** Runs a query over REST and returns the NDJSON lines: the header, the rows, and the end (or error) line. */
async function query(request: APIRequestContext, sql: string, parameters: { type: string; value: string }[] = []) {
  const r = await post(request, `${HDS}/query`, { sql, parameters });
  const text = await r.text();
  return { status: r.status(), lines: text.trim().split('\n').map((l) => JSON.parse(l) as unknown) };
}

async function hasDataServices(request: APIRequestContext) {
  const r = await request.get(`${HDS}/services`, { headers: { Accept: 'application/json' } });
  return r.ok();
}

test.describe('Data services', () => {
  const service = 'lc_t2_dates';

  test('a bound DATE or TIMESTAMP parameter on a TIMESTAMP column answers', { tag: ['@DSV-01', '@CWDI-616'] }, async ({ page, newFolder }) => {
    test.skip(!(await hasDataServices(page.request)), 'Needs the helix-data-services plugin.');
    const workers = await page.request.get('/pentaho/plugin/helix-tray/api/workers', { headers: { Accept: 'application/json' } });
    const online = workers.ok() ? ((await workers.json()) as { workers: { state: string }[] }).workers.filter((w) => w.state === 'ONLINE') : [];
    test.skip(online.length === 0, 'Needs a Tray worker for the scan.');

    const folder = await newFolder('lc-T2-hds');
    const path = `${folder}/lc-T2-hds-dates.ktr`;
    const saved = await page.request.put(`${SP}/files/content`, {
      headers: { ...json, ...(await csrfHeaders(page.request, `${SP}/files/content`)) },
      data: JSON.stringify({ path, xml: fixture('dates'), revision: null, overwrite: true }),
    });
    expect(saved.ok(), await saved.text()).toBe(true);

    const fields = [{ name: 'ORDER_ID', type: 'INTEGER' }, { name: 'REGION', type: 'STRING' }, { name: 'ORDER_DATE', type: 'DATE' }];
    const published = await post(page.request, `${HDS}/authoring/publish`, {
      pipeline: path, step: 'Output', project: 'main', name: service, fields,
      sourceFields: { Orders: fields.map((f) => f.name) }, confirm: true,
    });
    expect(published.ok(), await published.text()).toBe(true);
    try {
      // A Kettle Date field is published as TIMESTAMP; a bound value on it stays with the engine (it used to fail the scan).
      const described = await page.request.get(`${HDS}/services/main/${service}`, { headers: { Accept: 'application/json' } });
      const columns = ((await described.json()) as { columns: { name: string; type: string }[] }).columns;
      expect(columns.find((c) => c.name === 'ORDER_DATE')?.type).toMatch(/^TIMESTAMP/);

      const sql = `SELECT COUNT(*) AS N FROM main.${service} WHERE ORDER_DATE >= ?`;
      for (const parameter of [{ type: 'DATE', value: '2026-06-01' }, { type: 'TIMESTAMP', value: '2026-06-01T00:00:00' }]) {
        const { status, lines } = await query(page.request, sql, [parameter]);
        expect(status, JSON.stringify(lines)).toBe(200);
        expect(lines[1], `${parameter.type} parameter`).toEqual([2]);
        expect(lines.at(-1)).toMatchObject({ end: true, rows: 1 });
      }
    } finally {
      await post(page.request, `${HDS}/authoring/unpublish?project=main&name=${service}`, {});
    }
  });

  test('Administration › Data services names its Services tab and column in words', { tag: ['@DSV-02', '@CWDI-619'] }, async ({ page }) => {
    test.skip(!(await hasDataServices(page.request)), 'Needs the helix-data-services plugin.');
    await page.goto('/pentaho/content/helix-data-services/resources/web/admin.html');
    await expect(page.getByRole('tab', { name: 'Services', exact: true })).toBeVisible();
    await page.getByRole('tab', { name: 'History', exact: true }).click();
    await expect(page.getByRole('columnheader', { name: 'Services', exact: true })).toBeVisible();
    await expect(page.getByText('[object Object]')).toHaveCount(0);
  });

  test('query history keeps the apostrophes of words in error messages', { tag: ['@DSV-03', '@CWDI-621'] }, async ({ page }) => {
    test.skip(!(await hasDataServices(page.request)), 'Needs the helix-data-services plugin.');
    const history = await page.request.get(`${HDS}/admin/history?hours=168`, { headers: { Accept: 'application/json' } });
    test.skip(!history.ok(), `History not readable here (${history.status()}).`);
    const text = await history.text();
    // The old redaction cut "couldn't" to "couldn'?'": no message may hold that pattern.
    expect(text).not.toMatch(/[a-z]'\?'/);
  });
});

/*
 * Live check 2026-12-31, round 3 (group T3).
 *
 * - CWDI-510: a service answers from the pipeline revision it was published from, also after the pipeline is saved
 *   again. On a server whose scans go to Tray (scan.source=tray) the worker loads that revision from its own repository
 *   connection; with the default (scans as server runs, CWDI-513) the server seals it into the run. Both must answer
 *   the same. Data grid only: no database.
 * - CWDI-511: push-down into a Connector input. Needs a native connector connection usable by workers, named in
 *   HELIX_E2E_CONNECTOR as "connection|namespace|table|whole-number column|text column"; skips without it.
 *   The pushed query must answer the same as one the engine filters itself.
 */
async function workersOnline(request: APIRequestContext) {
  const workers = await request.get('/pentaho/plugin/helix-tray/api/workers', { headers: { Accept: 'application/json' } });
  return workers.ok() ? ((await workers.json()) as { workers: { state: string }[] }).workers.filter((w) => w.state === 'ONLINE').length : 0;
}

async function savePipeline(request: APIRequestContext, path: string, xml: string) {
  const saved = await request.put(`${SP}/files/content`, {
    headers: { ...json, ...(await csrfHeaders(request, `${SP}/files/content`)) },
    data: JSON.stringify({ path, xml, revision: null, overwrite: true }),
  });
  expect(saved.ok(), await saved.text()).toBe(true);
}

async function explain(request: APIRequestContext, sql: string) {
  const r = await post(request, `${HDS}/explain`, { sql });
  expect(r.ok(), await r.text()).toBe(true);
  return ((await r.json()) as { plan: string }).plan;
}

test.describe('Data services, round 3', () => {
  test('a service answers from the pipeline revision it was published from', { tag: ['@DSV-04', '@CWDI-510'] }, async ({ page, newFolder }) => {
    test.skip(!(await hasDataServices(page.request)), 'Needs the helix-data-services plugin.');
    test.skip((await workersOnline(page.request)) === 0, 'Needs a Tray worker for the scan.');
    const service = 'lc_t3_pinned';
    const folder = await newFolder('lc-T3-hds');
    const path = `${folder}/lc-T3-hds-pinned.ktr`;
    const fields = [{ name: 'ORDER_ID', type: 'INTEGER' }, { name: 'REGION', type: 'STRING' }, { name: 'ORDER_DATE', type: 'DATE' }];
    const publish = () => post(page.request, `${HDS}/authoring/publish`, {
      pipeline: path, step: 'Output', project: 'main', name: service, fields,
      sourceFields: { Orders: fields.map((f) => f.name) }, confirm: true,
    });

    await savePipeline(page.request, path, fixture('pinned-a'));
    const published = await publish();
    expect(published.ok(), await published.text()).toBe(true);
    try {
      // Revision B keeps only North. Until the service is published again, queries still read revision A.
      await savePipeline(page.request, path, fixture('pinned-b'));
      const before = await query(page.request, `SELECT COUNT(*) AS N FROM main.${service} WHERE REGION <> 'North'`);
      expect(before.status, JSON.stringify(before.lines)).toBe(200);
      expect(before.lines[1], 'rows of the published revision A').toEqual([3]);

      const again = await publish();
      expect(again.ok(), await again.text()).toBe(true);
      const after = await query(page.request, `SELECT COUNT(*) AS N FROM main.${service} WHERE REGION <> 'North' AND ORDER_ID > 0`);
      expect(after.status, JSON.stringify(after.lines)).toBe(200);
      expect(after.lines[1], 'rows of revision B once it is published').toEqual([0]);
    } finally {
      await post(page.request, `${HDS}/authoring/unpublish?project=main&name=${service}`, {});
    }
  });

  test('filters and columns go into a Connector input, with the same answer as the engine', { tag: ['@DSV-05', '@CWDI-511'] }, async ({ page, newFolder }) => {
    test.skip(!(await hasDataServices(page.request)), 'Needs the helix-data-services plugin.');
    const spec = process.env.HELIX_E2E_CONNECTOR;
    test.skip(!spec, 'Needs HELIX_E2E_CONNECTOR="connection|namespace|table|whole-number column|text column".');
    test.skip((await workersOnline(page.request)) === 0, 'Needs a Tray worker for the scan.');
    const [connection, namespace, table, num, text] = spec!.split('|') as [string, string, string, string, string];
    const service = 'lc_t3_connector';
    const folder = await newFolder('lc-T3-hds-connector');
    const path = `${folder}/lc-T3-hds-connector.ktr`;
    const xml = `<?xml version="1.0" encoding="UTF-8"?>
<transformation><info><name>lc-T3-hds-connector</name><trans_type>Normal</trans_type></info>
  <order><hop><from>Source</from><to>Output</to><enabled>Y</enabled></hop></order>
  <step><name>Source</name><type>HelixConnectorInput</type><distribute>Y</distribute><copies>1</copies>
    <connector_connection>${connection}</connector_connection><namespace>${namespace}</namespace><table>${table}</table><limit/>
    <columns><column>${num}</column><column>${text}</column></columns><GUI><xloc>200</xloc><yloc>100</yloc><draw>Y</draw></GUI></step>
  <step><name>Output</name><type>Dummy</type><distribute>Y</distribute><copies>1</copies><GUI><xloc>400</xloc><yloc>100</yloc><draw>Y</draw></GUI></step>
</transformation>`;
    await savePipeline(page.request, path, xml);
    const fields = [{ name: num, type: 'INTEGER' }, { name: text, type: 'STRING' }];
    const published = await post(page.request, `${HDS}/authoring/publish`, {
      pipeline: path, step: 'Output', project: 'main', name: service, fields, sourceFields: { Source: [num, text] }, confirm: true,
    });
    expect(published.ok(), await published.text()).toBe(true);
    try {
      const pushed = `SELECT COUNT(*) AS N FROM main.${service} WHERE ${num} >= 2`;
      expect(await explain(page.request, pushed)).toContain(`pushed filters: [${num} >= 2]`);
      const engine = `SELECT COUNT(*) AS N FROM main.${service} WHERE ${num} + 0 >= 2`;
      const a = await query(page.request, pushed);
      const b = await query(page.request, engine);
      expect(a.status, JSON.stringify(a.lines)).toBe(200);
      expect(a.lines[1], 'pushed into the connector = filtered by the engine').toEqual(b.lines[1]);

      // A prefix match is planned, but a connector read has no such filter: the worker leaves it to the engine.
      const prefix = await query(page.request, `SELECT COUNT(*) AS N FROM main.${service} WHERE ${text} LIKE 'A%'`);
      const prefixEngine = await query(page.request, `SELECT COUNT(*) AS N FROM main.${service} WHERE SUBSTRING(${text} FROM 1 FOR 1) = 'A'`);
      expect(prefix.lines[1]).toEqual(prefixEngine.lines[1]);
    } finally {
      await post(page.request, `${HDS}/authoring/unpublish?project=main&name=${service}`, {});
    }
  });
});

test.describe('Tray kept run logs', () => {
  test('an ended run the worker no longer has still shows its kept log, diagram and step figures', { tag: ['@TRY-02', '@CWDI-250'] }, async ({ page }) => {
    const runs = await page.request.get('/pentaho/plugin/helix-tray/api/runs?limit=20', { headers: { Accept: 'application/json' } });
    test.skip(!runs.ok(), `Needs helix-tray connected to a Tray (runs: ${runs.status()}).`);
    const ended = ((await runs.json()) as { runs: { name: string; state: string; workerId: string; carteId: string }[] }).runs
      .filter((r) => r.state === 'failed' || r.state === 'finished');
    test.skip(ended.length === 0, 'Needs one ended run.');
    const run = ended[0]!;
    const kept = await page.request.get(`/pentaho/plugin/helix-tray/api/runs/${run.workerId}/${run.carteId}/kept`, { headers: { Accept: 'application/json' } });
    test.skip(!kept.ok() || ((await kept.json()) as { state: string }).state !== 'kept', 'Needs a Tray with tray.runs.logs.key set.');

    await page.goto('/pentaho/content/helix-tray/resources/web/index.html');
    await page.getByRole('row').filter({ hasText: run.name }).first().getByRole('button').first().click();
    const panel = page.getByRole('dialog', { name: `Run of ${run.name}` });
    await expect(panel.getByText(/Kept by Tray until/)).toBeVisible();
    await expect(panel.getByRole('heading', { name: 'Diagram' })).toBeVisible();
    await expect(panel.locator('.react-flow__node').first()).toBeVisible();
    await expect(panel.getByRole('heading', { name: 'Steps' })).toBeVisible();
  });
});
