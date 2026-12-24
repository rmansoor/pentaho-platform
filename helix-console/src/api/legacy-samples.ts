import { z } from "zod";
import { getJson, send } from "./http";

/**
 * The old samples' clean-up (CWBA-525 step 5): Steel Wheels and SampleData on a server updated from a build that had
 * them. The server decides what goes, by its rules; the console shows its preview and removes only when an
 * administrator says so. Administrators only (403 for anyone else).
 */
export const LEGACY_SAMPLES = "/system/legacy-samples";

export const legacyItemSchema = z.object({
  kind: z.enum([
    "file",
    "folder",
    "catalog",
    "domain",
    "connection",
    "database",
    "user",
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

export const fetchLegacySamples = (signal?: AbortSignal) =>
  getJson(LEGACY_SAMPLES, legacyReportSchema, signal);

/** Removes what the preview says goes. `dryRun` answers the same without removing anything. */
export async function removeLegacySamples(
  dryRun = false,
): Promise<LegacyReport> {
  const response = await send("POST", LEGACY_SAMPLES, {
    body: JSON.stringify({ dryRun }),
    contentType: "application/json",
    accept: "application/json",
  });
  if (!response.ok)
    throw new Error(`${response.status} ${response.statusText}`.trim());
  return legacyReportSchema.parse(await response.json());
}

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
