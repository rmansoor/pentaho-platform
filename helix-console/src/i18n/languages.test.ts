/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { coverage, LANGUAGES, languageOf, withEnglish } from '.';
import { startLocale } from './languages';
import list from './languages.json' with { type: 'json' };
import { en as firstEn } from './en';

/** Every file of the first download and of the areas, by language ("./de/admin.ts"). */
const FILES = Object.keys(import.meta.glob(['./*/*.ts', '!./*/*.test.ts']));
const AREA_FILES = ['admin', 'apply-children', 'datasets', 'datasources', 'file-dialogs', 'files-more', 'runs', 'schedules'];

describe('language list (CWBA-1456)', () => {
  it('starts with English and has one entry per code, each with a name and a number/date locale', () => {
    expect(LANGUAGES[0]?.code).toBe('en');
    expect(new Set(LANGUAGES.map((l) => l.code)).size).toBe(LANGUAGES.length);
    for (const l of LANGUAGES) {
      expect(l.name, l.code).not.toBe('');
      expect(Intl.getCanonicalLocales(l.locale), l.code).toEqual([l.locale]);
    }
  });

  it('is what the language folders are: a complete language has every text file, and no folder is left out', () => {
    const folders = new Set(FILES.map((f) => f.split('/')[1]));
    expect([...folders].sort()).toEqual(LANGUAGES.map((l) => l.code).sort());
    for (const l of LANGUAGES.filter((x) => !x.preview)) {
      for (const area of ['index', ...AREA_FILES]) expect(FILES, `${l.code}/${area}.ts`).toContain(`./${l.code}/${area}.ts`);
    }
  });

  it('matches regional and script variants to a listed language', () => {
    expect(languageOf('de_CH')).toBe('de');
    expect(languageOf('fr-CA')).toBe('fr');
    expect(languageOf('ES')).toBe('es');
    expect(languageOf('zh-Hans-SG')).toBe('zh-CN');
    expect(languageOf('')).toBeNull();
    expect(languageOf(undefined)).toBeNull();
    expect(languageOf('xx_YY')).toBeNull();
  });
});

describe('withEnglish (preview languages, CWBA-1456)', () => {
  it('keeps the translated texts and fills every missing one with English, at any depth', () => {
    const english = { a: 'A', nested: { b: 'B', c: 'C' }, d: 'D' };
    expect(withEnglish(english, { nested: { b: 'Bé' } })).toEqual({ a: 'A', nested: { b: 'Bé', c: 'C' }, d: 'D' });
    expect(withEnglish(english, {})).toEqual(english);
  });

  it('ignores texts English does not have, so a stale key never shows', () => {
    expect(withEnglish({ a: 'A' }, { a: 'Á', gone: 'x' } as object)).toEqual({ a: 'Á' });
  });
});

describe('coverage (CWBA-1456)', () => {
  it('counts the texts and English words a language still misses', () => {
    const english = { a: 'Open the file', nested: { b: 'Close', c: '{count, plural, one {# row} other {# rows}}' } };
    expect(coverage(english, { a: 'Datei öffnen' })).toEqual({ total: 3, missing: 2, missingWords: 3, missingKeys: ['nested.b', 'nested.c'] });
    expect(coverage(english, english).missing).toBe(0);
  });

  it('finds nothing missing in the first download of a complete language', async () => {
    const { de } = await import('./de');
    expect(coverage(firstEn, de).missing).toBe(0);
  });
});

describe('startLocale: the language before the user picks one (CWBA-1457)', () => {
  it('is the list in ./languages.json, the file the server reads too', () => {
    expect(LANGUAGES).toEqual(list);
  });

  it('takes the server locale (the saved language) when it is listed, whatever the browser says', () => {
    expect(startLocale('de_DE', ['fr-FR', 'en'])).toBe('de_DE');
    expect(startLocale('zh_CN', ['ja'])).toBe('zh_CN');
  });

  it('takes the browser\'s first listed language when the server locale is not a listed one', () => {
    expect(startLocale('ja', ['ja-JP', 'fr-CA', 'de'])).toBe('fr-CA');
    expect(startLocale(null, ['it', 'es-MX'])).toBe('es-MX');
  });

  it('keeps an unlisted locale for its number formats when nothing is listed, else English', () => {
    expect(startLocale('ja_JP', ['ja-JP'])).toBe('ja_JP');
    expect(startLocale(null, ['ja-JP'])).toBe('ja-JP');
    expect(startLocale(null, [])).toBe('en');
    expect(startLocale('', undefined)).toBe('en');
  });
});
