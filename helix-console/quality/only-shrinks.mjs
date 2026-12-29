/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * What the gates let through can only shrink (CWBA-11). Fails when, compared with the base commit,
 * quality/axe-baseline.json has a new entry or allows more elements, quality/ui-strings-baseline.json
 * allows a hard-coded string more often, or quality/budgets.json allows more initial JavaScript.
 *
 *   node quality/only-shrinks.mjs <base commit>
 */
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

const base = process.argv[2];
if (!base) throw new Error('Usage: node quality/only-shrinks.mjs <base commit>');

const git = (...args) => execFileSync('git', args, { cwd: import.meta.dirname, encoding: 'utf8' });
const now = (file) => JSON.parse(readFileSync(join(import.meta.dirname, file), 'utf8'));
/** The file at the base commit; null when it isn't there yet. Throws on an unknown commit. */
const before = (file) => (git('ls-tree', '--name-only', base, file).trim() ? JSON.parse(git('show', `${base}:./${file}`)) : null);

const key = (v) => `${v.screen}, ${v.theme}: ${v.rule}`;

const known = now('axe-baseline.json').violations;
const keys = known.map(key);
const problems = [
  ...known.filter((v) => !v.why?.trim()).map((v) => `${key(v)}: has no "why"`),
  ...keys.filter((k, i) => keys.indexOf(k) !== i).map((k) => `${k}: listed twice`),
];

const knownBefore = before('axe-baseline.json');
if (knownBefore) {
  const allowed = new Map(knownBefore.violations.map((v) => [key(v), v.elements]));
  for (const v of known) if (v.elements > (allowed.get(key(v)) ?? 0)) problems.push(`${key(v)}: ${v.elements} element(s), ${allowed.get(key(v)) ?? 0} before`);
}
const budgetBefore = before('budgets.json');
const budget = now('budgets.json').initialJsGzipKB;
if (budgetBefore && budget > budgetBefore.initialJsGzipKB) {
  problems.push(`initial JavaScript: ${budget} KB allowed, ${budgetBefore.initialJsGzipKB} KB before`);
}

// The hard-coded UI strings allowed (CWBA-8): no file may allow a text more often than before.
const stringsBefore = before('ui-strings-baseline.json');
const strings = now('ui-strings-baseline.json').strings;
if (stringsBefore) {
  for (const [file, texts] of Object.entries(strings)) {
    for (const [text, n] of Object.entries(texts)) {
      const was = stringsBefore.strings[file]?.[text] ?? 0;
      if (n > was) problems.push(`hard-coded UI string in ${file}: ${JSON.stringify(text)} allowed ${n} time(s), ${was} before`);
    }
  }
}

if (problems.length) {
  console.error(`The baselines and the JavaScript budget can only shrink:\n  ${problems.join('\n  ')}`);
  process.exitCode = 1;
} else {
  console.log(`Nothing added${knownBefore ? '' : ' (the base commit has no baseline yet)'}: ${known.length} known accessibility entries, ${budget} KB of initial JavaScript allowed.`);
}
