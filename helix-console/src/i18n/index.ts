/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { IntlMessageFormat } from 'intl-messageformat';
import { en } from './en';
import { languageInfo, languageOf, type Language } from './languages';
import type { admin } from './en/admin';
import type { datasets } from './en/datasets';
import type { applyChildren } from './en/apply-children';
import type { runs } from './en/runs';
import type { fileDialogs } from './en/file-dialogs';
import type { schedules } from './en/schedules';
import type { datasources } from './en/datasources';
import type { filesMore } from './en/files-more';
import type { branding } from './en/branding';

/*
 * Translations.
 *
 * English (./en) is the source catalog; other languages mirror its shape exactly (the Catalog type
 * makes a missing or extra key a type error). Messages use ICU MessageFormat, so plurals and
 * selections follow each language's rules: "{count, plural, one {# run} other {# runs}}".
 * In ICU an apostrophe only escapes before { } # |, so "can't" needs no escaping.
 * Messages name the product with {product}, never "Helix" (CWBA-1488): t() fills in the brand's name, and
 * product-name.test.ts fails on a message in any language that says Helix.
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
type English = Omit<typeof en, 'admin' | 'files'> & { admin: (typeof en)['admin'] & typeof admin; files: (typeof en)['files'] & typeof filesMore; datasets: typeof datasets; applyChildren: typeof applyChildren; runs: typeof runs; fileDialogs: typeof fileDialogs; schedules: typeof schedules; datasources: typeof datasources; branding: typeof branding };
export type Catalog = Shape<English>;

type Paths<T, P extends string = ''> = {
  [K in keyof T & string]: T[K] extends string ? `${P}${K}` : Paths<T[K], `${P}${K}.`>;
}[keyof T & string];
export type MessageKey = Paths<English>;

export type Values = Record<string, string | number | Date | boolean | null | undefined>;

export { LANGUAGES, languageOf, type Language, type LanguageInfo } from './languages';

/** Texts that may still be missing in a preview language (CWBA-1456): any part of the shape. */
export type PartialTexts<T> = { [K in keyof T]?: T[K] extends string ? string : PartialTexts<T[K]> };

/*
 * Text files load by name (CWBA-1456), so a language is its folder plus its entry in ./languages: ./<code>/index.ts
 * exports the first download as the camel-cased code ("zhCN"), and each area file exports its area's texts.
 */
const FIRST = import.meta.glob<Record<string, unknown>>(['./*/index.ts', '!./en/index.ts']);
const AREA_FILES = import.meta.glob<Record<string, unknown>>([
  './*/admin.ts',
  './*/datasets.ts',
  './*/apply-children.ts',
  './*/files-more.ts',
  './*/datasources.ts',
  './*/runs.ts',
  './*/schedules.ts',
  './*/file-dialogs.ts',
  './*/branding.ts',
]);

/** The texts that load with their area: the file in each language folder and the name it exports. */
const AREAS = {
  admin: { file: 'admin', name: 'admin' },
  datasets: { file: 'datasets', name: 'datasets' },
  applyChildren: { file: 'apply-children', name: 'applyChildren' },
  /** The rest of the files texts (CWBA-1058): the report viewer, the upload dialog and Trash; they join `files`. */
  files: { file: 'files-more', name: 'filesMore' },
  /** Data sources' texts (CWBA-1058): the Data sources page, the connection sheet and Administration's data settings. */
  datasources: { file: 'datasources', name: 'datasources' },
  /** The run panel's texts: a transformation or job that runs on a worker. */
  runs: { file: 'runs', name: 'runs' },
  /** The Schedules area's texts, also the schedule sheets' and the jobs list's (useJobs loads them first). */
  schedules: { file: 'schedules', name: 'schedules' },
  fileDialogs: { file: 'file-dialogs', name: 'fileDialogs' },
  /** Administration › Branding (CWBA-1489). */
  branding: { file: 'branding', name: 'branding' },
} as const;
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

/** The product's name when no brand names another (CWBA-1477). */
export const DEFAULT_PRODUCT = 'Helix';
let product = DEFAULT_PRODUCT;
/** The name messages use for {product} (CWBA-1488): the brand's, or Helix. */
export const productName = (): string => product;
/** Sets the name for {product} from the brand (CWBA-1487); empty or missing means Helix again. */
export function setProductName(name: string | null | undefined): void {
  product = name?.trim() || DEFAULT_PRODUCT;
}

