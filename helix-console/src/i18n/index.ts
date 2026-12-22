import { IntlMessageFormat } from 'intl-messageformat';
import { en } from './en';
import type { admin } from './en/admin';
import type { datasets } from './en/datasets';
import type { applyChildren } from './en/apply-children';
import type { fileDialogs } from './en/file-dialogs';
import type { schedules } from './en/schedules';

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
 * Datasets and Administration have the most texts, so theirs load with those areas (AREAS, loadTexts)
 * and only those areas can use them.
 */

type Shape<T> = { [K in keyof T]: T[K] extends string ? string : Shape<T[K]> };
/** The texts in the first download. */
export type FirstTexts = Shape<typeof en>;
type English = Omit<typeof en, 'admin'> & { admin: (typeof en)['admin'] & typeof admin; datasets: typeof datasets; applyChildren: typeof applyChildren; fileDialogs: typeof fileDialogs; schedules: typeof schedules };
export type Catalog = Shape<English>;

type Paths<T, P extends string = ''> = {
  [K in keyof T & string]: T[K] extends string ? `${P}${K}` : Paths<T[K], `${P}${K}.`>;
}[keyof T & string];
export type MessageKey = Paths<English>;

export type Values = Record<string, string | number | Date | boolean | null | undefined>;

export const LANGUAGES = [
  { code: 'en', name: 'English' },
  { code: 'de', name: 'Deutsch' },
] as const;
export type Language = (typeof LANGUAGES)[number]['code'];

const loaders: Record<Exclude<Language, 'en'>, () => Promise<FirstTexts>> = {
  de: () => import('./de').then((m) => m.de),
};

/** The texts that load with their area, in every language. */
const AREAS = {
  admin: {
    en: () => import('./en/admin').then((m) => m.admin),
    de: () => import('./de/admin').then((m) => m.admin),
  } satisfies Record<Language, () => Promise<Shape<typeof admin>>>,
  datasets: {
    en: () => import('./en/datasets').then((m) => m.datasets),
    de: () => import('./de/datasets').then((m) => m.datasets),
  } satisfies Record<Language, () => Promise<Shape<typeof datasets>>>,
  applyChildren: {
    en: () => import('./en/apply-children').then((m) => m.applyChildren),
    de: () => import('./de/apply-children').then((m) => m.applyChildren),
  } satisfies Record<Language, () => Promise<Shape<typeof applyChildren>>>,
  /** The Schedules area's texts, also the schedule sheets' and the jobs list's (useJobs loads them first). */
  schedules: {
    en: () => import('./en/schedules').then((m) => m.schedules),
    de: () => import('./de/schedules').then((m) => m.schedules),
  } satisfies Record<Language, () => Promise<Shape<typeof schedules>>>,
  fileDialogs: {
    en: () => import('./en/file-dialogs').then((m) => m.fileDialogs),
    de: () => import('./de/file-dialogs').then((m) => m.fileDialogs),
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
    if (PRECOMPILED && typeof text === 'string') return text;
    format = new IntlMessageFormat(text, intlLocale);
    compiled.set(key, format);
  }
  return String(format.format(values as Record<string, string | number | Date | boolean>));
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
  const code = (locale ?? '').trim().toLowerCase().split(/[-_]/)[0] ?? '';
  return LANGUAGES.some((l) => l.code === code) ? (code as Language) : null;
}

/** Switches the language in place, with the areas' texts loaded so far. The app calls this once, before rendering; tests call it freely. */
export async function applyLanguage(locale: string): Promise<Language> {
  const next = languageOf(locale) ?? 'en';
  messages = next === 'en' ? en : await loaders[next]();
  language = next;
  // Keep the region when it belongs to the language ("en_GB" -> "en-GB"); otherwise a sensible default.
  const normalized = locale.trim().replace(/_/g, '-');
  intlLocale = languageOf(normalized) === next && normalized.includes('-') ? normalized : next === 'en' ? 'en-US' : `${next}-${next.toUpperCase()}`;
  compiled.clear();
  await loadTexts(...loaded);
  if (typeof document !== 'undefined') document.documentElement.lang = intlLocale;
  return next;
}
