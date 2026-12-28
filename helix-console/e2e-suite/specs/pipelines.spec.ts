/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { createServer, type Server as HttpServer } from 'node:http';
import { randomBytes } from 'node:crypto';
import type { Page } from '@playwright/test';
import { pathId } from '../../e2e/support';
import { expect, test as base } from '../support/fixtures';
import type { AdminApi } from '../support/admin-api';

/*
 * CWBA-984: Studio Pipelines, the designer, on a real server.
 *
 * The pipelines plugin (rmansoor/pentaho-studio-pipelines) is in a private repository, so the nightly run on GitHub
 * can't install it: these tests skip there, with the reason, and run locally (server.sh with the plugin zip in its
 * plugins folder). Previews and runs need a Tray worker: they come with the Tray tests (CWBA-985).
 * The editor's own browser tests against a stub API are in the pipelines repository (frontend/e2e).
 *
 * The assistant uses a mock provider: an OpenAI-compatible endpoint this file starts on 127.0.0.1 (E2E_MOCK_AI_PORT,
 * 8971). It never calls a paid service.
 */

const API = '/pentaho/plugin/studio-pipelines/api/v1';
const EDITOR = '/pentaho/content/studio-pipelines/resources/web/index.html';
const FOLDER = '/public/e2e-p984';
const KTR = readFileSync(new URL('../fixtures/e2e-customers.ktr', import.meta.url), 'utf8');
const MOCK_PORT = Number(process.env.E2E_MOCK_AI_PORT ?? 8971);
const NOT_INSTALLED = 'The Studio Pipelines plugin is not installed on this server (its repository is private; see the README)';
const MOCK_ANSWER = 'E2E mock explanation: three customers go through a column list.';

const test = base.extend<{ pipeline: (name: string, xml?: string) => Promise<string> }>({
  // `pipeline(name)`: a copy of the test transformation in the test folder, deleted after the test
  // the test folder is made for each test and deleted after it, also after a time-out
  pipeline: async ({ admin }, use) => {
    const status = await admin.request.get(`${API}/system/status`);
    test.skip(status.status() === 404, NOT_INSTALLED);
    await admin.server.deleteFile(FOLDER);
    await admin.server.createFolder(FOLDER);
    await use(async (name, xml = KTR) => {
      const path = `${FOLDER}/${name}.ktr`;
      await upload(admin, path, xml);
      return path;
    });
    await admin.server.deleteFile(FOLDER);
  },
});

async function upload(admin: AdminApi, path: string, text: string) {
  await admin.write('put', `/pentaho/api/repo/files/${pathId(path)}`, { headers: { 'Content-Type': 'application/octet-stream' }, data: text });
}

async function download(admin: AdminApi, path: string): Promise<string> {
  // the file itself, not zipped with a manifest
  const r = await admin.request.get(`/pentaho/api/repo/files/${pathId(path)}/download?withManifest=false`);
  expect(r.ok(), `download ${path}: ${r.status()}`).toBe(true);
  return r.text();
}

/** Opens a file in the editor and waits for its canvas (the first open after a start reads Kettle's catalog: slow). */
async function open(page: Page, path: string) {
  await page.goto(`${EDITOR}#/file?path=${encodeURIComponent(path)}`);
  await expect(page.getByRole('banner').getByRole('heading', { level: 1, name: path.split('/').at(-1) })).toBeVisible({ timeout: 90_000 });
  await expect(page.getByRole('application', { name: 'Canvas' })).toBeVisible();
}

const step = (page: Page, name: string) => page.getByRole('application', { name: 'Canvas' }).getByText(name, { exact: true });

test.describe('Studio Pipelines', { tag: ['@CWBA-984'] }, () => {
  test('a transformation from the repository opens with its steps, and a changed step setting is saved to the file', async ({ adminPage: page, admin, pipeline }) => {
    test.setTimeout(150_000);
    const path = await pipeline('e2e-p984-edit');
    await open(page, path);
    await expect(step(page, 'Customers')).toBeVisible();
    await expect(step(page, 'Columns')).toBeVisible();

    await step(page, 'Columns').dblclick();
    const form = page.getByRole('dialog', { name: 'Columns' });
    const fields = form.getByRole('region', { name: 'Fields' });
    await expect(fields.getByRole('heading', { name: /^Fields/ })).toContainText('(3)');
    await fields.getByRole('button', { name: 'Remove row 3' }).click();
    await expect(fields.getByRole('heading', { name: /^Fields/ })).toContainText('(2)');
    await form.getByRole('button', { name: 'OK', exact: true }).click();
    await expect(page.getByRole('banner').getByRole('heading', { level: 1 })).toContainText('•');

    await page.getByRole('banner').getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByRole('banner').getByRole('button', { name: 'Save', exact: true })).toBeDisabled();
    const saved = await download(admin, path);
    const select = saved.slice(saved.indexOf('<type>SelectValues</type>'));
    expect(select).toContain('<name>customer_ssn</name>');
    expect(select.slice(0, select.indexOf('</step>'))).not.toContain('<name>city</name>');

    // opened again: two fields
    await open(page, path);
    await step(page, 'Columns').dblclick();
    await expect(page.getByRole('dialog', { name: 'Columns' }).getByRole('region', { name: 'Fields' }).getByRole('heading', { name: /^Fields/ })).toContainText('(2)');
  });

  test('Save as makes a copy, and the original file is unchanged', async ({ adminPage: page, admin, pipeline }) => {
    test.setTimeout(150_000);
    const path = await pipeline('e2e-p984-original');
    const copy = `${FOLDER}/e2e-p984-copy.ktr`;
    const original = await download(admin, path); // the repository stores it as Kettle writes it
    {
      await open(page, path);
      await page.getByRole('banner').getByRole('button', { name: 'Save as…' }).click();
      const dialog = page.getByRole('dialog', { name: 'Save the transformation as' });
      await dialog.getByLabel('File name').fill('e2e-p984-copy.ktr');
      await dialog.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(page.getByRole('banner').getByRole('heading', { level: 1, name: 'e2e-p984-copy.ktr' })).toBeVisible();
      expect(await download(admin, copy)).toContain('<name>Customers</name>');
      expect(await download(admin, path)).toBe(original);
    }
  });

  test("Check runs Kettle's checks and lists the remarks of each step", async ({ adminPage: page, pipeline }) => {
    test.setTimeout(150_000);
    const path = await pipeline('e2e-p984-check');
    await open(page, path);
    await page.getByRole('banner').getByRole('button', { name: 'Check', exact: true }).click();
    const problems = page.getByRole('region', { name: 'Problems' });
    await expect(problems).toBeVisible({ timeout: 60_000 });
    await expect(problems).toContainText('0 errors');
    await problems.getByRole('checkbox', { name: 'Show every remark' }).check();
    await expect(problems).toContainText('Customers');
    await expect(problems).toContainText('Columns');
  });

  test('someone who may not write to the folder opens the pipeline read-only, with Save as offered', async ({ noRightsPage: page, pipeline }) => {
    test.setTimeout(150_000);
    const path = await pipeline('e2e-p984-readonly');
    await open(page, path);
    await expect(page.getByRole('status').filter({ hasText: 'You can view this transformation but not change it. Use Save as to keep a copy.' })).toBeVisible();
    await expect(page.getByRole('banner').getByRole('button', { name: 'Save', exact: true })).toBeDisabled();
    await expect(page.getByRole('banner').getByRole('button', { name: 'Add a note' })).toBeDisabled();
    await expect(page.getByRole('banner').getByRole('button', { name: 'Save as…' })).toBeEnabled();
  });
});

