/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { IntlMessageFormat } from 'intl-messageformat';
import { en } from './en';
import type { admin } from './en/admin';
import type { datasets } from './en/datasets';
import type { applyChildren } from './en/apply-children';
import type { runs } from './en/runs';
import type { fileDialogs } from './en/file-dialogs';
import type { schedules } from './en/schedules';
import type { datasources } from './en/datasources';
import type { filesMore } from './en/files-more';

/*
 * Translations.
 *
 * English (./en) is the source catalog; other languages mirror its shape exactly (the Catalog type
 * makes a missing or extra key a type error). Messages use ICU MessageFormat, so plurals and
 * selections follow each language's rules: "{count, plural, one {# run} other {# runs}}".
 * In ICU an apostrophe only escapes before { } # |, so "can't" needs no escaping.
 *
 * The language is the user's Pentaho locale (GET /api/system/locale), read once before the app
 * renders. Changing it saves it on the server (POST /api/system/locale, as PUC's language menu does)
 * and reloads, so the server-rendered parts (report prompts, embedded GWT pages) switch too. Because
 * the language never changes while the app is running, t() can be called anywhere, including plain
 * functions that build sentences, but not at module load (before the language is known).
 *
 * Datasets, Data sources and Administration have the most texts, so theirs load with those areas (AREAS, loadTexts)
 * and only those areas can use them.
 */

type Shape<T> = { [K in keyof T]: T[K] extends string ? string : Shape<T[K]> };
/** The texts in the first download. */
export type FirstTexts = Shape<typeof en>;
type English = Omit<typeof en, 'admin' | 'files'> & { admin: (typeof en)['admin'] & typeof admin; files: (typeof en)['files'] & typeof filesMore; datasets: typeof datasets; applyChildren: typeof applyChildren; runs: typeof runs; fileDialogs: typeof fileDialogs; schedules: typeof schedules; datasources: typeof datasources };
export type Catalog = Shape<English>;

type Paths<T, P extends string = ''> = {
  [K in keyof T & string]: T[K] extends string ? `${P}${K}` : Paths<T[K], `${P}${K}.`>;
}[keyof T & string];
export type MessageKey = Paths<English>;

export type Values = Record<string, string | number | Date | boolean | null | undefined>;

export const LANGUAGES = [
  { code: 'en', name: 'English' },
  { code: 'de', name: 'Deutsch' },
  { code: 'es', name: 'Español' },
  { code: 'fr', name: 'Français' },
  { code: 'zh-CN', name: '简体中文' },
] as const;
export type Language = (typeof LANGUAGES)[number]['code'];

const loaders: Record<Exclude<Language, 'en'>, () => Promise<FirstTexts>> = {
  de: () => import('./de').then((m) => m.de),
  es: () => import('./es').then((m) => m.es),
  fr: () => import('./fr').then((m) => m.fr),
  'zh-CN': () => import('./zh-CN').then((m) => m.zhCN),
};

