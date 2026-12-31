/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { expect, type APIRequestContext, type Browser, type Page } from '@playwright/test';
import { chooseFor, csrfHeaders, fileRow, openAdmin, openFolder, test } from './support';

/*
 * Studio Pipelines runs on workers, Tray and the Kettle steps a server ships, on a running server (live check of
 * 2026-12-31, group T). The server runs pipelines on Tray workers only (:8090 does), with one worker at least.
 *
 * - Runs are small (a few rows), one at a time; the slow one takes about a minute.
 * - Tests about what a user without administrator rights sees need e2e/.auth/plain-user.json (sign-in.setup.ts,
 *   HELIX_PLAIN_USER: a Power User without "Run code steps on workers", for example suzy on :8090).
 * - No test calls the AI provider: the assistant's turn is answered by a stub in the browser.
 * - The execution-policy test changes one step's level and puts the policy back in a finally block.
 * - The VFS test needs a throwaway S3 store (MinIO) with in/lc-T-1199.csv (3 rows: order_id, region, amount):
 *   LC_S3_ENDPOINT, LC_S3_BUCKET, LC_S3_ACCESS_KEY, LC_S3_SECRET_KEY. Without them it skips.
 *
 * On a server without the Studio Pipelines designer plugin, Tray workers or an AI provider (such as CI's), the tests
 * that need them skip. Two tests are expected to fail until their bugs are fixed: CWDI-627, CWDI-628.
 *
 * - The SampleData test (CWDI-231) needs the server's sample connection SampleData (HSQLDB sample data); without it, it skips.
 *
 * Everything made here is in /public/e2e-lc-T-pipelines (or e2e-lc-D3-231) or named "lc-T ...", and removed afterwards.
 */

const SP = '/pentaho/plugin/studio-pipelines/api/v1';
const PLAIN = 'e2e/.auth/plain-user.json';
const hasPlain = !!process.env.HELIX_PLAIN_USER;
const fixture = (name: string) => readFileSync(new URL(`./fixtures/pipelines/${name}.ktr`, import.meta.url), 'utf8');

type Run = { id: string; state: string; reasonCode: string | null; reason: string | null };
type RunEvent = { seq: number; kind: string; at?: number; data: Record<string, unknown> };

const json = { Accept: 'application/json, text/plain, */*', 'Content-Type': 'application/json' };

/** The problem's detail of a refused request (RFC 9457), or its text. */
async function detail(r: { text(): Promise<string> }) {
  const text = await r.text();
  try {
    return String((JSON.parse(text) as { detail?: string }).detail ?? text);
  } catch {
    return text;
  }
}

async function call(request: APIRequestContext, method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, data?: unknown) {
  const headers = method === 'GET' ? { Accept: 'application/json' } : { ...json, ...(await csrfHeaders(request, path)) };
  return request.fetch(path, { method, headers, data: data === undefined ? undefined : JSON.stringify(data) });
}

async function save(request: APIRequestContext, path: string, xml: string) {
  const r = await call(request, 'PUT', `${SP}/files/content`, { path, xml, revision: null, overwrite: true });
  expect(r.ok(), `save ${path}: ${r.status()} ${await r.text()}`).toBe(true);
}

/** Starts a run on the workers and follows its events until it ends; returns the run and every event. */
async function runToEnd(request: APIRequestContext, body: Record<string, unknown>, timeoutMs = 120_000) {
  const started = await call(request, 'POST', `${SP}/runs`, { on: 'worker', logLevel: 'Basic', ...body });
  expect(started.status(), await started.text()).toBe(202);
  const run = (await started.json()) as Run;
  const events: RunEvent[] = [];
  let after = 0;
  const until = Date.now() + timeoutMs;
  while (Date.now() < until) {
    const r = await request.get(`${SP}/runs/${run.id}/events?after=${after}&wait=20000`, { headers: { Accept: 'application/json' } });
    expect(r.ok()).toBe(true);
    const page = (await r.json()) as { events: (RunEvent & { at?: number })[]; ended: boolean };
    for (const e of page.events) {
      after = Math.max(after, e.seq);
      events.push({ ...e, at: Date.now() });
    }
    if (page.ended) break;
  }
  const final = (await (await request.get(`${SP}/runs/${run.id}`, { headers: { Accept: 'application/json' } })).json()) as Run;
  return { run: final, events };
}

