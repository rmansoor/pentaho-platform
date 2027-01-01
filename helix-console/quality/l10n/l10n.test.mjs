/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { check, exportRows, importRows, loadConfig, VERSION } from './l10n.mjs';

const ROOT = resolve(__dirname, '../..');

/** CWBA-1458: the console's catalogs through the shared translation script (a copy of studio-common's). */
describe('translation check (CWBA-1458)', () => {
  it('reads every console text and finds no errors in any listed language', () => {
    const config = loadConfig(join(ROOT, 'l10n.config.json'));
    const { errors, summary } = check(config);
    expect(errors).toEqual([]);
    expect(Object.keys(config.languages)).toEqual(['de', 'es', 'fr', 'zh-CN']);
    for (const s of summary) expect(s.total).toBeGreaterThan(3000);
    expect(VERSION).toMatch(/^\d+\.\d+\.\d+$/);
  });

  it('fails a complete language on one missing text, and a round trip changes nothing', () => {
    const dir = mkdtempSync(join(tmpdir(), 'console-l10n-'));
    try {
      cpSync(join(ROOT, 'src/i18n'), join(dir, 'src/i18n'), { recursive: true, filter: (p) => !p.endsWith('.test.ts') });
      writeFileSync(join(dir, 'l10n.config.json'), readFileSync(join(ROOT, 'l10n.config.json')));
      const config = loadConfig(join(dir, 'l10n.config.json'));
      const fr = join(dir, 'src/i18n/fr/common.ts');
      const before = readFileSync(fr, 'utf8');
      const rows = exportRows(config, 'fr', 'all').filter((r) => r.file === 'common.ts');
      expect(importRows(config, 'fr', rows.map((r) => ({ ...r, reviewed: 'yes' }))).rejected).toEqual([]);
      // every text reviewed: the file loses only its draft mark and header
      expect(readFileSync(fr, 'utf8')).toBe(before.replace(/^\/\/ Machine translation[^\n]*\n/m, '').replace(/\n?export const reviewed = false;\n/, ''));
      writeFileSync(fr, before.replace(/^  cancel: .*\n/m, ''));
      const { errors } = check(config);
      expect(errors.map((e) => `${e.lang} ${e.msg}`)).toEqual(['fr missing: cancel']);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
