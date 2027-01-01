/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { applyLanguage, DEFAULT_PRODUCT, productName, setProductName, t } from '.';

/*
 * CWBA-1488 (BR-10, white label): messages name the product with the {product} placeholder, never "Helix"
 * itself, so a customer's brand name shows instead (CWBA-1477). t() fills {product} in.
 *
 * The guard reads every text file of every language folder, so a new language (ja, zh-TW, …) or a new text
 * file is checked without changing this test.
 */

/*
 * A message names the product when it has the word "Helix". Lower-case and upper-case forms are technical names that
 * are not branded, as the /pentaho path is not (helix-license.sh, HELIX1- keys, /srv/helix/data).
 */

/** Messages that keep the word on purpose, as "<export>.<key>": the About box's fixed "Built on Helix" line (design §9). */
const HELIX_ALLOWED = new Set<string>(['shell.about.builtOn']);

/** Every language's text files; index.ts only puts a language's first download together from them. */
const FILES = import.meta.glob<Record<string, unknown>>(['./*/*.ts', '!./*/index.ts', '!./*/*.test.ts', '!./*/*.test.tsx'], { eager: true });

/** Every message under `node` as [key, text]. */
function messagesOf(node: unknown, prefix = ''): [string, string][] {
  if (typeof node === 'string') return [[prefix.replace(/\.$/, ''), node]];
  if (!node || typeof node !== 'object') return [];
  return Object.entries(node).flatMap(([key, value]) => messagesOf(value, `${prefix}${key}.`));
}

/** The messages in `files` that name the product outright: "file: key: text". */
function namingHelix(files: Record<string, Record<string, unknown>>, allowed: Set<string> = HELIX_ALLOWED): string[] {
  const found: string[] = [];
  for (const [file, exports] of Object.entries(files)) {
    for (const [name, value] of Object.entries(exports)) {
      for (const [key, text] of messagesOf(value)) {
        if (/\bHelix\b/.test(text) && !allowed.has(`${name}.${key}`)) found.push(`${file}: ${name}.${key}: ${text}`);
      }
    }
  }
  return found;
}

describe('the product name in messages (CWBA-1488)', () => {
  afterEach(async () => {
    setProductName(undefined);
    await applyLanguage('en');
  });

  it('reads every language folder', () => {
    const languages = new Set(Object.keys(FILES).map((file) => file.split('/')[1]));
    for (const code of ['en', 'de', 'es', 'fr', 'zh-CN']) expect(languages).toContain(code);
    expect(Object.keys(FILES).filter((file) => file.startsWith('./en/')).length).toBeGreaterThan(10);
  });

  it('finds no message that says "Helix" instead of {product}, in any language', () => {
    expect(namingHelix(FILES)).toEqual([]);
  });

  it('fails on a new message that names Helix, and lets the allowed ones and technical names through', () => {
    const files = {
      './ja/shell.ts': { shell: { about: { title: 'Helixについて', builtOn: 'Built on Helix' }, ok: '{product} について' } },
      './de/admin.ts': { admin: { plugins: { hint: 'Starten Sie den Helix-Server neu.' } } },
      // file names, key prefixes and paths are not the product's name and stay as they are
      './en/admin.ts': { admin: { license: { cli: 'helix-license.sh does the same.', key: 'It starts with HELIX1-.' } } },
    };
    expect(namingHelix(files)).toEqual([
      './ja/shell.ts: shell.about.title: Helixについて',
      './de/admin.ts: admin.plugins.hint: Starten Sie den Helix-Server neu.',
    ]);
  });

  it('fills {product} with Helix until the brand names another product', async () => {
    await applyLanguage('en');
    expect(productName()).toBe(DEFAULT_PRODUCT);
    expect(t('shell.about.title')).toBe('About Helix');
    setProductName('Acme Analytics');
    expect(t('shell.about.title')).toBe('About Acme Analytics');
    expect(t('common.errors.unreachable')).toBe("Couldn't reach the Acme Analytics server");
    // a value the caller passes wins
    expect(t('shell.about.title', { product: 'Other' })).toBe('About Other');
    setProductName('   ');
    expect(t('shell.about.title')).toBe('About Helix');
  });

  it('fills {product} in every language', async () => {
    setProductName('Acme');
    for (const lang of ['de', 'es', 'fr', 'zh-CN']) {
      await applyLanguage(lang);
      const title = t('shell.about.title');
      expect(title, lang).toContain('Acme');
      expect(title, lang).not.toMatch(/helix|\{product\}/i);
    }
  });
});