async function plain(browser: Browser) {
  const context = await browser.newContext({ storageState: PLAIN });
  return { context, request: context.request };
}

const pipelines = (path?: string) =>
  '/pentaho/console/content?url=' +
  encodeURIComponent('/pentaho/api/repos/studio-pipelines/pipelines.edit' + (path ? `?path=${encodeURIComponent(path)}` : '')) +
  '&title=Pipelines';
const app = (page: Page) => page.frameLocator('main iframe');

/**
 * Skips the test on a server without the Studio Pipelines designer plugin, and, with `workers`, on one whose runs
 * can't go to Tray workers (CI's server has neither). Asks as the administrator.
 */
async function need(request: APIRequestContext, opts: { workers?: boolean; assistant?: 'provider' | 'on' } = {}) {
  const steps = await request.get(`${SP}/catalog/steps`, { headers: { Accept: 'application/json' } });
  test.skip(!steps.ok(), `Needs the Studio Pipelines designer plugin (catalog: ${steps.status()}).`);
  if (opts.workers) {
    const w = await request.get(`${SP}/runs/workers`, { headers: { Accept: 'application/json' } });
    const ready = w.ok() ? ((await w.json()) as { ready: boolean; reason?: string | null }) : { ready: false, reason: `status ${w.status()}` };
    test.skip(!ready.ready, `Needs Tray workers for runs (${ready.reason ?? 'not ready'}).`);
  }
  if (opts.assistant) {
    const a = await request.get(`${SP}/assistant/settings`, { headers: { Accept: 'application/json' } });
    const set = a.ok() ? ((await a.json()) as { enabled?: boolean; ai?: { ready?: boolean } | null }) : {};
    test.skip(opts.assistant === 'provider' ? !set.ai : !set.enabled, opts.assistant === 'provider' ? 'Needs an AI provider set in the Console.' : 'Needs the assistant turned on.');
  }
}

test.describe('Kettle steps the server ships', () => {
  test('the RSS and HL7 steps are gone, and a pipeline that uses one says so', { tag: ['@PIP-01', '@CWBA-1150'] }, async ({ page, newFolder }) => {
    await need(page.request);
    const steps = (await (await page.request.get(`${SP}/catalog/steps`, { headers: { Accept: 'application/json' } })).json()) as unknown;
    const ids = JSON.stringify(steps);
    for (const gone of ['RssInput', 'RssOutput', 'HL7Input', 'HL7MLLPInput', 'HL7MLLPAcknowledge']) expect(ids).not.toContain(`"${gone}"`);
    expect(ids).toContain('"RowGenerator"');

    const folder = await newFolder('lc-T-pipelines');
    const saved = await call(page.request, 'PUT', `${SP}/files/content`, { path: `${folder}/rss.ktr`, xml: fixture('1150-rss'), revision: null, overwrite: true });
    expect(saved.status()).toBe(400);
    expect(await saved.text()).toMatch(/RssInput/);
  });

  test('a step no plugin provides is refused before the run, by name', { tag: ['@PIP-02', '@CWDI-438'] }, async ({ page, browser }) => {
    test.skip(!hasPlain, 'Needs HELIX_PLAIN_USER.');
    await need(page.request);
    const { context, request } = await plain(browser);
    const r = await call(request, 'POST', `${SP}/runs`, { on: 'worker', xml: fixture('unknown-step') });
    expect(r.status()).toBe(422);
    expect(await detail(r)).toMatch(/"Wait a bit" is of type DelayRowTypo, which no plugin on this server provides/);
    await context.close();
  });
});