/** The texts that load with their area, in every language. */
const AREAS = {
  admin: {
    en: () => import('./en/admin').then((m) => m.admin),
    de: () => import('./de/admin').then((m) => m.admin),
    es: () => import('./es/admin').then((m) => m.admin),
    fr: () => import('./fr/admin').then((m) => m.admin),
    'zh-CN': () => import('./zh-CN/admin').then((m) => m.admin),
  } satisfies Record<Language, () => Promise<Shape<typeof admin>>>,
  datasets: {
    en: () => import('./en/datasets').then((m) => m.datasets),
    de: () => import('./de/datasets').then((m) => m.datasets),
    es: () => import('./es/datasets').then((m) => m.datasets),
    fr: () => import('./fr/datasets').then((m) => m.datasets),
    'zh-CN': () => import('./zh-CN/datasets').then((m) => m.datasets),
  } satisfies Record<Language, () => Promise<Shape<typeof datasets>>>,
  applyChildren: {
    en: () => import('./en/apply-children').then((m) => m.applyChildren),
    de: () => import('./de/apply-children').then((m) => m.applyChildren),
    es: () => import('./es/apply-children').then((m) => m.applyChildren),
    fr: () => import('./fr/apply-children').then((m) => m.applyChildren),
    'zh-CN': () => import('./zh-CN/apply-children').then((m) => m.applyChildren),
  } satisfies Record<Language, () => Promise<Shape<typeof applyChildren>>>,
  /** The rest of the files texts (CWBA-1058): the report viewer, the upload dialog and Trash; they join `files`. */
  files: {
    en: () => import('./en/files-more').then((m) => m.filesMore),
    de: () => import('./de/files-more').then((m) => m.filesMore),
    es: () => import('./es/files-more').then((m) => m.filesMore),
    fr: () => import('./fr/files-more').then((m) => m.filesMore),
    'zh-CN': () => import('./zh-CN/files-more').then((m) => m.filesMore),
  } satisfies Record<Language, () => Promise<Shape<typeof filesMore>>>,
  /** Data sources' texts (CWBA-1058): the Data sources page, the connection sheet and Administration's data settings. */
  datasources: {
    en: () => import('./en/datasources').then((m) => m.datasources),
    de: () => import('./de/datasources').then((m) => m.datasources),
    es: () => import('./es/datasources').then((m) => m.datasources),
    fr: () => import('./fr/datasources').then((m) => m.datasources),
    'zh-CN': () => import('./zh-CN/datasources').then((m) => m.datasources),
  } satisfies Record<Language, () => Promise<Shape<typeof datasources>>>,
  /** The run panel's texts: a transformation or job that runs on a worker. */
  runs: {
    en: () => import('./en/runs').then((m) => m.runs),
    de: () => import('./de/runs').then((m) => m.runs),
    es: () => import('./es/runs').then((m) => m.runs),
    fr: () => import('./fr/runs').then((m) => m.runs),
    'zh-CN': () => import('./zh-CN/runs').then((m) => m.runs),
  } satisfies Record<Language, () => Promise<Shape<typeof runs>>>,
  /** The Schedules area's texts, also the schedule sheets' and the jobs list's (useJobs loads them first). */
  schedules: {
    en: () => import('./en/schedules').then((m) => m.schedules),
    de: () => import('./de/schedules').then((m) => m.schedules),
    es: () => import('./es/schedules').then((m) => m.schedules),
    fr: () => import('./fr/schedules').then((m) => m.schedules),
    'zh-CN': () => import('./zh-CN/schedules').then((m) => m.schedules),
  } satisfies Record<Language, () => Promise<Shape<typeof schedules>>>,
  fileDialogs: {
    en: () => import('./en/file-dialogs').then((m) => m.fileDialogs),
    de: () => import('./de/file-dialogs').then((m) => m.fileDialogs),
    es: () => import('./es/file-dialogs').then((m) => m.fileDialogs),
    fr: () => import('./fr/file-dialogs').then((m) => m.fileDialogs),
    'zh-CN': () => import('./zh-CN/file-dialogs').then((m) => m.fileDialogs),
  } satisfies Record<Language, () => Promise<Shape<typeof fileDialogs>>>,
};
export type TextArea = keyof typeof AREAS;
const loaded = new Set<TextArea>();

let language: Language = 'en';
let intlLocale = 'en-US';
let messages: FirstTexts & Record<string, unknown> = en;
const compiled = new Map<string, IntlMessageFormat>();

/** A message as written, or (in a build, when it uses ICU syntax) as parsed at build time: quality/precompile-messages.ts. */
type Message = string | ConstructorParameters<typeof IntlMessageFormat>[0];
declare const __I18N_PRECOMPILED__: boolean | undefined;
/** In a build every string message is plain text (the rest is precompiled), and there is no parser. */
const PRECOMPILED = typeof __I18N_PRECOMPILED__ !== 'undefined' && __I18N_PRECOMPILED__;

function lookup(catalog: FirstTexts, key: string): Message | undefined {
  let node: unknown = catalog;
  for (const part of key.split('.')) node = (node as Record<string, unknown> | undefined)?.[part];
  return typeof node === 'string' || Array.isArray(node) ? (node as Message) : undefined;
}

