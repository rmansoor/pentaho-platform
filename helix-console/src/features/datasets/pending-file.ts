/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * CWBA-1019: a file handed from the upload dialog to a new dataset ("Make a dataset"). A File can't travel in the
 * address, so it waits here until the dataset editor takes it.
 */
let pending: File | null = null;

export function handOffDatasetFile(file: File): void {
  pending = file;
}

/** The waiting file, without taking it (a component's first render can run twice). */
export const pendingDatasetFile = (): File | null => pending;

export function clearPendingDatasetFile(file: File): void {
  if (pending === file) pending = null;
}
