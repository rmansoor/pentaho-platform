/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { parse, TYPE, type MessageFormatElement } from '@formatjs/icu-messageformat-parser';
import type { Plugin } from 'vite';

/*
 * CWBA-597: the translations' ICU messages are parsed at build time, so the ICU parser (about 27 KB
 * before gzip) stays out of the browser. In a build, every message in src/i18n/<language>/*.ts that
 * uses ICU syntax becomes its parsed form (the AST IntlMessageFormat accepts in place of a string);
 * plain text stays a string, which t() returns as it is (the build defines __I18N_PRECOMPILED__).
 * @formatjs/icu-messageformat-parser resolves to its no-parser entry (vite.config.ts). The dev server
 * and the tests keep the strings and the parser, so they behave as before.
 *
 * A message that doesn't parse fails the build, naming the file and the text.
 */
const CATALOG = /\/src\/i18n\/[a-z]{2}(?:-[A-Z]{2})?\/[^/]+\.ts$/;

type Node = { type: string; start: number; end: number; [key: string]: unknown };

export function precompileMessages(): Plugin {
  return {
    name: 'helix:precompile-messages',
    apply: 'build',
    enforce: 'post',
    config: () => ({ define: { __I18N_PRECOMPILED__: 'true' } }),
    transform(code, id) {
      if (!CATALOG.test(id.split('?')[0] ?? '')) return null;
      const edits: { start: number; end: number; text: string }[] = [];
      const visit = (node: unknown): void => {
        if (!node || typeof node !== 'object') return;
        if (Array.isArray(node)) {
          node.forEach((child) => visit(child));
          return;
        }
        const n = node as Node;
        if (n.type === 'Property' && !n.computed) {
          const value = n.value as Node;
          if (value.type === 'Literal' && typeof value.value === 'string') {
            const ast = compile(value.value, id);
            if (!plain(ast, value.value)) edits.push({ start: value.start, end: value.end, text: JSON.stringify(ast) });
            return;
          }
          if (value.type === 'TemplateLiteral') {
            this.error(`${id}: a message is a template literal; use a plain string so it can be precompiled`);
          }
          visit(value);
          return;
        }
        for (const [key, child] of Object.entries(n)) {
          if (key !== 'type' && key !== 'start' && key !== 'end') visit(child);
        }
      };
      visit(this.parse(code));
      if (!edits.length) return { code, map: null };
      let out = code;
      for (const e of edits.sort((a, b) => b.start - a.start)) out = out.slice(0, e.start) + e.text + out.slice(e.end);
      return { code: out, map: null };
    },
  };
}

/** Plain text: one literal that reads exactly as written, so formatting it gives the text itself. */
export function plain(ast: MessageFormatElement[], text: string): boolean {
  return ast.length === 0 ? text === '' : ast.length === 1 && ast[0]?.type === TYPE.literal && ast[0].value === text;
}

function compile(text: string, id: string): MessageFormatElement[] {
  try {
    // the options IntlMessageFormat itself parses with (its own defaults; no date skeletons depend on the locale)
    return parse(text);
  } catch (e) {
    throw new Error(`${id}: the message ${JSON.stringify(text)} is not valid ICU MessageFormat: ${(e as Error).message}`);
  }
}
