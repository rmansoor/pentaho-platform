/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * The console's languages (CWBA-1456), as data; the functions that use them are in ./languages. Adding one is this entry plus its folder ./<code>/ with the same files as ./en/.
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

export const LANGUAGES = [
  { code: 'en', name: 'English', locale: 'en-US', preview: false },
  { code: 'de', name: 'Deutsch', locale: 'de-DE', preview: false },
  { code: 'es', name: 'Español', locale: 'es-ES', preview: false },
  { code: 'fr', name: 'Français', locale: 'fr-FR', preview: false },
  { code: 'zh-CN', name: '简体中文', locale: 'zh-CN', preview: false },
] as const satisfies readonly LanguageInfo[];

export type Language = (typeof LANGUAGES)[number]['code'];
