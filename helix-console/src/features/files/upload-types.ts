/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * CWBA-1019: which chosen files an upload can store, judged as the server does (NameBaseMimeResolver): by the text after
 * the last dot, matched as written ("a.PRPT" isn't "prpt").
 */
export function importExtensionOf(name: string): string {
  const dot = name.lastIndexOf('.');
  return dot === -1 ? name : name.slice(dot + 1);
}

/** Whether `name` can be stored; true when the server can't say which types it takes (it still decides). */
export function canStore(name: string, extensions: string[] | null | undefined): boolean {
  return !extensions || extensions.includes(importExtensionOf(name));
}

/** Files Datasets reads (its file step takes the same types). */
const DATA_FILE = /\.(csv|txt|xlsx|parquet|json)$/i;

export const isDataFile = (name: string) => DATA_FILE.test(name);
