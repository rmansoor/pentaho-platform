/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * How big a step is drawn (CWDI-215, the same rule as Studio Pipelines). Spoon draws 32 px icons with the name underneath, so its files often place steps
 * about 100 px apart, where the cards would lie on top of each other. The file's positions are never changed.
 */
export type Density = 'card' | 'compact';

/** What each takes up on the canvas. The compact node's icon sits where Spoon draws it: `left` is how far the node
 * starts before that: a multiple of the canvas's grid (8), so a step snaps to the same places in both. */
export const SIZE: Record<Density, { width: number; height: number; left: number }> = {
  card: { width: 176, height: 52, left: 0 },
  compact: { width: 100, height: 66, left: 32 },
};

/** How many pairs of nodes would overlap at a size. */
export function overlaps(nodes: { x: number; y: number }[], d: Density): number {
  const { width, height } = SIZE[d];
  let n = 0;
  // By x, so only neighbours are compared: a large pipeline has hundreds of steps.
  const by = [...nodes].sort((a, b) => a.x - b.x);
  for (let i = 0; i < by.length; i++) {
    for (let j = i + 1; j < by.length && by[j]!.x - by[i]!.x < width; j++) if (Math.abs(by[j]!.y - by[i]!.y) < height) n++;
  }
  return n;
}

/** Cards, unless they would overlap. */
export const densityFor = (nodes: { x: number; y: number }[]): Density => (overlaps(nodes, 'card') ? 'compact' : 'card');
