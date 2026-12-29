/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * Hard-coded UI strings (CWBA-8): English written straight into the console's TSX instead of a catalog
 * (src/i18n), so it never gets translated. Flags
 *   - JSX text with letters in it: <p>Saved</p>
 *   - string literals as a JSX child: <p>{'Saved'}</p>, <p>{`Saved`}</p>
 *   - string literals in the attributes people read: title, aria-label, placeholder, alt, label, …
 *
 * The hits that were there when the check came in are in ui-strings-baseline.json, by file and text (no
 * line numbers, so editing a file around them doesn't matter). They are warnings; a hit that isn't in the
 * baseline, or one more of a text than the baseline counts, fails. When you move texts into a catalog,
 * run with --update so the baseline shrinks; only-shrinks.mjs stops it from growing.
 *
 *   node quality/ui-strings.mjs            # check
 *   node quality/ui-strings.mjs --list     # also print every baseline hit
 *   node quality/ui-strings.mjs --update   # rewrite the baseline from what is there now
 */
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseAst } from 'rolldown/parseAst';

/** Attributes whose text a person reads or hears. */
export const READ_ATTRIBUTES = new Set([
  'title', 'aria-label', 'aria-description', 'aria-placeholder', 'aria-roledescription', 'aria-valuetext',
  'placeholder', 'alt', 'label', 'description', 'emptyText', 'confirmLabel', 'cancelLabel', 'heading',
]);

/** Texts that are the same in every language: names and units. */
export const SAME_IN_EVERY_LANGUAGE = new Set(['Helix', 'Pentaho', 'PDI', 'Kettle', 'Tray', 'Carte', 'SQL', 'MDX', 'JDBC', 'CSV', 'JSON', 'XML', 'URL', 'ID', 'px', 'KB', 'MB', 'GB']);

/** True when the text has a word in it that a translator would translate. */
function hasWords(text) {
  const words = text.match(/\p{L}{2,}/gu) ?? [];
  return words.some((w) => !SAME_IN_EVERY_LANGUAGE.has(w));
}

const squash = (text) => text.replace(/\s+/g, ' ').trim();

/** The hard-coded texts in one TSX source, as { text, line }. */
export function uiStrings(source, file = 'file.tsx') {
  const ast = parseAst(source, { lang: 'tsx' }, file);
  const lineStarts = [0];
  for (let i = 0; i < source.length; i++) if (source[i] === '\n') lineStarts.push(i + 1);
  const lineOf = (pos) => {
    let lo = 0, hi = lineStarts.length - 1;
    while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (lineStarts[mid] <= pos) lo = mid; else hi = mid - 1; }
    return lo + 1;
  };
  const hits = [];
  const hit = (text, node) => { const t = squash(text); if (hasWords(t)) hits.push({ text: t, line: lineOf(node.start) }); };
  /** A string, or a template without expressions; null for anything else. */
  const literal = (node) => {
    if (node?.type === 'Literal' && typeof node.value === 'string') return node.value;
    if (node?.type === 'TemplateLiteral' && node.expressions.length === 0) return node.quasis.map((q) => q.value.cooked).join('');
    return null;
  };

  const visit = (node) => {
    if (!node || typeof node.type !== 'string') return;
    if (node.type === 'JSXText') hit(node.value, node);
    if (node.type === 'JSXExpressionContainer' && node.parentIsChild) {
      const s = literal(node.expression);
      if (s !== null) hit(s, node);
    }
    if (node.type === 'JSXAttribute' && node.name?.type === 'JSXIdentifier' && READ_ATTRIBUTES.has(node.name.name)) {
      const v = node.value;
      const s = v?.type === 'Literal' ? v.value : v?.type === 'JSXExpressionContainer' ? literal(v.expression) : null;
      if (typeof s === 'string') hit(s, node);
      return;
    }
    for (const [key, value] of Object.entries(node)) {
      if (key === 'parentIsChild') continue;
      const children = Array.isArray(value) ? value : [value];
      for (const child of children) {
        if (child && typeof child === 'object') {
          if ((node.type === 'JSXElement' || node.type === 'JSXFragment') && key === 'children' && child.type === 'JSXExpressionContainer') child.parentIsChild = true;
          visit(child);
        }
      }
    }
  };
  visit(ast);
  return hits;
}

const ROOT = join(import.meta.dirname, '..');
const BASELINE = join(import.meta.dirname, 'ui-strings-baseline.json');

/** The console's TSX files, without tests and sample data. */
function sources(dir = join(ROOT, 'src')) {
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => {
    const path = join(dir, e.name);
    if (e.isDirectory()) return ['mock', 'i18n', 'dev'].includes(e.name) ? [] : sources(path); // dev: the component catalogue, not in a build
    return e.name.endsWith('.tsx') && !/\.(test|spec|stories)\.tsx$/.test(e.name) ? [path] : [];
  });
}

/** Every hit now, as { file: { text: count } }, plus the hits themselves. */
export function scan() {
  const counts = {};
  const all = [];
  for (const path of sources().sort()) {
    const file = relative(ROOT, path).split(sep).join('/');
    for (const h of uiStrings(readFileSync(path, 'utf8'), path)) {
      ((counts[file] ??= {})[h.text] ??= 0);
      counts[file][h.text]++;
      all.push({ file, ...h });
    }
  }
  return { counts, all };
}

const total = (counts) => Object.values(counts).reduce((n, texts) => n + Object.values(texts).reduce((a, b) => a + b, 0), 0);

function main() {
  const { counts, all } = scan();
  if (process.argv.includes('--update')) {
    writeFileSync(BASELINE, `${JSON.stringify({ about: 'Hard-coded UI strings allowed for now (CWBA-8); see quality/ui-strings.mjs. Only shrinks.', strings: counts }, null, 2)}\n`);
    console.log(`Baseline written: ${total(counts)} hard-coded strings in ${Object.keys(counts).length} files.`);
    return;
  }
  const known = JSON.parse(readFileSync(BASELINE, 'utf8')).strings;
  const seen = {};
  const fresh = [];
  for (const h of all) {
    const n = (seen[`${h.file}\0${h.text}`] = (seen[`${h.file}\0${h.text}`] ?? 0) + 1);
    if (n > (known[h.file]?.[h.text] ?? 0)) fresh.push(h);
  }
  const ci = !!process.env.GITHUB_ACTIONS;
  if (process.argv.includes('--list')) {
    for (const h of all.filter((h) => !fresh.includes(h))) console.log(ci ? `::warning file=helix-console/${h.file},line=${h.line}::Hard-coded UI string: ${h.text}` : `warning ${h.file}:${h.line} ${JSON.stringify(h.text)}`);
  }
  const gone = total(known) - (all.length - fresh.length);
  console.log(`${all.length - fresh.length} hard-coded UI strings are in the baseline (warnings; move them to src/i18n when you touch them).`);
  if (gone > 0) console.log(`${gone} baseline entries are gone: run node quality/ui-strings.mjs --update so the baseline shrinks.`);
  if (fresh.length) {
    for (const h of fresh) console.error(ci ? `::error file=helix-console/${h.file},line=${h.line}::Hard-coded UI string, use a text from src/i18n: ${h.text}` : `error ${h.file}:${h.line} ${JSON.stringify(h.text)}: hard-coded UI string, use a text from src/i18n`);
    console.error(`${fresh.length} new hard-coded UI string(s). Put them in a catalog (src/i18n) and use t(...).`);
    process.exitCode = 1;
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
