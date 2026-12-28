/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { formatPlace, parsePlace } from './place';

describe('the place in the address', () => {
  it.each([
    ['#/workers/w1', { workerId: 'w1', run: null }],
    ['#/workers/w1/runs/c-1', { workerId: 'w1', run: { workerId: 'w1', carteId: 'c-1' } }],
    ['#/runs/w1/c-1', { workerId: null, run: { workerId: 'w1', carteId: 'c-1' } }],
    ['#/', { workerId: null, run: null }],
  ])('%s reads and writes the same', (hash, place) => {
    expect(parsePlace(hash)).toEqual(place);
    expect(formatPlace(place)).toBe(hash);
  });

  it.each(['', '#', '#/workers', '#/workers/', '#/workers/..', '#/workers/a%2Fb', '#/workers/w1/runs', '#/workers/w1/jobs/c', '#/runs/w1', '#/runs/w1/c/x', `#/workers/${'a'.repeat(129)}`])(
    'opens nothing for %s',
    (hash) => expect(parsePlace(hash)).toEqual({ workerId: null, run: null }),
  );
});
