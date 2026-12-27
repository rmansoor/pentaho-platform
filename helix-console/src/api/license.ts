import { z } from 'zod/mini';
import { useQuery } from '@tanstack/react-query';
import { getJson } from './http';

/**
 * Helix's license (CWBA-574): what the server read, for Administration > License. Administer Security only (403 for
 * anyone else). Read only; nothing is blocked. CWBA-575 adds install and renew, and invalidates LICENSE_KEY after.
 */
export const LICENSE = '/license';
export const LICENSE_KEY = ['license'] as const;

const grantSchema = z.object({
  id: z.string(),
  effectiveAt: z.nullable(z.string()),
  endsAt: z.nullable(z.string()),
  count: z.nullable(z.number()),
  unit: z.nullable(z.string()),
  active: z.boolean(),
});
export type LicenseGrant = z.infer<typeof grantSchema>;

const licenseSchema = z.object({
  id: z.nullable(z.string()),
  customer: z.nullable(z.string()),
  edition: z.nullable(z.string()),
  trial: z.boolean(),
  issuedAt: z.nullable(z.string()),
  endsAt: z.nullable(z.string()),
  graceEndsAt: z.nullable(z.string()),
  keyId: z.nullable(z.string()),
  revision: z.nullable(z.number()),
  grants: z.array(grantSchema),
  instances: z.nullable(z.string()),
});

export const LICENSE_STATES = ['NOT_LICENSED', 'TRIAL', 'LICENSED', 'ENDING', 'ENDED'] as const;
export type LicenseStateKind = (typeof LICENSE_STATES)[number];

const statusSchema = z.object({
  state: z.enum(LICENSE_STATES),
  status: z.string(),
  reason: z.string(),
  source: z.enum(['none', 'file', 'inline']),
  checkedAt: z.string(),
  warnings: z.array(z.object({ code: z.string(), text: z.string() })),
  license: z.nullable(licenseSchema),
});
export type LicenseStatus = z.infer<typeof statusSchema>;

export const fetchLicense = (signal?: AbortSignal) => getJson(LICENSE, statusSchema, signal);

export function useLicense() {
  return useQuery({ queryKey: LICENSE_KEY, queryFn: ({ signal }) => fetchLicense(signal) });
}
