/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { MessageKey } from '../../i18n';

/*
 * Where "Apply to everything inside" (CWBA-26, PRP-05) is refused. Kept apart from apply-to-children.ts so the
 * Properties sheet can check it without the rest, which loads with the dialog.
 */
/** Why this folder can't be used, or null. "/" and "/etc" (server secrets, administrator-only by design) and "/home". */
export function applyRefusal(folder: string): MessageKey | null {
  if (folder === '/' || folder === '') return 'files.applyChildren.refused.root';
  if (folder === '/etc' || folder.startsWith('/etc/')) return 'files.applyChildren.refused.etc';
  if (folder === '/home') return 'files.applyChildren.refused.home';
  return null;
}