/** An OpenAI-compatible chat endpoint: the first call asks for the document (a tool call), the next answers in text. */
function startMockProvider(): Promise<{ server: HttpServer; calls: unknown[] }> {
  const calls: unknown[] = [];
  const server = createServer((req, res) => {
    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', () => {
      const request = JSON.parse(body || '{}') as { messages?: { role: string }[]; tools?: { function: { name: string } }[] };
      calls.push(request);
      const answered = (request.messages ?? []).some((m) => m.role === 'tool');
      const tool = request.tools?.find((t) => t.function.name === 'doc_get');
      const message = !answered && tool
        ? { role: 'assistant', content: null, tool_calls: [{ id: `call_${calls.length}`, type: 'function', function: { name: 'doc_get', arguments: '{}' } }] }
        : { role: 'assistant', content: MOCK_ANSWER };
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: `e2e-${calls.length}`, object: 'chat.completion', model: 'e2e-mock',
        choices: [{ index: 0, message, finish_reason: 'tool_calls' in message ? 'tool_calls' : 'stop' }],
        usage: { prompt_tokens: 10, completion_tokens: 10 } }));
    });
  });
  return new Promise((resolve) => server.listen(MOCK_PORT, '127.0.0.1', () => resolve({ server, calls })));
}

test.describe('Studio Pipelines assistant (mock provider)', { tag: ['@CWBA-984'] }, () => {
  test('Explain answers from the configured provider, and the audit page lists the tool it called', {
    annotation: { type: 'issue', description: 'CWDI-443: the editor goes blank when the answer arrives (in current Chrome)' },
  }, async ({ adminPage: page, admin, pipeline }) => {
    test.fail(true, 'CWDI-443');
    test.setTimeout(180_000);
    const path = await pipeline('e2e-p984-assistant');
    const providers = '/pentaho/plugin/data-access/api/v2/settings/ai-providers';
    const before = (await (await admin.request.get(providers, { headers: { Accept: 'application/json' } })).json()) as { provider?: string };
    test.skip(!!before.provider, 'An AI provider is already set on this server: the test leaves real settings alone');
    const assistantBefore = (await (await admin.request.get(`${API}/assistant/settings`)).json()) as Record<string, unknown>;

    const mock = await startMockProvider();
    try {
      await admin.write('put', providers, { data: { provider: 'openai-compatible', model: 'e2e-mock', endpoint: `http://127.0.0.1:${MOCK_PORT}/v1`, apiKey: randomBytes(12).toString('hex') } });
      await admin.write('put', `${API}/assistant/settings`, { data: { enabled: true } });
      // "enabled" means turned on and the provider is ready
      await expect.poll(async () => ((await (await admin.request.get(`${API}/assistant/settings`)).json()) as { enabled?: boolean }).enabled, { timeout: 30_000 }).toBe(true);
      await open(page, path);
      await page.getByRole('banner').getByRole('button', { name: 'Assistant', exact: true }).click();
      await page.getByRole('button', { name: 'Explain', exact: true }).click();
      await expect(page.getByText(MOCK_ANSWER)).toBeVisible({ timeout: 30_000 });
      expect(mock.calls.length).toBeGreaterThanOrEqual(2);
      // the model got the pipeline's settings, not its rows
      expect(JSON.stringify(mock.calls)).toContain('Customers');

      await page.goto(`${EDITOR}#/audit`);
      await expect(page.getByRole('heading', { name: 'Assistant audit' })).toBeVisible();
      const entry = page.getByRole('row').filter({ hasText: 'doc_get' }).filter({ hasText: 'e2e-p984-assistant' });
      await expect(entry.first()).toBeVisible();
    } finally {
      await admin.write('put', `${API}/assistant/settings`, { data: { enabled: !!assistantBefore.enabled } });
      await admin.write('put', providers, { data: { provider: '' } });
      await new Promise((resolve) => mock.server.close(resolve));
    }
  });
});
