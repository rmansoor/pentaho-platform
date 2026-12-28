/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { DIAGRAM_LABELS_EN } from './labels';
import type { HopKind } from './types';

/** What each kind of hop looks like. CSS values, so light and dark each get a colour that can be seen (diagram.css). */
export const HOP_COLOR: Record<HopKind, string> = {
  normal: 'var(--hxd-hop)',
  error: 'var(--hxd-hop-bad)',
  success: 'var(--hxd-hop-good)',
  failure: 'var(--hxd-hop-bad)',
  unconditional: 'var(--hxd-hop-always)',
};
export const HOP_OFF = 'var(--hxd-hop-off)';

export const HOP_LABEL: Record<HopKind, string> = DIAGRAM_LABELS_EN.hop;
