#!/usr/bin/env node
/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * CWBA-1458: the translation workflow for the console and the Studio plugins. English is the source; each other
 * language is checked against it, and goes to translators and comes back as one CSV file per language.
 *
 *   node l10n.mjs check                      missing / extra keys and differing placeholders: errors for a complete
 *                                            language, warnings for a preview one; English changed since translated: warning
 *   node l10n.mjs export <lang> [--what new|review|all] [--out f.csv]
 *                                            new (default): texts with no translation or whose English changed;
 *                                            review: machine drafts, for the person who reviews the language
 *   node l10n.mjs draft <lang> [--tm tm.json] [--out f.csv]
 *                                            like export new, with Pentaho's own translation filled in where its
 *                                            English is the same (the translation memory) and the agreed terms in notes
 *   node l10n.mjs import <lang> <f.csv> [--draft]
 *                                            writes the translations back; --draft marks them a machine draft
 *                                            (else the "reviewed" column decides)
 *   node l10n.mjs accept <lang> [key …]      the translations are right for the English as it is now
 *   node l10n.mjs init                       records the English each existing translation was made from
 *   node l10n.mjs tm <out.json> <dir …>      a translation memory from Pentaho's .properties bundles
 *   node l10n.mjs glossary [--html]          the agreed terms (glossary.csv next to this script's l10n folder)
 *
 * Options: --config <l10n.config.json> (default: ./l10n.config.json); --glossary <glossary.csv> for export and draft
 * (default: studio-common's web/l10n/glossary.csv, next to this script). The config names the English files, where each
 * language's files are, and the languages (see README in this folder). Only Node; no dependencies.
 */

import { existsSync, readFileSync, readdirSync, realpathSync, writeFileSync, mkdirSync } from 'node:fs';
import { basename, dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { hashText, placeholders, readCatalog, setReviewed, writeTexts } from './catalog.mjs';

export const VERSION = '1.0.0';
const HERE = dirname(fileURLToPath(import.meta.url));
/** The shared glossary: studio-common web/l10n/glossary.csv. */
export const GLOSSARY = resolve(HERE, '../../l10n/glossary.csv');
const HEADER = 'Machine draft, not reviewed yet (CWBA-1458). The person who reviews the language clears it with l10n.mjs import.';

// ---------------------------------------------------------------- config

/**
 * {
 *   "english": "src/i18n/*.ts",                the English catalogs (one folder, *.ts)
 *   "translations": "src/i18n/{lang}/{file}",  where a language's file is
 *   "exclude": ["index.ts", "*.test.ts"],       not catalogs
 *   "languages": { "de": "complete", "ja": "preview" }   or
 *   "languageList": "src/i18n/languages.json"  the console's list (preview flag), English left out
 *   "state": "src/i18n/{lang}/l10n-state.json" (default: the translations folder)
 *   "messageFormat": "icu"                      the console's messages (an apostrophe quotes {); default: Studio's format()
 * }
 */
export function loadConfig(path = 'l10n.config.json') {
  const file = resolve(path);
  const raw = JSON.parse(readFileSync(file, 'utf8'));
  const root = dirname(file);
  let languages = raw.languages ?? {};
  if (raw.languageList) {
    const list = JSON.parse(readFileSync(resolve(root, raw.languageList), 'utf8'));
    languages = Object.fromEntries(list.filter((l) => l.code !== 'en').map((l) => [l.code, l.preview ? 'preview' : 'complete']));
  }
  return {
    root,
    english: raw.english,
    translations: raw.translations,
    exclude: raw.exclude ?? ['index.ts', '*.test.ts', '*.test.tsx'],
    languages,
    icu: raw.messageFormat === 'icu',
    state: raw.state ?? `${dirname(raw.translations)}/l10n-state.json`,
  };
}

const globRe = (g) => new RegExp(`^${g.split('*').map((p) => p.replace(/[.+?^${}()|[\]\\]/g, '\\$&')).join('.*')}$`);

/** The English catalog files: [{file: "common.ts", path}], those with texts. */
export function englishFiles(config) {
  const dir = resolve(config.root, dirname(config.english));
  const pattern = globRe(basename(config.english));
  const excluded = config.exclude.map(globRe);
  return readdirSync(dir)
    .filter((f) => pattern.test(f) && !excluded.some((x) => x.test(f)))
    .sort()
    .map((f) => ({ file: f, path: join(dir, f) }))
    .filter((f) => readCatalog(readFileSync(f.path, 'utf8')).texts.size > 0);
}

const fill = (pattern, lang, file = '') => pattern.replace('{lang}', lang).replace('{file}', file);
export const languageFile = (config, lang, file) => resolve(config.root, fill(config.translations, lang, file));
const statePath = (config, lang) => resolve(config.root, fill(config.state, lang));

// ---------------------------------------------------------------- state

/**
 * Per language: file -> key -> the English text's hash when it was translated, with "*" when the translation is a
 * machine draft. Kept next to the language's files.
 */
export function loadState(config, lang) {
  const p = statePath(config, lang);
  return existsSync(p) ? JSON.parse(readFileSync(p, 'utf8')) : {};
}

export function saveState(config, lang, state) {
  const sorted = Object.fromEntries(
    Object.keys(state)
      .sort()
      .filter((f) => Object.keys(state[f]).length)
      .map((f) => [f, Object.fromEntries(Object.keys(state[f]).sort().map((k) => [k, state[f][k]]))]),
  );
  mkdirSync(dirname(statePath(config, lang)), { recursive: true });
  writeFileSync(statePath(config, lang), `${JSON.stringify(sorted, null, 1)}\n`);
}

const isDraft = (entry) => typeof entry === 'string' && entry.endsWith('*');
const hashOf = (entry) => (typeof entry === 'string' ? entry.replace(/\*$/, '') : null);

// ---------------------------------------------------------------- reading a language

/** English and one language, file by file: [{file, english: Map, theirs: Map|null, source, path, reviewed}]. */
export function readLanguage(config, lang) {
  return englishFiles(config).map(({ file, path }) => {
    const english = new Map([...readCatalog(readFileSync(path, 'utf8')).texts].map(([k, v]) => [k, v.value]));
    const target = languageFile(config, lang, file);
    if (!existsSync(target)) return { file, english, theirs: null, source: null, path: target, reviewed: null };
    const source = readFileSync(target, 'utf8');
    const cat = readCatalog(source, null);
    return { file, english, theirs: new Map([...cat.texts].map(([k, v]) => [k, v.value])), other: cat.other, source, path: target, reviewed: cat.reviewed };
  });
}

// ---------------------------------------------------------------- check

/**
 * Checks every configured language against English. Returns {errors, warnings, summary}; an error fails CI.
 * A complete language must have every text and no other; a preview language may miss texts (warnings).
 * Placeholders must be the same in every language. Texts whose English changed since they were translated, and
 * files whose "reviewed" marker disagrees with their texts, are warnings.
 */
export function check(config) {
  const errors = [];
  const warnings = [];
  const summary = [];
  for (const [lang, level] of Object.entries(config.languages)) {
    const complete = level !== 'preview';
    const state = loadState(config, lang);
    let total = 0;
    let missing = 0;
    let changed = 0;
    let drafts = 0;
    for (const f of readLanguage(config, lang)) {
      const where = relative(process.cwd(), f.path);
      const problem = (list, msg) => list.push({ lang, file: where, msg });
      total += f.english.size;
      const theirs = f.theirs ?? new Map();
      const other = new Set(f.other ?? []);
      const fileState = state[f.file] ?? {};
      const missingKeys = [...f.english.keys()].filter((k) => !theirs.has(k) && !other.has(k));
      missing += missingKeys.length;
      if (missingKeys.length) {
        const shown = missingKeys.slice(0, 10).join(', ') + (missingKeys.length > 10 ? `, … (${missingKeys.length} in all)` : '');
        problem(complete ? errors : warnings, f.theirs ? `missing: ${shown}` : `no file: ${missingKeys.length} texts missing`);
      }
      const extra = [...theirs.keys()].filter((k) => !f.english.has(k));
      if (extra.length) problem(complete ? errors : warnings, `not in English (remove): ${extra.join(', ')}`);
      for (const [key, text] of theirs) {
        const en = f.english.get(key);
        if (en === undefined) continue;
        const a = placeholders(en, config).join(', ');
        const b = placeholders(text, config).join(', ');
        if (a !== b) problem(errors, `${key}: placeholders {${a}} in English, {${b}} here`);
        const entry = fileState[key];
        if (isDraft(entry)) drafts++;
        if (entry !== undefined && hashOf(entry) !== hashText(en)) {
          changed++;
          problem(warnings, `${key}: the English changed since it was translated (export it again, or "accept" it)`);
        }
      }
      if (f.theirs) {
        const anyDraft = [...theirs.keys()].some((k) => isDraft(fileState[k]));
        if (f.reviewed === false && !anyDraft && Object.keys(fileState).length) problem(warnings, 'marked a machine draft, but every text is reviewed');
        if (f.reviewed !== false && anyDraft) problem(warnings, 'has machine-draft texts but is not marked (export const reviewed = false)');
      }
    }
    summary.push({ lang, level: complete ? 'complete' : 'preview', total, missing, changed, drafts });
  }
  return { errors, warnings, summary };
}

// ---------------------------------------------------------------- export / import

const COLUMNS = ['file', 'key', 'status', 'english', 'translation', 'reviewed', 'notes'];

/**
 * The rows for a translator. what = new: texts with no translation, or whose English changed since (status new /
 * changed); review: machine drafts (status draft); all: every text.
 */
export function exportRows(config, lang, what = 'new', { tm = null, glossary = null } = {}) {
  const state = loadState(config, lang);
  const rows = [];
  for (const f of readLanguage(config, lang)) {
    const theirs = f.theirs ?? new Map();
    const fileState = state[f.file] ?? {};
    for (const [key, english] of f.english) {
      const translation = theirs.get(key);
      const entry = fileState[key];
      let status = 'done';
      if (translation === undefined) status = 'new';
      else if (entry !== undefined && hashOf(entry) !== hashText(english)) status = 'changed';
      else if (isDraft(entry)) status = 'draft';
      const wanted = what === 'all' || (what === 'new' && (status === 'new' || status === 'changed')) || (what === 'review' && (status === 'draft' || status === 'changed'));
      if (!wanted) continue;
      const notes = [];
      const args = placeholders(english, config);
      if (args.length) notes.push(`keep {${args.join('}, {')}}`);
      let text = translation ?? '';
      if (!text && tm?.[english]?.[lang]) {
        text = tm[english][lang];
        notes.push("Pentaho's translation");
      }
      if (glossary) notes.push(...glossaryNotes(glossary, english, lang));
      rows.push({ file: f.file, key, status, english, translation: text, reviewed: status === 'done' && !isDraft(entry) ? 'yes' : '', notes: notes.join('; ') });
    }
  }
  return rows;
}

const YES = new Set(['yes', 'y', 'true', '1', 'x', '✓', 'ja', 'oui', 'sí', 'si', '是']);

/**
 * Writes translated rows back into the language's files and its state. A row whose English is not the current
 * English (it changed since the export) or whose placeholders differ is not written: it is returned in `rejected`.
 * draft: every row is a machine draft; otherwise the "reviewed" column decides. Files with any machine-draft text
 * are marked (export const reviewed = false); a file whose texts are all reviewed loses the mark.
 */
export function importRows(config, lang, rows, { draft = false } = {}) {
  const state = loadState(config, lang);
  const byFile = new Map(readLanguage(config, lang).map((f) => [f.file, f]));
  const rejected = [];
  const changes = new Map(); // file -> Map(key -> text)
  for (const row of rows) {
    const f = byFile.get(row.file);
    const text = (row.translation ?? '').trim() === '' ? '' : row.translation;
    if (!text) continue;
    const english = f?.english.get(row.key);
    if (english === undefined) {
      rejected.push({ ...row, why: 'no such English text' });
      continue;
    }
    if (english !== row.english) {
      rejected.push({ ...row, why: 'the English changed since the export' });
      continue;
    }
    if (placeholders(english, config).join() !== placeholders(text, config).join()) {
      rejected.push({ ...row, why: `placeholders {${placeholders(english, config).join(', ')}} expected` });
      continue;
    }
    if (!changes.has(row.file)) changes.set(row.file, new Map());
    changes.get(row.file).set(row.key, text);
    const reviewed = !draft && YES.has(String(row.reviewed ?? '').trim().toLowerCase());
    (state[row.file] ??= {})[row.key] = hashText(english) + (reviewed ? '' : '*');
  }
  const written = [];
  for (const [file, list] of changes) {
    const f = byFile.get(file);
    let source = f.source ?? newFileSource(config, lang, file);
    const out = writeTexts(source, list, [...f.english.keys()]);
    for (const key of out.skipped) rejected.push({ file, key, why: 'the file has no place for it (not an object literal)' });
    source = out.source;
    const anyDraft = Object.values(state[file] ?? {}).some(isDraft);
    source = setReviewed(source, !anyDraft, HEADER);
    mkdirSync(dirname(f.path), { recursive: true });
    writeFileSync(f.path, source);
    written.push(relative(config.root, f.path));
  }
  saveState(config, lang, state);
  return { written, rejected };
}

/**
 * A new language file, in the shape of another language's file for the same English file (its imports and its
 * export's type), with an empty object. Without one, a plain `export const <name> = {};`.
 */
function newFileSource(config, lang, file) {
  for (const other of Object.keys(config.languages)) {
    const p = languageFile(config, other, file);
    if (other === lang || !existsSync(p)) continue;
    const src = readFileSync(p, 'utf8');
    const m = /^(export const [A-Za-z_$][\w$]*[^=\n]*=\s*)\{/m.exec(src);
    if (!m) continue;
    const head = src.slice(0, m.index).replace(/^\/\/ Machine (?:translation|draft)[^\n]*\n/m, '').replace(/\/\*\*[^\n]*\*\/\n$/, '');
    return `${head}${m[1]}{};\n`;
  }
  return `export const ${file.replace(/\.tsx?$/, '').replace(/-(\w)/g, (_, c) => c.toUpperCase())} = {};\n`;
}

/** Records the current English for translations as they are now (all, or `keys`); keeps draft marks. */
export function accept(config, lang, keys = null) {
  const state = loadState(config, lang);
  for (const f of readLanguage(config, lang)) {
    if (!f.theirs) continue;
    const draftFile = f.reviewed === false;
    for (const key of f.theirs.keys()) {
      const en = f.english.get(key);
      if (en === undefined || (keys && !keys.includes(key))) continue;
      const before = state[f.file]?.[key];
      const draft = before === undefined ? draftFile : isDraft(before);
      (state[f.file] ??= {})[key] = hashText(en) + (draft ? '*' : '');
    }
  }
  saveState(config, lang, state);
}

/** Records the English of every translation that has no record yet (a file marked reviewed = false: drafts). */
export function init(config) {
  for (const lang of Object.keys(config.languages)) {
    const state = loadState(config, lang);
    for (const f of readLanguage(config, lang)) {
      if (!f.theirs) continue;
      for (const key of f.theirs.keys()) {
        const en = f.english.get(key);
        if (en === undefined || state[f.file]?.[key] !== undefined) continue;
        (state[f.file] ??= {})[key] = hashText(en) + (f.reviewed === false ? '*' : '');
      }
    }
    saveState(config, lang, state);
  }
}

// ---------------------------------------------------------------- CSV

const quote = (v) => (/[",\r\n]/.test(v) || /^\s|\s$/.test(v) ? `"${v.replace(/"/g, '""')}"` : v);

/** UTF-8 with a byte-order mark, so spreadsheets read the accents right. */
export function toCsv(rows) {
  return `\ufeff${[COLUMNS.join(','), ...rows.map((r) => COLUMNS.map((c) => quote(String(r[c] ?? ''))).join(','))].join('\r\n')}\r\n`;
}

export function fromCsv(text) {
  const src = text.replace(/^\ufeff/, '');
  const records = [];
  let row = [];
  let field = '';
  let quoted = false;
  for (let i = 0; i < src.length; i++) {
    const c = src[i];
    if (quoted) {
      if (c === '"' && src[i + 1] === '"') {
        field += '"';
        i++;
      } else if (c === '"') quoted = false;
      else field += c;
    } else if (c === '"' && field === '') quoted = true;
    else if (c === ',') {
      row.push(field);
      field = '';
    } else if (c === '\n' || c === '\r') {
      if (c === '\r' && src[i + 1] === '\n') i++;
      row.push(field);
      records.push(row);
      row = [];
      field = '';
    } else field += c;
  }
  if (field !== '' || row.length) {
    row.push(field);
    records.push(row);
  }
  const [head, ...body] = records;
  return body.filter((r) => r.some((v) => v !== '')).map((r) => Object.fromEntries(head.map((h, i) => [h.trim(), r[i] ?? ''])));
}

// ---------------------------------------------------------------- translation memory (Pentaho's bundles)

/** A .properties file's entries (\uXXXX, continuation lines, = or : separators). */
export function readProperties(text) {
  const out = new Map();
  const lines = text.replace(/^\ufeff/, '').split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    let line = lines[i].replace(/^\s+/, '');
    if (!line || line[0] === '#' || line[0] === '!') continue;
    while (/(^|[^\\])(\\\\)*\\$/.test(line) && i + 1 < lines.length) line = line.slice(0, -1) + lines[++i].replace(/^\s+/, '');
    const m = /^((?:\\.|[^=:\s\\])+)\s*[=:\s]\s*(.*)$/.exec(line);
    if (!m) continue;
    const unescape = (s) => s.replace(/\\u([0-9a-fA-F]{4})|\\(.)/g, (_, u, c) => (u ? String.fromCharCode(parseInt(u, 16)) : ({ n: '\n', t: '\t', r: '\r', f: '\f' })[c] ?? c));
    out.set(unescape(m[1]), unescape(m[2]));
  }
  return out;
}

/**
 * A bundle locale suffix to a Helix language: ja_JP -> ja, zh_TW -> zh-TW, zh / zh_CN -> zh-CN, pt / pt_BR -> pt-BR.
 * Pentaho's "cn" bundles are Traditional Chinese (PUC's language menu listed CN as such): zh-TW.
 */
export function bundleLanguage(suffix) {
  const [l, r] = suffix.split('_');
  if (l === 'cn') return 'zh-TW';
  if (l === 'zh') return r === 'TW' || r === 'HK' ? 'zh-TW' : 'zh-CN';
  if (l === 'pt') return 'pt-BR';
  return l;
}

/** Helix's languages, and the ones the user may add: the memory keeps only these. */
export const MEMORY_LANGUAGES = ['de', 'es', 'fr', 'zh-CN', 'ja', 'zh-TW', 'it', 'ko', 'pt-BR', 'nl'];

/**
 * English text -> language -> Pentaho's translation (the most frequent one), from every *.properties pair under
 * `dirs`. Texts Pentaho left in English, and its "[cn_413] …" stand-ins for untranslated texts, are skipped.
 */
export function buildMemory(dirs, languages = MEMORY_LANGUAGES) {
  const counts = new Map(); // english -> lang -> translation -> n
  const walk = (dir, found) => {
    for (const e of readdirSync(dir, { withFileTypes: true })) {
      if (e.name === 'node_modules' || e.name === 'target' || e.name.startsWith('.')) continue;
      const p = join(dir, e.name);
      if (e.isDirectory()) walk(p, found);
      else if (e.name.endsWith('.properties')) found.push(p);
    }
    return found;
  };
  for (const dir of dirs) {
    const files = walk(resolve(dir), []);
    const set = new Set(files);
    for (const p of files) {
      const m = /^(.+?)_([a-z]{2}(?:_[A-Z]{2})?)\.properties$/.exec(basename(p));
      if (!m) continue;
      const base = join(dirname(p), `${m[1]}.properties`);
      if (!set.has(base)) continue;
      const english = readProperties(readFileSync(base, 'latin1'));
      const theirs = readProperties(readFileSync(p, 'latin1'));
      const lang = bundleLanguage(m[2]);
      if (!languages.includes(lang)) continue;
      for (const [k, en] of english) {
        const t = theirs.get(k);
        if (!t || t === en || !en.trim() || /^\[[a-z]{2}_\d+\]/.test(t)) continue;
        const byLang = counts.get(en) ?? new Map();
        counts.set(en, byLang);
        const byText = byLang.get(lang) ?? new Map();
        byLang.set(lang, byText);
        byText.set(t, (byText.get(t) ?? 0) + 1);
      }
    }
  }
  const memory = {};
  for (const [en, byLang] of [...counts].sort((a, b) => (a[0] < b[0] ? -1 : 1))) {
    memory[en] = Object.fromEntries([...byLang].sort().map(([l, byText]) => [l, [...byText].sort((a, b) => b[1] - a[1])[0][0]]));
  }
  return memory;
}

// ---------------------------------------------------------------- glossary

/** The glossary: [{term, note, <lang>: agreed term}]. */
export function loadGlossary(path = GLOSSARY) {
  return existsSync(path) ? fromCsv(readFileSync(path, 'utf8')) : [];
}

/** "dashboard = Tableau de bord" for each glossary term the English text uses. */
export function glossaryNotes(glossary, english, lang) {
  const notes = [];
  for (const g of glossary) {
    const agreed = g[lang];
    if (!agreed || !g.term) continue;
    const re = new RegExp(`\\b${g.term.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(s|es)?\\b`, 'i');
    if (re.test(english)) notes.push(`${g.term} = ${agreed}`);
  }
  return notes;
}

/** The glossary as an HTML table (for the Confluence page). */
export function glossaryHtml(glossary) {
  const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  const cols = glossary.length ? Object.keys(glossary[0]) : ['term'];
  return `<table><tbody><tr>${cols.map((c) => `<th>${esc(c)}</th>`).join('')}</tr>${glossary
    .map((g) => `<tr>${cols.map((c) => `<td>${esc(g[c])}</td>`).join('')}</tr>`)
    .join('')}</tbody></table>`;
}

// ---------------------------------------------------------------- command line

function option(args, name, fallback = null) {
  const i = args.indexOf(name);
  if (i < 0) return fallback;
  const v = args[i + 1];
  args.splice(i, 2);
  return v;
}

export function main(argv = process.argv.slice(2), out = console) {
  const args = [...argv];
  const configPath = option(args, '--config', 'l10n.config.json');
  const [command, ...rest] = args;
  const ci = !!process.env.GITHUB_ACTIONS;
  const needConfig = () => loadConfig(configPath);
  switch (command) {
    case 'check': {
      const { errors, warnings, summary } = check(needConfig());
      for (const s of summary) {
        out.log(`${s.lang} (${s.level}): ${s.total - s.missing} of ${s.total} texts, ${s.missing} missing, ${s.changed} to update, ${s.drafts} machine drafts`);
      }
      for (const w of warnings.slice(0, 50)) out.log(ci ? `::warning file=${w.file}::${w.lang}: ${w.msg}` : `warning ${w.lang} ${w.file}: ${w.msg}`);
      if (warnings.length > 50) out.log(`… and ${warnings.length - 50} more warnings`);
      for (const e of errors) out.error(ci ? `::error file=${e.file}::${e.lang}: ${e.msg}` : `error ${e.lang} ${e.file}: ${e.msg}`);
      out.log(errors.length ? `l10n check: ${errors.length} errors` : 'l10n check: no errors');
      return errors.length ? 1 : 0;
    }
    case 'export':
    case 'draft': {
      const [lang] = rest;
      if (!lang) throw new Error(`usage: l10n.mjs ${command} <lang>`);
      const config = needConfig();
      const what = command === 'draft' ? 'new' : option(rest, '--what', 'new');
      const tmPath = option(rest, '--tm');
      const tm = tmPath ? JSON.parse(readFileSync(tmPath, 'utf8')) : null;
      const rows = exportRows(config, lang, what, { tm, glossary: loadGlossary(option(rest, '--glossary', GLOSSARY)) });
      const file = option(rest, '--out', `l10n-${lang}-${command === 'draft' ? 'draft' : what}.csv`);
      writeFileSync(file, toCsv(rows));
      out.log(`${file}: ${rows.length} texts (${lang}, ${command === 'draft' ? 'draft' : what})`);
      return 0;
    }
    case 'import': {
      const draft = rest.includes('--draft');
      const [lang, file] = rest.filter((a) => a !== '--draft');
      if (!lang || !file) throw new Error('usage: l10n.mjs import <lang> <file.csv> [--draft]');
      const { written, rejected } = importRows(needConfig(), lang, fromCsv(readFileSync(file, 'utf8')), { draft });
      for (const w of written) out.log(`wrote ${w}`);
      for (const r of rejected) out.error(`not imported ${r.file} ${r.key}: ${r.why}`);
      return rejected.length ? 1 : 0;
    }
    case 'accept': {
      const [lang, ...keys] = rest;
      if (!lang) throw new Error('usage: l10n.mjs accept <lang> [key …]');
      accept(needConfig(), lang, keys.length ? keys : null);
      return 0;
    }
    case 'init':
      init(needConfig());
      return 0;
    case 'tm': {
      const [file, ...dirs] = rest;
      if (!file || !dirs.length) throw new Error('usage: l10n.mjs tm <out.json> <dir …>');
      const memory = buildMemory(dirs);
      writeFileSync(file, `${JSON.stringify(memory, null, 1)}\n`);
      out.log(`${file}: ${Object.keys(memory).length} English texts`);
      return 0;
    }
    case 'glossary': {
      const g = loadGlossary(option(rest, '--file', GLOSSARY));
      if (rest.includes('--html')) out.log(glossaryHtml(g));
      else for (const row of g) out.log(Object.values(row).join(' | '));
      return 0;
    }
    case 'version':
      out.log(VERSION);
      return 0;
    default:
      out.error('usage: l10n.mjs check | export <lang> | draft <lang> | import <lang> <file.csv> [--draft] | accept <lang> | init | tm <out.json> <dir …> | glossary [--html]');
      return 2;
  }
}

// Run as a command, also through a link (a plugin's node_modules/@studio/common is one)
if (process.argv[1] && existsSync(process.argv[1]) && realpathSync(process.argv[1]) === realpathSync(fileURLToPath(import.meta.url))) {
  try {
    process.exitCode = main();
  } catch (e) {
    console.error(e.message);
    process.exitCode = 2;
  }
}
