/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * CWBA-1379: what the server says it serves (the bootstrap's `features`), so the console doesn't ask for an endpoint the
 * server doesn't have (and fill the browser's console with 404s). A server that sends no list (one from before this
 * field, or none at all) counts as serving everything, as before.
 */

let known: ReadonlySet<string> | undefined;
let loadSession: (() => Promise<unknown>) | undefined;
let loading: Promise<unknown> | undefined;

/** Called with the bootstrap's `features` (undefined when it has none, or when there is no bootstrap). */
export function setServerFeatures(list: readonly string[] | null | undefined): void {
  known = list ? new Set(list) : undefined;
}

/** How to ask for the session, so the first question about a feature waits for the answer instead of guessing. */
export function setFeatureLoader(load: (() => Promise<unknown>) | undefined): void {
  loadSession = load;
  loading = undefined;
}

/** Whether the server serves the feature. Waits for the bootstrap when it hasn't arrived yet. */
export async function serverHas(feature: string): Promise<boolean> {
  if (known === undefined && loadSession) {
    // asked once, so a server without the bootstrap isn't asked again for each feature
    loading ??= loadSession().catch(() => undefined);
    await loading;
  }
  return known === undefined || known.has(feature);
}

export function resetServerFeaturesForTests(): void {
  known = undefined;
  loadSession = undefined;
  loading = undefined;
}
