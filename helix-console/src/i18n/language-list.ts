/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import list from './languages.json' with { type: 'json' };

/**
 * The console's languages (CWBA-1456), as data; the functions that use them are in ./languages. Adding one is its entry in ./languages.json plus its folder ./<code>/ with the same files as ./en/.
 *
 * - code: the folder name and the language the user picks ("de", "zh-CN"); Pentaho saves it with "_" ("zh_CN").
 * - name: the language's own name, for the language dialog.
 * - locale: the number and date locale when the user's locale names no region of this language.
 * - preview: texts may still be missing; each missing text shows in English. A complete language (preview false)
 *   must have every text: the catalog tests fail on a missing key.
 */
export interface LanguageInfo {
  readonly code: string;
  readonly name: string;
  readonly locale: string;
  readonly preview: boolean;
}

/*
 * The list itself is ./languages.json (CWBA-1457): the server reads the same file (the extensions jar copies it to
 * com/crosswalkdata/platform/i18n/languages.json) for the sign-in page, GET /api/system/languages and the language
 * GET /api/system/locale answers, so the console, Studio pages and the sign-in page agree.
 */
export const LANGUAGES: readonly LanguageInfo[] = list;

/** A listed language's code. The list is data (./languages.json), so this is any string; languageOf() gives listed ones. */
export type Language = string;