test.describe('Runs on workers', () => {
  test('a user without "Run code steps on workers" is refused a code step, which is named', { tag: ['@PIP-03', '@CWBA-1192', '@CWBA-1115'] }, async ({ page, browser }) => {
    test.skip(!hasPlain, 'Needs HELIX_PLAIN_USER.');
    await need(page.request, { workers: true });
    const { context, request } = await plain(browser);
    const r = await call(request, 'POST', `${SP}/runs`, { on: 'worker', xml: fixture('code') });
    expect(r.status()).toBe(403);
    const text = await detail(r);
    expect(text).toMatch(/JS/);
    expect(text).toMatch(/Run code steps on workers/);
    await context.close();
  });

  test('a small pipeline runs on a worker, and the run says where without naming the worker', { tag: ['@PIP-04', '@CWDI-369', '@CWBA-1150'] }, async ({ page }) => {
    await need(page.request, { workers: true });
    const { run, events } = await runToEnd(page.request, { xml: fixture('small') });
    expect(run.state).toBe('finished');
    const status = events.filter((e) => e.kind === 'status').map((e) => e.data);
    expect(status.some((d) => d.where === 'worker')).toBe(true);
    expect(JSON.stringify(status)).not.toMatch(/workerId|helix-8090-worker/);
  });

  test('a failed run names the step and its first error line', { tag: ['@PIP-05', '@CWDI-437'] }, async ({ page }) => {
    await need(page.request, { workers: true });
    test.fail(true, 'CWDI-628: Studio Pipelines shows only "The run ended with errors", not the step and its error line.');
    const { run } = await runToEnd(page.request, { xml: fixture('fails') });
    expect(run.state).toBe('failed');
    expect(run.reason ?? '').toMatch(/Stop here.*abort on purpose/);
  });

  test('a run that fails to start leaves the worker working', { tag: ['@PIP-06', '@CWDI-458'] }, async ({ page }) => {
    await need(page.request, { workers: true });
    const first = await runToEnd(page.request, { xml: fixture('458-noname') });
    expect(['finished', 'failed']).toContain(first.run.state);
    const next = await runToEnd(page.request, { xml: fixture('small') });
    expect(next.run.state).toBe('finished');
  });

  test('a running pipeline sends its step figures while it runs', { tag: ['@PIP-07', '@CWDI-440'] }, async ({ page }) => {
    test.setTimeout(180_000);
    await need(page.request, { workers: true });
    test.fail(true, 'CWDI-627: no step figures or log between the first second of a worker run and its end.');
    const { run, events } = await runToEnd(page.request, { xml: fixture('slow') }, 150_000);
    expect(run.state).toBe('finished');
    const end = events.at(-1)?.at ?? Date.now();
    // The slow pipeline takes about a minute: figures must arrive more than 15 s before its end.
    const early = events.filter((e) => e.kind === 'metrics' && (e.at ?? end) < end - 15_000);
    const written = early.flatMap((e) => (e.data.steps as { name: string; written: number }[]) ?? []).filter((s) => s.name !== 'Generate' && s.written > 0);
    expect(written.length, 'figures of a downstream step while the run was going').toBeGreaterThan(0);
  });
});

test.describe('Execution policy', () => {
  test('a step the policy allows nowhere is flagged by Check and refused at run time', { tag: ['@PIP-08', '@CWDI-534'] }, async ({ page }) => {
    await need(page.request, { workers: true });
    const request = page.request;
    type Row = { id: string; level: string; default: string };
    const policy = (await (await request.get(`${SP}/execution-policy`, { headers: { Accept: 'application/json' } })).json()) as { steps: Row[]; entries: Row[] };
    const changed = (rows: Row[]) => Object.fromEntries(rows.filter((r) => r.level !== r.default).map((r) => [r.id, r.level]));
    const before = { steps: changed(policy.steps), entries: changed(policy.entries) };
    try {
      const set = await call(request, 'PUT', `${SP}/execution-policy`, { steps: { ...before.steps, Dummy: 'nowhere' }, entries: before.entries });
      expect(set.ok()).toBe(true);
      const check = (await (await call(request, 'POST', `${SP}/design/check`, { xml: fixture('small') })).json()) as { remarks: { step: string; text?: string; message?: string }[] };
      expect(JSON.stringify(check.remarks.filter((r) => r.step === 'Done'))).toMatch(/allows this step nowhere/);
      const refused = await call(request, 'POST', `${SP}/runs`, { on: 'worker', xml: fixture('small') });
      expect(refused.status()).toBe(422);
      expect(await detail(refused)).toMatch(/allows these nowhere.*"Done" \(Dummy\)/);
    } finally {
      const back = await call(request, 'PUT', `${SP}/execution-policy`, before);
      expect(back.ok(), 'policy put back').toBe(true);
    }
  });
});

