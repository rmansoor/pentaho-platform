/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazySheet } from '../../shell/lazy-sheet';
import { loadTexts } from '../../i18n';

/** The Run in background sheet, loaded when it first opens, as LazyScheduleSheet is. */
export const LazyRunInBackgroundDialog = lazySheet(() =>
  Promise.all([import('./RunInBackgroundDialog'), loadTexts('schedules')]).then(([m]) => m.RunInBackgroundDialog),
);
