/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from "zod";
import { getJson, send } from "./http";

/**
 * The old samples' clean-up (CWBA-525 step 5): Steel Wheels and SampleData on a server updated from a build that had
 * them. The server decides what goes, by its rules; the console shows its preview and removes only when an
 * administrator says so. Administrators only (403 for anyone else).
 */
export const LEGACY_SAMPLES = "/system/legacy-samples";

/**
 * CWBA-1124: the second set, the 1.0 business samples (Meridian Health, Flowboard SaaS, Retail) that the first-start
 * import put on servers before the samples packages. A business whose package is installed is one "package" item.
 */
export const BUSINESS_SET = "business-1.0";
export type LegacySet = typeof BUSINESS_SET;

const url = (set?: LegacySet) =>
  set ? `${LEGACY_SAMPLES}?set=${encodeURIComponent(set)}` : LEGACY_SAMPLES;

export const legacyItemSchema = z.object({
  kind: z.enum([
    "file",
    "folder",
    "catalog",
    "domain",
    "connection",
    "database",
    "user",
    "package",
  ]),
  name: z.string(),
  remove: z.boolean(),
  reason: z.string(),
});
export type LegacyItem = z.infer<typeof legacyItemSchema>;

export const legacyReportSchema = z.object({
  items: z.array(legacyItemSchema),
  dryRun: z.boolean(),
  applied: z.boolean(),
});
export type LegacyReport = z.infer<typeof legacyReportSchema>;

export const fetchLegacySamples = (signal?: AbortSignal, set?: LegacySet) =>
  getJson(url(set), legacyReportSchema, signal);

/** Removes what the preview says goes. `dryRun` answers the same without removing anything. */
export async function removeLegacySamples(
  dryRun = false,
  set?: LegacySet,
): Promise<LegacyReport> {
  const response = await send("POST", url(set), {
    body: JSON.stringify({ dryRun }),
    contentType: "application/json",
    accept: "application/json",
  });
  if (!response.ok)
    throw new Error(`${response.status} ${response.statusText}`.trim());
  return legacyReportSchema.parse(await response.json());
}

/** True when the preview has something to show: not only businesses whose package is installed. */
export const anythingLeft = (items: LegacyItem[]) =>
  items.some((i) => i.kind !== "package");

/** What goes and what stays, each in the preview's order. */
export function splitLegacy(items: LegacyItem[]): {
  going: LegacyItem[];
  staying: LegacyItem[];
} {
  return {
    going: items.filter((i) => i.remove),
    staying: items.filter((i) => !i.remove),
  };
}
