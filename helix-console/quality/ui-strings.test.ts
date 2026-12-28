/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
// @ts-expect-error -- a plain .mjs script, run by node in CI
import { scan, uiStrings } from './ui-strings.mjs';
import baseline from './ui-strings-baseline.json';

const texts = (source: string) => (uiStrings(source) as { text: string }[]).map((h) => h.text);

describe('hard-coded UI strings (CWBA-8)', () => {
  it('finds JSX text, string children and read attributes', () => {
    const source = `
      export const A = () => (
        <section title="Recent files" aria-label={'Your work'}>
          <h2>Saved   searches</h2>
          <p>{'Nothing yet'}</p>
          <p>{\`One more\`}</p>
          <input placeholder="Name" />
        </section>
      );`;
    expect(texts(source)).toEqual(['Recent files', 'Your work', 'Saved searches', 'Nothing yet', 'One more', 'Name']);
  });

  it('leaves translated texts, code, names and punctuation alone', () => {
    const source = `
      export const B = ({ n }: { n: number }) => (
        <div className="flex gap-2" data-testid="files" title={t('files.title')}>
          {t('files.empty')} · {n} {\`\${n} items\`} — Helix SQL
          <span id="x-y">{n > 1 ? 's' : ''}</span>
        </div>
      );`;
    expect(texts(source)).toEqual([]);
  });

  it('reports the line of each hit', () => {
    expect(uiStrings('const a = 1;\nconst C = () => <b>Hello</b>;')).toEqual([{ text: 'Hello', line: 2 }]);
  });

  it('the console has no hard-coded string beyond the baseline', () => {
    const known = baseline.strings as Record<string, Record<string, number>>;
    const { counts } = scan() as { counts: Record<string, Record<string, number>> };
    const fresh = Object.entries(counts).flatMap(([file, found]) =>
      Object.entries(found).filter(([text, n]) => n > (known[file]?.[text] ?? 0)).map(([text]) => `${file}: ${text}`),
    );
    expect(fresh).toEqual([]);
  });
});
