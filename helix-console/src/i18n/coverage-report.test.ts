/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { coverage, LANGUAGES } from '.';

/*
 * npm run i18n:coverage (CWBA-1456): per language, how many texts and English words are still to translate.
 * It reads every text file, so it only runs when asked; the catalog tests check complete languages on every run.
 */
const FILES = import.meta.glob<Record<string, unknown>>(['./*/*.ts', '!./*/index.ts', '!./*/*.test.ts'], { eager: true });

/** A language's texts: every file's exports except the review marker, merged by export name. */
function textsOf(code: string): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [file, exports] of Object.entries(FILES)) {
    if (file.split('/')[1] !== code) continue;
    for (const [name, value] of Object.entries(exports)) if (name !== 'reviewed') out[`${file.split('/')[2]}:${name}`] = value;
  }
  return out;
}

describe.runIf(process.env.I18N_COVERAGE)('translation coverage', () => {
  it('prints what each language still misses', () => {
    const english = textsOf('en');
    const rows = LANGUAGES.filter((l) => l.code !== 'en').map((l) => {
      const c = coverage(english, textsOf(l.code));
      return { language: l.code, preview: l.preview, texts: c.total, missing: c.missing, wordsToTranslate: c.missingWords };
    });
    const all = coverage(english, {});
    const lines = [
      'language   preview  texts  missing  words to translate',
      `en source  -        ${String(all.total).padStart(5)}  ${'0'.padStart(7)}  ${String(all.missingWords).padStart(18)} (all English words)`,
      ...rows.map((r) => `${r.language.padEnd(10)} ${String(r.preview).padEnd(7)}  ${String(r.texts).padStart(5)}  ${String(r.missing).padStart(7)}  ${String(r.wordsToTranslate).padStart(18)}`),
    ];
    process.stdout.write(`\n${lines.join('\n')}\n\n`);
    expect(rows.length).toBe(LANGUAGES.length - 1);
  });
});