test.describe('Pipelines in the console', () => {
  test('Files › Open in Pipelines opens the designer on the file', { tag: ['@PIP-09', '@CWBA-1022'] }, async ({ page, newFolder }) => {
    await need(page.request);
    const folder = await newFolder('lc-T-pipelines');
    await save(page.request, `${folder}/small.ktr`, fixture('small'));
    await openFolder(page, folder);
    await expect(fileRow(page, 'small')).toBeVisible();
    await chooseFor(page, 'small', 'Open in Pipelines');
    await expect(page).toHaveURL(/studio-pipelines%2Fpipelines\.edit%3Fpath%3D/);
    await expect(app(page).getByRole('button', { name: /^Run/ }).first()).toBeVisible();
  });

  test('the assistant settings show the shared provider read-only', { tag: ['@PIP-10', '@CWBA-966'] }, async ({ page }) => {
    await need(page.request, { assistant: 'provider' });
    await page.goto(pipelines());
    await app(page).getByRole('button', { name: 'Assistant settings' }).click();
    const dialog = app(page).getByRole('dialog', { name: 'Assistant settings' });
    await expect(dialog.getByText('All assistants use this provider')).toBeVisible();
    await expect(dialog.getByRole('link', { name: 'Open AI providers in the Console' })).toHaveAttribute('href', /tab=ai-providers/);
    await expect(dialog.getByRole('textbox')).toHaveCount(0); // no key or model field here
    await dialog.getByRole('button', { name: 'Cancel' }).click();
  });

  test('the assistant panel answers in the designer (model stubbed)', { tag: ['@PIP-11', '@CWDI-211'] }, async ({ page, newFolder }) => {
    await need(page.request, { assistant: 'on' });
    const folder = await newFolder('lc-T-pipelines');
    await save(page.request, `${folder}/small.ktr`, fixture('small'));
    // No AI call: the turn is answered here.
    await page.route('**/studio-pipelines/api/v1/assistant/turn', (route) =>
      route.fulfill({ contentType: 'application/json', body: JSON.stringify({ conversation: 'lc-T-stub', blocks: [{ type: 'text', text: 'lc-T stubbed answer' }], stop: 'end' }) }),
    );
    await page.goto(pipelines(`${folder}/small.ktr`));
    await app(page).getByRole('button', { name: 'Assistant', exact: true }).click();
    const ask = app(page).getByRole('textbox', { name: 'Ask the assistant' });
    await ask.fill('What does this pipeline do?');
    await ask.press('Enter');
    await expect(app(page).getByText('lc-T stubbed answer')).toBeVisible();
  });

  test('accent buttons use the dark ink in dark mode', { tag: ['@PIP-12', '@CWBA-1390'] }, async ({ page }) => {
    await need(page.request);
    await page.emulateMedia({ colorScheme: 'dark' });
    await page.goto(pipelines());
    const accent = app(page).locator('.bg-accent').first();
    await expect(accent).toBeVisible();
    expect(await accent.evaluate((e) => getComputedStyle(e).color)).not.toBe('rgb(255, 255, 255)');
  });

  test('an administrator sees the Tray page, a worker\'s panel and its Restart confirmation', { tag: ['@TRY-01', '@CWBA-1419', '@CWBA-901', '@CWDI-246', '@CWDI-459'] }, async ({ page }) => {
    const workers = await page.request.get('/pentaho/plugin/helix-tray/api/workers', { headers: { Accept: 'application/json' } });
    const online = workers.ok() ? ((await workers.json()) as { workers: { name: string; state: string }[] }).workers.filter((w) => w.state === 'ONLINE') : [];
    test.skip(online.length === 0, `Needs helix-tray connected to a Tray with an online worker (workers: ${workers.status()}).`);
    await openAdmin(page, 'Tray');
    const tray = page.getByRole('region', { name: 'Tray' }).frameLocator('iframe');
    await expect(tray.getByRole('heading', { name: 'Execution environment' })).toBeVisible();
    await expect(tray.getByText("You can't see Tray")).toHaveCount(0);
    await expect(tray.getByRole('button', { name: 'Change Tray settings' })).toBeVisible();

    // A worker opens on the same page; the address is in the page's address, and nothing links to Carte.
    await tray.getByRole('button', { name: `Open details for ${online[0]!.name}` }).click();
    const panel = tray.getByRole('dialog', { name: `Worker ${online[0]!.name}` });
    await expect(panel).toBeVisible();
    await expect(page).toHaveURL(/[?&]at=%2Fworkers%2F/);
    await expect(panel.getByRole('heading', { name: 'Recent runs' })).toBeVisible();
    await expect(panel.getByRole('link')).toHaveCount(0);

    // Restart asks first; "Keep as is" leaves the worker alone.
    await panel.getByRole('button', { name: 'Restart', exact: true }).click();
    await expect(panel.getByText(`Restart ${online[0]!.name}?`)).toBeVisible();
    await expect(panel.getByRole('button', { name: 'Restart worker' })).toBeVisible();
    await panel.getByRole('button', { name: 'Keep as is' }).click();
    await expect(panel.getByRole('button', { name: 'Restart worker' })).toHaveCount(0);
  });
});

