/*
 * What the gates let through can only shrink (CWBA-11). Fails when, compared with the base commit,
 * quality/axe-baseline.json has a new entry or allows more elements, or quality/budgets.json allows
 * more initial JavaScript.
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
const limit = (b) => Math.max(b.initialJsGzipKB, b.allowedTodayKB ?? 0);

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
if (budgetBefore && limit(now('budgets.json')) > limit(budgetBefore)) {
  problems.push(`initial JavaScript: ${limit(now('budgets.json'))} KB allowed, ${limit(budgetBefore)} KB before`);
}

if (problems.length) {
  console.error(`The accessibility baseline and the bundle allowance can only shrink:\n  ${problems.join('\n  ')}`);
  process.exitCode = 1;
} else {
  console.log(`Nothing added${knownBefore ? '' : ' (the base commit has no baseline yet)'}: ${known.length} known accessibility entries, ${limit(now('budgets.json'))} KB of initial JavaScript allowed.`);
}
