/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';
import type { RepoItem } from '../../api/repo';

/*
 * FIL-03: what's being dragged from the file table to a tree folder (dataTransfer can't carry the items). Kept in a
 * module of its own, so the tree and the table don't pull in the file actions.
 */
export const DRAG_TYPE = 'application/x-helix-items';
export const useDragged = create<{ items: RepoItem[] }>(() => ({ items: [] }));
