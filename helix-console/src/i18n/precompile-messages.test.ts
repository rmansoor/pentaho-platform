/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { IntlMessageFormat } from 'intl-messageformat';
import { parse, TYPE, type MessageFormatElement } from '@formatjs/icu-messageformat-parser';
import { parseAst, transformWithOxc } from 'vite';
import { plain, precompileMessages } from '../../quality/precompile-messages';

/*
 * CWBA-597: a production build replaces every message with its parsed form. For every catalog file,
 * run the build's transform and check that each precompiled message formats exactly as its text does.
 */
const root = join(import.meta.dirname);
const files = ['en', 'de', 'es', 'fr', 'zh-CN'].flatMap((lang) =>
  readdirSync(join(root, lang))
    .filter((f) => f.endsWith('.ts') && f !== 'index.ts')
    .map((f) => join(root, lang, f)),
);

/** A machine translation's `export const reviewed = false;` (CWBA-54) is not a message. */
const withoutReviewMark = (js: string): string => js.replace(/^export const reviewed = (?:true|false);\s*$/m, '');

async function built(file: string): Promise<unknown> {
  const js = (await transformWithOxc(readFileSync(file, 'utf8'), file, { lang: 'ts' })).code;
  const plugin = precompileMessages();
  const transform = plugin.transform as (this: unknown, code: string, id: string) => { code: string };
  const out = transform.call({ parse: parseAst, error: (m: string) => { throw new Error(m); } }, js, file);
  const body = withoutReviewMark(out.code).replace(/^export const \w+ = /m, 'return ');
  return new Function(body)();
}

async function source(file: string): Promise<unknown> {
  const js = (await transformWithOxc(readFileSync(file, 'utf8'), file, { lang: 'ts' })).code;
  return new Function(withoutReviewMark(js).replace(/^export const \w+ = /m, 'return '))();
}

/** Values for every argument in a message: numbers where it counts or formats numbers, words elsewhere. */
function values(ast: MessageFormatElement[], into: Record<string, string | number> = {}): Record<string, string | number> {
  for (const el of ast) {
    if (el.type === TYPE.plural || el.type === TYPE.number) into[el.value] = 3;
    else if (el.type === TYPE.select) into[el.value] = 'other';
    else if (el.type === TYPE.argument || el.type === TYPE.date || el.type === TYPE.time) into[el.value] ??= 'x';
    if (el.type === TYPE.plural || el.type === TYPE.select) Object.values(el.options).forEach((o) => values(o.value, into));
  }
  return into;
}

function pairs(text: unknown, compiled: unknown, path: string, out: [string, string, string | MessageFormatElement[]][]): void {
  if (typeof text === 'string') {
    out.push([path, text, compiled as string | MessageFormatElement[]]);
    return;
  }
  for (const [k, v] of Object.entries(text as Record<string, unknown>)) {
    pairs(v, (compiled as Record<string, unknown>)[k], `${path}.${k}`, out);
  }
}

describe('precompiled messages', () => {
  it.each(files)('%s formats the same as its text', async (file) => {
    const list: [string, string, string | MessageFormatElement[]][] = [];
    pairs(await source(file), await built(file), file.slice(root.length + 1), list);
    expect(list.length).toBeGreaterThan(0);
    const locale = file.includes('/de/') ? 'de-DE' : 'en-US';
    for (const [path, text, built] of list) {
      const vals = values(parse(text));
      const expected = new IntlMessageFormat(text, locale).format(vals);
      if (typeof built === 'string') {
        // kept as written only when it is plain text: t() then shows it as it is
        expect(built, path).toBe(text);
        expect(plain(parse(text), text), path).toBe(true);
        expect(built, path).toBe(expected);
      } else {
        expect(new IntlMessageFormat(built, locale).format(vals), path).toBe(expected);
      }
    }
  });
});