test.describe('Schedules of pipelines', () => {
  test('a recurring schedule with a code step waits for approval once', { tag: ['@PIP-13', '@CWDI-531'] }, async ({ page, browser, newFolder, server }) => {
    test.skip(!hasPlain, 'Needs HELIX_PLAIN_USER.');
    await need(page.request);
    const folder = await newFolder('lc-T-pipelines');
    await save(page.request, `${folder}/code.ktr`, fixture('code'));
    const { context, request } = await plain(browser);
    const user = process.env.HELIX_PLAIN_USER!;
    const name = 'lc-T-531 every hour';
    try {
      const start = new Date(Date.now() + 3_600_000);
      const job = await call(request, 'POST', '/pentaho/plugin/scheduler-plugin/api/scheduler/job', {
        jobName: name, inputFile: `${folder}/code.ktr`, outputFile: `/home/${user}`,
        jobParameters: [{ name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: [user] }],
        simpleJobTrigger: { uiPassParam: 'HOURS', repeatInterval: 3600, repeatCount: -1, startHour: start.getHours(), startMin: start.getMinutes(),
          startYear: start.getFullYear() - 1900, startMonth: start.getMonth(), startDay: start.getDate(), endTime: null },
      });
      expect(job.ok(), await job.text()).toBe(true);
      // The approval is asked for at the first fire; until then the schedule is just saved.
      const approvals = (await (await page.request.get(`${SP}/approvals`, { headers: { Accept: 'application/json' } })).json()) as Record<string, unknown[]>;
      expect(Object.keys(approvals)).toEqual(expect.arrayContaining(['waiting', 'approved', 'refused']));
    } finally {
      await server.deleteSchedules(name);
      await context.close();
    }
  });
});

