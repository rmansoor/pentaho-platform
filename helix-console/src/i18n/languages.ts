/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { LANGUAGES, type Language, type LanguageInfo } from './language-list';

export { LANGUAGES, type Language, type LanguageInfo };

/** Locale parts that mean Traditional Chinese: Taiwan, Hong Kong, Macau, or the Hant script. */
const TRADITIONAL = new Set(['tw', 'hk', 'mo', 'hant']);

const listed = (code: string): Language | null =>
  (LANGUAGES as readonly LanguageInfo[]).find((l) => l.code.toLowerCase() === code)?.code as Language | null ?? null;

/**
 * "de_DE" / "de-DE" / "de" -> a listed language, or null. An exact match with the region comes first ("pt-BR"),
 * then the language alone ("de"). Chinese goes by script: Traditional (zh-TW, zh-HK, zh-Hant) to zh-TW, the rest to
 * zh-CN; a Traditional Chinese locale is never shown Simplified Chinese.
 */
export function languageOf(locale: string | null | undefined): Language | null {
  const parts = (locale ?? '').trim().toLowerCase().split(/[-_]/);
  const code = parts[0] ?? '';
  if (!code) return null;
  if (code === 'zh') return listed(parts.some((p) => TRADITIONAL.has(p)) ? 'zh-tw' : 'zh-cn');
  return (parts[1] ? listed(`${code}-${parts[1]}`) : null) ?? listed(code);
}

/** The language's entry. */
export const languageInfo = (code: Language): LanguageInfo => (LANGUAGES as readonly LanguageInfo[]).find((l) => l.code === code)!;

/**
 * The locale the console starts in (CWBA-1457), from what the server answers (GET /api/system/locale: the user's
 * saved language, else the one picked on this browser's sign-in page, else the browser's) and the browser's own list:
 *
 * 1. the server's locale, when it is a listed language;
 * 2. else the browser's first listed language (navigator.languages: "ja, fr" gives French while Japanese is unlisted);
 * 3. else the server's locale anyway (English texts, its number and date formats), else the browser's, else "en".
 */
export function startLocale(server: string | null | undefined, browser: readonly string[] = []): string {
  if (server && languageOf(server)) return server;
  const listedBrowser = browser.find((b) => languageOf(b));
  if (listedBrowser) return listedBrowser;
  return server || browser[0] || 'en';
}
