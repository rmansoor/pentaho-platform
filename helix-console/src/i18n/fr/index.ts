/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
import type { FirstTexts } from '..';
import { common } from './common';
import { shell } from './shell';
import { files } from './files';
import { home } from './home';
import { refresh } from './cache-refresh';

/** Français. Must mirror the English catalog key for key (the types check it, here and in AREAS in ../index.ts). */
export const fr: FirstTexts = { common, shell, files, home, admin: { refresh } };