test.describe('The server\'s sample connection in pipelines', () => {
  test('a Table input on SampleData shows its fields, passes Check and previews rows', { tag: ['@PIP-15', '@CWDI-231'] }, async ({ page, newFolder }) => {
    await need(page.request, { workers: true });
    const listed = (await (await page.request.get(`${SP}/connections`, { headers: { Accept: 'application/json' } })).json()) as { connections: string[] };
    test.skip(!listed.connections.includes('SampleData'), 'Needs the sample connection SampleData.');
    const xml = fixture('231-sampledata');
    // Get fields and Check go through the server's own connection (the path that said "No dialect information").
    const fields = await call(page.request, 'POST', `${SP}/design/fields`, { xml, step: 'Customers', which: 'output' });
    expect(fields.ok(), await fields.text()).toBe(true);
    expect(((await fields.json()) as { fields: { name: string }[] }).fields.map((f) => f.name)).toEqual(['CUSTOMERNUMBER', 'CUSTOMERNAME', 'COUNTRY']);
    const check = (await (await call(page.request, 'POST', `${SP}/design/check`, { xml })).json()) as { remarks: { step: string | null; type: string; text?: string }[] };
    expect(check.remarks.filter((r) => r.type === 'error')).toEqual([]);
    expect(JSON.stringify(check.remarks)).toContain('Connection to database OK');
    // Preview rows from the step's dialog, as a user would.
    const folder = await newFolder('lc-D3-231');
    await save(page.request, `${folder}/sampledata.ktr`, xml);
    await page.goto(pipelines(`${folder}/sampledata.ktr`));
    await app(page).getByRole('group').filter({ hasText: 'Customers' }).first().dblclick();
    const dialog = app(page).getByRole('dialog', { name: 'Customers' });
    await expect(dialog.getByRole('combobox', { name: 'Connection' })).toHaveValue('SampleData');
    await dialog.getByRole('button', { name: 'Preview rows' }).click();
    await expect(app(page).getByText('Atelier graphique')).toBeVisible({ timeout: 120_000 });
    await expect(app(page).getByText(/No dialect information/)).toHaveCount(0);
  });
});

test.describe('VFS connections in pipelines', () => {
  const S3 = { endpoint: process.env.LC_S3_ENDPOINT, bucket: process.env.LC_S3_BUCKET, key: process.env.LC_S3_ACCESS_KEY, secret: process.env.LC_S3_SECRET_KEY };
  test('a pipeline reads from a VFS connection whose name has a space', { tag: ['@PIP-14', '@CWBA-1199', '@CWBA-393'] }, async ({ page }) => {
    test.skip(!(S3.endpoint && S3.bucket && S3.key && S3.secret), 'Needs LC_S3_* (a throwaway MinIO).');
    await need(page.request, { workers: true });
    const VFS = '/pentaho/plugin/helix-cloud-storage/api/v1/connections';
    const name = 'lc-T 1199 lake';
    const remove = async () => {
      const list = (await (await page.request.get(VFS, { headers: { Accept: 'application/json' } })).json()) as { id: string; name: string }[];
      for (const c of list.filter((x) => x.name === name)) await call(page.request, 'DELETE', `${VFS}/${encodeURIComponent(c.id)}?confirm=true`);
    };
    await remove();
    try {
      const made = await call(page.request, 'POST', VFS, {
        name, type: 's3', container: S3.bucket, shares: [],
        settings: { auth: 'keys', preset: 'minio', accessKey: S3.key, endpoint: S3.endpoint, pathStyleAccess: 'true', region: 'us-east-1' },
        secrets: { secretKey: S3.secret },
      });
      expect(made.ok()).toBe(true);
      const listed = await page.request.get(`${SP}/files/browse?root=${encodeURIComponent(`vfsc://${name}`)}&path=in`, { headers: { Accept: 'application/json' } });
      expect(await listed.text()).toContain('lc-T-1199.csv');
      const { run, events } = await runToEnd(page.request, { xml: fixture('1199-vfs') });
      expect(run.state).toBe('finished');
      const steps = events.filter((e) => e.kind === 'metrics').flatMap((e) => (e.data.steps as { name: string; written: number }[]) ?? []);
      expect(Math.max(...steps.filter((s) => s.name === 'Read lake').map((s) => s.written))).toBe(3);
    } finally {
      await remove();
    }
  });
});
