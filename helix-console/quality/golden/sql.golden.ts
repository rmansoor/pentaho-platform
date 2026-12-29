/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { execFileSync } from 'node:child_process';
import { readdirSync } from 'node:fs';
import { join } from 'node:path';
import { expect, test } from '@playwright/test';
import { REPORTS } from './reports';

/*
 * CWBA-51: two or three figures per report, always including a grand total, checked against SQL on the sample data.
 * The goldens freeze what a report shows today; this makes sure a wrong total never becomes the reference.
 *
 * Needs the server folder (GOLDEN_SERVER_HOME, for its HSQLDB driver) and the port its HSQLDB listens on
 * (GOLDEN_HSQLDB_PORT, 9001 by default).
 */

/** CSV rows as their non-empty cells; quoted cells may hold commas and line breaks. */
export function csvRows(text: string): string[][] {
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let quoted = false;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i]!;
    if (quoted) {
      if (ch === '"' && text[i + 1] === '"') (cell += '"'), i++;
      else if (ch === '"') quoted = false;
      else cell += ch;
    } else if (ch === '"') quoted = true;
    else if (ch === ',') (row.push(cell), (cell = ''));
    else if (ch === '\n' || ch === '\r') {
      if (ch === '\r' && text[i + 1] === '\n') i++;
      row.push(cell);
      rows.push(row);
      (row = []), (cell = '');
    } else cell += ch;
  }
  if (cell || row.length) rows.push([...row, cell]);
  return rows.map((r) => r.map((c) => c.trim()).filter(Boolean)).filter((r) => r.length);
}

function sql(db: string, query: string): number {
  const home = process.env.GOLDEN_SERVER_HOME;
  if (!home) throw new Error('GOLDEN_SERVER_HOME (the pentaho-server folder) is needed for its HSQLDB driver');
  const lib = join(home, 'tomcat/lib');
  const driver = readdirSync(lib).find((j) => /^hsqldb-.*\.jar$/.test(j));
  if (!driver) throw new Error(`No hsqldb jar in ${lib}`);
  const out = execFileSync('java', ['-cp', join(lib, driver), join(import.meta.dirname, 'SqlValue.java'), process.env.GOLDEN_HSQLDB_PORT ?? '9001', db, query]);
  return Number(out.toString().trim());
}

for (const report of REPORTS) {
  test(`${report.id} figures match the sample data`, async ({ request }) => {
    // a report with no numbers in its CSV (charts only) says why
    test.skip(!!report.noFigures, report.noFigures);
    const q = new URLSearchParams();
    for (const [name, list] of Object.entries(report.values)) for (const v of list) q.append(name, v);
    q.set('output-target', 'table/csv;page-mode=stream');
    q.set('accepted-page', '0');
    q.set('renderMode', 'REPORT');
    const response = await request.get(`/pentaho/api/repos/${encodeURIComponent(report.path.replace(/\//g, ':'))}/report?${q}`, { timeout: 170_000 });
    expect(response.status()).toBe(200);
    const rows = csvRows(await response.text());
    expect(report.figures.length, 'two or three figures per report').toBeGreaterThanOrEqual(2);
    expect(report.figures.some((f) => /grand total/.test(f.what)), 'a grand total among them').toBe(true);
    for (const figure of report.figures) {
      const shown = figure.read(rows);
      const expected = sql(figure.db, figure.sql);
      expect(Math.abs(shown - expected), `${report.id}: ${figure.what} shows ${shown}, the data says ${expected}`).toBeLessThanOrEqual(figure.within ?? 0);
    }
  });
}
