/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { common } from './common';
import { shell } from './shell';
import { files } from './files';
import { home } from './home';
import { refresh } from './cache-refresh';

/**
 * The English catalog: the source every other language translates. These texts are in the first
 * download; ./admin, ./datasets and ./schedules load with their areas (AREAS in ../index.ts).
 */
export const en = { common, shell, files, home, admin: { refresh } };
