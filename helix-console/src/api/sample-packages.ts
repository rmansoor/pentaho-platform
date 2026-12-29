/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from "zod";
import { getJson } from "./http";

/**
 * CWBA-1123: the installed samples packages and the sample users each offers (names and roles only; an administrator
 * chooses the passwords). The Sample users dialog is offered only when there is one. Administrators only (403 for
 * anyone else).
 */
export const SAMPLE_PACKAGES = "/system/sample-packages";

export const samplePackageSchema = z.object({
  id: z.string(),
  version: z.string(),
  business: z.string(),
  sampleUsers: z.array(z.object({ name: z.string(), roles: z.array(z.string()) })),
});
export type SamplePackage = z.infer<typeof samplePackageSchema>;

export const samplePackagesSchema = z.object({ packages: z.array(samplePackageSchema) });

export const fetchSamplePackages = async (signal?: AbortSignal): Promise<SamplePackage[]> =>
  (await getJson(SAMPLE_PACKAGES, samplePackagesSchema, signal)).packages;

/** A sample user the installed packages offer: its roles from every package that lists it, and those packages. */
export interface OfferedUser {
  name: string;
  roles: string[];
  /** The businesses of the packages that list it, in the order they were listed. */
  businesses: string[];
}

/**
 * The users of all the installed packages, once each, in the order they are first listed. A name several packages list
 * gets the roles of all of them (CWBA-1123: every package lists the generic users; Meridian Health adds its data roles).
 */
export function offeredUsers(packages: readonly SamplePackage[]): OfferedUser[] {
  const byName = new Map<string, OfferedUser>();
  for (const p of packages) {
    for (const u of p.sampleUsers) {
      let o = byName.get(u.name);
      if (!o) {
        o = { name: u.name, roles: [], businesses: [] };
        byName.set(u.name, o);
      }
      for (const r of u.roles) if (!o.roles.includes(r)) o.roles.push(r);
      if (p.business && !o.businesses.includes(p.business)) o.businesses.push(p.business);
    }
  }
  return [...byName.values()];
}
