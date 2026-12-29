/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { SIZE, densityFor, overlaps } from './density';

describe('how big steps are drawn (CWDI-215)', () => {
  it('is cards where they fit, and compact where a Spoon layout is tighter', () => {
    expect(densityFor([])).toBe('card');
    expect(densityFor([{ x: 80, y: 80 }, { x: 300, y: 80 }, { x: 80, y: 140 }])).toBe('card');
    const spoon = [{ x: 64, y: 64 }, { x: 176, y: 64 }, { x: 288, y: 64 }, { x: 176, y: 160 }];
    expect(overlaps(spoon, 'card')).toBe(2);
    expect(overlaps(spoon, 'compact')).toBe(0);
    expect(densityFor(spoon)).toBe('compact');
  });

  it('keeps the canvas’s grid, so a step snaps to the same places in both', () => {
    for (const s of Object.values(SIZE)) expect(s.left % 8).toBe(0);
  });

  it('counts each pair once, whatever the order', () => {
    expect(overlaps([{ x: 10, y: 0 }, { x: 0, y: 0 }, { x: 5, y: 5 }], 'compact')).toBe(3);
  });
});
