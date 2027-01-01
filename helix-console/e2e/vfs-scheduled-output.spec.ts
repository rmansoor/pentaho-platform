/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { existsSync, readdirSync, readFileSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { expect, type APIRequestContext } from '@playwright/test';
import { csrfHeaders, pathId, test } from './support';

/*
 * Scheduled report output written to a VFS connection (CWBA-393, client 2 of 3), on a running server (live check of
 * 2026-12-31, round 2, group D2). It uses a "Local folder" connection, so the server must be started with
 * vfs.local.roots naming LC_VFS_ROOT (see server-folders.spec.ts), and the test reads the written file from that
 * folder on disk. LC_PRPT is a small report without a data source, e.g. extensions/src/test/resources/
 * SchedulerResourceTest/simpleReport.prpt of this repository. Everything made here is named "lc-D2-393 ..." and
 * removed afterwards; the chosen server folders are put back as they were.
 */

const VFS = '/pentaho/plugin/helix-cloud-storage/api/v1/connections';
const FOLDERS = `${VFS}/server-folders`;
const SCHEDULER = '/pentaho/plugin/scheduler-plugin/api/scheduler';
const ROOT = process.env.LC_VFS_ROOT?.replace(/\/$/, '');
const PRPT = process.env.LC_PRPT;
const NAME = 'lc-D2-393 output';
const JOB = 'lc-D2-393 to VFS';
const REPORT = '/public/lc-D2-393.prpt';

const json = async (r: APIRequestContext, path: string) => ({ Accept: 'application/json', 'Content-Type': 'application/json', ...(await csrfHeaders(r, path)) });

async function deleteConnections(r: APIRequestContext, name: string) {
  const list = await r.get(VFS, { headers: { Accept: 'application/json' } });
  for (const c of ((await list.json()) as { id: string; name: string }[]).filter((x) => x.name === name)) {
    const target = `${VFS}/${encodeURIComponent(c.id)}?confirm=true`;
    expect((await r.delete(target, { headers: { Accept: 'application/json', ...(await csrfHeaders(r, target)) } })).ok()).toBe(true);
  }
}

test('a scheduled report writes its output into a VFS connection', { tag: ['@SCH-03', '@CWBA-393'] }, async ({ page, server }) => {
  test.setTimeout(180_000);
  test.skip(!ROOT || !PRPT, 'set LC_VFS_ROOT (a folder in the server’s vfs.local.roots) and LC_PRPT (a small report)');
  const r = page.request;
  const before = (await (await r.get(FOLDERS, { headers: { Accept: 'application/json' } })).json()) as { allowed: string[]; chosen: string[] };
  test.skip(before.allowed.length === 0, 'the server was started without vfs.local.roots');
  const root = before.allowed.find((a) => ROOT!.endsWith(a) || a.endsWith(ROOT!)) ?? ROOT!;
  const target = `${root}/hr`;
  const out = join(ROOT!, 'hr', 'lc-D2-393');
  rmSync(out, { recursive: true, force: true });
  await server.deleteSchedules(JOB);
  await deleteConnections(r, NAME);
  await server.deleteFile(REPORT);
  try {
    expect((await r.put(FOLDERS, { data: { folders: [...new Set([...before.chosen, target])] }, headers: await json(r, FOLDERS) })).ok()).toBe(true);
    const made = await r.post(VFS, {
      data: { name: NAME, type: 'local', settings: {}, secrets: {}, container: target, shares: [{ kind: 'user', name: 'admin', access: ['READ', 'WRITE', 'SCHEDULED_OUTPUT'] }] },
      headers: await json(r, VFS),
    });
    expect(made.status(), await made.text()).toBe(201);
    const { id } = (await made.json()) as { id: string };

    const upload = `/pentaho/api/repo/files/${pathId(REPORT)}`;
    const put = await r.put(upload, { data: readFileSync(PRPT!), headers: { 'Content-Type': 'application/octet-stream', ...(await csrfHeaders(r, upload)) } });
    expect(put.ok(), `upload report: ${put.status()}`).toBe(true);

    // the schedule names the connection as cloud:<id>/<folder>, as the schedule dialog does
    const now = new Date(Date.now() + 3_600_000);
    const job = await r.post(`${SCHEDULER}/job`, {
      headers: { ...(await json(r, `${SCHEDULER}/job`)), Accept: 'text/plain' },
      data: {
        jobName: JOB, inputFile: REPORT, outputFile: `cloud:${id}/lc-D2-393`, timeZone: 'UTC',
        simpleJobTrigger: { uiPassParam: 'RUN_ONCE', repeatInterval: 0, repeatCount: 0, startHour: now.getHours(), startMin: now.getMinutes(), startYear: now.getFullYear() - 1900, startMonth: now.getMonth(), startDay: now.getDate(), endTime: null },
        jobParameters: [
          { name: 'output-target', type: 'string', stringValue: ['pageable/pdf'] },
          { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['false'] },
          { name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: ['admin'] },
        ],
      },
    });
    expect(job.ok(), `create job: ${job.status()} ${await job.text()}`).toBe(true);
    const jobId = (await job.text()).trim();
    const run = await r.post(`${SCHEDULER}/triggerNow`, { data: { jobId }, headers: { ...(await json(r, `${SCHEDULER}/triggerNow`)), Accept: 'text/plain' } });
    expect(run.ok(), `run now: ${run.status()}`).toBe(true);

    await expect.poll(() => (existsSync(out) ? readdirSync(out) : []).join(','), { timeout: 90_000 }).toMatch(/lc-D2-393/);
    const file = readdirSync(out)[0]!;
    expect(readFileSync(join(out, file)).length).toBeGreaterThan(0);

    // CWBA-1428: kept at the default type, a schedule has no output-target and the report's HTML is saved as well
    const html = await r.post(`${SCHEDULER}/job`, {
      headers: { ...(await json(r, `${SCHEDULER}/job`)), Accept: 'text/plain' },
      data: {
        jobName: `${JOB} html`, inputFile: REPORT, outputFile: `cloud:${id}/lc-D2-393`, timeZone: 'UTC',
        simpleJobTrigger: { uiPassParam: 'RUN_ONCE', repeatInterval: 0, repeatCount: 0, startHour: now.getHours(), startMin: now.getMinutes(), startYear: now.getFullYear() - 1900, startMonth: now.getMonth(), startDay: now.getDate(), endTime: null },
        jobParameters: [
          { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] },
          { name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: ['admin'] },
        ],
      },
    });
    expect(html.ok(), `create the HTML job: ${html.status()} ${await html.text()}`).toBe(true);
    const htmlId = (await html.text()).trim();
    const htmlRun = await r.post(`${SCHEDULER}/triggerNow`, { data: { jobId: htmlId }, headers: { ...(await json(r, `${SCHEDULER}/triggerNow`)), Accept: 'text/plain' } });
    expect(htmlRun.ok(), `run the HTML job now: ${htmlRun.status()}`).toBe(true);
    await expect.poll(() => readdirSync(out).filter((f) => f.endsWith('.html')).join(','), { timeout: 90_000 }).toMatch(/lc-D2-393.*\.html/);
    const page = readFileSync(join(out, readdirSync(out).find((f) => f.endsWith('.html'))!), 'utf8');
    expect(page).toContain('<html');

    // without the SCHEDULED_OUTPUT share the schedule is refused when it is saved
    const id2 = id;
    const conn = (await (await r.get(`${VFS}/${encodeURIComponent(id2)}`, { headers: { Accept: 'application/json' } })).json()) as Record<string, unknown>;
    const edit = await r.put(`${VFS}/${encodeURIComponent(id2)}`, { data: { ...conn, secrets: {}, shares: [{ kind: 'user', name: 'admin', access: ['READ'] }] }, headers: await json(r, `${VFS}/${id2}`) });
    expect(edit.ok(), `take the share away: ${edit.status()} ${await edit.text()}`).toBe(true);
    const refused = await r.post(`${SCHEDULER}/job`, {
      headers: { ...(await json(r, `${SCHEDULER}/job`)), Accept: 'text/plain' },
      data: { jobName: `${JOB} 2`, inputFile: REPORT, outputFile: `cloud:${id}/lc-D2-393`, timeZone: 'UTC', simpleJobTrigger: { uiPassParam: 'RUN_ONCE', repeatInterval: 0, repeatCount: 0, startHour: 1, startMin: 0, startYear: 200, startMonth: 0, startDay: 1, endTime: null }, jobParameters: [{ name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: ['admin'] }] },
    });
    expect(refused.ok(), `a schedule without the share: ${refused.status()}`).toBe(false);
  } finally {
    await server.deleteSchedules(JOB);
    await server.deleteSchedules(`${JOB} 2`);
    await server.deleteSchedules(`${JOB} html`);
    await deleteConnections(r, NAME);
    await server.deleteFile(REPORT);
    await r.put(FOLDERS, { data: { folders: before.chosen }, headers: await json(r, FOLDERS) });
    rmSync(out, { recursive: true, force: true });
  }
});
