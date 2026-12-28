/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazyDialog } from '../../shell/lazy-sheet';

/** The New folder dialog, downloaded the first time it opens (CWBA-1058). */
export const LazyNewFolderDialog = lazyDialog(() => import('./NewFolderDialog').then((m) => m.NewFolderDialog));
