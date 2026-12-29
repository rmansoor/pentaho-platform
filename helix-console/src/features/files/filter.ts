/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { RepoItem } from '../../api/repo';

/** Lower case without accents, so "resume" finds "Résumé" and "SALES" finds "Sales". */
export const fold = (s: string) => s.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLocaleLowerCase();

/** Items whose title or file name contains every word of the query. An empty query keeps all. */
export function filterItems(items: readonly RepoItem[], query: string): RepoItem[] {
  const words = fold(query).split(/\s+/).filter(Boolean);
  if (!words.length) return [...items];
  return items.filter((item) => {
    const text = `${fold(item.title)} ${fold(item.name)}`;
    return words.every((w) => text.includes(w));
  });
}
