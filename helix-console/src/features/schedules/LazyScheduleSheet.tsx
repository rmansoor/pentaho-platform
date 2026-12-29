/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazySheet } from '../../shell/lazy-sheet';
import { loadTexts } from '../../i18n';

/** The schedule sheet. Files, the viewer and the plugin bridge show it rarely, so it loads when it first opens. */
export const LazyScheduleSheet = lazySheet(() => Promise.all([import('./ScheduleSheet'), loadTexts('schedules')]).then(([m]) => m.ScheduleSheet));
