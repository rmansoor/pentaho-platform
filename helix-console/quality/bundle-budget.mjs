/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * Bundle budget (CWBA-11): the JavaScript the browser must download before the console's first
 * screen, gzipped, against quality/budgets.json. Run after `vite build`.
 *
 * "Initial" is every script index.html loads or preloads, plus everything those import statically.
 * Lazy chunks (import()) are listed but not counted. KB is 1000 bytes, as in Vite's own output.
 * In GitHub Actions the report is also the job summary.
 */
import { appendFileSync, readFileSync, readdirSync } from 'node:fs';
import { join, posix } from 'node:path';
import { gzipSync } from 'node:zlib';
import { parseAst } from 'vite';

const root = join(import.meta.dirname, '..');
const dist = join(root, 'dist');
const budget = JSON.parse(readFileSync(join(import.meta.dirname, 'budgets.json'), 'utf8')).initialJsGzipKB;

const html = readFileSync(join(dist, 'index.html'), 'utf8');
const queue = [...html.matchAll(/<(?:script|link)\b[^>]*\b(?:src|href)="[^"]*\/(assets\/[^"]+\.js)"/g)].map((m) => m[1]);
if (!queue.length) throw new Error('No script found in dist/index.html: this check needs updating.');

const initial = new Set();
for (let file; (file = queue.pop()); ) {
  if (initial.has(file)) continue;
  initial.add(file);
  for (const node of parseAst(readFileSync(join(dist, file), 'utf8')).body) {
    if (/^(Import|ExportNamed|ExportAll)Declaration$/.test(node.type) && node.source) queue.push(posix.join(posix.dirname(file), node.source.value));
  }
}

const sizes = readdirSync(join(dist, 'assets'))
  .filter((f) => f.endsWith('.js'))
  .map((f) => {
    const bytes = readFileSync(join(dist, 'assets', f));
    return { file: f, initial: initial.has(`assets/${f}`), raw: bytes.length, gzip: gzipSync(bytes).length };
  })
  .sort((a, b) => b.gzip - a.gzip);

const kb = (bytes) => (bytes / 1000).toFixed(1);
const sum = (list) => list.reduce((n, f) => n + f.gzip, 0);
const first = sizes.filter((f) => f.initial);
const lazy = sizes.filter((f) => !f.initial);
const total = sum(first);
const size = `${kb(total)} KB`;

const problem =
  total > budget * 1000
    ? `Initial JavaScript is ${size} gzip, ${kb(total - budget * 1000)} KB over the ${budget} KB budget. Load the new code on demand; see quality/README.md.`
    : null;

const rows = (list) => list.map((f) => `| ${f.file} | ${kb(f.gzip)} | ${kb(f.raw)} |`).join('\n');
const table = (list) => `| File | gzip KB | KB |\n|---|--:|--:|\n${rows(list)}`;
const report = `## Console bundle size

${problem ? '**Over budget**' : 'Within budget'}: initial JavaScript is **${size}** gzip of ${budget} KB.

${table(first)}

<details><summary>Loaded on demand: ${lazy.length} files, ${kb(sum(lazy))} KB gzip</summary>

${table(lazy)}

</details>
`;
console.log(report);
if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, report);
if (problem) {
  console.error(problem);
  process.exitCode = 1;
}
