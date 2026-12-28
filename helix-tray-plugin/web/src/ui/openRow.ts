/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { MouseEvent } from 'react';

/**
 * Lets a click anywhere on a table row do what the button in it does. The button is what the keyboard and screen
 * readers use. Clicks on other controls, and the end of selecting text (to copy an address), don't count.
 */
export const openRow = (open: () => void) => (e: MouseEvent<HTMLTableRowElement>) => {
  if ((e.target as Element).closest('button, a, input, select')) return;
  if (window.getSelection()?.toString()) return;
  open();
};
