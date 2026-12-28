/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { niceCeil, runs } from './MetricCharts';

describe('niceCeil', () => {
  it('rounds up to 1, 2, 2.5 or 5 times a power of ten', () => {
    expect([0, 0.7, 1, 1.3, 2.2, 3, 7, 180, 4.1e9].map(niceCeil)).toEqual([1, 1, 1, 2, 2.5, 5, 10, 200, 5e9]);
  });
});

describe('runs', () => {
  it('breaks the line where a step is missing', () => {
    const pts = [0, 60, 120, 300, 360].map((s) => ({ t: s * 1000 }));
    expect(runs(pts, 60_000).map((r) => r.length)).toEqual([3, 2]);
  });
});
