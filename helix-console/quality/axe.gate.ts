/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { openScreen, THEMES } from './open-screen';
import { SCREENS } from './screens';

/*
 * Accessibility gate (CWBA-11): axe's WCAG 2.0 to 2.2 A and AA rules on every screen, light and dark.
 * Known violations are in axe-baseline.json. A screen fails when it has more than its entry allows,
 * and also when it has fewer, so that a fix takes its entry with it.
 */
interface Known {
  /** A screen's name, or "*" for something in the shell, which is on every screen. */
  screen: string;
  /** "light", "dark", or "*" for both. */
  theme: string;
  rule: string;
  /** How many elements break the rule. */
  elements: number;
  why: string;
}
const known = (JSON.parse(readFileSync(new URL('./axe-baseline.json', import.meta.url), 'utf8')) as { violations: Known[] }).violations;

const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa'];

test('the baseline names only screens and themes that exist', () => {
  const unknown = known.filter((k) => !['*', ...SCREENS.map((s) => s.name)].includes(k.screen) || !['*', ...THEMES].includes(k.theme));
  expect(unknown).toEqual([]);
});

for (const theme of THEMES) {
  for (const screen of SCREENS) {
    test(`${screen.name}, ${theme}`, async ({ page }) => {
      await openScreen(page, screen, theme);
      const { violations } = await new AxeBuilder({ page }).withTags(WCAG).analyze();

      const here = known.filter((k) => ['*', screen.name].includes(k.screen) && ['*', theme].includes(k.theme));
      const problems: string[] = [];
      for (const rule of new Set([...violations.map((v) => v.id), ...here.map((k) => k.rule)])) {
        const v = violations.find((x) => x.id === rule);
        const found = v?.nodes.length ?? 0;
        const allowed = here.filter((k) => k.rule === rule).reduce((n, k) => n + k.elements, 0);
        if (v && found > allowed) {
          const where = v.nodes.map((n) => `  ${n.target.join(' ')}\n    ${n.html.slice(0, 200)}\n    ${(n.failureSummary ?? '').replace(/\n\s*/g, ' ')}`);
          problems.push(`${rule}: ${found} element(s), ${allowed} in the baseline. ${v.help} (${v.helpUrl})\n${where.join('\n')}`);
        } else if (found < allowed) {
          problems.push(`${rule}: the baseline allows ${allowed} but only ${found} are left. Lower or remove the entry in quality/axe-baseline.json.`);
        }
      }
      if (problems.length) throw new Error(`Accessibility, ${screen.name} (${theme}):\n\n${problems.join('\n\n')}`);
    });
  }
}
