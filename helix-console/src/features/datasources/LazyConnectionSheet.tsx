/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazySheet } from '../../shell/lazy-sheet';
import { loadTexts } from '../../i18n';

/** The connection sheet for New › Database connection, loaded when it first opens, with its texts (CWBA-1058). */
export const LazyConnectionSheet = lazySheet(() =>
  Promise.all([import('./ConnectionSheet'), loadTexts('datasources')]).then(([m]) => m.ConnectionSheet),
);
