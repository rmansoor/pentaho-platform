/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { RESERVED_NAME_CHARACTERS } from '../../api/repo';
import { t } from '../../i18n';

/** Explains a name the repository will refuse, or null when it's fine. */
export function folderNameProblem(name: string): string | null {
  const trimmed = name.trim();
  if (!trimmed) return t('files.newFolder.enterName');
  if (trimmed === '.' || trimmed === '..') return t('files.newFolder.reserved');
  const bad = RESERVED_NAME_CHARACTERS.find((c) => trimmed.includes(c));
  if (bad) return bad === '\t' ? t('files.newFolder.noTabs') : t('files.newFolder.badCharacter', { character: bad });
  return null;
}