/** The message for `key` in the current language, with `values` filled in. */
export function t(key: MessageKey, values?: Values): string {
  let format = compiled.get(key);
  if (!format) {
    const text = lookup(messages, key) ?? lookup(en, key) ?? key;
    if (PRECOMPILED && typeof text === 'string') return pseudoMode ? pseudo(text) : text;
    format = new IntlMessageFormat(text, intlLocale);
    compiled.set(key, format);
  }
  const out = String(format.format(values as Record<string, string | number | Date | boolean>));
  return pseudoMode ? pseudo(out) : out;
}

/** Loads areas' texts in the current language; until then t() answers their keys. */
export async function loadTexts(...areas: TextArea[]): Promise<void> {
  const texts = await Promise.all(areas.map((area) => AREAS[area][language]()));
  areas.forEach((area, i) => {
    messages = { ...messages, [area]: { ...(messages[area] as object | undefined), ...texts[i] } };
    loaded.add(area);
  });
  compiled.clear();
}

/** The current language code ("en", "de"). */
export const currentLanguage = (): Language => language;
/** The BCP 47 locale for Intl formatters ("en-US", "de-DE"). */
export const currentLocale = (): string => intlLocale;

/** "de_DE" / "de-DE" / "de" -> a supported language, or null. */
export function languageOf(locale: string | null | undefined): Language | null {
  const parts = (locale ?? '').trim().toLowerCase().split(/[-_]/);
  const code = parts[0] ?? '';
  // Simplified Chinese for zh, zh-CN, zh-SG, zh-Hans; Traditional Chinese has no texts yet (CWBA-54)
  if (code === 'zh') return parts.some((p) => p === 'tw' || p === 'hk' || p === 'mo' || p === 'hant') ? null : 'zh-CN';
  return LANGUAGES.some((l) => l.code === code) ? (code as Language) : null;
}

/** The pseudo-locale for layout checks (CWBA-54): English made longer and accented. Never in the language menu. */
export const PSEUDO = 'qps';
let pseudoMode = false;
/** Whether the pseudo-locale is on. */
export const isPseudo = (): boolean => pseudoMode;

const ACCENTS: Record<string, string> = {
  a: 'á', b: 'ƀ', c: 'ç', d: 'ď', e: 'é', f: 'ƒ', g: 'ĝ', h: 'ĥ', i: 'í', j: 'ĵ', k: 'ķ', l: 'ľ', m: 'ɱ', n: 'ñ',
  o: 'ó', p: 'þ', r: 'ŕ', s: 'š', t: 'ţ', u: 'ú', w: 'ŵ', y: 'ý', z: 'ž',
  A: 'Á', C: 'Ç', D: 'Ď', E: 'É', G: 'Ĝ', H: 'Ĥ', I: 'Í', L: 'Ľ', N: 'Ñ', O: 'Ó', R: 'Ŕ', S: 'Š', T: 'Ţ', U: 'Ú',
  Y: 'Ý', Z: 'Ž',
};

/**
 * A finished English text in the pseudo-locale: accented, about 40% longer ("~"), inside ⟦ ⟧, so clipped and
 * untranslatable texts stand out. Same rule as Studio's pseudo() in studio-common, applied after formatting.
 */
export function pseudo(text: string): string {
  return `⟦${[...text].map((c) => ACCENTS[c] ?? c).join('')}${'~'.repeat(Math.ceil(text.length * 0.4))}⟧`;
}

/** Switches the language in place, with the areas' texts loaded so far. The app calls this once, before rendering; tests call it freely. */
export async function applyLanguage(locale: string): Promise<Language> {
  pseudoMode = (locale ?? '').trim().toLowerCase().split(/[-_]/)[0] === PSEUDO;
  const next = languageOf(locale) ?? 'en';
  messages = next === 'en' ? en : await loaders[next]();
  language = next;
  // Keep the region when it belongs to the language ("en_GB" -> "en-GB"); otherwise a sensible default.
  const normalized = locale.trim().replace(/_/g, '-');
  intlLocale =
    !pseudoMode && normalized.includes('-') && (languageOf(normalized) === next || /^zh-/i.test(normalized))
      ? normalized
      : next === 'en'
        ? 'en-US'
        : next.includes('-')
          ? next
          : `${next}-${next.toUpperCase()}`;
  compiled.clear();
  await loadTexts(...loaded);
  if (typeof document !== 'undefined') document.documentElement.lang = intlLocale;
  return next;
}
