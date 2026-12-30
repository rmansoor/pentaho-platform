/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { useQuery } from '@tanstack/react-query';
import { ApiError, getJson, send, sendOk } from './http';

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

// --- Install and renew (CWBA-575) -----------------------------------------------------------------------------------

export const LICENSE_PENDING_KEY = [...LICENSE_KEY, 'pending'] as const;

/** Codes are pasted across lines, as from a mail: the server ignores whitespace, and so does the console. */
export const compact = (text: string) => text.replace(/\s+/g, '');

/** An activation code, not a license key: a renewal, or step 2. */
export const isActivationCode = (text: string) => compact(text).startsWith('HELIXACT-');

/** Why the server didn't take a key or code: `error` is its code, `detail` its English text. */
export class LicenseRefusal extends Error {
  constructor(
    readonly error: string,
    readonly detail: string,
  ) {
    super(detail || error);
    this.name = 'LicenseRefusal';
  }
}

const pendingSchema = z.object({ request: z.nullable(z.string()) });
const requestSchema = z.object({ request: z.string() });
const refusalSchema = z.object({ error: z.optional(z.string()), message: z.optional(z.string()) });

/** The request code waiting for its activation code, if step 1 was done and step 2 not yet. */
export const fetchPendingRequest = (signal?: AbortSignal) => getJson(`${LICENSE}/pending`, pendingSchema, signal);

export function usePendingRequest(enabled = true) {
  return useQuery({ queryKey: LICENSE_PENDING_KEY, queryFn: ({ signal }) => fetchPendingRequest(signal), enabled });
}

async function post<T>(path: string, body: unknown, schema: { parse(data: unknown): T }): Promise<T> {
  const response = await send('POST', path, { body: JSON.stringify(body), contentType: 'application/json', accept: 'application/json' });
  if (response.status === 400) {
    const refusal = refusalSchema.safeParse(await response.json().catch(() => ({})));
    throw new LicenseRefusal(refusal.success ? (refusal.data.error ?? 'bad_request') : 'bad_request', refusal.success ? (refusal.data.message ?? '') : '');
  }
  if (!response.ok) throw new ApiError(response.status, response.url || path, `${response.status} ${response.statusText}`.trim());
  return schema.parse(await response.json());
}

/** Step 1: the license key in, this server's request code out (kept as pending on the server). */
export const requestActivation = (key: string) => post(`${LICENSE}/request`, { key: compact(key) }, requestSchema).then((r) => r.request);

/** Step 2, or a renewal on its own: installs the activation code and answers the license's new status. */
export const installActivation = (code: string) => post(`${LICENSE}/activation`, { code: compact(code) }, statusSchema);

/** Forgets the waiting request, to start over with another key. */
export const cancelPendingRequest = () => sendOk('DELETE', `${LICENSE}/pending`);

// --- Updates from the license portal (CWDI-536) ---------------------------------------------------------------------

export const UPDATE_OUTCOMES = ['INSTALLED', 'UP_TO_DATE', 'NOT_LINKED', 'NO_ACTIVATION', 'REFUSED', 'UNREACHABLE', 'INSTALL_REFUSED'] as const;
const updateSchema = z.object({
  outcome: z.string(),
  message: z.optional(z.string()),
  revision: z.optional(z.nullable(z.number())),
  newRevision: z.optional(z.nullable(z.number())),
  license: z.optional(z.nullable(statusSchema)),
});
export type LicenseUpdate = z.infer<typeof updateSchema>;

/** Asks the license portal now for a newer revision of this server's activation, and installs it (a linked server). */
export const checkForUpdate = () => post(`${LICENSE}/update-check`, {}, updateSchema);
