/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { pathId } from '../../e2e/support';
import { expect, test } from '../support/fixtures';
import { CONTENT, DATASETS_API, FOLDER, PIPELINE_DATASET, path } from './content';

/*
 * CWBA-1030, start A: the server still has its engines. One file of each engine goes into FOLDER and the report and the
 * pipeline get a schedule, as an administrator would have made them before the engines were taken out. Start B then
 * checks what the console and the server make of them (engines.spec.ts), and start C that they all come back once the
 * engines are put back (reinstall.check.ts). A pipeline dataset (CWBA-1034) is made too.
 */

const SCHEDULER = '/pentaho/plugin/scheduler-plugin/api/scheduler';

/** The analysis the dashboards spec saves too: the retail sample cube, net sales by channel. */
const ANALYSIS = {
  version: 1, kind: 'analysis', title: 'by-channel', catalog: 'Retail', cube: 'Sales',
  rows: [{ level: '[Channel].[Channel]', hierarchy: '[Channel]', caption: 'Channel' }], columns: [],
  measures: [{ id: 'm1', kind: 'base', base: '[Measures].[Net Sales]', caption: 'Net Sales', format: { category: 'number', decimals: 0 } }],
  filters: [], view: 'table', options: { showEmpty: false, grandTotalRows: true, grandTotalCols: false },
};

/** Daily at 03:00 from next year on: it never runs during the job. */
function schedule(name: string, inputFile: string, owner: string) {
  const year = new Date().getFullYear() + 1;
  return {
    jobName: name, inputFile, outputFile: FOLDER, timeZone: 'UTC',
    simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, startHour: 3, startMin: 0,
      startYear: year - 1900, startMonth: 0, startDay: 1, endTime: null },
    jobParameters: [
      { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] },
      { name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: [owner] },
    ],
  };
}

test('core-only, start A: one file of each engine, and schedules', async ({ admin }) => {
  await admin.server.deleteFile(FOLDER);
  await admin.server.createFolder(FOLDER);
  await admin.server.copyInto(FOLDER, '/public/Retail/Reports/Top Products.prpt');
  await admin.write('put', `/pentaho/api/repo/files/${pathId(path('e2e-customers.ktr'))}`, {
    headers: { 'Content-Type': 'text/plain' }, data: readFileSync('e2e-suite/fixtures/e2e-customers.ktr', 'utf8'),
  });
  await admin.write('put', `/pentaho/api/repo/files/${pathId(path('by-channel.xview'))}`, {
    headers: { 'Content-Type': 'text/plain' }, data: JSON.stringify(ANALYSIS),
  });
  expect((await admin.server.list(FOLDER)).sort()).toEqual(CONTENT.map((c) => c.file).sort());

  const owner = process.env.HELIX_USER ?? 'admin';
  for (const c of CONTENT.filter((c) => c.schedule)) {
    await admin.server.deleteSchedules(c.schedule!);
    await admin.write('post', `${SCHEDULER}/job`, {
      headers: { 'Content-Type': 'application/json', Accept: 'text/plain' }, data: schedule(c.schedule!, path(c.file), owner),
    });
  }
  const jobs = await (await admin.request.get(`${SCHEDULER}/getJobs`, { headers: { Accept: 'application/json' } })).json();
  const names = [jobs?.job ?? []].flat().map((j: { jobName: string }) => j.jobName);
  for (const c of CONTENT.filter((c) => c.schedule)) expect(names).toContain(c.schedule);
});

test('core-only, start A: a dataset whose rows come from a pipeline (CWBA-1034)', async ({ admin }) => {
  const d = PIPELINE_DATASET;
  const existing = await admin.request.get(`${DATASETS_API}/${d.id}`, { headers: { Accept: 'application/json' } });
  if (existing.ok()) return;
  if (!(await admin.request.get(`/pentaho/api/repo/files/${pathId(d.folder)}/properties`)).ok()) {
    await admin.server.createFolder(d.folder);
  }
  await admin.write('put', `/pentaho/api/repo/files/${pathId(d.transformation)}`, {
    headers: { 'Content-Type': 'text/plain' }, data: readFileSync('e2e-suite/fixtures/e2e-customers.ktr', 'utf8'),
  });
  const made = await admin.write('post', DATASETS_API, {
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    data: {
      schemaVersion: 1, name: d.name,
      source: { type: 'FILE', file: { format: 'CSV', remote: { transformation: d.transformation, step: d.step }, headerRow: true } },
      columns: [{ name: 'customer', type: 'STRING' }, { name: 'city', type: 'STRING' }],
    },
  });
  expect((await made.json()).id).toBe(d.id);
});