/** The message for `key` in the current language, with `values` filled in; {product} is the product's name (CWBA-1488). */
export function t(key: MessageKey, values?: Values): string {
  let format = compiled.get(key);
  if (!format) {
    const own = lookup(messages, key);
    const text = own ?? lookup(en, key) ?? key;
    if (PRECOMPILED && typeof text === 'string') return pseudoMode ? pseudo(text) : text;
    // An English text standing in for a missing translation keeps English plural rules ("1 minute", not "1 minutes").
    format = new IntlMessageFormat(text, own === undefined || inEnglish.has(key) ? 'en' : intlLocale);
    compiled.set(key, format);
  }
  const out = String(format.format({ product, ...values } as Record<string, string | number | Date | boolean>));
  return pseudoMode ? pseudo(out) : out;
}

/** Loads areas' texts in the current language; until then t() answers their keys. */
export async function loadTexts(...areas: TextArea[]): Promise<void> {
  const texts = await Promise.all(areas.map((area) => areaTexts(area, language)));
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

/** A text as written, or precompiled (an array, see Message): one message, not a group of them. */
const isText = (v: unknown): boolean => typeof v === 'string' || Array.isArray(v);

/**
 * A preview language's texts over English (CWBA-1456): each text it has, English for each it lacks, at any depth.
 * Keys English no longer has are dropped, so a stale translation never shows.
 */
export function withEnglish<T extends object>(english: T, translated: object, fallbacks?: Set<string>, prefix = ''): T {
  const out: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(english)) {
    const other = (translated as Record<string, unknown>)[key];
    if (isText(value)) {
      out[key] = isText(other) ? other : value;
      if (!isText(other)) fallbacks?.add(`${prefix}${key}`);
    } else {
      const nested = other && typeof other === 'object' && !Array.isArray(other) ? other : {};
      out[key] = withEnglish(value as object, nested, fallbacks, `${prefix}${key}.`);
    }
  }
  return out as T;
}

/** The keys whose text is English in a preview language (withEnglish filled them in). */
const inEnglish = new Set<string>();

/** English words in a message, without ICU syntax: "{count, plural, one {# row} other {# rows}}" has 2 (row, rows). */
function wordsIn(text: string): number {
  const plain = text
    .replace(/\{\s*\w+\s*\}/g, ' ') // {name}
    .replace(/\{\s*\w+\s*,\s*(plural|select|selectordinal)\s*,/g, ',') // {count, plural,
    .replace(/([,}])\s*(=\d+|\w+)\s*\{/g, '$1 '); // one {  other {  =0 {
  return plain.match(/\p{L}[\p{L}'’-]*/gu)?.length ?? 0;
}

/** How much of `english` a language still misses: texts, English words to translate, and their keys. */
export function coverage(english: object, translated: object): { total: number; missing: number; missingWords: number; missingKeys: string[] } {
  const missingKeys: string[] = [];
  let total = 0;
  let missingWords = 0;
  const walk = (en: object, other: unknown, prefix: string) => {
    for (const [key, value] of Object.entries(en)) {
      const theirs = other && typeof other === 'object' ? (other as Record<string, unknown>)[key] : undefined;
      if (isText(value)) {
        total++;
        if (!isText(theirs)) {
          missingKeys.push(`${prefix}${key}`);
          if (typeof value === 'string') missingWords += wordsIn(value);
        }
      } else walk(value as object, theirs, `${prefix}${key}.`);
    }
  };
  walk(english, translated, '');
  return { total, missing: missingKeys.length, missingWords, missingKeys };
}

/** The first download in `lang`, English where a preview language has no text yet. */
async function firstTexts(lang: Language): Promise<FirstTexts> {
  if (lang === 'en') return en;
  const load = FIRST[`./${lang}/index.ts`];
  const name = lang.replace(/-(\w)/g, (_, c: string) => c.toUpperCase());
  const texts = load ? ((await load())[name] as object | undefined) : undefined;
  return withEnglish(en, texts ?? {}, inEnglish);
}

/** An area's texts in `lang`; a preview language gets English under them. */
async function areaTexts(area: TextArea, lang: Language): Promise<object> {
  const { file, name } = AREAS[area];
  const load = AREA_FILES[`./${lang}/${file}.ts`];
  const texts = load ? ((await load())[name] as object | undefined) : undefined;
  if (lang === 'en' || (texts && !languageInfo(lang).preview)) return texts ?? {};
  const english = (await AREA_FILES[`./en/${file}.ts`]!())[name] as object;
  return withEnglish(english, texts ?? {}, inEnglish, `${area}.`);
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
  inEnglish.clear();
  messages = await firstTexts(next);
  language = next;
  // Keep the region when it belongs to the language ("en_GB" -> "en-GB"); otherwise a sensible default.
  const normalized = locale.trim().replace(/_/g, '-');
  intlLocale =
    !pseudoMode && normalized.includes('-') && (languageOf(normalized) === next || /^zh-/i.test(normalized))
      ? normalized
      : languageInfo(next).locale;
  compiled.clear();
  await loadTexts(...loaded);
  if (typeof document !== 'undefined') document.documentElement.lang = intlLocale;
  return next;
}
